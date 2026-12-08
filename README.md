A local, standalone Android archiver in Material Design 3 style, operating strictly through the Storage Access Framework (SAF) with no network permissions, ads, or telemetry.

A local, standalone Android archiver in Material Design 3 style, operating strictly through the Storage Access Framework (SAF) with no network permissions, ads, or telemetry.

## Supported Formats (10)
- **Full support (read and write):** `zip`, `7z`, `tar`, `gz`, `bz2`, `xz`, `lz4`, `zstd`
- **Read-only mode (viewing and extraction):** `iso`, `cab`
- **Editing (adding and removing files):** `zip`, `7z`, `tar`
- **AES-256 encryption:** `zip` and `7z`
- *RAR is intentionally unsupported (proprietary libraries excluded).*

## Building Locally
Requires **JDK 21** and **Android SDK Platform 36**:

```bash
./gradlew test lintRelease bundleRelease assembleRelease
```

- Google Play App Bundle (`.aab`): `app/build/outputs/bundle/release/app-release.aab`
- Release APK (`.apk`): `app/build/outputs/apk/release/app-release.apk`
