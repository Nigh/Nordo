# <img src="docs/logo/Nordo.svg" width="48" height="48" alt=""> Nordo

**To do, or not to do.** · [English](README.md)

Nordo 是一款离线优先的任务管理应用。Android 安装后可以直接使用。需要浏览器访问、共享清单和多设备同步时，再部署一个内置 SQLite 的 Go 服务。

![桌面版](docs/screenshots/web.png)

<img src="docs/screenshots/android.png" width="220" alt="Android 周末清单"> <img src="docs/screenshots/mobile.png" width="220" alt="移动浏览器任务列表">

## 功能

- Android 登录自动合并本地任务。Web 设置提供 [Webhook](spec/webhooks.md)，可接收新建任务请求，发送状态变化、提醒和逾期通知。
- 收件箱、自定义清单、分组、搜索、步骤、备注、重要标记、排序、批量操作、复制与撤销删除。
- 我的一天独立于截止日期，可查看建议、计划内、逾期和已完成任务。
- 重复规则与完成历史、Android 本地提醒、桌面小组件和分享入口。
- 可选的自托管同步、共享清单与成员权限。
- 英语与简体中文、JSON 和 CSV 导入导出、独立的 Microsoft To Do 迁移工具。

## 安装与部署

使用 Docker 执行 `make android-debug`，将 `dist/nordo-debug.apk` 复制到 Android 8.0 以上设备安装。调试签名只适合开发测试，正式版本需要自行签名。覆盖安装需要沿用原签名密钥。如果密钥已更换，请先同步或导出任务，卸载旧版会清除本地数据。参阅 [Android](docs/ANDROID.md)。

尚未发布远程镜像时，从源码启动：

```sh
docker compose up -d
docker compose exec nordo /nordo setup-token
```

打开 [localhost:8080](http://localhost:8080)，使用一次性凭据创建管理员。默认关闭公开注册。默认端口对所有网络接口开放，公网部署请使用 HTTPS 和反向代理。详见 [部署](docs/DEPLOYMENT.md) 和 [备份](docs/BACKUP.md)。

## 数据与隐私

单机 Android 默认不联网。已联网工作区在本地保留数据，断网可继续编辑。Web 首次登录并完成同步后才具备离线能力。清空浏览器数据或卸载应用前先确认同步、导出备份。服务端管理员可以通过文件系统读取数据库。没有遥测，不要求第三方账号。

## 开发

准备 Go 1.27.5、Node 24、npm 和 Docker，运行 `make setup`、`make build`、`make test`。阅读 [开发指南](docs/DEVELOPMENT.md)、[架构](docs/ARCHITECTURE.md)、[测试](docs/TESTING.md) 和 [实施记录](IMPLEMENTATION_PLAN.md)。尚未完成的验收项目以实施记录为准。

[MIT 许可证](LICENSE)
