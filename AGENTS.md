# mangaflow-android

A protected copy of the MangaFlow native Android reader used to build new
versions without touching the original at `~/Documents/MangaFlow`. Kotlin +
platform Views only (no AndroidX, no Compose, no WebView) — except the
`liquid` edition, which deliberately adds Compose for the LiquidDroid glass
dock/switches.

## Layout

- `android/` — the main Gradle project. Three product flavors:
  - `standard` — the shipped app (`com.mangaflow.app`).
  - `mihon` — experimental Mihon extension hosting (`com.mangaflow.app.mihon`).
  - `lite` — barebones AMOLED Nothing-style build (`com.mangaflow.app.lite`).
- `liquid/` — **separate** Gradle project (own toolchain: AGP 9, Kotlin/Compose
  2.4, compileSdk 37.1, minSdk 31, arm64-v8a) that reuses `../android` main
  sources and adds the LiquidDroid glass chrome (`com.mangaflow.app.liquid`,
  flavor `glass`). Build it from `liquid/`, not from `android/`.
- `android/app/libs/nyora-helper.jar` — the bundled parser engine (~960 sources).
  **Do not replace or rebuild the jar.** Talk to it through `Engine.kt`.
- `liquid/libs/nyora-helper-liquid.jar` — the stripped copy for the liquid build.

## Build & verify

Toolchain on this Mac:
```sh
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
```
JDKs: `openjdk@17` (`/opt/homebrew/opt/openjdk@17`) for `android/`;
`openjdk@27` (`/opt/homebrew/opt/openjdk@27`, default `java`) for `liquid/`
(needs Java 21+).

```sh
# main project — one flavor at a time
cd android && ./gradlew assembleStandardDebug   # or assembleLiteDebug / assembleMihonDebug
# outputs: android/app/build/outputs/apk/<flavor>/debug/

# liquid edition
cd liquid && ./gradlew assembleGlassDebug        # outputs: liquid/build/outputs/apk/glass/debug/
```

- **No emulator/device is available for automated verification.** Verification is
  compile + apksigner only. State that limitation — never claim runtime testing.
- One batched verification build per round; keep changes token-frugal.
- A previous build output (`android/build`, `liquid/build`) may exist — don't
  delete it unless asked.

## Hard constraints

- All edits stay inside `~/Desktop/github/apps/mangaflow-android`.
- Respect explicit user selections (e.g. chosen source). Never force-migrate prefs.
- `lite` and `liquid` are gated by `lite_enabled` / `liquid_enabled` /
  `mihon_enabled` resource booleans — a feature hidden in lite must check the
  flag, and every flavor must define all three flags (the liquid project reuses
  `android` sources, so add new flags there too).
- `liquid` is a separate applicationId and install; don't merge it into `android/`.
- UI language: premium, AMOLED-black, Nothing-style for lite; Apple-like motion
  (ItemEntrance, popIn, pressScale in `Motion.kt`) where it already exists.

## Architecture notes

- `App.bg` (io pool of 4), `App.ui` (main handler), `App.dl` (downloader thread).
  Engine calls are `runBlocking` and must run off the main thread, throttled per domain.
- Persistence: `Prefs`, `LibraryStore` (favorites/history/bookmarks/read sets/
  reading log, JSON export/import), `DownloadStore` + queue.
- Settings import/export format is `mangaflow-transfer` (see the JSON in the
  thread logs); lite reads the same prefs keys.
- Cover loading/caching lives in `ImageLoader.kt` / `Net.kt` (redirects handled
  manually with a 20-hop cap and blocked-host checks).
