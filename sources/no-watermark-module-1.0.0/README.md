# Video downloads without watermark — source 1.0.0

Module ID: `dev.moduled.no_watermark`. This is a standalone TModules module by
**TModuled contributors**, not an official MargyT release. It changes the URL
selection used by TikTok's native **Share → Save video** action. TikTok itself
downloads and saves the file.

## Build and tests

Requirements: JDK 17, Android SDK Platform 35, Build Tools with D8, and Gradle
8.11.1 (the included wrapper downloads it if needed). Set `ANDROID_HOME` to the
SDK directory.

```sh
./gradlew --no-daemon --max-workers=1 \
  :no-watermark-module:test :no-watermark-module:packageModule
```

The package is written to
`no-watermark-module/build/outputs/module-package/no-watermark-module.zip`.
To inspect the adapter against a local TikTok APK without installing or running
it on a device:

```sh
./gradlew --no-daemon --max-workers=1 \
  :no-watermark-module:verifyHostApk \
  -PdownloadHostApk=/path/to/tiktok.apk
```

This directory includes the module sources and tests, Module API 1, core
validators, Gradle wrapper and package-build scripts needed to reproduce the
module. `source-files.json` records SHA-256 hashes for the published source
files. The project is licensed under GNU AGPL v3. MargyT's author, project and
support links are retained in the module's factory config and its module docs.

## Compatibility and limits

The adapter is pinned to TikTok 48.0.4 (`versionCode=2024800040`). It prefers
TikTok's clean download URL, falls back to its playback URL when configured,
and otherwise leaves the native selection unchanged. Photos, AI labels and
download permissions are not modified. It does not remove marks embedded into
the video itself. JVM tests and static APK inspection do not establish ART hook
or download behavior on a device; saved files still need device verification.

The implementation independently re-creates a source-selection approach
studied in MargyT by narezany. MargyT classes are not included in the module
DEX. Refer to `no-watermark-module/src/main/module/default-config.txt` and the
module documentation for attribution and details.
