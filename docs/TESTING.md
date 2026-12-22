# Reproducing tests

```sh
make test
(cd server && go test -race ./...)
(cd web && npx playwright install chromium)
make test-e2e
make docker-build
python3 scripts/compose-test.py
```

For an installed Chrome, prefix the Playwright command with CHROME=/usr/bin/google-chrome. Tests use temporary accounts. The Compose persistence test creates a separate random project and deletes only that test volume.

## Android and cross-device

Use a dedicated test AVD with working /dev/kvm. Build the service and both Android test packages before running. The following SDK packages install inside the ignored project data directory.

```sh
mkdir -p dist/sdk
scripts/android sh -ec 'cp -r "$ANDROID_HOME/licenses" ../dist/sdk/; sdkmanager --sdk_root=/workspace/dist/sdk "emulator" "platform-tools" "system-images;android-35;default;x86_64"'
docker build -t nordo-emulator:local -f scripts/emulator.Dockerfile scripts
scripts/emulator
```

In a second terminal:

```sh
make build-server
scripts/android ./gradlew assembleDebug assembleDebugAndroidTest
scripts/device-test
node web/tests/cross.mjs
docker exec nordo-test-avd adb emu kill
```

The device script disables Wi-Fi and mobile data on the test AVD, installs packages, grants notification and exact-alarm test permissions and connects to a disposable Go instance over adb reverse. The cross test connects Chrome and Android to the same service. It holds Android operations offline while the browser edits, deletes and completes tasks, then checks both clients and the server. No physical device is touched.

Go tests cover initialization, role checks, concurrent completion, field merging, recovery, schema upgrade, backup, private data import, pagination and proxy trust. Web tests cover Dexie transactions, CSV, app-shell caching, reload offline and reconnection. Android tests cover recurrence, CSV, Room, a Compose activity recreation, local notifications, widget registration and connected writes. Review IMPLEMENTATION_PLAN.md for gaps and measured results.

After make build-server, run `cd web && CHROME=$(which google-chrome) node tests/recovery.mjs` to exercise actual server shutdown, offline reload, log compaction, restart, permission changes, backup restore, reauthentication, search and account isolation. Run this separately from other servers on port 19835. The widget screenshot was captured manually on the API 35 launcher. Recheck list switching, completion and quick entry after Glance changes.
