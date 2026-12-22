# Nordo
恢复会话先读 PRODUCT_SPEC.md、IMPLEMENTATION_PLAN.md 和本文件，检查 git status、现有实现、最近验证与失败项，从未完成任务继续。每阶段运行相关测试并更新实施记录，禁止伪造通过或削弱断言。
- server 使用 Go、SQLite、HTTP。web 使用 Svelte 5、Dexie。android 使用 Kotlin Compose、Room。先改 spec 契约和共享 fixtures，再同步更新三端及调用方。
- make test 检查核心逻辑，make build 构建服务，make android-debug 使用 xianii/android-dev。Gradle 使用 scripts/android，模拟器 adb 使用 scripts/emulator 启动的 nordo-test-avd 容器。不要混用宿主 adb。
- 授权检查在服务端执行。日志禁止包含任务内容、令牌或密码。不得提交数据库、密钥、签名材料、用户配置。不得破坏用户数据或关闭 TLS 验证。
- GitHub 使用 gh CLI，未经明确授权不使用 GitHub connector、不推送、不发布。不要修改系统级配置。
