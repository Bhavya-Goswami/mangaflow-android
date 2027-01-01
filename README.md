<p align="center">
  <img src="assets/readme/hero.webp" width="100%" alt="MangaFlow — a native Android manga reader in three editions: Standard, Lite, and Liquid">
</p>

MangaFlow is a native Android manga reader: build a library from about 960
sources, read downloaded chapters offline, and pick the edition that fits how
you want your phone to feel. The core app is written in Kotlin with platform
Views only — no AndroidX, no Compose, no WebView.

## Editions

| Edition | Package | What it is |
|---|---|---|
| **Standard** | `com.mangaflow.app` | The full app. Library, browse, reader, downloads, settings. |
| **Lite** | `com.mangaflow.app.lite` | Barebones AMOLED build: browse and search, library and history, downloads, source list. Nothing-style black and red. |
| **Liquid** | `com.mangaflow.app.liquid` | Glass edition in its own Gradle project. Reuses the core sources and adds a Compose-based LiquidDroid glass dock and switches. Android 12+, arm64-v8a. |
| **Mihon** | `com.mangaflow.app.mihon` | Experimental Mihon extension hosting. |

## Screenshots

Real screens from the three installable editions.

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
- **Sources** — Mihon-compatible source store and migration, backed by a bundled parser engine with about 960 sources.
- **Covers** — own loader with a 20-hop redirect cap and a blocked-host list.
- **Motion** — spring transitions, staggered entrances, and press feedback, all switched off by one preference or the system "remove animations" setting.
- **Glass** — real `RenderEffect` blur on Android 12+, skipped when motion is off.

## Build

You need the Android SDK, **JDK 17** for `android/`, and **JDK 21+** for
`liquid/` (it is a separate Gradle project).

```sh
# main project — one flavor at a time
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

## Known limitations

- No unit tests yet. The pure-logic parts (`Prefs`, `LibraryStore`,
  export/import, download queue) are the obvious first targets.
- `lite` and `glass` resource trees are copies of shared screens, so they can
  drift if a change is made to only one.
- ~54 MB of the repo is vendored binaries (parser jars, LiquidDroid AARs) kept
  in-tree so the build is reproducible without a private artifact host.
- Verified by compiling and `apksigner` only — there is no automated emulator
  or device run.

## For developers

Edition flags, project layout, architecture notes, and the local toolchain live
in [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).

## License

MIT — see [LICENSE](LICENSE).
