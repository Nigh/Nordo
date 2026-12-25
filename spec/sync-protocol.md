# 六、同步协议

这是整个项目优先级最高的工程模块。

### 6.1 基本原则

1. 所有用户修改先写本地数据库。
2. 联网工作区在同一个事务中写入 Outbox。
3. UI 不等待网络响应。
4. 服务端以事务处理每个业务操作。
5. 使用服务端分配的 revision 确定变化顺序。
6. 使用 mutationId 保证重复提交安全。
7. 使用字段版本判断并发修改。
8. 客户端存在待提交修改时，远程数据不能直接覆盖本地视图。

纯本地工作区无需长期累积 Outbox。首次连接时从当前本地快照生成导入操作。

### 6.2 API

统一使用 `/api/v1`。

| 方法 | 路径 | 用途 |
|---|---|---|
| GET | `/api/v1/info` | 服务信息、协议版本和初始化状态 |
| POST | `/api/v1/setup` | 首次管理员初始化 |
| POST | `/api/v1/auth/login` | 登录 |
| POST | `/api/v1/auth/register` | 注册 |
| POST | `/api/v1/auth/logout` | 退出 |
| GET | `/api/v1/auth/me` | 当前账户 |
| POST | `/api/v1/auth/password` | 修改密码 |
| GET | `/api/v1/devices` | 设备和会话 |
| DELETE | `/api/v1/devices/{id}` | 撤销设备 |
| POST | `/api/v1/sync/push` | 提交修改 |
| GET | `/api/v1/sync/pull` | 拉取增量 |
| GET | `/api/v1/sync/snapshot` | 获取一致性快照 |
| GET | `/api/v1/events` | SSE 通知 |
| GET | `/api/v1/lists` | 查询可访问清单 |
| GET | `/api/v1/tasks` | 分页查询任务 |
| POST | `/api/v1/lists/{id}/invitations` | 邀请成员 |
| POST | `/api/v1/invitations/{id}/accept` | 接受邀请 |
| DELETE | `/api/v1/lists/{id}/members/{userId}` | 移除成员 |
| PATCH | `/api/v1/lists/{id}/members/{userId}` | 修改角色 |
| POST | `/api/v1/lists/{id}/leave` | 退出共享 |
| GET | `/api/v1/export` | 导出 |
| POST | `/api/v1/import/preview` | 导入预览 |
| POST | `/api/v1/import` | 事务导入 |
| GET | `/healthz` | 进程健康检查 |
| GET | `/readyz` | 数据库和迁移就绪检查 |

另外提供管理员用户管理、注册配置、密码重置、邀请、备份及冲突管理接口，统一写入 OpenAPI 3.1。

业务写入通过同一个领域操作处理器，分享、导入和同步复用授权与事务逻辑。

### 6.3 Mutation

```json
{
  "mutationId": "UUID",
  "deviceId": "UUID",
  "entityType": "task",
  "entityId": "UUID",
  "operation": "patch",
  "baseVersion": 12,
  "patch": {
    "title": "Prepare release",
    "important": true
  }
}
```

支持的操作至少包含：

```text
create
patch
delete
restore
complete
advance
reopen
move
reorder
```

规定：

- patch 未出现的字段保持原值。
- 显式 `null` 表示清除允许为空的字段。
- 未知字段、只读字段及非法组合必须拒绝。
- `complete`、`move`、`restore` 等涉及多个实体的操作具有独立业务语义。
- `sync/state` 的 roles 按 listId 返回本人的权限。仅 owner、editor 自动推进。存在 `advance` 待发送时要求 `advanceVersion: 1`，旧服务保留队列。`advance` 返回未变的父项，新实例通过 pull 获取，见 [重复任务](recurrence.md)。
- 服务端从认证上下文确定用户身份。
- 设备必须属于当前会话。
- 批量请求默认最多 100 个操作。
- 每个 mutation 独立提交，结果逐项返回。
- 导入和需要整体原子性的批量业务使用单独事务操作。

### 6.4 服务端事务

每次成功写入执行：

```text
验证会话和当前权限
    ↓
检查 mutation receipt 和请求摘要
    ↓
读取实体及字段版本
    ↓
验证业务规则与冲突
    ↓
分配 revision
    ↓
修改实体和相关记录
    ↓
写入 change log
    ↓
写入 mutation receipt
    ↓
COMMIT
    ↓
向有权限的 SSE 连接发送通知
```

相同用户、设备、mutationId 重试时：

- 请求内容一致，返回原处理结果。
- 请求内容不同，返回明确错误。
- 已失去访问权限时，不返回历史敏感实体内容。

Receipt 保留最小必要的请求摘要、操作结果和版本信息，并独立于普通 change log 清理。第一版不按时间自动删除仍可能重试的幂等记录。

### 6.5 冲突解决

服务端为可修改字段维护最近变更版本。

例如任务当前版本为 15：

```json
{
  "title": 13,
  "notes": 15,
  "important": 9
}
```

客户端基于版本 12 修改 `important` 可以直接合并。若修改 `title`，则存在字段冲突。

