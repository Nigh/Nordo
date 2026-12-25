# Nordo — Full Project Implementation

## 1. Mission

从当前工作目录开始，设计并完整实现一个名为 **Nordo** 的开源跨平台任务管理应用。

项目名称源于莎士比亚名句的改写：

**To do, or not to do.**

Nordo 是一个以 Microsoft To Do 为功能和交互参考的轻量级任务管理工具，但不应成为 Microsoft To Do 的视觉复制品。

项目的核心理念：

- Local-first
- Offline-first
- Server-optional
- Self-hosted
- Privacy-first
- Lightweight
- Minimal dependencies

最终交付物必须是可以实际构建、安装、部署和长期使用的完整软件，而不是概念验证、静态界面或不完整的项目脚手架。

## 2. 产品形态

项目包含三个主要组成部分。

### Android App

使用 Kotlin 和 Jetpack Compose 实现的完整原生 Android 应用。

Android App 必须能够在完全没有服务器、没有账号、没有网络连接的情况下独立使用。

用户可以随时选择连接自己部署的 Nordo Server，以获得跨设备同步、Web 访问和共享清单功能。

### Nordo Server

使用 Go 实现的极轻量级 HTTP 服务。

负责用户认证、任务存储、数据同步、多用户管理和共享清单。

服务端使用 SQLite 持久化数据，不依赖外部数据库、缓存服务或消息队列。

### Nordo Web

使用 Svelte 实现的响应式 PWA。

构建后的静态资源嵌入 Go 可执行文件，由 Nordo Server 直接提供。

Web 应用必须支持安装为 PWA，并在完成首次加载和数据同步后支持离线操作。

## 3. 参考项目

参考以下仓库的工程风格、前端设计系统、代码组织、测试和自动化构建方式：

https://github.com/Nigh/bangumi-trace

重点参考：

- Svelte 前端实现。
- Tailwind CSS 和 DaisyUI。
- @xianii/design-system。
- PWA 配置。
- 数据格式校验。
- GitHub Actions。
- 项目文档和代码质量要求。

不要直接复制其业务逻辑。

Nordo 不使用 GitHub Repo 作为任务数据库，不使用 GitHub OAuth，不依赖 Cloudflare Worker，也不依赖 Astro。

可以参考 Microsoft To Do 的功能组织和交互方式，但不得复制其品牌标识、专有资源或图标。

## 4. 强制技术栈

### Server

- Go，使用当前稳定版本。
- 优先使用标准库 net/http。
- SQLite。
- modernc.org/sqlite，优先采用纯 Go SQLite 驱动。
- database/sql。
- Go embed。
- slog。
- REST API。
- Server-Sent Events。
- OpenAPI 3.1。

除非存在明确且可证明的需求，否则不要引入大型 Web 框架、ORM 或依赖注入框架。

### Web

- Svelte 5。
- TypeScript strict mode。
- Vite。
- Tailwind CSS。
- DaisyUI。
- @xianii/design-system，在兼容且适用的情况下使用。
- IndexedDB。
- Dexie.js。
- vite-plugin-pwa。
- Vitest。
- Playwright。

不要使用 React、Next.js、Astro 或不必要的 SSR。

### Android

- Kotlin。
- Jetpack Compose。
- Material 3。
- Room。
- Kotlin Coroutines。
- Flow。
- Kotlin Serialization。
- OkHttp。
- WorkManager。
- AlarmManager。
- Jetpack Glance。
- Android Keystore。
- Gradle Kotlin DSL。

优先支持 Android 8.0 / API 26 及以上版本。

使用当前稳定的 Android SDK 和依赖版本。检查实际兼容性，不要编造版本号。

Android 必须使用原生 UI，不得使用 WebView、Capacitor、Flutter、React Native 或其他跨平台 UI 容器。

### Deployment

- Docker。
- Docker Compose。
- GitHub Actions。
- GitHub Container Registry。
- Linux amd64 和 arm64。
- 单容器部署。
- 单持久化数据目录。

## 5. Repository Structure

采用 Monorepo。

建议结构如下，可根据实际工程需要做小幅调整：

