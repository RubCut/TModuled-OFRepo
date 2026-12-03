# Unlimited Hashtags 1.0.0 publication

- Module ID: `dev.moduled.unlimited_hashtags`.
- Official repository author: **TModuled contributors**.
- ZIP: `modules/dev.moduled.unlimited_hashtags/1/module.zip`.
- SHA-256: `04abddaf4626ca5167e3f06928eb045d491f41769f02976c399fb91e12cca8e9`.
- Source snapshot: `sources/unlimited-hashtags-1.0.0/`.
- Manifest name and description are in English, as requested.

The archive is the exact English-metadata build supplied to the requesting user.
The user confirmed that it works on their device before publication.
Their Android version, precise TikTok version on that device and
individual input/draft/posting steps were not supplied. TikTok 48.0.4
(`2024800040`) was separately checked by static inspection of the local APK;
this is not a claim that every Android or TikTok version was tested.

## Behavior and limits

Only the exact boolean experiment key `studio_publish_limit_hashtag_switch`
is forced to `false`. Numeric limits, other settings, caption contents and account
data are not changed or logged. The general caption length limit and TikTok's
server validation remain in effect. Server acceptance of arbitrary numbers of
hashtags is not guaranteed.

The module follows the MargyT flag approach by narezany, with independently
implemented Module API hooks, structural reader discovery, rollback and unload
handling. MargyT commit and author/support links remain in the module config and
source documentation. The upstream project license is included in the snapshot.

## Checks

The original build passed all 17 module tests and current production validators
for ZIP, manifest, configuration and DEX, including extracted-file DEX validation.
Static inspection of all 60 DEX files in the local TikTok 48.0.4 APK found the
flag gate `bmj.e.LIZLLL()`, its call to the hooked reader `ms4.m`, and consumers in
the caption editing and publishing paths.

The standalone publication snapshot passed 17 module tests, 20 Module API tests
and 119 core tests, without failures or skips. All three ZIP entries from this
fresh build match the shipped archive byte for byte. All 79 copied source-file
hashes were verified. The original tested ZIP is retained unchanged.

Repository checks passed 58 Python tests and 7 Node/browser tests, with the real
browser required. The generated descriptor and web listing contain the requested
English module metadata and author `TModuled contributors`.
GitHub Pages must finish deployment before the module appears in the public catalog.
