# <img src="docs/logo/Nordo.svg" width="48" height="48" alt=""> Nordo

**To do, or not to do.** · [简体中文](README.zh-CN.md)

Nordo is an offline task manager for Android and the web. Start on Android without an account. Run one Go process with SQLite when you want a browser interface, shared lists or synchronization.

![Nordo desktop](docs/screenshots/web.png)

<img src="docs/screenshots/android.png" width="220" alt="Android Weekend list"> <img src="docs/screenshots/mobile.png" width="220" alt="Mobile web task list">

## What you can do

- Create tasks via [inbound webhooks](spec/webhooks.md) or subscribe to status changes, reminders and overdue tasks in Web settings. Android automatically merges local data on first sign-in.
- Organize tasks and steps with tags. On Android, Back returns from any task list to the main menu.
- Recurring tasks appear in My Day only when their reminder falls today.
- Drag unfinished tasks within a section. Each view keeps its own order on this device. On Android, long-press the task. On the web, use the handle or press Space, move with the arrow keys and confirm with Enter. Subtask and tag order sync across devices.
- Open a series in Completed or Overdue to see individual dates and mark a missed occurrence complete.
- Share a list with editors or viewers. Edit offline and synchronize when the server returns.
- Use English or Simplified Chinese. Export JSON or CSV and preview imports.

## Android

Build with Docker using [Nigh/android-dev-docker](https://github.com/Nigh/android-dev-docker).

```sh
make android-debug
```

Copy `dist/nordo-debug.apk` to your Android 8+ device and open it to install. This is a development build. Use the same signing key for updates. If the key changes, sync or export your tasks before uninstalling the old build. Uninstalling clears local data. An unsigned release APK needs signing before installation. [Android guide](docs/ANDROID.md)

## Self-host

Until an image is published, build from this checkout.

```sh
docker compose up -d
docker compose exec nordo /nordo setup-token
```

Visit [localhost:8080](http://localhost:8080), enter the short-lived token and create an administrator. The default Compose port is visible on all interfaces. Bind to loopback behind a TLS reverse proxy for production. Registration is disabled by default. [Deployment](docs/DEPLOYMENT.md) · [Backups](docs/BACKUP.md)

## Privacy and offline use

Local Android data stays on the device until you connect or export. Connected clients store local copies. A server administrator with filesystem access can read the database. Keep exports and backups private. No telemetry or third-party account is required. The PWA needs an initial sign-in and sync. Keep your browser storage and allow background work where appropriate. Browser eviction, device loss and clearing app data can destroy unsynchronized changes.

## Development

Use Go 1.27.5, Node 24, npm and Docker. Run `make setup`, `make build` and `make test`. See [development](docs/DEVELOPMENT.md), [architecture](docs/ARCHITECTURE.md), [sync](docs/SYNC.md), [migration](docs/MIGRATION.md), [tests](docs/TESTING.md), [security](docs/SECURITY.md), [performance](docs/PERFORMANCE.md) and [release](docs/RELEASE.md).

Development status and outstanding verification are tracked in [IMPLEMENTATION_PLAN.md](IMPLEMENTATION_PLAN.md). No official release has been published in this work session.

[MIT](LICENSE)