```text
nordo/
├── server/
│   ├── cmd/nordo/
│   ├── internal/
│   │   ├── auth/
│   │   ├── config/
│   │   ├── database/
│   │   ├── domain/
│   │   ├── httpapi/
│   │   ├── sync/
│   │   └── backup/
│   ├── migrations/
│   ├── webassets/
│   ├── go.mod
│   └── go.sum
├── web/
│   ├── src/
│   │   ├── components/
│   │   ├── features/
│   │   ├── stores/
│   │   ├── database/
│   │   ├── sync/
│   │   ├── api/
│   │   ├── i18n/
│   │   └── styles/
│   ├── public/
│   ├── tests/
│   └── package.json
├── android/
│   ├── app/
│   ├── gradle/
│   └── build.gradle.kts
├── spec/
│   ├── openapi.yaml
│   ├── data-model.md
│   ├── sync-protocol.md
│   ├── recurrence.md
│   └── fixtures/
├── docs/
├── scripts/
├── .github/workflows/
├── Dockerfile
├── compose.yaml
├── .dockerignore
├── .gitignore
├── Makefile
├── AGENTS.md
├── LICENSE
└── README.md
```

避免过度拆分模块。

只有存在明确职责边界时才创建新的包、类或抽象层。

## 6. Core Product Features

完整实现以下功能。

### Tasks

- 创建、编辑、删除任务。
- 完成和取消完成。
- 任务标题。
- Markdown 或纯文本备注。
- 重要标记。
- 截止日期。
- 可选截止时间。
- 提醒时间。
- 重复规则。
- 一级子任务，可单独完成、排序和打标签。
- 未完成主任务在同一分区内拖动排序，顺序按设备、账号和视图保存在本地，搜索共用独立顺序。只读任务也可本地排序。已完成任务按完成瞬间倒序，不可手排。步骤和标签顺序同步。
- 复制任务。
- Web 和 Android 均不提供多选，Android 长按任务或步骤抓手拖动。
- 搜索任务。
- 查看已完成任务。
- 删除后的撤销操作。

### Tags

- 任务和子任务可分别设置多个标签。标签支持颜色、图标、排序和分组。
- 编辑时可搜索、新建和移除标签。删除标签保留全部任务与子任务。
- 分类仅用标签，保留无标签视图。移除空间导航、创建、编辑和任务空间选择。既有 listId 仅用于存储与权限隔离，标签不授予访问权限。
- Android 启动显示一级菜单，任意任务列表返回菜单。标签可滚动，底部两排为我的一天、重要、计划和全部、逾期、已完成。更多视图弹层列出不做、无标签、建议。小屏或大字体时视图随标签滚动，账号固定。

### Smart Lists

实现动态查询视图，而不是复制任务数据：

- My Day / 我的一天。
- Important / 重要。
- Planned / 计划，包含独立的未安排日期分区。
- All Tasks / 全部任务。
- Completed / 已完成。
- Not to Do / 不做，停止提醒和后续重复，允许恢复。
- Overdue / 已逾期。

非重复任务的 My Day 独立于截止日期，个人 Doing 状态跨日常驻；当天完成的 My Day 任务（包括由 Doing 进入或提醒落在当天的重复任务）当天仍保留在 My Day 中。重复任务仅在个人提醒落在设备本地今天且仍活动（或当天完成）时进入 My Day，手动加入或 Doing 不绕过此限制。

用户可以将没有截止日期的任务添加到 My Day。

跨日时，My Day 自动切换到新的日期，不删除原始任务，也不自动修改任务截止日期。

提供昨日未完成任务和近期到期任务的建议入口。

### Recurring Tasks

支持：

- 每日。
- 工作日。
- 每周。
- 每月。
- 每年。
- 自定义间隔。
- 指定星期几。
- 每月指定日期。
- 每月最后一天。
- 按原计划日期重复。
- 按完成日期重复。
- 可选结束日期。

重复任务必须具有明确的 occurrence 标识。

完成重复任务时保留历史记录，并生成下一次任务实例。已完成和已逾期各按系列显示一行，展开查看各次日期，可单独补完成任意逾期实例。

不同设备同时完成同一个重复任务时，不得生成重复的下一次实例。

在 spec/recurrence.md 中定义完整语义，包括时区、夏令时、闰年和月份边界，并提供跨平台测试用例。

## 7. Local-First Architecture

Android 和 Web 都采用 Local-first 架构。

用户执行操作时：

