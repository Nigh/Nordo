# 五、数据模型设计

### 5.1 数据所有权

采用个人工作区和跨工作区共享清单模型。

- 每个账户拥有一个默认个人 Workspace。
- Android 可以拥有多个独立本地工作区。
- 每个工作区拥有一个不可删除的 Inbox。
- 每个 List 只有一个 Owner。
- 共享清单继续属于原始 Owner。
- 其他用户通过 ListMember 获得访问权限。
- 共享不复制原始任务。
- 清单分组、个人排序、My Day、提醒独立属于当前用户。

该设计允许共享任务内容，同时避免其他成员改变用户的个人日程和提醒设置。

### 5.2 核心实体

| 实体 | 主要职责 |
|---|---|
| User | 用户身份、密码哈希、管理员状态 |
| Session | 可撤销认证会话 |
| Device | 设备名称、类型、最后活动时间 |
| Workspace | 数据归属和本地隔离边界 |
| List | 清单属性和所有者 |
| ListGroup | 个人清单分组 |
| ListPreference | 个人清单顺序、分组和展示偏好 |
| ListMember | 清单成员及角色 |
| Invitation | 注册和共享邀请 |
| Task | 任务公共内容和状态 |
| Subtask | 独立可编辑步骤 |
| TaskPreference | 个人 My Day 等状态 |
| Reminder | 用户个人提醒 |
| Recurrence | 重复规则和系列标识 |
| Change | 增量同步记录 |
| MutationReceipt | 幂等操作结果 |
| Conflict | 无法安全合并的修改 |
| SyncState | 同步历史和清理边界 |

客户端额外维护：

- Outbox
- 已确认的服务端基础数据
- 本地草稿及未解决冲突
- 当前账户同步游标
- 提醒调度记录
- 导入来源映射

只在存在独立生命周期或权限边界时拆表。

### 5.3 Task 模型

```typescript
interface Task {
  id: string;
  listId: string;

  title: string;
  notes: string;
  important: boolean;

  completed: boolean;
  completedAt: string | null;

  dueDate: string | null;
  dueTime: string | null;
  timeZone: string | null;

  recurrenceId: string | null;
  occurrenceKey: string | null;

  sortKey: string;

  createdAt: string;
  updatedAt: string;
  deletedAt: string | null;

  version: number;
}
```

`myDayDate` 从任务公共字段移至 `TaskPreference`，客户端查询时合并成完整任务视图。

重要标记默认作为任务公共属性。My Day、提醒和个人展示顺序属于个人属性。

### 5.4 日期与时间语义

| 类型 | 格式 | 示例 |
|---|---|---|
| 日历日期 | `YYYY-MM-DD` | `2026-12-22` |
| 本地时间 | `HH:mm` | `09:30` |
| 时区 | IANA Zone ID | `Asia/Shanghai` |
| 绝对时间 | UTC RFC 3339 | `2026-12-22T01:30:00Z` |
| 服务端版本 | 安全整数 | `128` |
| UUID | 标准小写格式 | 客户端生成 |

规则：

- 只有日期的截止任务不进行时区转换。
- 有截止时间时必须同时提供日期和时区。
- 没有截止日期的任务仍可设置独立提醒。
- My Day 使用设备当前本地日历日期。
- 仅日期任务在用户当地次日开始后判定逾期。
- 有时间的任务根据计划时区对应的实际时间判定逾期。
- `updatedAt` 用于显示和审计，不参与冲突胜负判断。
- 服务端 revision 与游标使用字符串传输，避免 JavaScript 大整数精度问题。
- 所有客户端生成的普通实体 ID 使用 UUIDv4，确定性派生实体使用 UUIDv5。

### 5.5 排序与搜索

本机账号库 meta 的 `taskOrder/v1/` 下按 `smart/<name>`、`tag/<tagId>`、`search` 存 JSON 字符串数组，仅含任务 ID。name 为 day、important、planned、all_tasks、not_todo、untagged、overdue、suggestions。搜索关键词共享顺序。不导出、不同步，不改任务版本、sortKey 或待发送队列。

- 无偏好或格式错误按原序。按分区取有效 ID 首次出现的位置，新项按原序追加。拖动、键盘与辅助操作仅替换当前连续可移动段的槽位，保留隐藏和完成项。重开恢复本地顺序。
- 已完成按 completedAt 瞬间降序，同刻按 ID 升序，缺失或无效排末尾。系列以最新实例为代表；逾期历史按计划日倒序。历史行不参与手排。
- 步骤保存时同步数组顺序。Web 标签限组内连续可写段，以十进制 sortKey 中点插入，空间不足时在事务中按 10000 间隔重排。

搜索采用本地规范化搜索字段。

- Android 使用 Room 索引和参数化查询。
- Web 使用 Dexie 索引缩小候选范围。
- 支持标题、备注和子任务。
- 保留中文子串搜索能力。
- 以 10,000 条真实结构任务进行性能测试。
- 只有基准测试证明必要时再引入额外全文索引。

### 5.6 删除与撤销

- 删除立即进入本地 tombstone 状态。
- UI 提供 8 秒撤销入口。
- 尚未发送的删除操作可以在事务内取消。
- 已提交删除使用独立的 `restore` 操作，要求匹配当前删除版本。
- 普通编辑无法恢复已经删除的任务。
- 删除清单时对子任务、规则和相关记录保持一致的级联语义。
- 删除共享清单和撤销自己的访问权限采用不同操作。

---

## 当前实现的存储映射

以下说明优先于上面的设计草案。工作区对应账号的个人清单集合。SQLite 将 list、task、personal 作为 entities 中的三种 JSON 记录，使用 list 和 private 列做可见性过滤；步骤、规则嵌在 task，清单 group、icon 和 color 存在 list。My Day 与提醒存于按用户与任务派生的 personal 记录。Android 单机任务同时直接持有个人字段。排序键以十进制毫秒字符串初始化，拖放取数值中点，位置不足时重排。版本是服务端全局 revision 对应的 JSON 整数，游标是不透明字符串。事件和实体字段上限见 openapi.yaml 和 server/sync.go。

### 标签与状态升级

空间沿用 list 和 listId。新增 tag 实体，名称在同一空间内忽略大小写判重。任务和 steps 中的每个子任务各自保存 tagIds，空数组表示无标签。任务级 notToDo 与 completed 互斥。personal.doing 独立于 myDayDate，完成或选择不做后清除。标签不参与授权。删除标签会在事务内解除全部关联。

原独立个人清单沿用原 ID 转为个人空间中的标签。涉及其他成员、邀请、Webhook 或重名时保留独立空间并在空间内生成同名标签。升级时刷新授权代次，客户端重新获取快照。
