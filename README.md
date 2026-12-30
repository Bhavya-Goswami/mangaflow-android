# MangaFlow for Android

A native Android manga reader written in Kotlin with **platform Views only** —
no AndroidX, no Compose, no WebView in the core app. Four editions are built
from one codebase, each with its own package id.

## Editions

| Edition | Package | What it is |
|---|---|---|
| `standard` | `com.mangaflow.app` | The full app. Library, browse, reader, downloads, settings. |
| `lite` | `com.mangaflow.app.lite` | Barebones AMOLED build: Browse/Search, Library/History, Downloads, source list. Nothing-style black + red theme. |
| `mihon` | `com.mangaflow.app.mihon` | Experimental Mihon extension hosting. |
| `liquid` (`glass`) | `com.mangaflow.app.liquid` | Separate Gradle project in `liquid/`. Reuses the Android core sources, adds Compose-based LiquidDroid glass dock and switches. minSdk 31, arm64-v8a. |

`lite` is gated by `lite_enabled` resource booleans, `mihon` by `mihon_enabled`,
`liquid` by `liquid_enabled`. Every flavor defines all three.

## Screenshots

### Standard — `com.mangaflow.app`

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/standard/library.jpg" width="220" alt="Standard edition library"><br><sub>Library</sub></td>
    <td align="center"><img src="docs/screenshots/standard/browse.jpg" width="220" alt="Standard edition browse"><br><sub>Browse</sub></td>
    <td align="center"><img src="docs/screenshots/standard/history.jpg" width="220" alt="Standard edition history"><br><sub>History</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/standard/downloads.jpg" width="220" alt="Standard edition downloads"><br><sub>Downloads</sub></td>
    <td align="center"><img src="docs/screenshots/standard/settings.jpg" width="220" alt="Standard edition settings"><br><sub>Settings</sub></td>
    <td align="center"><img src="docs/screenshots/standard/title-detail.jpg" width="220" alt="Standard edition title detail"><br><sub>Title detail</sub></td>
  </tr>
</table>

### Lite — `com.mangaflow.app.lite`

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/lite/library.jpg" width="220" alt="Lite edition library"><br><sub>Library</sub></td>
    <td align="center"><img src="docs/screenshots/lite/browse.jpg" width="220" alt="Lite edition browse"><br><sub>Browse</sub></td>
    <td align="center"><img src="docs/screenshots/lite/history.jpg" width="220" alt="Lite edition history"><br><sub>History</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/lite/downloads.jpg" width="220" alt="Lite edition downloads empty state"><br><sub>Downloads</sub></td>
    <td align="center"><img src="docs/screenshots/lite/settings.jpg" width="220" alt="Lite edition settings"><br><sub>Settings</sub></td>
    <td align="center"><img src="docs/screenshots/lite/title-detail.jpg" width="220" alt="Lite edition title detail"><br><sub>Title detail</sub></td>
  </tr>
</table>

### Liquid — `com.mangaflow.app.liquid`

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/liquid/library.jpg" width="220" alt="Liquid edition library"><br><sub>Library</sub></td>
    <td align="center"><img src="docs/screenshots/liquid/browse.jpg" width="220" alt="Liquid edition browse"><br><sub>Browse</sub></td>
    <td align="center"><img src="docs/screenshots/liquid/history.jpg" width="220" alt="Liquid edition history"><br><sub>History</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/liquid/downloads.jpg" width="220" alt="Liquid edition downloads"><br><sub>Downloads</sub></td>
    <td align="center"><img src="docs/screenshots/liquid/download-queue.jpg" width="220" alt="Liquid edition download queue"><br><sub>Download queue</sub></td>
    <td align="center"><img src="docs/screenshots/liquid/settings.jpg" width="220" alt="Liquid edition settings with Liquid Glass controls"><br><sub>Settings</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/liquid/title-detail.jpg" width="220" alt="Liquid edition title detail"><br><sub>Title detail</sub></td>
    <td></td>
    <td></td>
  </tr>
</table>

## What's inside

- **Reader** — paged and strip reading, zoom, chapter transitions, reading stats.
- **Library** — favourites, history, bookmarks, read sets, reading log, JSON export/import (`mangaflow-transfer` format).
- **Downloads** — queue + store, offline reading.
- **Sources** — Mihon-compatible source store and migration.
- **Covers** — own loader with a 20-hop redirect cap and blocked-host list.
- **Motion** — all animation lives in `Motion.kt` (spring, `ItemEntrance`, `popIn`, `pressScale`, blur). A single `MOTION_ENABLED` flag, driven by prefs and system "remove animations", kills every animation including reveal transitions.
- **Glass** — `RenderEffect` blur (API 31+), quantised to 0.5dp per frame, skipped when motion is off.

The manga source parsing engine ships as a bundled jar (`.libs/nyora-helper.jar`,
~960 sources). The app talks to it only through `Engine.kt`. Do not rebuild it.

## Build

Toolchain on this machine:

```sh
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
```

`android/` builds with **JDK 17**; `liquid/` needs **JDK 21+** (Java 27 is installed).

```sh
# main project, one flavor at a time
cd android
./gradlew assembleStandardDebug    # or assembleLiteDebug / assembleMihonDebug
# -> android/app/build/outputs/apk/<flavor>/debug/

# liquid edition — separate project
cd liquid
./gradlew assembleGlassDebug
# -> liquid/build/outputs/apk/glass/debug/
```

Signed release builds read `android/keystore.properties` (see
`keystore.properties.example`). Keystores and `keystore.properties` are gitignored.

## Verification

This repo is verified by **compiling and `apksigner`** only. There is no emulator
or device in the automated loop, so nothing here claims runtime testing.

## Layout

```
android/          main Gradle project (standard, lite, mihon flavors)
  app/src/main/   shared Kotlin sources (77 files, ~20.6k lines)
  app/src/lite/   lite-only resources (AMOLED theme)
  app/libs/       nyora-helper.jar
liquid/           separate Gradle project (AGP 9, Kotlin 2.4, compileSdk 37.1)
  src/glass/      glass resources + Compose chrome
  libs/           nyora-helper-liquid.jar
  vendor/         vendored LiquidDroid / Glasmio maven artifacts
```

## Design docs

- `PLAN.md` — motion overhaul audit: call-site counts, per-surface gaps, constraints.
- `DESIGN-lite.md` — breakdown of the visual references behind the lite edition.
- `AGENTS.md` — working notes for agents editing this repo.

## Known limitations

- No unit tests yet. The pure-logic parts (`Prefs`, `LibraryStore`, export/import,
  download queue) are the obvious first targets.
- `lite` and `glass` resource trees are copies of shared screens, so they can
  drift if a change is made to only one.
- ~54 MB of the repo is vendored binaries (parser jars, LiquidDroid AARs) kept
  in-tree so the build is reproducible without a private artifact host.
