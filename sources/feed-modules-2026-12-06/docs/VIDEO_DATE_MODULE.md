# Video publication date — 1.1.4

Module `dev.moduled.video_date` shows TikTok's native publication date next to the
creator's name in the For You feed (`homepage_hot`). TikTok handles the date
format, localization, separator, font, color and placement through the same
`VideoAuthorInfoVM` used when opening a video from a profile or search.

The requesting user confirmed version 1.1.3 working on TikTok 48.1.3. Version
1.1.4 (`versionCode=6`) translates the module metadata and optional diagnostic UI
into English; it preserves the date mechanism from 1.1.3. The date itself keeps
TikTok's selected language and formatting.

## Install or update

1. Import `video-date-module-1.1.4.zip` into TModules, or install it from the
   official repository.
2. Enable the module, apply changes and fully restart TikTok.
3. Open the For You feed.

The module ID and existing configuration are preserved during updates.

```properties
enabled=true
diagnostics=false
```

Set `enabled=false`, apply changes and restart TikTok to disable the module.
To enable the optional report, set `diagnostics=true`, apply changes and restart.
Tap **Date report 1.1.4**, then **Copy**. Diagnostics default to off, including
when the setting is absent from an older configuration.

Requires `com.zhiliaoapp.musically` with a supported TModules runtime and a working
ART hook backend. TikTok's restrictions for stories, scheduled posts, paid
content and other special content still apply. Ads and videos without a valid
publication timestamp are excluded. Existing nonempty metadata is preserved.

## Implementation

At startup the module resolves the unique typed method
`VideoAuthorInfoVM.paramSync2StateAccept(State, VideoItemParams): State`, excluding
static, synthetic and bridge methods. It validates `mEventType`, `getAweme`,
`getCreateTime` and `isAd`, then installs the hook without a full APK scan.

On the first callback it validates the concrete state class. Its constructor
`(String, int, int, Pair, String)` creates a detached sentinel with distinct
values. The sentinel's `toString()` verifies all five parameter labels and roles;
reflection then maps those values to fields without depending on obfuscated
names or declaration order. Successful validation is cached for the process.
A contract mismatch leaves the host result unchanged.

If the startup contract is unavailable or ambiguous, background DEX discovery
validates the renderer, recommendation predicate, state constructor and field
roles. This discovery also finds the optional UI observer. It does not install
a second renderer hook when the startup hook is already active.

The renderer's after callback handles recommendations with an empty date. It
copies `VideoItemParams`, changes only the copy's event to `personal_homepage`,
and invokes the same native renderer to obtain the profile date. A new feed
state combines this `postTimeText` with the four other original feed fields.
The original parameters and state remain unchanged. The module does not edit
captions or format dates itself.

A thread-local guard prevents recursive repair. Exceptions preserve the original
result. Unloading disables retained callbacks even if the backend cannot remove
a hook, and cancels APK discovery. Version 1.1.3 removed the startup delay found
in 1.1.2-diagnostic: installing a hook after a video was already bound did not
refresh that video automatically.

With diagnostics enabled, a separate after hook observes TikTok's native
`postTimeText` binding. Discovery checks its `setText`, `setShadowLayer` and
`setTuxFont` calls and the author's `TuxTextView` field. The observer records
counters, errors, string lengths and the latest date view's visibility and size.
It never changes callback arguments, results, text or visibility. Its absence
does not disable the renderer hook.

The latest view may belong to a preloaded video. Its visibility alone cannot
establish what is visible on the current video. Reports contain no video text,
creator names or account identifiers, retain at most 48 records in memory and
are copied only on request. The button uses Activity lifecycle callbacks and
is removed on unload. Early runtime initialization uses the supplied Application
directly because `getApplicationContext()` may still be null in `attachBaseContext`.
Host runtime logs are separate from the manager application's local logs.

## Verification

Use JDK 17, Android SDK Platform 35 and Android Build Tools providing D8:

```sh
./gradlew :video-date-module:test :video-date-module:packageModule \
  :video-date-module:verifyHostApks \
  -PvideoDateHostApks=/absolute/path/tiktok.apk,/absolute/path/another-tiktok.apk
```

The 22 JVM tests cover target discovery across base/split APKs, ambiguity and
missing targets, startup installation before APK reads, the first video,
renamed/reordered state fields, bridge exclusion, configuration, item copying,
date-only merging, recursion, exceptions and unload. Static acceptance compares
the startup contract against DEX discovery on each APK:

| TikTok | State / date field | UI callback / view field | Static result |
| --- | --- | --- | --- |
| 47.9.3 | `X.08T4.LLJJJ` | `X.08d4.invoke` / `LLLIIIL` | PASS |
| 48.0.4 | `X.08JN.LLJJJ` | `X.08VO.invoke` / `LLLIIIL` | PASS |
| 48.1.2 | `X.06cw.LLJJJ` | `X.06nM.invoke` / `LLJLL` | PASS |
| 48.1.3 | `X.06dE.LLJJJ` | `X.06ne.invoke` / `LLJLL` | PASS |

These checks do not establish compatibility with every 47.x or 48.x release.
The requesting user's confirmation covers version 1.1.3 on TikTok 48.1.3;
version 1.1.4 changes English strings and version metadata only.

An earlier standalone ARM64 Android 16 `app_process` probe of 1.1.1 printed PASS
for hooking, reflective reentry, state merging, ad exclusion and unload, then
timed out (exit 124). The 1.1.3 probe timed out after 150 seconds without output.
Its result remains inconclusive; it is not recorded as a successful ART test.

The build writes `video-date-module/build/outputs/module-package/video-date-module.zip`.
The versioned delivery copy is `video-date-module-1.1.4.zip` in the same directory.
