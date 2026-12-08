Branch: dev (version 1.0.1 updates)

A local, standalone Android archiver in Material Design 3 style, operating strictly through the Storage Access Framework (SAF) with no network permissions, ads, or telemetry.

Supported formats:
- Full support (read and write): zip, 7z, tar, gz, bz2, xz, lz4, zstd
- Read-only mode (viewing and extraction): iso, cab
- Editing (adding and removing files): zip, 7z, tar
- AES-256 encryption: zip and 7z
- RAR is intentionally unsupported (proprietary libraries excluded)

Changes in this branch:
- Streaming SAF archive handling and preview size limits
- Updated UI screens, state restoration, and R8 release rules
- Unit, Robolectric, and Android 14 instrumentation tests
