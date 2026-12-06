# Feed modules — source snapshot

This standalone snapshot builds **Video publication date 1.1.4** and
**Christmas garland 1.0.3**, published by TModuled contributors under
AGPL-3.0-only. It contains the module sources and JVM tests, Module API,
core validators, shared DEX discovery code, binary XML helpers, Gradle wrapper
and packaging scripts from [TikTok Moduled](https://github.com/RubCut/TIkTok-Moduled).

The copied files and their SHA-256 hashes are recorded in `source-files.json`.
The root build/settings files, the limited `patcher/build.gradle` and this README
are publication adapters. The XML helpers only support static APK verification;
this snapshot does not build an APK patcher. No APK, runtime binary, signing key,
local configuration or build output is included.

## Build and verify

Use JDK 17, Android SDK Platform 35 and Android Build Tools providing D8.
Set `ANDROID_HOME` to the SDK directory.

```sh
./gradlew :video-date-module:test :christmas-garland-module:test \
  :video-date-module:packageModule :christmas-garland-module:packageModule
./gradlew :video-date-module:verifyHostApks \
  :christmas-garland-module:verifyHostApks \
  -PvideoDateHostApks=/path/to/tiktok.apk \
  -PgarlandHostApks=/path/to/tiktok.apk
```

Packages are written to each module's `build/outputs/module-package/` directory.
The official repository retains the exact reviewed ZIP bytes under
`modules/<module-id>/<versionCode>/module.zip`. Rebuilding can change ZIP
timestamps; compare the uncompressed entries when checking reproducibility.

The standalone distribution runs the modules' JVM tests and static APK checks.
The garland's Android/Robolectric UI tests run in the full upstream project's
runtime test suite; they are not part of this standalone build.

## Behavior and evidence

- [Video publication date](docs/VIDEO_DATE_MODULE.md): the user confirmed 1.1.3
  working on TikTok 48.1.3. Version 1.1.4 changes English strings and version
  metadata only. TikTok continues to localize and format the date itself.
- [Christmas garland](docs/CHRISTMAS_GARLAND_MODULE.md): the lights appear above
  videos and photos and below TikTok's controls in the For You feed. Version
  1.0.3 translates metadata and configuration comments without changing behavior.

Static checks cover TikTok 47.9.3, 48.0.4, 48.1.2 and 48.1.3. They do not prove
compatibility with every release or successful ART hooks on a device. Detailed
publication checks and package hashes are in
[the verification record](../../docs/feed-modules-verification.md).
