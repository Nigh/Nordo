# Nordo 本地交付报告

[原始需求](../PRODUCT_SPEC.md) · [分阶段验收](../IMPLEMENTATION_PLAN.md) · [运行截图和快速开始](../README.zh-CN.md)

| 目录 | 技术与职责 |
|---|---|
| server | Go 1.27.5、net/http、modernc SQLite 1.64.0、WAL、Argon2id、会话、权限、同步、备份和迁移工具 |
| android | Kotlin 2.0.21、AGP 8.13.2、Gradle 8.13、SDK 26–36、Compose、Room 2.7.2、Glance、WorkManager、AlarmManager |
| web | Svelte 5、TypeScript 6、Vite 8、Dexie 4、Tailwind、DaisyUI、本地缓存和离线 PWA |
| spec | API、数据语义、重复规则、共享测试数据 |
| scripts、.github/workflows | 容器工具链、设备和集成测试、CI 与发布配置 |

Android 首次启动使用本地工作区。两端先把任务和待提交操作放进本地事务。服务器按字段版本合并、记录回执和删除标记，通过 SSE 通知增量拉取。重复任务按系列和序号生成确定性 ID。共享授权变化使旧游标失效。详见 [同步说明](SYNC.md)。

本地 dist/ 下的 nordo-debug.apk 可安装。nordo-release-unsigned.apk 需签名。nordo-linux-amd64 和 nordo-linux-arm64 内嵌 PWA，nordo.oci.tar 包含双架构镜像。nordo-import-microsoft-linux-amd64 是独立迁移工具。进入 dist 后运行 `sha256sum -c SHA256SUMS`。不要分发整个 dist，里面还含开发缓存和测试设备数据。

[部署](DEPLOYMENT.md) · [安装](ANDROID.md) · [测试方法](TESTING.md) · [资源实测](PERFORMANCE.md) · [迁移授权](MIGRATION.md) · [签名配置](RELEASE.md)

本地使用无需提供密钥。生产环境请配置 HTTPS，执行备份演练。正式 Android 发布需要自有签名材料。当前交付为本地验证版本，未发布。具体未验收项见实施计划末尾。