1. 立即更新本地数据库。
2. 在同一个本地事务中记录待同步操作。
3. 立即更新 UI。
4. 在后台尝试同步。
5. 同步失败时保留本地修改并自动重试。

不得要求用户等待服务器响应后才能勾选、创建或编辑任务。

### Android Local Mode

首次启动时：

- 不显示强制登录页面。
- 不要求注册账号。
- 不要求填写服务器地址。
- 自动创建本地数据库和默认清单。
- 直接进入可使用的任务界面。

本地模式下不得发送遥测、分析数据或其他不必要的网络请求。

所有核心任务功能、提醒、搜索、重复任务和桌面小组件均必须在本地模式下可用。

### Connected Mode

用户可以在设置中：

- 输入 Nordo Server 地址。
- 测试连接。
- 登录账号（仅 Web 提供注册入口）。
- 查看同步状态。
- 手动同步。
- 查看最后同步时间。
- 退出登录。
- 解除服务器连接。
- 管理本地数据。

Android 菜单入口、头像和设置位于底部。登录弹窗关闭时仅记住服务器地址和用户名，地址禁用自动纠错。切回单机可恢复原会话，退出后才能重新登录。Web 使用自定义样式控件和站内对话框。
Android 登录自动合并单机数据，不显示处理选项。首次绑定的服务器账号独占自动导入权。相同 ID 或同一清单中业务内容完全一致的任务保留服务器版本，普通文件导入不变。
Android 采用 Microsoft To Do 式导航、我的一天、任务卡片、手势、底部添加和分区详情，保留 Nordo 品牌。无邮件功能，默认任务保存在个人空间。
用户在 Web 设置管理每清单独立的入站创建令牌和出站 HTTPS 通知，见 spec/webhooks.md。

涉及数据替换或删除时必须要求确认，并提供备份入口。

不同服务器、不同账户的本地缓存和待同步队列必须隔离。

解除连接后，允许用户保留已同步的数据作为本地工作区。

服务器离线时，Android 和已经初始化的 PWA 必须继续正常使用。

## 8. Data Model

所有可同步实体使用客户端生成的 UUID。

服务端内部可以使用整数作为索引优化，但不得依赖服务端自增 ID 创建离线任务。

至少包含以下实体：

- User
- Session
- Device
- Workspace
- List
- ListMember
- Task
- Subtask
- Reminder
- Recurrence
- Change
- MutationReceipt

根据实际需要合理合并数据表，不要为了形式上的完整性过度设计。

