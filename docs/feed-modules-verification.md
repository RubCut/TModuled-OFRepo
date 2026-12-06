# Video publication date and Christmas garland — publication checks

These English module packages are published with their standalone source
snapshot in [`sources/feed-modules-2026-12-06`](../sources/feed-modules-2026-12-06).
The snapshot includes module sources, JVM tests, Module API, core validators,
shared DEX discovery code, binary XML helpers and the build scripts. Copied
files are recorded in `source-files.json`; each package has `provenance.json`.
The upstream project and snapshot use the GNU AGPL version 3 license.

| Module | Version | Version code | ZIP bytes | JVM tests |
| --- | --- | --- | --- | --- |
| Video publication date | 1.1.4 | 6 | 29,537 | 22 passed |
| Christmas garland | 1.0.3 | 4 | 14,346 | 6 passed |

SHA-256 of the exact published packages:

```text
dev.moduled.video_date
b32790e936ad28d13332eb02e38beb0b75d82ed89c56a15f5a87ac2fd2101596

dev.moduled.christmas_garland
10346f8cc0024dcb4f1e5695f79d941b76075faa769cf50c274ab6a6fe572ac7
```

## Changes and device evidence

**Video publication date 1.1.4** translates the module name, description and
optional report UI into English. The date's native TikTok language, styling,
formatting and placement are preserved. The startup hook and date repair are
unchanged from 1.1.3. Diagnostics remain off by default.

The requesting user confirmed 1.1.3 working on TikTok 48.1.3. This is device
evidence for that version and host, not a claim that the new English diagnostic
buttons were tested on the phone. An earlier standalone ARM64 Android 16 probe
of 1.1.3 timed out after 150 seconds without output (exit 124); that separate
probe remains inconclusive and is not marked PASS.

**Christmas garland 1.0.3** translates the module name, description and factory
configuration comments, and updates its version log. Rendering, feed filtering,
layering and touch behavior are unchanged from 1.0.2. No new live TikTok device
acceptance run is claimed for this translation update. The earlier 1.0.2 record
reports 33 JVM/Robolectric tests; the six module JVM tests were rerun for 1.0.3.

Module IDs are unchanged, version codes increase, and updates preserve working
configuration. Both packages target `com.zhiliaoapp.musically`, use Module API 1
and require a supported runtime and functioning ART hook backend.

## Completed local checks

- Both modules' JVM tests passed with no failures, errors or skips in the
  upstream checkout and again in the standalone source snapshot.
- Every uncompressed ZIP entry matches the standalone rebuild, including
  `classes.dex`, `module.json` and `default-config.txt`.
- Both packages passed the application's real archive, manifest, DEX and
  configuration validators.
- Both static APK verifiers passed on TikTok 47.9.3, 48.0.4, 48.1.2 and 48.1.3.
  These checks verify native targets and call paths; they do not establish
  successful ART hooks on every listed version.
- The official repository's 66 Python tests and 12 Node/browser tests passed,
  with the real Chromium browser required and no skipped tests.
- Catalog refresh retained the approved external module and produced eight
  entries. The application's real catalog and descriptor validators accepted
  both new entries, their manifests and their archive hashes.

Build instructions, behavior and limitations are documented in the snapshot's
[date guide](../sources/feed-modules-2026-12-06/docs/VIDEO_DATE_MODULE.md) and
[garland guide](../sources/feed-modules-2026-12-06/docs/CHRISTMAS_GARLAND_MODULE.md).
