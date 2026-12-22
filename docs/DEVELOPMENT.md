# Development

Read PRODUCT_SPEC.md, IMPLEMENTATION_PLAN.md and AGENTS.md before changes. The local Makefile expects Linux, Docker Compose, Node 24, npm, Python 3 and Go toolchain download support. JDK and Android SDK are inside the project Docker image. Run commands from the repository root.

```sh
make doctor
make setup
make dev-server
# in another terminal
make dev-web
# for first-use setup in development
cd server && go run ./cmd/nordo setup-token --data-dir ../dist/dev
```

Open http://localhost:5173. The Vite proxy sends /api to the development server. Use `make build-server` for the embedded production UI, then `dist/nordo-linux-amd64 --data-dir ./dist/dev --host 127.0.0.1` after stopping the dev server.

- server is one Go module. Use gofmt and run go vet, race tests and benchmarks. The API-only build works without frontend assets.
- web uses npm ci, npm run check, npm run lint, npm test and npm run build. Run Playwright against a built server.
- android has one app module. Use scripts/android ./gradlew with the desired tasks. The Docker wrapper mounts the project and build caches.
- spec/strings.txt is the common UI dictionary. Run python3 scripts/strings.py after editing. The locale columns are English and Simplified Chinese.
- spec/fixtures contains language-neutral examples. APIs and behavioral changes require matching tests.

Artifacts are ignored under dist. The embedded app is staged under server/cmd/nordo/dist. Run make build after changing web sources. Development caches and data directories must never be committed.
