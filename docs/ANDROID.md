# Android development and installation

Android 8+ (API 26). Compile and target API 36. Use Docker with the local [xianii/android-dev](https://github.com/Nigh/android-dev-docker) image. The project builds a derived image adding platform 36 and build tools. Rebuild it with `docker build -f scripts/android.Dockerfile -t nordo-android:36 scripts` after a base image change.

```sh
make android-debug
make test-android
make android-release
```

Install dist/nordo-debug.apk on a test device using the system package installer. The release artifact is unsigned unless signed separately. Keep ~/.android/debug.keystore stable across builds. A different signing identity cannot update an installed app. Export data before changing keys. Avoid mixing host adb and container adb. The device test harness uses only the emulator container.

Open Lists to choose Inbox, smart views or a list. Swipe right to add a task to My Day. Swipe left to delete and use Undo to restore. Long press to select several tasks. Tap a task for details. The calendar button beside quick entry opens the full editor. Enter dates as YYYY-MM-DD and reminder times as YYYY-MM-DD HH:mm in the local zone. Notifications require user permission. Allow exact alarm access in Android settings for best timing. Without it the OS can delay alarms. Force-stop, notification denial, battery restrictions and OEM policies can prevent delivery. The home screen widget title cycles through My Day and individual lists. Its plus opens fast entry. Tapping a row completes it.

Settings provides file import/export, connection and workspace options. Export a backup first. Sign-in and registration automatically merge local data with the first bound server account. The device database remains intact. Later sign-ins to that account import new local tasks. The server keeps existing IDs and equivalent tasks with the same ordered steps and personal fields. Other accounts stay isolated. Upgrade the server before installing the new Android client to enable content matching. A connected account has its own Room file. Switching to Local suspends normal server work. Keep as local copies available data. Sign out revokes the remote session. Active requests need connectivity. The debug variant permits HTTP only to 127.0.0.1 for instrumentation. Release requires HTTPS.

A foreground SSE stream signals changes, with periodic fallback. WorkManager background jobs are best effort. Android Keystore protects the session credential. Device storage security protects local task data. No Firebase or telemetry is used.

## Home screen

Long-press the launcher, choose Widgets, then drag Nordo to the home screen. Tap the heading to cycle through My Day and available lists. Tap a task to complete it or the plus sign to add to the selected list.

<img src="screenshots/my-day.png" width="240" alt="My Day on Android">
<img src="screenshots/widget.png" width="240" alt="Nordo Weekend widget on the API 35 launcher">