任务模型至少包含：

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
  myDayDate: string | null;
  recurrenceId: string | null;
  occurrenceKey: string | null;
  sortKey: string;
  createdAt: string;
  updatedAt: string;
  deletedAt: string | null;
  version: number;
}
```

上述模型是设计起点，可以在保持功能和语义的前提下调整。

区分：

- 仅日期的日历字段。
- 带时区的本地计划时间。
- UTC 时间戳。
- 服务端版本号。

不要将所有日期都简单转换为 UTC 午夜。

所有 API 数据格式、字段语义、枚举值和校验规则必须在 spec/ 中明确记录。

服务端、Web 和 Android 的数据模型必须保持一致。

## 9. Synchronization Protocol

实现轻量、可靠、可测试的双向增量同步协议。

不使用 CRDT、Git、复杂消息队列或分布式数据库。

### Server Revision

服务端维护单调递增的 revision。

每次成功的数据变更在数据库事务中：

- 更新业务实体。
- 更新实体版本。
- 写入 change log。
- 记录 mutation ID 的处理结果。
- 更新对应的 revision。

所有操作必须具备事务一致性。

### Client Mutation

客户端记录待同步操作。

每个 mutation 至少包含：

- mutationId。
- entityType。
- entityId。
- operation。
- baseVersion。
- patch。
- deviceId。

mutationId 用于保证幂等性。

网络中断、请求超时和重复发送不得造成重复任务、重复子任务或重复的重复任务实例。

### Sync API

建议提供：

```http
POST /api/v1/sync/push
GET  /api/v1/sync/pull?cursor=...
GET  /api/v1/sync/snapshot
GET  /api/v1/events
```

可以根据实现需要调整接口，但必须保留增量同步、完整恢复和实时变更通知能力。

同步游标由服务端定义。

客户端不能通过修改游标访问其他用户的数据。

支持分页拉取。

### Conflict Resolution

采用基于实体版本和字段 patch 的冲突处理。

原则：

- 不同实体的修改自动合并。
- 同一实体不同字段的修改尽可能自动合并。
- 同一字段发生冲突时，使用明确、确定性的服务端处理规则。
- 删除优先于普通的旧版本编辑。
- 不得因为旧设备重新连接而恢复已删除任务。
- 对无法安全合并的操作保留冲突记录。
- 不依赖客户端时钟判断最终写入顺序。

不要仅凭 updatedAt 实现 Last Write Wins。

客户端收到冲突或拒绝结果时，应正确更新本地状态，并保留尚未成功提交的用户修改。

### Tombstones and Compaction

删除使用 tombstone。

实现可控的 change log 清理机制。

如果客户端的同步游标早于服务端保留的最早版本，必须返回明确的 resync-required 状态。

客户端执行完整快照恢复时，不得丢失本地尚未同步的修改。

共享清单成员被移除时，必须撤销其访问权限，并通过同步协议通知客户端移除相应缓存。

### Real-time Sync

在线客户端通过 SSE 获得数据变更通知。

SSE 只需要通知客户端存在新的 revision，不需要直接传输全部业务数据。

客户端收到通知后执行增量拉取。

Android 在前台可以使用 SSE，在后台通过 WorkManager 执行系统允许的周期性同步。

不要使用持续运行的前台服务维持普通任务同步。

## 10. Multi-User and Authentication

服务端支持多用户。

实现：

- 首次部署初始化管理员。
- 用户名和密码登录。
- 用户注册。
- 管理员邀请用户。
- 管理员启用或禁用公开注册。
- 修改密码。
- 管理员重置密码。
- 会话管理。
- 设备管理。
- 退出登录。
- 撤销设备会话。

默认关闭公开注册。

首次管理员初始化必须采用安全的一次性初始化流程，不允许默认弱密码或长期开放初始化接口。

密码使用 Argon2id 或其他经过审查的现代密码哈希算法。

Web 优先使用安全的 HttpOnly Session Cookie，并实现 CSRF 防护。

Android 使用可撤销的高熵会话凭据，通过 Android Keystore 支持的安全存储保护。

不要在 localStorage 中保存长期认证凭据。

所有用户数据访问必须进行服务端授权检查。

禁止仅依赖前端隐藏按钮实现权限控制。

共享清单至少支持：

- Owner。
- Editor。
- Viewer。

实现邀请、接受邀请、退出共享、撤销成员权限。

任何跨用户数据访问都必须验证清单成员关系。

## 11. Android Notifications

Android 本地提醒必须独立于服务器运行。

使用 AlarmManager 实现任务提醒，并根据 Android 版本和权限情况选择合适的精确或非精确调度方式。

处理：

- Android 13+ 通知权限。
- 精确闹钟权限。
- 设备重启。
- 应用更新。
- 系统时间变化。
- 时区变化。
- 提醒时间修改。
- 任务完成。
- 任务删除。
- 重复任务下一次提醒。
- 同步后重新调度。

权限不足时提供明确说明和合理降级，不得假装提醒能够准时触发。

通知操作支持：

- 标记完成。
- 稍后提醒。
- 打开任务详情。

使用稳定的通知 ID 和提醒 occurrence ID 防止重复通知。

不依赖 Firebase Cloud Messaging 实现 Android 本地定时提醒。

不得承诺 Android 后台同步能够实时执行。

## 12. Android Native Features

实现以下原生功能：

- Jetpack Glance 桌面小组件。
- 小组件显示 My Day 或指定标签。
- 小组件快速添加任务。
- 小组件直接完成任务。
- Android Share Target。
- 将选中文本或分享链接创建为任务。
- App Shortcuts。
- 快速添加任务入口。
- 深色模式。
- 动态颜色，可由用户关闭。
- 系统字体缩放。
- Edge-to-edge 布局。
- 无障碍支持。
- 系统返回手势。
- 平板和横屏适配。

优先使用 Android 官方组件和生命周期管理方式。

避免复杂的自定义绘制和不必要的动画。

## 13. Web PWA

Web 应用采用响应式布局。

桌面端：

- 左侧清单导航。
- 中间任务列表。
- 右侧可关闭的任务详情面板。

移动端：

- 单栏任务列表。
- 可折叠清单导航。
- Bottom Sheet 或独立详情页面。
- 固定或易于触达的快速添加入口。

实现：

- Web App Manifest。
- Service Worker。
- App Shell 缓存。
- IndexedDB 本地数据。
- 离线任务编辑。
- 网络恢复后同步。
- 安装提示。
- 应用更新提示。
- 键盘快捷键。
- 拖拽排序。
- 深色和浅色主题。
- 无障碍支持。

Service Worker 不得错误缓存用户私有 API 响应或认证信息。

用户退出登录或切换账号时必须正确隔离和清理相应缓存。

PWA 不应声称能够在浏览器完全关闭时可靠执行本地定时提醒。

如果实现 Web Push，应作为独立的可选增强功能，明确其浏览器支持情况、外部 Push 服务依赖和部署要求。

不得将 Web Push 作为核心功能的必要条件。

## 14. UI/UX Design

设计一个简洁、克制、现代、信息密度适中的任务管理应用。

避免：

- 大面积渐变。
- 过多圆角卡片。
- 无意义的装饰图形。
- 营销式 Dashboard。
- 大量嵌套容器。
- 过度动画。
- 为简单操作增加多级菜单。
- 不必要的 AI 功能。

优先采用：

- 清晰的视觉层级。
- 紧凑任务列表。
- 一致的图标。
- 快速任务录入。
- 明确的完成状态。
- 低干扰的同步状态提示。
- 适当的空状态。
- 清晰的错误信息。
- 可撤销的破坏性操作。

Web 和 Android 应共享相同的产品设计语言，但不必像素级一致。

Android 遵循 Material 3 和 Android 原生交互习惯。

Web 优先复用 @xianii/design-system 中适用的组件和设计规范。

提供 English 和简体中文。

所有用户可见文本通过国际化资源管理，不要散落在业务代码中。

创建 Nordo 原创 SVG Logo、PWA 图标和 Android Adaptive Icon。

Logo 应适合小尺寸显示，采用简洁几何设计，不依赖复杂插画或渐变。

## 15. Import, Export and Migration

数据所有权是核心功能。

Android 单机模式、Web 和 Server 都必须提供适当的数据导入导出能力。

实现：

- 版本化 Nordo JSON 导出。
- Nordo JSON 导入。
- CSV 导出。
- CSV 导入。
- 导入预览。
- 数据校验。
- 重复数据处理。
- 导入失败回滚。

Nordo JSON 应尽可能保留完整数据语义，包括清单、任务、子任务、提醒、重复规则和完成历史。

提供 Microsoft To Do 迁移能力。

先调查 Microsoft 官方当前可用的数据导出方式和 Microsoft Graph To Do API。

基于实际可获得的数据格式实现迁移，不要假设不存在的官方导出格式。

如果需要 Microsoft OAuth，必须将其设计为可选迁移工具，不得成为 Nordo 的运行时依赖。

对于无法完整迁移的字段，在导入预览中明确告知用户。

## 16. Server Configuration

通过环境变量和命令行参数配置服务。

至少支持：

```text
NORDO_HOST
NORDO_PORT
NORDO_DATA_DIR
NORDO_BASE_URL
NORDO_ALLOW_REGISTRATION
NORDO_LOG_LEVEL
NORDO_TRUSTED_PROXIES
```

合理设置默认值。

默认：

- 监听 0.0.0.0:8080。
- 数据目录为 /data。
- 关闭公开注册。
- 不启用遥测。
- 不依赖外部服务。

支持通过 Caddy、Nginx、Traefik 或 Cloudflare Tunnel 进行反向代理部署。

正确处理受信任代理传递的 HTTPS 和客户端地址信息。

PWA 生产部署需要 HTTPS 安全上下文，必须在部署文档中明确说明。

提供：

```http
GET /healthz
GET /readyz
```

支持优雅关闭。

## 17. SQLite and Backup

服务端 SQLite 使用：

- WAL 模式。
- Foreign keys。
- 合理的 busy timeout。
- 明确的事务边界。
- 必要的索引。
- 版本化数据库迁移。

数据库迁移必须支持从旧版本安全升级。

避免长时间写事务。

实现一致性在线备份，使用 SQLite 支持的备份机制或等效安全方案。

不得在数据库正在写入时，仅通过复制主数据库文件实现备份。

提供：

- 手动备份。
- 命令行备份。
- 备份恢复文档。
- 恢复验证。
- 数据完整性检查。

恢复旧备份后必须能够识别同步历史变化，避免客户端继续使用已经失效的旧游标。

## 18. Docker Deployment

最终 Docker 镜像必须包含：

- Nordo Go Server。
- 已构建的 PWA 静态资源。
- 必要的 CA certificates。
- 必要的运行时资源。

使用 multi-stage Docker build。

生产镜像不包含：

- Node.js Runtime。
- Go 编译器。
- 前端源码。
- Android 构建环境。
- Git。
- 无关工具。

优先使用非 root 用户运行。

支持只读根文件系统，所有持久化数据写入 /data。

提供类似以下部署方式：

```yaml
services:
  nordo:
    image: ghcr.io/nigh/nordo:latest
    container_name: nordo
    ports:
      - "8080:8080"
    volumes:
      - ./data:/data
    restart: unless-stopped
