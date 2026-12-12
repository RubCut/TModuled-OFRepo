# No-watermark module 1.1.2 — publication checks

The exact package confirmed by the requesting user is published as
`modules/dev.moduled.no_watermark/4/module.zip`. Its standalone source snapshot is
[`sources/no-watermark-module-1.1.2`](../sources/no-watermark-module-1.1.2).
The snapshot includes the module, tests, shared DEX discovery code, Module API,
core validators and build scripts. `source-files.json` records copied file hashes;
the version directory contains `provenance.json`. License: AGPL-3.0-only.

| Module | Version | Version code | SHA-256 of the published ZIP |
| --- | --- | --- | --- |
| Video downloads without watermark | 1.1.2 | 4 | `33d1c6757b612151aa5127d41bcfc2afeaf0bd98dd3ec01446223d16f078358e` |

## Behavior

The source order for TikTok's native Share → Save video action is clean download
URL, playback URL, H.264 playback URL, then the native source. Version 1.1.2 fixes
the H.264 step when an existing `getPlayAddr()` returns unusable data or throws.
It also reports actual clean-source selection once per session without logging
signed URLs. Native selector replacements update the cache key and local stamp
flag. The module ID is preserved; the version code increases from the published 1.

There are no checks of TikTok version numbers or adapter metadata. Native
selectors are found from their code and field roles. A functioning hook backend,
compatible host structures and a usable clean source are required. Missing clean
sources retain TikTok's native behavior. Photo posts, AI labels and marks embedded
in video frames are unchanged.

## Evidence

- On December 12, 2026, the requesting user confirmed working downloads without
  a watermark on TikTok 48.1.4 using this package. The Android version and a
  detailed manual scenario matrix were not provided.
- All 28 module JVM tests passed, including H.264 fallback, source priority,
  disabled fallback, cache replacement, diagnostics, structural discovery,
  lifecycle and production archive/manifest/DEX/config validation.
- Static host discovery passed on TikTok 48.0.4 (`2024800040`, selector `X.18KI`)
  and 48.1.3 (`2024801030`, selector `X.19zb`). These checks inspect APK code and
  do not establish live ART hook behavior on those hosts.
- The independent source snapshot was rebuilt and tested before publication;
  every uncompressed package entry matches the original ZIP. The original ZIP
  is retained unchanged because rebuilding may change ZIP timestamps and hashes.
- All 68 repository Python tests and 12 Node/browser tests passed, with Chromium
  required and no skipped tests. Catalog refresh retained the approved external
  module and produced eight entries, including no-watermark 1.1.2.

The assistant did not run this update on a connected phone. The device result
above is the user's confirmation. Other save paths, clean-source availability,
disable/restart behavior and future TikTok implementations need their own checks.

The [module guide](../sources/no-watermark-module-1.1.2/docs/NO_WATERMARK_MODULE.md)
describes configuration, native selector discovery and MargyT attribution.
