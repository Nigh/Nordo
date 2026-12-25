# Nordo — 完整工程实施计划

**To do, or not to do.**

## 一、项目目标与当前结论

Nordo 将实现为一个以本地数据为中心、可选自托管同步的跨平台任务管理应用。

最终交付包含三个可以实际运行的产品：

- **Nordo Android** — 完全独立运行的原生 Android 应用。
- **Nordo Server** — 内嵌 SQLite 和 Web 应用的单文件 Go 服务。
- **Nordo Web** — 支持离线操作与安装的 Svelte PWA。

保留原始需求中的全部核心功能。通过统一数据契约、简化同步算法、减少基础设施和明确平台边界控制工程复杂度。

本计划采用分阶段实施、逐阶段验证的方式。每个阶段必须留下可运行的代码、自动化测试和实际验证记录。

**当前状态为规划阶段。尚未创建文件、安装依赖、初始化 Git 或实施任何代码。**

---

## 二、Phase 0 调查结果

### 2.1 当前开发环境

已实际检查 `~/repos/Nordo`。

| 项目 | 实际检查结果 | 结论 |
|---|---|---|
| 当前目录 | 空目录 | 可以从零开始 |
| Git | 尚未初始化 | 实施阶段初始化 |
| 操作系统 | Linux amd64 | 支持主要开发流程 |
| 可用磁盘 | 约 208 GB | 足够 |
| Go | 1.26.8 | 需要项目级升级 |
| Node.js | 24.9.0 | 可用 |
| npm | 11.6.0 | 可用 |
| pnpm | 已安装 | 本项目默认使用 npm |
| Java | OpenJDK 21.0.13 | 可用 |
| Gradle | 无全局命令，已有 8.9、8.13 缓存 | 使用 Gradle Wrapper |
| Android SDK | `~/Android/Sdk` | 已安装 |
| Android Platforms | API 35、36 | 需要补充最新稳定平台 |
| Android Build Tools | 34、35、36.1、37 | 已安装 |
| Android Emulator | 已安装 | 缺少 AVD |
| Android KVM | 实际加速检查通过 | 可以运行硬件加速模拟器 |
| sdkmanager | PATH 中不存在 | 需要补充命令行工具 |
| Docker Engine | 29.7.2 | 可用 |
| Docker Compose | 5.4.0 | 可用 |
| Docker Buildx | 当前仅支持 amd64 | 需要补充 arm64 验证环境 |
| Chrome | 158.0.8127.107 | 可用 |
| Chromium、Firefox | 已安装 | 可用 |
| Playwright | 已有多个浏览器缓存 | 需匹配最终依赖版本 |
| GitHub CLI | 已安装，可访问参考仓库 | 可用 |

已确认 Go 官方下载接口、Go Module Proxy、npm Registry、Google Maven 和 GitHub API 可访问。

尚未验证完整依赖下载、Android SDK 系统镜像下载、容器基础镜像拉取及真实设备连接。

### 2.2 参考仓库调查

本地存在：

```text
~/repos/bangumi-trace
```

已通过 `gh` CLI 核对其本地 HEAD 与远程 HEAD，一致。

```text
b6f79640ecd96995efc3cb140db65b669e547ba3
```

