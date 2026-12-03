# Unlimited Hashtags 1.0.0 — source snapshot

Official repository author: **TModuled contributors**.

This standalone snapshot contains the module, its tests, the current Module API,
core validators, Gradle wrapper and packaging scripts from the local
[TikTok Moduled project](https://github.com/RubCut/TIkTok-Moduled).
The copied files are listed with SHA-256 hashes in `source-files.json`.
Root build files and this README are publication adapters. No APK, manager,
runtime, personal configuration or build output is distributed here.

## Build and verify

Use JDK 17, Android SDK Platform 35 and Android Build Tools providing D8.
Set `ANDROID_HOME` to the SDK directory.

```sh
./gradlew :unlimited-hashtags-module:test :module-api:test :core:test \
  :unlimited-hashtags-module:packageModule
./gradlew :unlimited-hashtags-module:verifyHostApk \
  -PhashtagsHostApk=/path/to/tiktok.apk
```

The package is written to
`unlimited-hashtags-module/build/outputs/module-package/unlimited-hashtags-module.zip`.
The repository retains the exact ZIP tested by the user; rebuilding can change ZIP
timestamps and its archive hash. Compare the manifest, config and DEX bytes inside
the archives. Published version directories are immutable.

## Verification and scope

The module disables `studio_publish_limit_hashtag_switch` through boolean reader
hooks. It does not change caption length limits or server validation. The flag
and its editor/publish consumers were statically checked in TikTok 48.0.4
(`2024800040`). The requesting user subsequently confirmed that the module works
on their device. Android version and the exact manual test sequence were not
provided; successful posting under every server policy is not claimed.

The original copied module guide describes the earlier pre-device-test state.
Current publication evidence is in
[`docs/unlimited-hashtags-verification.md`](../../docs/unlimited-hashtags-verification.md).

## Attribution and license

The upstream project is licensed under [GNU AGPL v3](LICENSE).
The hashtag flag approach was researched in MargyT by **narezany**, commit
`c07936c617c41e37873fe5003a699c98ee3996bc`. Hooks and lifecycle are independently
implemented against the TModules Module API; no MargyT classes are packaged.
This is not an official MargyT release.

- MargyT: <https://git.narez.xyz/narezany/MargyT>
- Author: <https://t.me/narezany>
- Support: <https://boosty.to/ega_link>

The researched MargyT sources include GPL-3.0 and `ADDITIONAL-TERMS.md`;
the copied module guide retains that provenance and attribution.
