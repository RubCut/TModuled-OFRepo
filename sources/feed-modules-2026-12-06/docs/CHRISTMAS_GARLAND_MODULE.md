# Christmas garland — 1.0.3

Module `dev.moduled.christmas_garland` adds colored Christmas lights on a green
wire at the top of TikTok's For You feed. Layer order is **video or photo →
garland → TikTok controls**. Version 1.0.3 (`versionCode=4`) translates the module
name, description and configuration comments into English, preserving 1.0.2's
behavior.

## Install or update

Import `christmas-garland-module-1.0.3.zip` into TModules, or install it from the
official repository. Enable it, apply changes and fully restart TikTok. Existing
module IDs and working configurations are preserved when updating.

```properties
enabled=true
```

Set `enabled=false`, apply changes and restart TikTok to disable the module.

## Behavior and layers

- Both `VideoItemParams.getEventType()` and `VideoViewCell.getEventType()` must
  equal `homepage_hot`.
- For video posts, the decoration is attached to the video player's container.
  TikTok's text and controls retain their higher layer. Both nested video
  surfaces and a shared `SurfaceView` behind feed cells are supported.
- If the media layer is not ready, a one-time layout listener waits for it.
  Rebinding, recycling and unloading remove the listener.
- For photo posts, the module resolves the unique carousel using its
  `getOnFYP()` / `setOnFYP(boolean)` / `getEnterFrom()` API. It inserts the garland
  immediately after the carousel and before the other children of its
  `ConstraintLayout` or `FrameLayout`. Photo counters, buttons and navigation
  stay above the lights. The lights do not scroll with individual photos.
- The decoration is not clickable or focusable and is excluded from
  accessibility navigation. Taps and swipes reach the video or carousel.
  There is no animation loop, network access, image download or screen polling.
- Rebinding removes the previous decoration. `unBind`, `onDestroyView` and
  unloading remove decorations and deferred listeners. Live streams and
  unrecognized media structures without a verified layer are skipped.
- Missing or ambiguous signatures prevent installation. Partial installation
  failure disables callbacks and removes hooks already installed.

The ordinary `VideoViewCell` bind `(Aweme, int, boolean)` updates components
through `AssemReusedContainer` directly, bypassing the older
`(int, VideoItemParams)` path. Version 1.0.2 added a hook for that ordinary bind
and reads the current `VideoItemParams` from the unique field of that type in
`VideoBaseCell`. Both methods and the field are resolved by signature.

Photo posts use a separate layer because `EmptyFeedPlayerView` returns null for
the video container. The photo carousel fallback introduced in 1.0.1 is retained.
Resource IDs and obfuscated names from the table below are analysis results,
not constants in the module.

## Verification

Use JDK 17, SDK Platform 35 and Android Build Tools providing D8:

```sh
./gradlew :christmas-garland-module:test :christmas-garland-module:packageModule
./gradlew :runtime:testDebugUnitTest --tests 'dev.moduled.garland.*'
./gradlew :christmas-garland-module:verifyHostApks \
  -PgarlandHostApks=/path/to/tiktok.apk,/path/to/another.apk
```

The runtime test command applies to the full TikTok Moduled project. A standalone
source distribution can rebuild the ZIP and run module JVM tests and static
APK verification without building the runtime.

| TikTok | Item bind | Media bind | Player getter | Photo carousel | Photo XML | Static result |
| --- | --- | --- | --- | --- | --- | --- |
| 47.9.3 | `LLLLZLLIL` | `LLZZ` | `hF1` | `X.0CFU` | `res/b/e3k.xml` | PASS |
| 48.0.4 | `LLILL` | `LLJJ` | `pC0` | `X.0D5y` | `res/b/e1s.xml` | PASS |
| 48.1.2 | `LLILLL` | `LLJJI` | `tC0` | `X.0EWX` | `res/b/e2b.xml` | PASS |
| 48.1.3 | `LLILLL` | `LLJJI` | `rC0` | `X.0EWe` | `res/b/e2b.xml` | PASS |

Static verification checks the ordinary bind's calls and current item field,
confirms the real cell calls that method and video/photo cells do not override
it, checks photo lifecycle super calls, and parses the real binary XML to verify
that controls follow the carousel.

JVM tests cover signature uniqueness. Robolectric tests cover excluded feeds,
cell reuse, delayed players, shared surfaces, touch handling, unload, host
exceptions and partial backend failure. Regression tests bind video and photo
posts without calling the older bind, check event filtering and prevent duplicate
decorations when both hooks run. Photo tests cover absent players, delayed
carousels, feed changes, rebinding, RTL, screen sizes, swipes and counter taps.
Native graphics tests compare pixels to verify that lights cover the media and
the photo counter and native controls cover the lights.

Version 1.0.2 passed 33 tests with no failures, errors or skips, static acceptance
on the four APKs above, and the manager's real archive validator. These results
do not establish successful ART hooks in a running TikTok feed. Version 1.0.3
changes English strings and version metadata only.

Test previews, rather than live TikTok screenshots, are written to
`runtime/build/reports/christmas-garland/preview.png` and `photo-preview.png`.

## Diagnostics

The module writes a limited number of messages to the TikTok process's runtime
log, which is separate from the manager application's local log:

- `Christmas garland 1.0.3: hooksInstalled=4`: both bind hooks and two lifecycle
  hooks were installed.
- `bind callback; source=mediaBind` or `source=itemBind`: first callback from
  each source, with the cell and item events.
- `waiting for media layout`: the recommendation passed the filter, but its
  container is not ready.
- `homepage_hot; video < garland < native UI` or `photo < garland < native UI`:
  the decoration was attached.
- `firstDraw; media=video` or `media=photo`: the first draw, with container size
  and `isShown()`. This does not prove that another layer cannot cover it.

Messages are emitted once per process, per bind source, or per media type as
appropriate. Device acceptance should check For You videos and photos, swipes,
Following, search and profiles, returning to For You, and working controls.

The build writes
`christmas-garland-module/build/outputs/module-package/christmas-garland-module.zip`.
The versioned delivery copy is `christmas-garland-module-1.0.3.zip` in the same directory.