参考仓库：[Nigh/bangumi-trace](https://github.com/Nigh/bangumi-trace)

已检查其依赖配置、PWA 配置、数据校验文件、测试组织、主题引用和 GitHub Actions。

| 参考项目实践 | Nordo 采用方式 |
|---|---|
| Svelte 5 | 保留，直接使用 Vite |
| Tailwind CSS 4 | 保留 |
| DaisyUI 5 | 保留 |
| `@xianii/design-system` | 复用主题、颜色和适用组件 |
| `xianii`、`xianii-light` | 作为 Web 深浅色主题基础 |
| `shared/validation.ts` | 借鉴路径明确的数据校验错误 |
| npm lockfile | 保留 |
| Vitest | 保留并扩展 |
| GitHub Actions | 借鉴检查、测试、构建流程 |
| PWA 自动更新 | 改为用户确认更新，保护未提交编辑 |
| Astro | 不引入 |
| Cloudflare Worker | 不引入 |
| GitHub 数据存储 | 不引入 |

参考项目的数据规模和同步模型与 Nordo 不同。Nordo 将独立实现数据存储、用户权限和同步协议。

### 2.3 依赖版本候选

以下版本来自本次实际查询的官方发布接口、npm Registry、Go Module Proxy 和 Google Maven 元数据。

| 组件 | 候选版本 |
|---|---|
| Go | 1.27.5 |
| modernc.org/sqlite | 1.64.0 |
| Node.js | 24.x |
| Svelte | 5.63.0 |
| Vite | 8.4.5 |
| `@sveltejs/vite-plugin-svelte` | 7.4.0 |
| TypeScript | 7.1.2 |
| Tailwind CSS | 4.3.5 |
| DaisyUI | 5.8.3 |
| `@xianii/design-system` | 2.4.0 |
| Dexie | 4.4.7 |
| vite-plugin-pwa | 2.0.0 |
| Vitest | 5.1.2 |
| Playwright | 1.66.1 |
| Android Gradle Plugin | 9.5.3 |
| Compose BOM | 2026.12.00 |
| Room | 2.8.5 |
| WorkManager | 2.12.0 |
| Glance | 1.2.0 |

**这些是已发现的版本候选，尚未完成组合构建验证。**

实施时采用以下版本选择规则：

1. 优先当前稳定版本。
2. 排除 alpha、beta、RC 和 snapshot。
3. 验证 Node、Vite、Svelte、TypeScript 和相关插件的实际兼容性。
4. 根据 AGP 官方兼容矩阵确定 Gradle、Kotlin、Compose Compiler、KSP 组合。
5. Android `minSdk = 26`，`compileSdk` 和 `targetSdk` 使用实施时最新稳定 SDK。
6. 在真实构建与测试通过后锁定版本。
7. 如最新版本存在兼容问题，回退到最近可验证的稳定组合，并记录原因。

不修改系统默认 Go、Java 或 Android 环境。优先采用项目级工具链和缓存目录。

---

## 三、需求冲突与架构决策

以下决策在实施前固定，避免三个平台分别产生不同的数据语义。

### 3.1 主要风险与处理方式

| 风险或冲突 | 最终决策 |
|---|---|
| 完全离线与多设备强一致性 | 本地立即提交，联网后最终一致 |
| 离线编辑与共享权限撤销 | 服务端强制授权，客户端获知撤销后清理缓存 |
| SQLite 并发写入 | 单写入连接、有限读取连接、短事务、WAL |
| 重复任务多设备同时完成 | 确定性实例 ID、唯一约束、服务端事务 |
| 客户端时钟不可信 | 使用服务端 revision 和字段版本 |
| 删除与离线编辑冲突 | Tombstone 优先，保留被拒绝的修改 |
| 长期离线与日志清理 | Snapshot 恢复后重放待提交操作 |
| 数据库恢复与旧游标 | 独立同步历史标识 `epoch` |
| My Day 和共享清单 | My Day 为个人状态 |
| 提醒与共享清单 | 提醒为个人状态 |
| PWA 更新与未同步数据 | 用户确认更新，先完成本地事务 |
| Android 后台实时同步 | 前台 SSE，后台 WorkManager |
| Microsoft To Do 迁移 | 独立 Graph 导入工具和文件导入 |
| Docker 非 root 与宿主机目录权限 | 默认使用预设权限的 Named Volume，提供 bind mount 文档 |
| 轻量目标与安全基线 | 安全、可靠性优先，体积通过实测优化 |
| Web 与 Android 代码共享 | 共享协议和测试数据，各端原生实现 |

### 3.2 明确采用的简化方案

- 单个 Go 进程同时处理 API、PWA、SSE 和数据库访问。
- 单个 SQLite 数据库，无 Redis、消息队列和外部数据库。
- 单个 Android App Module。
- 单个 Web SPA。
- 一个统一的业务写入入口，避免 REST CRUD 与同步逻辑各实现一套。
- 使用具名字段 patch 和字段版本处理冲突。
- 采用纯文本备注，保留换行和可点击链接。
- 使用规范化重复规则对象，避免完整实现 RFC 5545。
- 采用本地导入导出文件进行平台间迁移。
- 第一版不引入可选 Web Push，Web 保留提醒编辑、同步和应用打开期间的提醒能力。

不引入 Kubernetes、微服务、ORM、前端 SSR、CRDT、依赖注入框架、持续运行的 Android 前台同步服务。

### 3.3 必须诚实说明的技术边界

- 无法即时删除一台完全离线设备上已经下载的数据。
- 自托管服务端拥有数据库明文访问能力。当前需求中的隐私保护不等同于端到端加密。
- Android 后台执行受系统、电量和权限限制。
- 浏览器完全关闭时无法保证本地定时提醒。
- 自托管实例之间不提供自动联合账户或跨服务器共享。
- Docker 镜像、APK 和 RSS 目标必须通过测量确认。

---

## 四、最终系统架构

```mermaid
flowchart TB
    subgraph Android["Android 原生应用"]
        A[Compose / Material 3]
        B[ViewModel / Flow]
        C[(Room)]
        D[Outbox / Sync Engine]
        E[AlarmManager / Glance]
        A --> B --> C
        C <--> D
        C --> E
    end

    subgraph Web["Web PWA"]
        F[Svelte 5]
        G[Reactive Queries]
        H[(Dexie / IndexedDB)]
        I[Outbox / Sync Engine]
        J[Service Worker]
        F --> G --> H
        H <--> I
        J --> F
    end

    subgraph Server["Nordo Server"]
        K[Go net/http]
        L[Auth / Authorization]
        M[Domain / Sync]
        N[(SQLite WAL)]
        O[SSE]
        P[Embedded Web Assets]
        K --> L --> M --> N
        M --> O
        K --> P
    end

    D <-->|HTTPS| K
    I <-->|HTTPS| K
    O -.-> D
    O -.-> I
```

核心约束：

**两个客户端的 UI 始终读取本地数据库。服务器负责同步、权限和跨设备一致性。**

Android 单机模式下，同步引擎、网络请求和服务器相关后台任务全部停用。

### 4.1 Monorepo

```text
Nordo/
├── AGENTS.md
├── IMPLEMENTATION_PLAN.md
├── README.md
├── README.zh-CN.md
├── LICENSE
├── Makefile
├── Dockerfile
├── compose.yaml
├── .dockerignore
├── .gitignore
├── .github/
│   └── workflows/
│       ├── ci.yml
│       └── release.yml
├── server/
│   ├── cmd/
│   │   ├── nordo/
│   │   └── nordo-import-microsoft/
│   ├── internal/
│   │   ├── auth/
│   │   ├── backup/
│   │   ├── config/
│   │   ├── database/
│   │   ├── domain/
│   │   ├── httpapi/
│   │   └── sync/
│   ├── migrations/
│   ├── webassets/
│   ├── go.mod
│   └── go.sum
├── web/
│   ├── src/
│   │   ├── api/
│   │   ├── components/
│   │   ├── database/
│   │   ├── features/
│   │   ├── i18n/
│   │   ├── styles/
│   │   └── sync/
│   ├── public/
│   └── tests/
├── android/
│   ├── app/
│   ├── gradle/
│   ├── gradlew
│   ├── gradlew.bat
│   └── build.gradle.kts
├── spec/
│   ├── openapi.yaml
│   ├── data-model.md
│   ├── sync-protocol.md
│   ├── recurrence.md
│   ├── permissions.md
│   ├── import-export.md
│   └── fixtures/
├── docs/
└── scripts/
```

Android 使用 `io.github.nigh.nordo` 作为默认 application ID。

默认采用 MIT License。初始化本地 Git，默认分支为 `main`，不自动绑定或推送远程仓库。

---

## 五、数据模型设计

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

排序采用固定宽度十六进制字符串表示的稀疏整数位置。

- 默认使用相邻位置的中点。
- 同位置使用实体 UUID 作为确定性次级排序。
- 无剩余空间时对当前清单进行事务性重排。
- 并发重排通过版本检查和重新计算处理。
- 拖拽和键盘移动使用相同的排序逻辑。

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

## 六、同步协议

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
reopen
move
reorder
```

规定：

- patch 未出现的字段保持原值。
- 显式 `null` 表示清除允许为空的字段。
- 未知字段、只读字段及非法组合必须拒绝。
- `complete`、`move`、`restore` 等涉及多个实体的操作具有独立业务语义。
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

## 七、重复任务一致性

### 7.1 数据表达

采用明确的结构化规则。

```json
{
  "id": "UUID",
  "frequency": "weekly",
  "interval": 2,
  "weekdays": [1, 3, 5],
  "monthDay": null,
  "lastDayOfMonth": false,
  "basis": "scheduled",
  "startDate": "2026-12-22",
  "endDate": null,
  "timeZone": "Asia/Shanghai"
}
```

支持原需求所有重复类型。

- daily
- weekdays
- weekly
- monthly
- yearly
- 自定义正整数间隔
- 指定星期组合
- 每月指定日期
- 每月最后一天
- 原计划日期或完成日期作为计算基础
- 可选结束日期

### 7.2 实例身份

采用**系列 UUID + 实例序号**确定 occurrence。

```text
occurrenceKey = recurrenceId + "/" + sequence
taskId = UUIDv5(recurrenceId, sequence)
```

数据库建立唯一约束：

```text
UNIQUE(recurrence_id, occurrence_sequence)
```

下一实例 ID 不依赖完成时间、客户端时间戳或计算出的截止日期。

因此，两台离线设备分别完成同一重复任务时，即使按完成日期计算出的下一计划不同，也会指向同一个下一实例。

下一实例的子任务和提醒使用从实例 ID 与原记录 ID 派生的确定性 UUID。

### 7.3 完成处理

```mermaid
flowchart LR
    A[完成实例 N] --> B[保留完成历史]
    B --> C{已到结束日期?}
    C -->|是| D[停止生成]
    C -->|否| E[计算下一计划]
    E --> F[创建实例 N+1]
    F --> G[重置步骤完成状态]
    G --> H[生成个人提醒]
```

在客户端和服务端都作为单次原子业务操作执行。

- 本地完成立即生成下一实例。
- 服务器第一次接受的完成决定规范结果。
- 后续相同完成请求返回既有下一实例。
- 本地临时生成的日期与服务器不一致时，以规范日期协调。
- 用户对下一实例作出的独立编辑必须保留并重新应用。
- 已完成历史不会被后续规则编辑覆盖。
- 共享清单中其他成员的个人提醒由各自的提醒规则派生。

### 7.4 边界规则

| 场景 | 规则 |
|---|---|
| 每月 31 日遇到 2 月 | 调整至当月最后一天，保留原始锚点 |
| 之后进入 3 月 | 恢复 31 日 |
| 每年 2 月 29 日 | 非闰年使用 2 月 28 日，闰年恢复 |
| 每月最后一天 | 每月重新计算 |
| 夏令时不存在的时间 | 按时区缺口向后平移 |
| 夏令时重复时间 | 选择较早的有效瞬间 |
| 按计划日期重复 | 从原计划锚点前进一个有效周期 |
| 按完成日期重复 | 从首次被接受的完成时间对应本地日期计算 |
| 长期逾期 | 每次完成只生成一个下一实例 |
| 结束日期 | 包含结束日期当天 |
| 修改规则 | 影响当前未完成实例及后续生成 |
| 取消完成 | 保留已生成的下一实例，重新完成时复用 |
| 删除当前实例 | 明确提供删除本次或结束系列 |
| 无截止日期设置重复 | 要求用户确认起始日期，默认今天 |

按完成日期重复允许客户端离线记录实际完成时间，但冲突胜负始终由服务端事务顺序决定。

Go、Kotlin 和 TypeScript 共同消费 `spec/fixtures/recurrence/` 下的测试数据。Web 对时区转换使用经过兼容验证的 Temporal 实现或 polyfill，避免手写 DST 偏移算法。

---

## 八、多用户、认证与权限

### 8.1 首次初始化

首次运行时自动迁移数据库。

数据库不存在用户时：

1. 生成一次性高熵初始化凭据。
2. 仅将其写入 `/data` 下权限受限的初始化文件。
3. 管理员通过容器内 `nordo setup-token` 命令读取。
4. 打开 Web 初始化页面输入凭据和管理员账户。
5. 在事务中创建唯一首位管理员。
6. 立即使初始化凭据失效并清除文件。

初始化凭据默认 30 分钟有效。超时后需要本地命令重新生成。

不在普通日志打印凭据，不提供长期开放、无验证的初始化接口。

### 8.2 认证

- 密码采用 Argon2id，随机盐和版本化参数。
- 初始参数采用 64 MiB、3 次迭代、单并行度，完成实际基准测试后调整，遵守 [OWASP 密码存储建议](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html)。
- 限制并发密码计算，避免登录请求耗尽内存。
- 会话使用 256 位随机 opaque token，服务端仅保存摘要。
- 会话默认 30 天不活动过期，90 天绝对过期。
- 修改密码、管理员重置密码和撤销设备时失效相关会话。
- Web 使用 HttpOnly、SameSite、生产环境 Secure Cookie。
- Web 写请求校验 Origin 和 CSRF Token。
- Android 使用 Authorization Bearer，会话凭据以 Keystore 保护的密钥加密保存。
- Android 默认仅连接 HTTPS。
- 明文 HTTP 仅在用户明确授权的可信局域网或开发环境启用，持续显示风险提示。
- 不允许关闭 TLS 证书验证。

### 8.3 权限矩阵

| 操作 | Owner | Editor | Viewer |
|---|:---:|:---:|:---:|
| 查看清单和任务 | ✓ | ✓ | ✓ |
| 新建和编辑任务 | ✓ | ✓ | — |
| 完成任务 | ✓ | ✓ | — |
| 删除任务 | ✓ | ✓ | — |
| 管理重复任务 | ✓ | ✓ | — |
| 移动任务 | ✓ | ✓ | — |
| 重命名清单 | ✓ | — | — |
| 修改清单颜色和图标 | ✓ | — | — |
| 管理成员 | ✓ | — | — |
| 删除清单 | ✓ | — | — |
| 个人 My Day | ✓ | ✓ | ✓ |
| 个人提醒 | ✓ | ✓ | ✓ |
| 个人分组和排序 | ✓ | ✓ | ✓ |
| 退出共享 | — | ✓ | ✓ |

跨清单移动同时检查源清单和目标清单的写权限。

移动导致任务对新成员可见时，在 UI 明确提示。失去访问权的原成员收到撤销事件。

管理员拥有系统管理权限，不通过普通业务 API 自动获得其他用户的私人任务访问权限。服务器运营者对底层数据库的访问能力在隐私文档中说明。

邀请默认使用一次性链接或邀请码，无需 SMTP。注册邀请与清单邀请使用不同用途的凭据，支持过期和撤销。

### 8.4 权限撤销与数据保留冲突

共享权限撤销时：

- 服务端立即拒绝后续访问。
- 在线客户端收到通知后清理该清单、任务、提醒和本地缓存。
- 已撤销清单的旧 Outbox 不再提交。
- 本地仅保留操作失败的非敏感说明，不提供被撤销内容的恢复副本。
- 完全离线设备在下次连接时完成清理。

该规则优先保障共享数据所有者的访问控制。

---

## 九、Android 原生架构

### 9.1 技术结构

```text
android/app/
└── src/main/
    ├── java/io/github/nigh/nordo/
    │   ├── data/
    │   ├── domain/
    │   ├── sync/
    │   ├── reminders/
    │   ├── widget/
    │   └── ui/
    └── res/
```

采用单 Activity、Compose Navigation、ViewModel、Flow、Repository 和 Room。

依赖通过 Application 中的简单对象组装提供，暂不引入 Hilt 或 Koin。

### 9.2 工作区隔离

每个本地工作区使用独立 Room 数据库文件。

关联服务器的工作区标识包含：

```text
serverInstanceId
canonicalServerURL
userId
workspaceId
```

独立数据库同时隔离：

- 任务数据
- Outbox
- 同步游标
- 本地冲突
- Widget 数据来源
- 提醒调度
- WorkManager 工作名称

切换账户时关闭原 SSE、取消原工作区同步和不适用提醒，重新加载目标工作区。

### 9.3 首次启动

```text
启动
  ↓
创建本地工作区
  ↓
创建 Inbox
  ↓
显示 My Day 和快速添加入口
```

无登录流程，无服务器探测，无遥测，无后台同步任务。

本地模式完整支持任务、清单、重复、搜索、导入导出、提醒和桌面组件。

### 9.4 首次连接服务器

| 用户选择 | 实际行为 |
|---|---|
| 合并本地与服务器数据 | 下载服务器快照，预览映射，将本地内容事务导入 |
| 保留独立工作区 | 原本地数据库不变，创建新的联网工作区 |
| 使用服务器数据替换 | 提供备份和二次确认，完整下载校验后再切换 |

默认选项为合并。

本地 Inbox 映射到服务器 Inbox。其他清单保留原 ID，真正的 ID 冲突通过预览与映射处理。

合并采用稳定 importId 和来源映射，允许失败恢复，防止重复导入。

原始本地工作区在验证迁移成功前保留。解除连接时支持导出或转换为新的独立本地工作区，清除认证信息和原同步身份。

### 9.5 提醒与通知

根据 [Android AlarmManager 官方说明](https://developer.android.com/reference/android/app/AlarmManager.html) 实现。

- Android 13+ 请求通知权限。
- Android 12+ 检查精确闹钟能力。
- 优先使用用户授权的 `SCHEDULE_EXACT_ALARM`。
- 有权限时使用 `setExactAndAllowWhileIdle`。
- 无权限时使用合适的非精确调度并说明可能延迟。
- 不依赖 FCM。
- 不以 Android 后台同步代替本地提醒。

调度以 Room 中的提醒为事实来源，每个工作区只维持最近需要触发的闹钟，触发后处理所有已到期提醒并安排下一项。

以下情况重新计算：

- 任务更改、完成、删除。
- 提醒编辑、稍后提醒。
- 重复任务产生下一实例。
- 设备启动、应用升级。
- 系统时间和时区变化。
- 精确闹钟授权变化。
- 同步完成、工作区切换。
- 应用恢复前台。

使用稳定的提醒 occurrence ID、持久化通知去重记录和唯一 PendingIntent URI。

通知支持直接完成、稍后提醒和打开任务。

### 9.6 原生集成

- Jetpack Glance 小组件，可配置 My Day 或指定清单。
- 每个小组件记录独立工作区与清单绑定。
- 小组件支持直接完成和快速添加。
- Android Share Target 支持文本与网址。
- App Shortcuts 提供快速添加、My Day 和搜索入口。
- 支持 Material 3、动态颜色开关、深浅色、系统字体缩放。
- Edge-to-edge、系统返回手势、横屏和平板双栏布局。
- 使用 Android Storage Access Framework 导入导出。
- 禁止系统自动备份认证凭据，提供显式数据备份流程。

---

## 十、Web PWA 与产品设计

### 10.1 Web 架构

- Svelte 5 Runes。
- TypeScript strict。
- Dexie 和 IndexedDB。
- `liveQuery` 驱动本地响应式查询。
- 原生 Fetch 和 EventSource。
- Web Locks 协调同源多标签同步。
- BroadcastChannel 同步登录、退出和工作区切换状态。
- 不支持 Web Locks 时使用带过期时间的 IndexedDB 事务租约。

每个服务实例和账户使用独立 IndexedDB 数据库。

Web 默认需要完成一次服务器认证与同步。完成初始化后允许离线访问本地数据。引导用户申请浏览器持久化存储，并提供配额不足和可能被清理的风险说明。

### 10.2 页面布局

桌面端：

```text
┌──────────────────┬─────────────────────────────┬───────────────────┐
│ Nordo            │ My Day                      │ Task details      │
│                  │ Tuesday, December 22        │                   │
│ Search           │                             │ ○ Task title    ☆ │
│                  │ ○ Prepare release         ☆ │                   │
│ My Day         5 │ ○ Check deployment        ★ │ Steps             │
│ Important      3 │ ○ Review backup           ☆ │ Due date          │
│ Planned        8 │                             │ Reminder          │
│ All Tasks        │ ▸ Completed                 │ Repeat            │
│ Completed        │                             │                   │
│ Overdue          │                             │ Notes             │
│                  │                             │                   │
│ Personal         │                             │                   │
│ Work             │                             │                   │
│                  │                             │                   │
│ + New list       │ + Add a task                │ Delete            │
│ Sync status      │                             │                   │
└──────────────────┴─────────────────────────────┴───────────────────┘
```

布局约定：

- ≥1200px 使用三栏。
- 768–1199px 使用导航栏与任务列表，详情以侧面板打开。
- <768px 使用单栏、抽屉导航和独立详情页面。
- 任务行默认约 48–56px，根据字体缩放自动增长。
- 桌面端支持键盘和拖拽。
- 移动端提供持续可触达的快速添加入口。
- 已完成任务默认折叠，可展开查看。
- 同步状态与错误信息保持低干扰且可发现。

### 10.3 设计语言

复用 `@xianii/design-system` 的颜色、主题、字号层级、焦点样式和兼容组件。

- 清晰留白和轻量分隔线。
- 少量强调色。
- 清单导航与任务列表保持稳定位置。
- 详情面板承载高级字段。
- 创建普通任务只需要输入标题并确认。
- 不使用营销式首页、装饰性插画和大面积渐变。

原创 Logo 使用几何字母 N 与勾选动作结合，提供单色和主题色版本。

同一 SVG 源设计导出：

- SVG Logo、favicon。
- PWA 192px、512px 图标与 maskable 图标。
- Android Adaptive Icon、前景、背景、单色图层。

Web 使用统一的开源 SVG 图标集，Android 使用风格对应的 Material 图标。

### 10.4 交互规则

| 操作 | 默认行为 |
|---|---|
| Enter | 创建任务或确认当前输入 |
| Escape | 取消编辑或关闭面板 |
| Ctrl/Cmd + K | 搜索 |
| Ctrl/Cmd + Enter | 完成当前任务 |
| Ctrl/Cmd + Z | 撤销最近可撤销操作 |
| Space | 在任务行获得焦点时切换完成状态 |
| Shift + 选择 | 连续多选 |
| 拖拽 | 手动排序 |
| 键盘移动 | 提供等效排序操作 |

输入框和输入法组合期间禁用冲突快捷键。

智能清单使用查询实现：

- My Day 汇总个人当日记录和跨日 Doing。
- Important 按重要标记过滤未完成任务。
- Planned 查询所有活动任务，无截止日期的任务单独分区。
- All Tasks 汇总未删除且未选择不做的任务。Not to Do 独立展示放弃的任务。
- Completed 查询已完成任务。
- Overdue 根据日期语义动态判断。

My Day 建议展示昨日未完成任务和未来七天到期任务，排除重复项目及已加入今天的任务。

### 10.5 PWA 缓存

Service Worker 仅预缓存：

- HTML App Shell
- 哈希化 JS、CSS
- 本地图标和字体
- Manifest
- 必需的离线静态资源

明确排除 `/api/`、SSE、认证接口、导出文件和备份接口。

退出登录时：

1. 检查未同步修改。
2. 提供同步、导出或明确放弃选项。
3. 撤销会话。
4. 清理对应 IndexedDB 和内存状态。
5. 通知其他标签页退出。
6. 保留无用户内容的公共 App Shell。

离线退出时立即清除本地访问状态，在恢复网络后完成可执行的会话撤销，并明确说明云端会话状态。

### 10.6 国际化与无障碍

提供 English 和简体中文。

- Android 使用 `strings.xml`。
- Web 使用独立的类型安全语言资源。
- 服务端返回稳定错误代码和参数。
- 日期、时间、复数和星期名称使用平台本地化能力。
- 语言默认跟随系统并允许手动切换。
- CI 检查语言资源缺失和参数不一致。

以 WCAG 2.2 AA 为 Web 验收目标，覆盖键盘导航、屏幕阅读器、焦点管理、对比度、缩放和减少动画偏好。

---

## 十一、导入、导出与 Microsoft To Do 迁移

### 11.1 官方能力调查

微软官方资料表明：

- Microsoft To Do 与 Outlook Tasks 存在数据关联，但字段能力不完全一致。[Microsoft To Do 与 Outlook Tasks](https://support.microsoft.com/en-us/todo/using-microsoft-to-do-with-outlook-tasks)
- Outlook.com 支持邮箱 PST 导出，官方页面没有承诺它是完整的 To Do 专用任务交换格式。[Outlook.com 邮箱导出](https://support.microsoft.com/en-gb/outlook/export-your-outlook-com-mailbox)
- Microsoft Graph 提供 To Do 任务和 Checklist Items API。[Microsoft Graph checklistItems](https://learn.microsoft.com/graph/api/todotask-list-checklistitems?view=graph-rest-1.0)
- `Tasks.Read` 提供适用的委托读取权限。[Microsoft Graph 权限参考](https://learn.microsoft.com/graph/permissions-reference)

因此，不假定存在通用的 Microsoft To Do 官方 JSON 或 CSV 导出格式，也不将 PST 解析库加入 Nordo 主程序。

### 11.2 实际迁移方案

提供独立工具：

```text
nordo-import-microsoft
```

流程：

```text
用户授权 Microsoft Graph
    ↓
读取清单、任务、步骤和可用重复规则
    ↓
转换成 Nordo JSON
    ↓
输出映射报告和不支持字段
    ↓
在 Android / Web / Server 中预览并导入
```

采用 Microsoft OAuth 公共客户端授权流程，默认使用设备代码流，最小权限 `Tasks.Read`。用户提供自己的 Microsoft 应用 Client ID。

- 仅在用户启动迁移时联网。
- 处理分页、限流和错误恢复。
- 不长期保存 Microsoft 凭据。
- 不向 Nordo Server 传递 Microsoft token。
- 主产品不依赖 Microsoft 服务或 OAuth 配置。
- 真实 Microsoft 账户端到端验证需要用户授权，未授权时明确标记。

### 11.3 Nordo JSON

```json
{
  "format": "nordo",
  "version": 1,
  "exportedAt": "2026-12-22T00:00:00Z",
  "lists": [],
  "groups": [],
  "tasks": [],
  "subtasks": [],
  "reminders": [],
  "recurrences": [],
  "preferences": []
}
```

导出完整逻辑数据和完成历史，排除密码、会话、令牌、服务器内部授权凭据及其他成员的个人数据。

导入共享内容时默认转换为个人副本，不自动恢复原始共享权限。

### 11.4 CSV

- 使用 UTF-8。
- 支持标准逗号、引号、换行和 BOM。
- 提供列映射和预览。
- 导出包含 ID、清单、标题、备注、完成、重要、日期、时间、时区和提醒等主要字段。
- 复杂层级和不能完整表达的重复规则在预览中列明。
- 防止导出到电子表格时触发公式注入。

### 11.5 导入事务

所有平台统一执行：

```text
解析 → 格式校验 → 引用校验 → 重复检测
→ 预览 → 用户确认 → 事务写入 → 结果报告
```

默认跳过完全重复记录。相同 ID 内容不同的记录提供跳过、更新和作为副本导入。来源映射确保再次导入可识别重复记录。

任何写入失败均回滚本次导入。

---

## 十二、Server、SQLite 与部署

### 12.1 SQLite

默认配置：

```text
journal_mode = WAL
foreign_keys = ON
busy_timeout = 5000
synchronous = NORMAL
```

- 使用一个写入连接和有限的只读连接。
- 每个数据库连接应用必要的 PRAGMA。
- 使用事务和参数化 SQL。
- 迁移文件通过 Go embed 内嵌。
- 建立 schema migration 版本记录。
- 生产数据库升级前自动进行一致性备份。
- 不支持静默降级读取更新版本的数据库。

重点索引：

- 清单和排序位置。
- 未完成状态与截止日期。
- My Day 用户及日期。
- 重复系列与实例序号。
- 成员关系。
- 提醒时间。
- Change revision。
- Mutation receipt 唯一键。

### 12.2 配置

| 环境变量 | 默认值 |
|---|---|
| `NORDO_HOST` | `0.0.0.0` |
| `NORDO_PORT` | `8080` |
| `NORDO_DATA_DIR` | `/data` |
| `NORDO_BASE_URL` | 未设置 |
| `NORDO_ALLOW_REGISTRATION` | `false` |
| `NORDO_LOG_LEVEL` | `info` |
| `NORDO_TRUSTED_PROXIES` | 空 |
| `NORDO_CHANGE_RETENTION_DAYS` | `90` |

配置优先级为命令行参数、环境变量和默认值。

公开注册未显式通过环境变量或命令行配置时允许管理员运行时调整。存在显式配置时以部署配置为准，在管理页面说明。

默认忽略不受信任的转发头。生产部署使用明确的公网 Base URL 和 HTTPS。

### 12.3 在线备份

采用 SQLite 原生支持的一致性备份方式，默认使用 `VACUUM INTO` 创建独立数据库文件。

提供以下命令：

```bash
nordo serve
nordo setup-token
nordo backup
nordo restore
nordo check
nordo compact
nordo version
```

- 备份使用新文件，完成完整性检查后原子重命名。
- 支持服务运行期间备份。
- 恢复要求服务停止并获得独占数据目录锁。
- 恢复前检查 schema、完整性和外键。
- 保留恢复前数据库作为回退副本。
- 恢复时生成新同步 epoch 并撤销旧会话。
- 备份可能包含私人数据，默认限制文件访问权限。
- 文档提供定时备份和离机保存示例。

### 12.4 Docker

多阶段构建：

```text
Node builder
    ↓
Svelte production build
    ↓
Go builder + embedded PWA
    ↓
CGO_ENABLED=0
    ↓
Minimal runtime image
```

生产镜像包含：

- Nordo 可执行文件。
- Web 资源。
- CA certificates。
- Go 内嵌时区数据。
- 正确权限的 `/data` 目录。
- 必需的非 root 身份信息。

不包含 Node、Go 编译器、Git、Shell 或 Android 构建工具。

默认 Compose：

```yaml
services:
  nordo:
    image: ghcr.io/nigh/nordo:latest
    ports:
      - "8080:8080"
    volumes:
      - nordo-data:/data
    read_only: true
    restart: unless-stopped

volumes:
  nordo-data:
```

提供本地构建覆盖配置，首次未发布 GHCR 镜像时可以直接运行本地构建。

同时提供 `./data:/data` 部署示例和宿主目录权限准备说明。

使用 Go 跨编译生成 linux/amd64 和 linux/arm64。当前本地 Buildx 仅原生支持 amd64，因此 arm64 运行验收使用可用的原生 arm64 CI Runner 或独立授权的模拟环境，不擅自修改宿主机 binfmt 配置。

### 12.5 Web 安全

- 参数化 SQL 和输入长度校验。
- 按接口限制请求体大小。
- 登录限速与并发控制。
- 默认关闭跨域访问。
- CSP 仅允许本地资源和必要的同源连接。
- 禁止将备注作为任意 HTML 插入。
- 设置 `nosniff`、Referrer Policy、frame 限制等安全头。
- 私人 API 使用 `Cache-Control: no-store`。
- 日志不输出任务正文、密码、Cookie、令牌和邀请码。
- SSE 独立处理超时、心跳和优雅关闭。
- 提供 Caddy、Nginx、Traefik、Cloudflare Tunnel 的代理配置示例。

---

## 十三、分阶段实施路线

### 总体依赖

```mermaid
flowchart TD
    P0[Phase 0 工程环境] --> P1[Phase 1 规范和测试数据]
    P1 --> P2A[Phase 2A Server 基础]
    P2A --> P2B[Phase 2B 同步与共享]
    P2B --> P2C[Phase 2C 导入和备份]
    P1 --> P3A[Phase 3A Android 离线核心]
    P3A --> P3B[Phase 3B Android 原生集成]
    P2B --> P3C[Phase 3C Android 联网同步]
    P3B --> P3C
    P2B --> P4A[Phase 4A Web 本地核心]
    P4A --> P4B[Phase 4B PWA 与同步]
    P2C --> P5[Phase 5 集成部署]
    P3C --> P5
    P4B --> P5
    P5 --> P6[Phase 6 质量审查]
    P6 --> P7[Phase 7 发布准备]
```

实际执行默认按 Phase 0 至 Phase 7 顺序推进。依赖图用于说明某个环境受阻时可以继续进行的独立工作。

### Phase 0 — 工程环境与项目规范

**依赖**：当前目录和可用开发环境。

**交付物**

- 初始化本地 Git 和 Monorepo。
- MIT License、AGENTS.md、IMPLEMENTATION_PLAN.md。
- `.gitignore`、`.dockerignore`、Makefile。
- 项目级 Go 工具链。
- Web 依赖锁文件。
- Android Gradle Wrapper 和版本目录。
- Android SDK 命令行工具、稳定平台及可用的 AVD。
- 依赖版本与环境检查记录。

AGENTS.md 明确：

- 采用 `gh` CLI 处理 GitHub 工作。
- 项目目录职责和编码规范。
- 三端测试命令。
- 任何协议变更必须同步更新规范和 fixtures。
- 禁止提交密钥、真实数据库、签名材料及个人开发配置。
- 禁止伪造测试结果和未经授权的远程发布。

**测试方法**

运行工具链验证、最小编译、依赖解析、Android 模拟器启动检查和 Docker 构建能力检查。

**验收标准**

- 项目可以使用可重复的命令准备开发环境。
- 依赖兼容性有实际解析或构建证据。
- 不修改用户系统级默认工具链。
- 缺失能力记录为明确阻塞项。

---

### Phase 1 — 规范、数据契约和共享测试

**依赖**：Phase 0。

**交付物**

- OpenAPI 3.1。
- 数据模型、同步、权限、重复任务、导入导出规范。
- 产品功能矩阵。
- API 错误码和版本兼容策略。
- 三端共享 JSON fixtures。
- 原创 Logo 和基础设计规范。

共享测试目录：

```text
spec/fixtures/
├── dates/
├── recurrence/
├── conflicts/
├── ordering/
├── validation/
├── sync/
├── permissions/
└── import-export/
```

每个 fixture 提供输入、原始状态、操作、预期结果和必要的错误码。

**测试方法**

- OpenAPI 语法及引用检查。
- JSON Schema 校验。
- 使用固定时钟和时区运行日期样例。
- 检查字段可空性、枚举及跨实体引用。
- 将每项核心需求映射到测试场景。

**验收标准**

- 三端实现不需要自行推断日期、权限或冲突规则。
- 每个同步操作都有成功、重复、失败和边界样例。
- 重复任务明确覆盖 DST、闰年、月末和并发完成。
- 规范可独立作为后续实现依据。

---

### Phase 2A — Go Server 基础与认证

**依赖**：Phase 1。

**交付物**

- Go 模块、配置、日志、HTTP 服务、健康检查。
- SQLite 连接与版本化迁移。
- 初始化、登录、注册、密码管理、设备管理。
- 个人工作区、默认清单、基础任务领域操作。
- Web Cookie、Android Bearer、CSRF 及错误处理。

**测试方法**

```bash
cd server
go test ./...
go test -race ./...
go vet ./...
```

覆盖首次初始化竞争、密码验证、会话失效、数据库事务回滚、跨用户访问和输入校验。

**验收标准**

- 全新数据库首次启动自动完成迁移。
- 只允许一个初始化管理员成功。
- 注册默认关闭。
- 登录和设备撤销有效。
- 私人数据不能跨用户读取或修改。
- 重启后数据保持存在。

---

### Phase 2B — 同步、共享与重复任务

**依赖**：Phase 2A。

**交付物**

- 完整业务 mutation 处理器。
- Change log、revision、receipt、字段版本。
- Push、Pull、Snapshot、SSE。
- 重复任务实例生成。
- Owner、Editor、Viewer 及邀请流程。
- 冲突保存、tombstone、日志压缩和权限撤销。

**测试方法**

- 多客户端并发事务测试。
- 同一 mutation 重复提交。
- 连接中断和响应丢失模拟。
- 同字段与不同字段修改。
- 同时完成重复任务。
- 跨页变更与授权撤销。
- 过期游标和快照恢复。
- SQLite 并发压力和 race 检查。

**验收标准**

- 100 次重复提交只产生一次业务效果。
- 并发完成同一实例只生成一个下一实例。
- 已删除实体不会被旧编辑复活。
- 同字段冲突保留用户修改。
- 已失去权限的用户不能通过历史游标恢复访问。
- 规范中所有服务端 fixtures 通过。

---

### Phase 2C — 数据所有权、备份与迁移

**依赖**：Phase 2B。

**交付物**

- JSON 和 CSV 导入导出。
- 导入预览、重复检测和事务回滚。
- Microsoft Graph 独立迁移工具。
- 在线备份、完整性检查、恢复、epoch 轮换。
- 管理员备份入口和 CLI。

**测试方法**

- JSON 导出再导入的语义等价测试。
- CSV 引号、换行、中文和公式注入测试。
- 已损坏文件、非法引用和中途失败回滚。
- 写入期间在线备份。
- 旧版本数据库升级。
- 恢复后旧客户端重新同步。
- Graph 协议测试及获得授权后的真实迁移测试。

**验收标准**

- JSON 完整保留支持字段和历史。
- 导入失败不留下半成品。
- 导入重试不会重复创建内容。
- 备份通过完整性及外键检查。
- 恢复不会继续使用旧同步历史。
- 未完成真实 Microsoft 认证验证时单独标记。

---

### Phase 3A — Android 完整离线核心

**依赖**：Phase 1，可在 Server 环境受阻时独立开始。

**交付物**

- Compose 应用、导航、Room 数据库、Repository 和 ViewModel。
- 无账户首次启动。
- 任务、清单、分组、步骤、手动排序。
- 批量操作、移动、复制、删除和撤销。
- 六个智能清单、搜索、My Day 建议。
- 完整重复任务逻辑。
- 本地 JSON、CSV 导入导出。
- 中英文、主题和响应式布局。

**测试方法**

```bash
cd android
./gradlew lintDebug
./gradlew testDebugUnitTest
./gradlew assembleDebug
./gradlew connectedDebugAndroidTest
```

模拟器断网首次启动，创建、编辑、关闭、重启和再次打开。检查网络访问及数据库内容。

**验收标准**

- Android APK 成功构建。
- 无网络、无账号、无服务器时所有本地核心操作可用。
- 重启后数据仍存在。
- 单机模式不启动同步网络活动。
- Kotlin 通过共享模型与重复任务 fixtures。
- Room 迁移测试通过。

---

### Phase 3B — Android 提醒与原生能力

**依赖**：Phase 3A。

**交付物**

- AlarmManager 和 Notification。
- 权限说明和降级模式。
- 完成、稍后提醒和详情通知操作。
- 重启、升级、时间变化接收器。
- Glance 小组件。
- Share Target、App Shortcuts。
- 平板、横屏、动态颜色和无障碍适配。

**测试方法**

- API 26、31、33 和最新稳定 Android 平台测试。
- 授予与拒绝通知和精确闹钟权限。
- 设备重启、时间变化、时区变化。
- 重复提醒去重。
- 任务完成或删除后取消通知。
- 小组件快速完成和分享链接创建任务。

**验收标准**

- 本地提醒无服务器可运行。
- 权限不足时用户可以理解实际限制。
- 相同 occurrence 不重复发送通知。
- Widget 数据随数据库变化刷新。
- 原生快捷入口进入正确工作区。

---

### Phase 3C — Android 联网工作区与同步

**依赖**：Phase 2B、Phase 3B。

**交付物**

- Server 地址测试、登录、注册。
- Keystore 凭据保护。
- 独立工作区数据库。
- 三种首次连接数据处理流程。
- Outbox、前台 SSE、后台 WorkManager。
- 同步状态、手动同步和冲突管理。
- 共享清单、成员管理、退出和断开连接。

**测试方法**

- 模拟器连接真实 Go Server。
- 单机数据合并、替换和独立保留。
- 同步期间断网和进程终止。
- 多账户及多服务器切换。
- 服务器恢复后重试。
- 权限撤销和本地提醒取消。

**验收标准**

- Android 在服务器停机期间仍然正常使用。
- 网络恢复后自动完成同步。
- 账户数据、Outbox、凭据和组件没有串用。
- 数据替换前必须备份提示和确认。
- 断开后能够保留为本地工作区。

---

### Phase 4A — Web 响应式应用与本地数据库

**依赖**：Phase 1、Phase 2B。

**交付物**

- Svelte、Vite、Tailwind、DaisyUI 和设计系统。
- Dexie schema、数据库升级与本地请求。
- 桌面三栏、移动单栏和详情面板。
- 全部任务、清单和智能视图功能。
- 拖拽、键盘操作、批量操作和撤销。
- English、简体中文和主题切换。
- 导入导出与冲突界面。

**测试方法**

```bash
cd web
npm ci
npm run check
npm run lint
npm test
npm run build
```

使用 Vitest 验证领域逻辑，并通过真实浏览器验证 IndexedDB、界面交互和持久化。

**验收标准**

- TypeScript strict 检查通过。
- Web 生产构建通过。
- 本地操作在无网络时立即反映到 UI。
- 桌面、移动端没有横向溢出或不可触达操作。
- TypeScript 通过全部共享业务 fixtures。

---

### Phase 4B — PWA、认证和多设备同步

**依赖**：Phase 4A、Phase 2B。

**交付物**

- Manifest、Service Worker 和 PWA 图标。
- 安装与更新提示。
- HttpOnly Session、CSRF。
- 多标签同步协调。
- 增量同步、SSE、断网恢复。
- 管理员初始化、注册设置、成员和设备管理。
- 工作区缓存隔离和退出清理。

**测试方法**

```bash
npm run test:e2e
```

使用 Playwright 实际运行 Chromium、Firefox 和 WebKit，分别验证支持的相关能力。

- 首次在线加载后断网刷新。
- 浏览器重启后离线打开。
- 断网编辑后恢复同步。
- Service Worker 更新期间保留本地编辑。
- 多账户切换。
- 检查 Cache Storage 和 IndexedDB。
- 检查认证凭据未写入 localStorage。

**验收标准**

- PWA 可安装并离线使用。
- 私人 API 响应不会进入 Service Worker 缓存。
- 退出登录后不能访问上一账户数据。
- 更新应用不丢失待同步内容。
- 浏览器关闭时的提醒限制已明确描述。

---

### Phase 5 — 全系统集成和 Docker

**依赖**：Phase 2C、Phase 3C、Phase 4B。

**交付物**

- Go embed 构建流程。
- 单文件 Nordo Server。
- 多阶段 Dockerfile。
- Compose 和本地构建配置。
- amd64、arm64 构建。
- 真实跨端集成测试和可重复运行脚本。

**测试方法**

```bash
make build
make test-integration
make docker-build
docker compose config
docker compose up -d
```

使用隔离的临时数据目录及测试账户，执行下文规定的 16 项完整业务场景。

**验收标准**

- 服务端无需 Node 环境即可提供完整 PWA。
- Docker 非 root、只读根文件系统运行。
- 数据只持久化至 `/data`。
- 容器重建后任务、账户和同步状态正确。
- 健康检查和优雅关闭有效。
- 两种 CPU 架构分别记录构建与真实运行结果。

---

### Phase 6 — 稳定性、安全、体验和性能

**依赖**：Phase 5。

**交付物**

- 安全检查记录。
- 数据一致性审查记录。
- 无障碍和响应式 UI 审查记录。
- 实测性能报告 `docs/PERFORMANCE.md`。
- 实际运行截图。
- 性能优化和回归测试。
- 完整双语 README 与技术文档。

**测试方法**

- Go race、静态检查、依赖安全检查。
- 数据库权限和会话回归。
- 真实 Chrome、Firefox、WebKit 测试。
- Android 模拟器和可用真实设备验证。
- 键盘、屏幕阅读器、字体放大测试。
- 10,000 条及以上任务数据集。
- 反复执行离线重连、快照恢复和并发编辑。

**验收标准**

- 没有已知会引发数据丢失或越权的阻塞性缺陷。
- 核心任务操作满足性能验收条件。
- 无障碍关键路径可用。
- README 截图来自实际运行应用。
- 所有未能验证的环境明确列出。

---

### Phase 7 — CI/CD 与发布准备

**依赖**：Phase 6。

**交付物**

- GitHub Actions CI 和 Release 工作流。
- 应用版本与 API 兼容策略。
- APK 签名配置。
- GHCR 多架构发布配置。
- 本地构建产物和 SHA256 校验。
- 发布说明和最终验收报告。

**测试方法**

- 本地执行 CI 对应全部命令。
- 使用工作流静态校验。
- 验证无签名密钥时的构建分支。
- 校验 APK、Go 二进制和镜像架构。
- 从空数据目录重复部署验证。

**验收标准**

- 本地构建可重复执行。
- 发布工作流仅由指定版本 tag 触发。
- 缺少签名材料时明确输出 unsigned APK。
- 不产生真实远程发布、镜像上传或 APK 上传。
- 所有 Definition of Done 条目都有可追溯证据。

---

## 十四、强制集成测试矩阵

全部 16 项场景保留，提供可重复的测试步骤和明确断言。

| ID | 场景 | 必须验证的结果 |
|---|---|---|
| E01 | Android 无网络首次启动 | 无登录阻塞，能够创建任务 |
| E02 | Android 重启 | 任务、清单和提醒状态持久化 |
| E03 | 单机合并新服务器 | 无遗漏、无重复、Inbox 映射正确 |
| E04 | Web 和 Android 编辑不同任务 | 两端最终状态一致 |
| E05 | 同时编辑相同任务 | 不同字段合并，同字段保留冲突 |
| E06 | 同时完成重复任务 | 仅一个下一实例，历史一致 |
| E07 | 一端删除，另一端离线编辑 | 不复活任务，修改进入冲突处理 |
| E08 | 超时重复提交 | 业务效果恰好一次 |
| E09 | 同步游标失效 | Snapshot 恢复，不丢待提交修改 |
| E10 | Server 停机 | 两端继续本地操作 |
| E11 | Server 恢复 | 自动同步，Outbox 正确清空 |
| E12 | 不同账户 | 数据、缓存和凭据完全隔离 |
| E13 | 移除共享成员 | 服务端立即拒绝，客户端联网后清理 |
| E14 | Docker 容器重建 | 持久化内容完整 |
| E15 | 旧数据库升级 | 数据、引用和业务语义保持正确 |
| E16 | 恢复旧备份 | 新 epoch 生效，旧游标失效并正确恢复 |

额外增加以下针对高风险实现的回归场景：

- Android 连续离线完成多次重复任务后再同步。
- 两端跨时区完成按完成日期重复的实例。
- 权限撤销后重新授权。
- Snapshot 下载期间存在新写入。
- 备份过程中持续创建和编辑任务。
- 同一设备连续修改相同字段。
- PWA 多标签同时提交与退出。
- Room 和 IndexedDB 升级过程中保留 Outbox。
- 手机重启后重复提醒去重。
- 本地工作区替换在中途失败时保持原始数据。

每项测试记录环境、运行命令、断言、结果和失败原因。

---

## 十五、性能验收

使用可重复生成的合成数据集，禁止将测试任务作为正式产品预置内容。

基准数据至少包含：

- 10,000 条任务。
- 100 个清单。
- 20,000 条子任务。
- 已完成任务、重复任务和提醒。
- 中英文混合文本。
- 多个用户及共享清单。

| 指标 | 工程目标 | 测量方法 |
|---|---|---|
| Docker 镜像 | 约 30 MB | 分别记录压缩与解压体积 |
| Go 二进制 | 实测并优化 | release build 文件大小 |
| Server 空闲 RSS | 约 30 MB 内 | 预热后采样 RSS |
| 空闲 CPU | 接近零 | 容器和系统采样 |
| Android APK | 约 20 MB 内 | release APK 文件大小 |
| Web 构建体积 | 实测 | 原始、gzip、Brotli |
| 本地任务修改 | P95 ≤ 100ms | 数据事务至 UI 更新 |
| 10,000 条任务常用查询 | P95 ≤ 100ms | SQLite、Room、Dexie 分别记录 |
| 10,000 条任务搜索 | P95 ≤ 250ms | 实际设备与浏览器 |
| 增量同步 | 不传输无关未修改实体 | 请求和响应字节统计 |
| 单次 100 条 mutation | 记录吞吐、P50、P95 | 本地真实服务器 |
| Snapshot 恢复 | 记录耗时与内存峰值 | 完整数据集恢复 |

记录 CPU、内存、系统版本、浏览器、Android 设备或模拟器配置，区分冷启动和预热结果。

若目标未达到，分析瓶颈并优化。不得通过关闭安全功能、移除校验或省略必要资源达到体积目标。

---

## 十六、持续集成与发布

### 16.1 CI

Pull Request 和 push 触发以下任务：

| Job | 内容 |
|---|---|
| spec | OpenAPI、fixtures 和语言资源校验 |
| server | gofmt、vet、unit tests、race、build |
| web | npm ci、type check、lint、Vitest、build |
| web-e2e | Playwright 与真实 Go Server |
| android | lint、JUnit、debug APK |
| android-instrumented | Room、Compose、模拟器集成 |
| docker | 镜像构建、启动和健康检查 |
| integration | 多端关键业务与持久化验证 |

Go Server 独立测试不要求预先安装 Node。通过构建标签提供无静态资源的开发 API 构建，正式产品构建必须包含经过验证的 Web 资源，缺失时直接失败。

共享缓存使用 Go modules、npm、Gradle 和受控的 Playwright 浏览器缓存。

### 16.2 Release

Tag 格式：

```text
v1.0.0
v1.0.1
v1.1.0
```

流程：

1. 执行全部必需检查。
2. 构建 Web。
3. 构建 Linux amd64、arm64 二进制。
4. 构建多架构镜像。
5. 构建 Android Release APK。
6. 根据 Secrets 判断是否签名。
7. 生成 SHA256SUMS。
8. 生成 Release Notes。
9. 发布至 GHCR 和 GitHub Release。

正式发布工作流需要：

```text
ANDROID_KEYSTORE_BASE64
ANDROID_KEYSTORE_PASSWORD
ANDROID_KEY_ALIAS
ANDROID_KEY_PASSWORD
```

仓库常规发布使用具备最小必要权限的 GitHub Actions `GITHUB_TOKEN`。

缺少签名配置时输出明确命名的 unsigned APK，调试安装包单独提供，不冒充正式签名版本。

### 16.3 版本兼容

- 产品采用 SemVer。
- API 固定 `/api/v1`。
- Schema、导出格式和同步协议独立版本化。
- 普通升级仅增加向后兼容字段。
- 破坏性变更引入新主要协议版本。
- 客户端先检查服务端支持的协议范围。
- 版本不兼容时保留本地编辑能力，暂停不安全的同步并提示升级。
- 数据库迁移必须在测试中验证之前发布版本的升级路径。

---

## 十七、开发命令与产物

统一通过 Makefile 提供主要工程入口。

```bash
make doctor
make setup

make dev-server
make dev-web

make check
make test
make test-server
make test-web
make test-android
make test-e2e
make test-integration

make build-web
make build-server
make android-debug
make android-release
make docker-build
make build

make benchmark
make verify
```

环境缺失时命令必须给出明确错误。综合验证不能把跳过的必要测试记录为通过。

预期本地产物：

```text
dist/
├── nordo-linux-amd64
├── nordo-linux-arm64
├── nordo-import-microsoft-linux-amd64
├── nordo-debug.apk
├── nordo-release-unsigned.apk
├── web/
├── SHA256SUMS
└── reports/
```

当存在用户提供的有效签名配置时，额外生成签名 Release APK。

正式配套文档：

```text
README.md
README.zh-CN.md

docs/
├── ARCHITECTURE.md
├── DEPLOYMENT.md
├── ANDROID.md
├── DEVELOPMENT.md
├── SYNC.md
├── SECURITY.md
├── BACKUP.md
├── MIGRATION.md
├── TESTING.md
├── RELEASE.md
├── PERFORMANCE.md
└── screenshots/
```

---

## 十八、持续实施记录与完成条件

`IMPLEMENTATION_PLAN.md` 作为持续维护的工程记录，包含：

- 当前阶段和已完成阶段。
- 功能验收矩阵。
- 依赖实际锁定版本。
- 重要架构决策及变更原因。
- 执行过的测试命令和结果。
- 构建产物路径。
- 已知缺陷和阻塞因素。
- 尚未执行的测试。
- 下一项可独立执行的工作。

统一使用以下状态：

| 状态 | 含义 |
|---|---|
| `PENDING` | 尚未开始 |
| `IN_PROGRESS` | 正在实施 |
| `IMPLEMENTED` | 代码已实现，仍需验证 |
| `VERIFIED` | 已完成实际验证 |
| `BLOCKED` | 存在明确环境或授权阻塞 |
| `FAILED` | 验证失败，需要修复 |

只有全部核心功能达到 `VERIFIED`，才能宣称项目完整交付。

最终工程报告逐项提供原需求指定的 12 类信息，包括实际版本、测试结果、构建产物、资源测量、部署步骤和未验证事项。

## 十九、当前阻塞与实施默认值

当前没有需要用户立即做出的产品架构决策。

实施阶段可自主处理：

- 安装项目级 Go 工具链。
- 补充 Android SDK 和模拟器环境。
- 确定并锁定兼容依赖。
- 初始化本地 Git。
- 实现全部核心功能。
- 本地构建、测试、性能测量和文档编写。

以下操作保留明确的授权边界：

- 使用真实 Microsoft 账户进行迁移验证。
- 使用正式 Android 签名密钥。
- 修改系统级 Docker 虚拟化或架构配置。
- 推送远程仓库、创建 tag、发布 Release、上传 APK 或镜像。

**实施顺序固定为规范 → Server → Android 离线核心 → Android 同步 → Web PWA → 跨端集成 → 质量审查 → 发布准备。**

当前仅完成只读环境调查、参考仓库审查和架构规划。尚未构建或运行 Nordo，全部产品验收条件仍为 `PENDING`；依赖组合、Android 模拟器和 arm64 实际运行能力仍需在实施阶段验证。

## 实施日志（优先于规划时状态）

- Phase 0 IN_PROGRESS。空目录已初始化 main，已保存会话中的原始需求与计划。Go 1.27.5 下载与 modernc.org/sqlite 编译成功。使用用户指定 xianii/android-dev:latest，镜像 SDK 35、JDK 21、adb 37，Gradle 8.13 wrapper 生成通过。Android 暂用镜像平台验证兼容性，升级与 AVD 尚待验证。
- Phase 0 工具链验证。npm install 成功，npm audit 显示 Workbox 构建链 4 个 moderate。容器内 assembleDebug 首次空应用验证成功，不能视为 Android 成品。AGP 8.13.2、Kotlin 2.0.21、Room 2.7.2。AVD 未就绪。
- Phase 1 IN_PROGRESS。已拆出数据、权限、同步、重复、迁移规范，OpenAPI 路径初稿已解析。缺请求响应 schema、部分管理路由对齐和其余 fixture。
- Phase 2A/B IN_PROGRESS。Go 模块编译通过，开始数据库与 HTTP 回归。
- Phase 2A–C 部分验证。go test ./...、go vet ./... 通过，初版同步 go test -race 通过。实测初始化、错误密码、同字段冲突及合并、并发完成、增量、viewer 撤权、备份恢复 epoch。仍缺完整迁移、导入、管理、代理、分页快照、按天清理等，见最终清单。进入 Android。
- Phase 3A–C 部分构建。指定镜像 assembleDebug 已生成业务 APK，包含 Compose、Room、提醒、登录和同步。JUnit 与 lint 执行中。Android 35 模拟器镜像下载解压中，尚未真实验证。
- Phase 4A npm test 7/7，通过共享日期样例和 IndexedDB 离线事务、重复完成测试。Web 生产 UI 尚在开发。
- Phase 3 容器实测。assembleDebug testDebugUnitTest lintDebug 成功，1 个 JUnit 方法覆盖 6 个 fixture，lint 41 warnings。使用 xianii/android-dev 派生的 nordo-emulator:local 和 KVM 启动 API 35，禁用数据与 Wi-Fi，首次启动创建任务，强制停止后重开任务仍在。见 docs/screenshots/android.png。
- Phase 4/5 实测。Web check 无错误（6 警告），lint 通过，PWA 生产预缓存 452 KiB。两种 Linux 架构嵌入式服务已交叉编译。真实 Chrome Playwright 通过初始化、任务、离线重载、重连推送、私有缓存检查、退出；已生成两种尺寸截图。Docker 构建中。
- Phase 5 镜像 nordo:local 成功，脚本验证 Compose 登录、写入、强制重建、读回、在线备份和 check；初版 amd64 解包 18.7MB、压缩 5.62MB，空闲 RSS 11552 KiB，CPU 单次 0.00%。构建链已升级 @lucide/svelte、glob，npm audit 0；svelte-check 0 warnings。Android 加入 Glance、快捷入口、图标后容器编译、JUnit、lint 再次成功。
- Phase 2C/4A 增量。Go 新增 JSON/CSV 导入预览与回滚、导出及管理员备份，go test 通过。浏览器导入和规则编辑继续验证。
- Phase 3 修复 Android 调试签名挂载。ANDROID_USER_HOME 显式指向持久卷，签名报告路径已核验。默认仅 HTTPS，debug 单独允许 127.0.0.1。Room 升级 v2，支持个人记录、三种连接选择、JSON/CSV SAF。容器中 OfflineTest、ConnectedTest 实测分别 OK，包含 Activity 重建、合并请求、上传及 My Day。Web Vitest 8/8。导入隐私隔离回归通过。
- Phase 2C 新增独立 Graph 设备授权 CLI 和转换测试，真实账户未授权，未验证实际 Graph API。进入安全检查、性能、文档和发布配置，继续处理集成缺口。
- Phase 6/7 初测。10k 任务 Go benchmark 10 次平均 List100 52µs、Snapshot 18.8ms、Push100 11ms；schema v1→v2、备份、compact 和代理信任测试成功。双架构 OCI 导出成功，未在原生 arm64 运行。CI、Release YAML 已创建，actionlint 已执行。初版 unsigned release 8.7MiB。
- SDK manager 的稳定平台列表最高为 API 36，已在指定镜像上构建项目派生镜像 nordo-android:36。新增前台 SSE、ViewModel、批量操作、动态颜色和成员管理，正在复测。
- Phase 5 E04–E07 VERIFIED。web/tests/cross.mjs 驱动真实 Chrome 和容器 AVD、临时 Go 服务；先让 Android 本地事务排队，再在 Web 写入并恢复 Android 同步。独立编辑、字段合并、同字段冲突、重复完成、删除优先和 SSE 收敛断言通过。首次 Playwright 选择器歧义已定位修复。API 36 build、JUnit、lint OK。调试 HTTP 限定 127.0.0.1，不含子域。
- 复测。服务端 TestRecovery 覆盖丢失响应重试、日志压缩、恢复后旧凭据与旧游标失效。客户端推送前校验 epoch，Android 持久化重试版本，三端跨设备复测通过。API 35 原生测试 NativeTest 实际收到闹钟通知，动作完成后 Room 状态和通知清除正确，系统组件列表含 WidgetReceiver。OpenAPI 3.1 已用 openapi-spec-validator 校验通过。
- Phase 5/6 真实服务恢复。web/tests/recovery.mjs 通过停止进程、离线新增和刷新、压缩过期历史、重启自动上传、成员撤权、账号切换、10k 搜索（20 次 P95 8.2ms）。README 英中版及 docs 配套文档已写入。
- Phase 6 性能优化。Android 常用清单首批 100 条由 Room 筛选，10k 数据实测 9ms，单项写入及回读 P95 1.918ms，全量物化 275ms。原离线 UI 测试一次超时，增加等待按钮可用的前置条件，原持久化断言未改，复测通过。
- Phase 4/6 WebKit、Firefox 与 Chrome 真实离线测试通过。Firefox 曾在离线刷新后未及时收到网络事件，已加入随机退避自动重试。WebKit 系统库仅在 dist/webkit 解包。三端新增共享日期、排序与同步契约样例和闰年、按完成日期重复、指定星期、DST 测试。Web 15 项通过。

## 本地交付复核 2026-12-22

- Phase 0–1 已保存原需求、实施计划、工程规则、契约及跨语言样例。OpenAPI 3.1 校验通过。以 spec 中的实现差异说明为准。
- Phase 2 修正共享 Inbox 标记。服务端快照和导出测试断言接收方恰好一个个人 Inbox。Go test、race、vet 通过。
- Phase 3 模拟器重启后任务保留。实际桌面发现 Glance 活动组合复用旧数据，改为变更时重新读取当前工作区。验证切换清单、完成和快速添加，截图见 docs/ANDROID.md。指定 Docker 环境下 Debug、Release、JUnit、四项设备测试通过。lint 0 errors、54 warnings。apksigner 验证调试包通过。
- Phase 4 清除已过期会话的离线入口，验证清除 Cookie 后再断网刷新仍需登录。Web 检查、lint、15 项 Vitest、三浏览器离线用例通过。
- Phase 5 E01–03 覆盖 API 35 离线创建、重启保留任务、合并。E04–07 Chrome 与 Android 跨端回归通过。E08–09 Go 重试及过期游标恢复通过。E10–13 Chrome 服务停启、重连、切换账号和撤权通过，Android 另测离线排队。E14–15 Compose 重建和 SQLite 升级通过。E16 在真实服务上恢复备份，Chrome 重新登录后移除旧记录并写入新任务。首次扩展测试因恢复后少一条数据而超时，补充恢复后写入和回读，保留 10004 条原断言后通过。
- Phase 6–7 实测见 docs/PERFORMANCE.md。Compose 默认从本地源码构建，缺失镜像首次启动及 readyz 已验证。双架构 OCI 与 5 个可分发文件通过 SHA256SUMS。工作流仅本地检查，没有发布。
- 尚未完整验收。E02 重启跨闹钟触发、E10–13 和 E16 全套 Android 实机链路、低 API 与厂商权限差异、TalkBack、原生 arm64、真实 Graph 授权、正式签名和远程工作流仍未验证。全量 Room 查询超过 100 ms，快照单响应。不能据此宣布完整 DoD。

## Android 改版、自动合并及 Webhook

- 已更新产品契约、OpenAPI、导入规则及 Webhook 样例。
- 清理 Outlook 邮箱迁移说明及 Email 示例。代码中没有邮件收发或邮箱登录模块。保留默认任务收件箱、邀请码与 Graph 任务迁移工具。
- Android 登录与注册移除三种处理方式，按首次绑定账号合并，不覆盖单机数据库。登录导入按目标清单、内容、步骤、重复规则、提醒和我的一天比对，记录匹配结果。其他账号保留的本地副本按来源过滤。
- SQLite 升级到 v3，增加入站令牌、幂等记录、加密的出站凭据、投递队列和重试。Web 设置可创建、轮换、停用、删除、测试和查看记录。恢复备份时停用订阅。详见 spec/webhooks.md。
- Android 重做导航、我的一天、清单、任务行、快捷添加、详情、设置及小组件。API 35 实测右滑加入我的一天，更新 docs/screenshots 中的清单、我的一天和小组件截图。
- OpenAPI 校验、make test、make build、Go race 通过。服务端测试覆盖权限撤销、入站幂等、令牌轮换、HTTPS 测试接收端、重启、重试、提醒、逾期、完成与重新打开、恢复后停用、导入去重。Web 15 项 Vitest 通过。Playwright 默认浏览器版本缺失，改用系统 Chrome 后离线及 Webhook 创建与停用链路通过。
- scripts/android 环境 Debug 和测试 APK 构建成功，lint 0 errors、53 warnings。scripts/device-test 的 OfflineTest、NativeTest、VolumeTest、ConnectedTest 通过，含左滑撤销、来源隔离、连续登录和不同 ID 重复任务。Chrome 与 Android 跨端回归通过。
- 本轮未验证真实第三方公网接收端、不同厂商真机、TalkBack 和正式签名。

### 2026-12-23 设置与单手操作

- Android 将清单入口移到快捷添加栏，抽屉底部固定头像和设置。账号区集中同步、退出和返回原账号。移除 Android 注册入口，登录弹窗只记住地址和用户名，URI 输入关闭自动纠错。服务端接口和共享数据格式未变。
- Web 设置按账号、外观、数据、集成和管理分组。统一控件样式，用站内对话框处理确认、密码、邀请权限、令牌和备份结果。保留系统文件选择与 PWA 安装流程。
- 模拟器复跑时，键盘遮挡长清单末尾的新任务，随后发现页面重建时空态占位会重置滚动位置。已让快捷添加定位到已加载的新任务，将空态移出列表。保留原离线测试断言，复跑通过。
- make test 通过，含 Web 15 项单测、Android 单测和 lint（0 errors、55 warnings）。系统 Chrome 运行 make test-e2e 通过，检查了窄屏、明暗主题、密码遮罩、Esc 取消和令牌有效性。调试 APK 和测试 APK 构建通过，API 35 模拟器 scripts/device-test 的 OfflineTest、LoginDialogTest、NativeTest、VolumeTest、ConnectedTest 均通过。
- 未验证实体设备、TalkBack、其他浏览器和完整的暂停账号再恢复流程。

### 2026-12-23 Logo 更新
- docs/logo 保存原始 SVG 和 PNG，哈希与源文件一致。替换 Web、PWA 和 Android 自适应图标，检查可裁剪图标的图形均在安全圆内。
- 本地构建 linux/amd64 镜像并通过原 Compose 服务更新，镜像 ID 前缀 5ec3ce0d3e0c。容器健康，公网健康检查通过，四个线上图标与本地哈希一致。
- make android-debug 和 APK 签名校验通过。因签名变更，按要求卸载后在 23049RAD8C 安装，APK 哈希一致。首次隐式启动未解析到入口，随后入口解析和 MainActivity 冷启动成功。未跑全量回归。

### 标签和执行状态升级
先更新契约与跨端日期样例，再扩展同步、导入、Room 和 Dexie 数据，最后验证两端交互及迁移。保留空间授权边界和未发送操作。

- 实现标签实体、任务关联增删、子任务标签、Doing 和不做。服务端事务迁移保留共享、邀请和 Webhook 边界，旧库升级前备份。Android Room 2→3 保留旧表及待同步操作。
- 两端使用 spec/strings.txt 对齐中英文，增加计划分区和按周期编辑，Web 常规与详情布局最大宽度分别为 1088px 和 1480px。
- 排查并修正 Android 无日期筛选、分区标题导致的滚动偏移和切换视图后沿用旧位置。模拟器回归在同一批数据上验证创建、重开、删除撤销及无日期任务。
- make test、make build、make test-integration 通过。Playwright 默认 Chromium 1260 未安装，设置 CHROME 为本机缓存 Chromium 1248，BROWSER=chromium。实测多种宽度、标签创建和移除、子任务、状态、月度规则、中英文、离线恢复、权限撤销、Compose 持久化、Android 仪器测试与跨设备同步。
- 2026-12-24 沿用原 Compose 配置更新，升级前备份数据库并保留旧镜像。新镜像配置摘要前缀 dc3ea5e7480f，容器 healthy，数据库 check 和公网 readyz 通过，公网与本机 Web 资源哈希一致。
- 23049RAD8C 覆盖安装因签名不匹配失败，按授权卸载并重装 debug APK，设备 APK 与本地 SHA-256 一致，MainActivity 冷启动成功。未登录账号验证真机同步。

### 2026-12-25 标签导航与重复任务历史

- Web 和 Android 移除空间分类，保留原数据与授权边界。Android 以菜单为首页，列表返回菜单，小组件切换标签。
- 重复任务按个人提醒的本地日期进入我的一天。已完成和已逾期分别按系列展开，可单独补完成。按计划重复通过 advance 补齐到今天，按完成日期重复仍等待完成。同步前先升级服务端。
- 服务端同步、重复、导入、升级和恢复相关测试通过。Web 22 项单测、Svelte 检查、ESLint、Chromium 离线回传通过。Android RuleTest、ContractTest 和模拟器 Offline、History、Advance、LoginDialog、Native、Connected 通过。web/tests/cross.mjs 跨端收敛通过。

### 单手菜单、分区排序与重复历史

- 主任务顺序按本机账号和视图保存，已完成按完成瞬间倒序。Web 支持抓手和键盘；Android 长按任务或步骤抓手，取消多选。重复历史按系列展开，子行显示计划日和完成日。
- Android 一级菜单固定两排常用入口，更多视图使用底部弹层；横屏和大字体下入口随标签滚动。模拟器已检查横竖屏、大小屏、深浅主题和 1.5 倍字体。Web 已检查 360、768、1440px、长标题、中英文与深浅主题。
- Web check、lint、data.test.ts 29 项、make build-server、Chromium 离线端到端通过。Android RuleTest、ContractTest、调试包及测试包构建通过。scripts/device-test 七组用例与 cross.mjs 通过，双向同步后各端顺序独立，排序未改变服务端任务版本与 sortKey。

### 2026-12-25 交互与动画优化

- 移除 Web 任务前多选框与批量操作栏，同步更新产品契约与 `offline.spec.ts`。
- 调整双端 My Day 规则：当天完成的非重复 `doing` 任务（完成时补写 `myDayDate` 并入队同步）以及提醒在当天的重复任务（当天完成时）继续保留在 My Day 中。
- Web 新增任务添加/移除平滑高度、位移与缩放过渡（遵循 `prefers-reduced-motion`），升级任务、步骤和标签拖拽排序为实时跟手位移与邻行平滑让位动画。
- Android `LazyColumn` 增加 `animateItem` 增删与重排动画，升级 `TaskDrag` 与 `StepDrag` 为带缩放、阴影、跟手平移与弹性让位动画；在 list 界面空白处（顶栏、空状态及列表空白区域）支持左右滑动切换清单，不与任务卡片滑动及拖拽排序冲突。
- `make test` 通过（Go 测试与 vet、Web `svelte-check` 0 errors/0 warnings、`eslint`、29 项单测、Android `testDebugUnitTest` 与 `lintDebug`）。未在本轮运行真机/模拟器 UI 回归。
