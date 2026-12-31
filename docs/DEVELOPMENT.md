# MangaFlow — developer notes

The root [README](../README.md) is the user-facing tour. This file keeps the
maintainer details: edition flags, project layout, architecture notes, and the
local build environment.

## Edition flags

`standard`, `lite`, and `mihon` are product flavors of `android/`. `liquid`
(`com.mangaflow.app.liquid`, flavor `glass`) is a separate Gradle project that
reuses the `android/app/src/main` sources and adds Compose-based LiquidDroid
glass chrome.

| Flag | Gates |
|---|---|
| `lite_enabled` | Lite-only features |
| `mihon_enabled` | Mihon extension hosting |
| `liquid_enabled` | Liquid-only features |

Every flavor defines all three booleans. A feature hidden in `lite` must check
the flag, and new flags must be added to both projects.

## Layout

```text
android/          main Gradle project (standard, lite, mihon flavors)
  app/src/main/   shared Kotlin sources (77 files, ~20.6k lines)
  app/src/lite/   lite-only resources (AMOLED theme)
  app/libs/       nyora-helper.jar
liquid/           separate Gradle project (AGP 9, Kotlin 2.4, compileSdk 37.1)
  src/glass/      glass resources + Compose chrome
  libs/           nyora-helper-liquid.jar
  vendor/         vendored LiquidDroid / Glasmio maven artifacts
```

## Architecture notes

- **Engine** — the manga source parsing engine ships as bundled jars
  (`android/app/libs/nyora-helper.jar`, ~960 sources; stripped copy at
  `liquid/libs/nyora-helper-liquid.jar`). The app talks to it only through
  `Engine.kt`. Do not rebuild or replace the jar.
- **Motion** — all animation lives in `Motion.kt` (spring, `ItemEntrance`,
  `popIn`, `pressScale`, blur). A single `MOTION_ENABLED` flag, driven by prefs
  and system "remove animations", kills every animation including reveal
  transitions.
- **Glass** — `RenderEffect` blur (API 31+), quantised to 0.5dp per frame,
  skipped when motion is off.
- **Resources** — `lite` and `glass` resource trees are copies of shared
  screens, so they can drift if a change is made to only one.

## Build environment (this machine)

Toolchain:

```sh
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
```

`android/` builds with **JDK 17** (`/opt/homebrew/opt/openjdk@17`); `liquid/`
needs **JDK 21+** (`/opt/homebrew/opt/openjdk@27`, default `java`).

```sh
# main project — one flavor at a time
cd android && ./gradlew assembleStandardDebug   # or assembleLiteDebug / assembleMihonDebug
# outputs: android/app/build/outputs/apk/<flavor>/debug/

# liquid edition
cd liquid && ./gradlew assembleGlassDebug       # outputs: liquid/build/outputs/apk/glass/debug/
```

## Verification

Verified by **compiling and `apksigner`** only. There is no emulator or device
in the automated loop, so nothing here claims runtime testing. One batched
verification build per round.

## Design docs

- `PLAN.md` — motion overhaul audit: call-site counts, per-surface gaps, constraints.
- `DESIGN-lite.md` — breakdown of the visual references behind the lite edition.
- `AGENTS.md` — working notes for agents editing this repo.
