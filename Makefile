.PHONY: test build android-debug test-server test-web test-android build-web build-server docker-build
test: test-server test-web test-android
test-server:
	cd server && go test ./... && go vet ./...
test-web:
	cd web && npm run check && npm run lint && npm test
test-android:
	scripts/android ./gradlew testDebugUnitTest lintDebug
android-debug:
	mkdir -p dist
	scripts/android ./gradlew assembleDebug
	cp android/app/build/outputs/apk/debug/app-debug.apk dist/nordo-debug.apk
build-web:
	cd web && npm run build -- --outDir ../server/cmd/nordo/dist --emptyOutDir
build-server: build-web
	mkdir -p dist
	cd server && CGO_ENABLED=0 go build -tags web -trimpath -ldflags="-s -w" -o ../dist/nordo-linux-amd64 ./cmd/nordo
	cd server && GOARCH=arm64 CGO_ENABLED=0 go build -tags web -trimpath -ldflags="-s -w" -o ../dist/nordo-linux-arm64 ./cmd/nordo
build: build-server android-debug
	cd server && go build -trimpath -ldflags="-s -w" -o ../dist/nordo-import-microsoft-linux-amd64 ./cmd/nordo-import-microsoft
docker-build:
	docker build -t nordo:local .

.PHONY: doctor setup check dev-server dev-web test-e2e test-integration android-release benchmark verify
doctor:
	go version
	node --version
	docker compose version
	scripts/android ./gradlew --version
setup:
	cd server && go mod download
	cd web && npm ci
	scripts/android ./gradlew help
dev-server:
	cd server && go run ./cmd/nordo --data-dir ../dist/dev --base-url http://localhost:5173
dev-web:
	cd web && npx vite
check: test
test-e2e: build-server
	cd web && npm run test:e2e
test-integration: test-e2e docker-build
	cd web && node tests/recovery.mjs
	python3 scripts/compose-test.py
	scripts/android ./gradlew assembleDebug assembleDebugAndroidTest
	scripts/device-test
	node web/tests/cross.mjs
android-release:
	mkdir -p dist
	scripts/android ./gradlew assembleRelease
	cp android/app/build/outputs/apk/release/app-release-unsigned.apk dist/nordo-release-unsigned.apk
benchmark:
	cd server && go test -run '^$$' -bench . -benchmem
verify: check test-integration android-release
