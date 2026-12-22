# Release procedure

CI checks Go formatting, vet, tests and race detection, Web lint, strict checks, tests, PWA build and Playwright, Android lint, unit tests and APK build, plus Docker build and Compose smoke tests. Run the device suite separately before tagging. Audit failures and amend the release notes.

The release workflow requires a vMAJOR.MINOR.PATCH tag. Update Android versionName and increase versionCode, align the Go version string, Web package and lockfile, confirm the protocol and review migrations first. API v1 permits compatible additions. Breaking changes require a new API version. Reject incompatible schema upgrades and retain an offsite backup.

Configure GitHub Actions secrets ANDROID_KEYSTORE_BASE64, ANDROID_KEYSTORE_PASSWORD, ANDROID_KEY_ALIAS and ANDROID_KEY_PASSWORD. The workflow uses apksigner, verifies the output and removes temporary signing material. Retain your own protected copy of the signing key. An absent keystore produces an explicitly unsigned APK. Debug APKs are separate CI artifacts.

A tagged release, once authorized, runs CI, publishes GHCR amd64 and arm64 images, prepares binaries, writes SHA256SUMS and uses gh release create with generated notes. The repository token needs contents and packages write permissions only for the release job. Validate downloaded files using sha256sum -c SHA256SUMS. No remote publication was performed during development.