```

用户执行 docker compose up -d 后即可访问应用并完成管理员初始化。

不需要手动执行数据库迁移命令。

不需要额外部署数据库、Redis、Nginx 或其他服务。

## 19. Performance Requirements

Nordo 必须保持轻量。

以下为工程优化目标，不是未经测量的性能承诺：

- Docker 镜像尽量控制在 30 MB 左右。
- 服务端空闲 RSS 尽量控制在 30 MB 以内。
- 空闲 CPU 占用接近零。
- Android APK 尽量控制在 20 MB 以内。
- 本地任务操作不依赖网络延迟。
- 支持至少 10,000 条任务的流畅查询和管理。
- 增量同步不重复传输未修改的数据。

实际测量并记录：

- Docker 镜像体积。
- Go 二进制体积。
- Server RSS。
- APK 体积。
- Web 构建产物体积。
- 数据库查询性能。
- 同步性能。

如果未达到目标，分析原因并进行合理优化。

不要为了减少几 MB 体积而牺牲安全性、稳定性或可维护性。

## 20. Security and Privacy

必须实现合理的安全基线：

- SQL 参数化查询。
- 输入校验。
- 输出编码。
- XSS 防护。
- CSRF 防护。
- 登录速率限制。
- 请求体大小限制。
- 安全密码哈希。
- 安全会话管理。
- 用户数据隔离。
- 共享清单权限校验。
- 敏感日志脱敏。
- 安全响应头。
- 合理的 Content Security Policy。

禁止：

- 默认弱密码。
- 硬编码密钥。
- 提交真实 token。
- 在日志中记录密码或会话凭据。
- 默认允许任意跨域请求。
- 未经用户允许发送遥测。
- 强制依赖第三方账号。
- 禁用 TLS 证书验证。
- 将任务内容发送到第三方服务。

Android 默认要求 HTTPS 服务器连接。

对于本地开发或可信局域网中的 HTTP 服务器，可以提供明确的开发或用户授权机制，但必须说明风险。

## 21. Testing

所有关键业务逻辑必须有自动化测试。

### Go

使用 Go testing。

覆盖：

- 数据库迁移。
- 用户认证。
- 权限检查。
- 任务 CRUD。
- 共享清单。
- 同步协议。
- 幂等性。
- 并发写入。
- 冲突处理。
- 删除 tombstone。
- 快照恢复。
- 备份恢复。

### Web

使用 Vitest 和 Playwright。

覆盖：

- 本地任务操作。
- IndexedDB 持久化。
- 离线编辑。
- 网络恢复。
- 同步失败重试。
- 登录和退出。
- 用户切换。
- PWA 安装和更新相关行为。
- 关键 UI 交互。

### Android

使用 JUnit、Room 测试和 Compose UI Test。

覆盖：

- 本地数据库。
- Repository。
- ViewModel。
- 同步引擎。
- 重复任务。
- 提醒调度。
- 账号切换。
- 数据导入导出。
- 关键 UI 流程。

### Shared Fixtures

在 spec/fixtures/ 中提供语言无关的 JSON 测试用例。

Go、TypeScript 和 Kotlin 必须使用一致的测试数据验证：

- 日期和时区。
- 重复任务。
- 字段合并。
- 删除冲突。
- 排序规则。
- 数据格式。
- 同步操作。

### Mandatory Integration Scenarios

至少验证以下场景：

1. Android 无网络首次启动并创建任务。
2. Android 重启后任务仍然存在。
3. Android 单机数据合并到新服务器。
4. Web 和 Android 同时编辑不同任务。
5. Web 和 Android 同时编辑同一任务。
6. 两个设备同时完成同一个重复任务。
7. 一个设备删除任务，另一个设备离线编辑该任务。
8. 网络超时后重复提交同一 mutation。
9. 客户端同步游标失效后恢复。
10. 服务器停止运行期间继续编辑任务。
11. 服务器恢复后自动同步。
12. 不同账户之间的数据隔离。
13. 共享清单成员权限被撤销。
14. Docker 容器重建后数据仍然存在。
15. 从旧版本数据库迁移。
16. 备份恢复后客户端正确重新同步。

不要通过删除失败测试或降低断言要求来获得通过结果。

## 22. GitHub Actions

实现 CI/CD。

### CI

Pull Request 和 push 时执行：

- Go formatting check。
- Go vet。
- Go tests。
- Web type check。
- Web lint。
- Web tests。
- Web production build。
- Android lint。
- Android unit tests。
- Android debug APK build。
- Docker build。

根据实际环境配置缓存，避免重复下载依赖。

### Release

Git tag 触发：

- 构建 Linux amd64 / arm64 Docker 镜像。
- 发布到 GHCR。
- 构建 Android APK。
- 发布 GitHub Release。
- 生成 SHA256 校验文件。
- 生成版本说明。

Android release 签名使用 GitHub Actions Secrets。

未配置签名密钥时，必须明确区分未签名或 debug 构建与正式 release APK。

不要提交签名文件、密码或私钥。

应用版本和服务端 API 版本应有明确兼容策略。

## 23. Documentation

提供完整文档：

- README.md。
- README.zh-CN.md。
- docs/ARCHITECTURE.md。
- docs/DEPLOYMENT.md。
- docs/ANDROID.md。
- docs/DEVELOPMENT.md。
- docs/SYNC.md。
- docs/SECURITY.md。
- docs/BACKUP.md。
- docs/MIGRATION.md。
- docs/TESTING.md。
- docs/RELEASE.md。

README 应包含：

- 产品介绍。
- 功能列表。
- 实际应用截图。
- Android 安装方式。
- Docker 快速部署。
- 单机模式说明。
- 同步模式说明。
- 数据隐私说明。
- 开发指南。
- License。

截图必须来自实际运行的应用，不得使用虚构截图代替真实实现。

默认采用 MIT License，除非当前仓库已有其他许可证。

## 24. Development Workflow

你是负责完整交付 Nordo 的自主软件工程 Agent。

不要仅输出开发计划、示例代码或架构建议。

必须实际创建文件、实现代码、安装依赖、执行构建、运行测试、修复问题并验证最终产物。

### Phase 0 — Discovery

检查当前工作目录和已有文件。

阅读参考项目。

检查：

- Go 环境。
- Node.js 环境。
- Java 环境。
- Android SDK。
- Gradle。
- Docker。
- 可用浏览器和 Android Emulator。
- 网络及依赖下载能力。

选择真实存在且相互兼容的依赖版本。

记录环境限制。

创建 AGENTS.md，明确项目规范、目录结构、测试命令和安全要求。

创建 IMPLEMENTATION_PLAN.md，作为持续维护的实施记录。

### Phase 1 — Specification

先定义：

- 产品功能范围。
- 数据模型。
- API。
- 同步协议。
- 权限模型。
- 重复任务语义。
- 共享测试用例。

避免在三个平台各自实现不同的数据语义。

### Phase 2 — Server

完成 Go Server、SQLite、认证、权限、任务管理、同步、备份和自动化测试。

### Phase 3 — Android

完成可独立运行的原生 Android App。

优先验证完全离线模式。

随后实现连接服务器、增量同步、提醒和小组件。

### Phase 4 — Web

完成 Svelte PWA、响应式界面、本地数据库、同步引擎和离线能力。

### Phase 5 — Integration

将 Web 构建产物嵌入 Go Server。

完成 Docker 镜像。

运行多用户、多设备和离线恢复集成测试。

### Phase 6 — Quality

进行：

- UI/UX 审查。
- 无障碍审查。
- 安全审查。
- 数据一致性审查。
- 性能测试。
- 资源占用测量。
- 代码简化。
- 文档完善。

使用真实浏览器检查桌面和移动端 PWA。

如果 Android Emulator 可用，运行实际 Android App 并检查关键页面和交互。

### Phase 7 — Release Preparation

完成 GitHub Actions、版本管理、发布配置和部署文档。

生成可用的本地构建产物。

不得未经授权推送远程仓库、创建远程 Release、发布镜像或上传 APK。

## 25. Agent Execution Rules

- 持续执行，直到项目达到 Definition of Done。
- 不要在完成脚手架后停止。
- 不要将核心功能标记为未来 TODO。
- 不要使用假 API、假同步状态或 mock 数据冒充正式实现。
- 优先采用简单、直接、可维护的实现。
- 避免过度工程化。
- 不引入没有明确收益的依赖。
- 每完成一个阶段立即运行相关测试。
- 遇到错误时调查根因并修复。
- 在 IMPLEMENTATION_PLAN.md 中记录进度、设计决策和阻塞问题。
- 保持代码、规范和文档一致。
- 不删除或覆盖用户已有的无关文件。
- 不执行未经授权的破坏性 Git 操作。
- 不擅自修改用户的系统级配置。
- 对普通技术决策自主选择合理默认值，不要频繁要求用户确认。
- 只有在涉及数据丢失、真实凭据、外部发布或无法自行解决的环境阻塞时才请求用户介入。

如果某项验证因为环境缺少 Android SDK、模拟器、Docker 或其他必要条件而无法完成，应继续完成其余工作，并明确记录哪些功能尚未经过真实运行验证。

不得将未执行的测试标记为通过。

## 26. Definition of Done

只有满足以下条件，才能认为项目完成：

- Android App 可成功构建。
- Android App 可以完全离线使用。
- Android App 不需要账号即可管理任务。
- Android 本地提醒已实现。
- Android 桌面小组件已实现。
- Android 可以连接自部署服务器。
- Web PWA 可以成功构建。
- Web PWA 支持离线操作。
- Server 可以独立构建和运行。
- Server 支持多用户。
- Server 支持共享清单。
- Android 和 Web 使用一致的数据语义。
- 多设备增量同步正确工作。
- 并发修改和重复提交不会造成数据损坏。
- 数据导入导出可用。
- Docker 镜像可以成功构建。
- Docker Compose 可以启动完整服务。
- 持久化数据在容器重建后仍然存在。
- 核心自动化测试通过。
- 安全基线已检查。
- GitHub Actions 已配置。
- 部署和开发文档完整。
- 没有未实现的核心功能占位符。

对于任何尚未满足的条件，必须明确标记为未完成，不得宣称整个项目已经完整交付。

## 27. Final Report

工作结束后提供简洁的工程交付报告，包含：

1. 已实现功能。
2. 项目目录结构。
3. 实际技术栈及版本。
4. 架构和关键设计决策。
5. 测试结果。
6. 构建产物路径。
7. 实测资源占用。
8. Android 安装方法。
9. Docker 部署方法。
10. 已知限制。
11. 尚未完成或未验证的内容。
12. 需要用户提供的配置或凭据。

现在开始检查当前目录和开发环境，并实际实施整个 Nordo 项目。

**Build the product, not just the plan.**

## 标签与执行状态（替代原清单分类与步骤交互）
listId 仅界定存储、成员与 Webhook 权限。任务和一级子任务 steps 各自持有 tagIds。删除标签只解除分类，不删除任务。旧清单生成同名标签，Inbox 默认无标签。非重复任务的个人 doing 跨日进入我的一天，任务 notToDo 与完成互斥，停止提醒和重复，允许恢复。计划包含无日期活动任务并分区。两端支持跟随系统、中英文。Web 工作区上限 840px，导航 248px，详情 392px。
周期规则 month 表示年度月份，ordinal 为 1..5 或 -1（最后），与 weekday（周一为 1）配对；缺失第五周跳过该期。结束日期包含所选周期末日。个人提醒按发生日相对天数及当地时间推移。
