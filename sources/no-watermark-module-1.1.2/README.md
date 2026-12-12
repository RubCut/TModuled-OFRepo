# Video downloads without watermark 1.1.2 — source snapshot

Official repository author: **TModuled contributors**.

This standalone snapshot contains the module, its JVM tests, shared DEX discovery
code, Module API, core validators, Gradle wrapper and packaging scripts from the
local [TikTok Moduled project](https://github.com/RubCut/TIkTok-Moduled).
Copied files and their SHA-256 hashes are listed in `source-files.json`.
Root build files and this README adapt the build for independent distribution.

## Build and verify

Use JDK 17, Android SDK Platform 35 and Android Build Tools providing D8.
Set `ANDROID_HOME` to the SDK directory.

```sh
./gradlew :no-watermark-module:test :no-watermark-module:packageModule
./gradlew :no-watermark-module:verifyHostApk \
  -PdownloadHostApk=/path/to/tiktok.apk
```

The package is written to
`no-watermark-module/build/outputs/module-package/no-watermark-module.zip`.
The repository publishes the exact ZIP tested by the requesting user. Rebuilding
can change ZIP timestamps and its archive hash; compare all uncompressed entries.
Published version directories are immutable.

## Behavior and verification

Version 1.1.2 also tries `getPlayAddrH264()` when an existing `getPlayAddr()`
returns an unusable source or throws. Source priority is clean download, playback,
H.264, then TikTok's native source. Selectors are discovered from code and field
roles, without checks of TikTok version numbers or adapter metadata.

The requesting user confirmed working downloads without a watermark on TikTok
48.1.4 on December 12, 2026. Static discovery was checked separately on 48.0.4
and 48.1.3. These checks do not establish compatibility with every future host
implementation. The module needs a functioning hook backend and a usable clean
source; it does not erase marks embedded in video frames or change photo posts.

See the [module guide](docs/NO_WATERMARK_MODULE.md) and the
[publication checks](../../docs/no-watermark-verification.md).

## Attribution and license

The upstream project is licensed under [GNU AGPL v3](LICENSE).
The source selection approach was researched in MargyT by **narezany**, commit
`c07936c617c41e37873fe5003a699c98ee3996bc`. Hooks, structural discovery, cache
handling and lifecycle are implemented for the TModules Module API. No MargyT
classes are packaged in the DEX.

- MargyT: <https://git.narez.xyz/narezany/MargyT>
- Author: <https://t.me/narezany>
- Support: <https://boosty.to/ega_link>

The researched MargyT sources include GPL-3.0 and `ADDITIONAL-TERMS.md`;
the module guide retains the provenance and attribution.