| 情况 | 处理规则 |
|---|---|
| 不同实体 | 独立提交 |
| 同实体不同字段 | 自动合并 |
| 同字段相同目标值 | 幂等成功 |
| 同字段不同值 | 已提交服务端值优先，保留本地冲突内容 |
| 删除与旧编辑 | 删除优先 |
| 删除与重复删除 | 幂等处理 |
| 完成与重复完成 | 返回相同完成结果和下一实例 |
| 已删除对象的旧创建请求 | 拒绝恢复 |
| 无权限修改 | 拒绝，停止自动重试 |
| 已变化的目标清单 | 保留修改，要求重新选择目标 |
| 同时修改重复规则与完成 | 按服务端事务顺序处理并返回实际生成结果 |

同一个 mutation 可以部分字段成功、部分字段冲突，响应明确返回成功字段和冲突字段。

具有业务关联的字段作为一个冲突单元处理，例如：

- `dueDate + dueTime + timeZone`
- `completed + completedAt`
- `recurrenceId + recurrence rule`
- `listId + sortKey`

客户端提供冲突处理入口，支持保留服务器版本、重新提交本地内容或保存为独立副本。重新提交必须产生新的 mutationId。

### 6.6 客户端本地状态

采用**已确认基础数据 + 待提交操作 + 可查询本地结果**。

- 本地表直接提供 UI 所需状态。
- 对存在未同步修改的实体保留已确认基础版本。
- 没有待提交修改的实体无需长期保存两份完整数据。
- 未发送的相邻兼容 patch 可以合并。
- 已经发送的 mutation 内容不可修改。
- 同一实体的操作保持因果顺序，前一操作确认后再确定下一操作提交版本。
- 拉取远程变化时，先更新基础数据，再重放仍然有效的本地操作。

避免同一客户端连续编辑自己制造版本冲突，也避免 snapshot 覆盖离线修改。

### 6.7 增量拉取与分页

游标绑定：

```text
server epoch
authenticated user
revision
pagination boundary
```

使用服务端生成并校验的 opaque cursor。游标本身不授予数据访问权限。

默认每页 500 条变更。每轮拉取确定一个高水位，按 revision 和记录顺序分页，避免并发写入造成跳页。

服务端在读取时重新检查当前权限。

- 新增权限时发送清单授权事件，并提供该清单完整基线。
- 撤销权限时发送面向原成员的 `access_revoked` 事件。
- 撤销后不能再通过旧游标读取历史任务内容。
- 重新授权使用新的授权代次，防止旧队列自动写回。

SSE 仅发送需要重新同步的信号及用户可见的 revision。客户端同时使用启动、恢复前台、联网和定期检查进行补偿。

### 6.8 Snapshot、压缩和恢复

默认保留 90 天 change log，允许管理员调整。

清理后：

- 记录可用最早 revision。
- 过旧游标返回 HTTP 410 和 `resync_required`。
- 保留最小删除标识，避免旧设备复活实体。
- 对 snapshot 使用一致性读取，在短期临时文件中生成可分页快照。
- 临时文件限制权限、大小和生命周期，完成后及时清理。
- 客户端在暂存区完成下载与校验。
- 原子切换基础数据，并重放本地 Outbox。
- 已撤销权限的数据在切换时清除。

数据库恢复时生成新 epoch。所有旧游标强制重新同步，旧 epoch 的待提交操作必须经过重新验证，恢复前已确认但备份中不存在的数据进入恢复审查流程，避免静默丢失或意外复活。

### 6.9 重试策略

- 网络错误、超时和 5xx 使用带随机抖动的指数退避。
- 遵守 `Retry-After`。
- 网络恢复立即重新尝试。
- 401 暂停同步并提示重新登录。
- 403 清理无权访问的数据，停止对应操作。
- 409 进入版本或冲突处理流程。
- 410 进入快照恢复流程。
- 每个工作区同时只运行一个同步循环。

---

## 当前实现差异与权威接口

以 openapi.yaml 的实际路径为准。设备撤销、邀请、接受、成员管理和退出分别使用 POST devices/revoke、invite、accept、members、member。退出时提供当前用户 ID 和空角色。访问权变化通过用户授权代次使游标失效，客户端重新下载可见快照。快照单响应，增量按 500 条分页。服务端字段版本保存在实体记录，冲突由客户端队列保留。服务端同一用户内 mutationId 唯一，设备参与请求摘要。服务端历史变更记录独立 epoch，客户端在携带待提交操作时通过 sync/state 检查历史。compact 是手动维护命令，默认保留 90 天。普通 HTTP 写入要求 X-Nordo: 1，浏览器 Origin 必须匹配。客户端通过 X-Nordo-User 防止不同标签页间的账号误写。任务创建时 patch 含 listId 和 title，个人状态创建含 title、taskId 和 listId。归档格式见 import-export.md。

inbox 标志仅用于当前用户自己的默认清单。接收他人共享的默认清单时，快照、增量、清单查询和导出均按普通清单处理，保留原 ID。

### 标签版本 1

sync/state 返回 tagVersion。新客户端发现旧服务时保留待发送操作，升级服务后重试。创建任务可传 tagIds，修改任务以 addTags 和 removeTags 数组表达增删，同一 ID 同时出现时以移除为准。子任务随 steps 一起做版本冲突检测。移动空间清除原任务和子任务上的标签。导入 JSON 时先建立空间和标签再映射任务引用。
