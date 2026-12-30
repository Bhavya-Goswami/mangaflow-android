# MangaFlow — Motion overhaul + clean-install plan

Status: proposed. No code changed yet.
Scope: `android/` (standard, mihon, lite) and `liquid/` (glass, which mirrors lite res).
Verification available: compile + `apksigner` only — **no device/emulator**, so every
visual claim below must be checked by you on hardware.

---

## 0. Ground truth (what the code actually allows)

These constraints shape the whole plan:

- **No AndroidX anywhere.** Lists are `BaseAdapter` + `ListView`/`GridView`
  (`MainAdapters.kt`), not `RecyclerView`. So:
  - no `ItemAnimator`, no `DiffUtil` move/change animations;
  - no Material motion helpers, no `Transition`/`TransitionManager` from androidx;
  - shared-element `ActivityOptions` is platform-only and unreliable here → use
    `makeScaleUpAnimation`/`makeClipRevealAnimation` at most, or nothing.
- **All motion lives in `Motion.kt`** (379 lines): `DECELERATE`, `SPRING`,
  `ItemEntrance`, `fadeIn`, `enterUp`, `popIn`, `slideXTo`, `slideYTo`,
  `pressScale`, `animateVisible`, `blurTo`/`clearBlur`.
- **`MOTION_ENABLED`** (set from prefs + system "remove animations") is the global
  kill switch. Everything must honour it, including XML-declared animation.
- **`lite` and `glass` resource trees are byte-identical copies** for the screens
  they override. Any res change must be applied to both or they drift.
- Blur (`RenderEffect`) is API 31+, quantized to 0.5dp per frame, and already
  skipped when motion is off.

---

## 1. Audit — what animates today, and the gaps

Call-site counts (whole app): `pressScale` 71, `animateVisible` 28,
`ItemEntrance` 14, `popIn` 8, `enterUp` 7, `fadeIn` 6, `blurTo` 3,
`withBlurBehind` 38.

| Surface | Today | Gap |
|---|---|---|
| Main / tabs | `select()` crossfades outgoing panel (120ms) + `enterUp` incoming | incoming has no axis cue (only fade), nav pill spring is separate from panel timing, no scroll-position restore animation |
| Main / nav | `slideXTo`/`slideYTo` on the pill (300ms, overshoot 1.05) | icon/label recolor is instant — no link to the sliding pill |
| Library grid/list | `ItemEntrance` stagger (12ms/row, cap 120ms, 240ms) | adapter swap on filter/sort rebuilds with no change animation; no empty-state transition |
| Browse rows | `ItemEntrance` | no expand/collapse motion for the preview panel |
| Details | header parallax + `blurTo` (non-lite), chapter `ItemEntrance`, `animateVisible` on blocks | no entrance choreography (everything pops at once), no selection-bar slide, no action-pill state morph (favorite→filled) |
| Reader | chrome toggle (alpha + 0.3×height translate, 220ms) | **no page-turn transition at all** — `showPage()` sets `pageView.alpha = 1f` directly; no chapter-change crossfade; zoom settle is instant |
| Reader settings | dialog window scale 0.92→1 | rows are static; the 4 sliders have no value-change feedback |
| Settings | `pressScale` ×3, one `enterUp` | sections and rows never animate in; no accordion open/close motion for sub-panels |
| Updates / Queue / Source / Storage / Mihon | `ItemEntrance`, `animateVisible`, `pressScale` | row removal/download-complete transition missing; count badges snap |
| Dialogs/sheets | `Animation.MangaFlow.Dialog` window anim, 38 `withBlurBehind` | no scrim fade, no slide-up for bottom-anchored sheets |
| Skeleton | own `ValueAnimator` shimmer | crossfade skeleton→content is a hard swap |

**Concrete defects (not taste, actual bugs):**

1. `android:animateLayoutChanges="true"` in `activity_main.xml:160` and
   `view_browse_tab.xml:14` installs a `LayoutTransition` from XML — it animates
   even when `MOTION_ENABLED` is false, i.e. **reduce-motion is not respected**.
2. Durations are scattered literals: `220` ×6, `300` ×3, `240` ×3, `120` ×3,
   `280/200/160/110` ×1 each. Nothing ties them into a rhythm.
3. Exits use `DECELERATE` in some places (`animateVisible` out is a bare 160ms
   `.alpha(0)`) and accelerate in others (window anims) — inconsistent on the
   most visible transition (leaving a screen).
4. `popIn` uses overshoot 1.15 on cards → measurable bounce on large surfaces;
   acceptable on a 48dp chip, wrong on a 380dp header.
5. Blur is applied per row in `ItemEntrance.apply` reset path; on a fast scroll of
   a grid this is 35 `clearBlur()` sites' worth of churn. Needs a per-frame budget
   rule (below).

---

## 2. Motion language (tokens to introduce in Phase 0)

### Two dialects, one token file

The `lite`/`glass` editions are explicitly Nothing-style, and the Nothing design
system specifies its motion precisely: **150–250ms for micro interactions,
300–400ms for transitions, `cubic-bezier(0.25, 0.1, 0.25, 1)`, no spring/bounce,
prefer opacity over position — "elements fade, don't slide"**, plus no parallax
and no gratuitous animation. The standard/mihon builds keep the existing
Apple-ish spring idiom.

| | lite / glass | standard / mihon |
|---|---|---|
| easing in | `PathInterpolator(0.25, 0.1, 0.25, 1)` | `DECELERATE(1.6)` |
| easing out | same curve, quicker | `ACCELERATE(1.4)` |
| overshoot | **never** | `SPRING(1.15)` chips only |
| travel | **0dp — fade only** | 10dp rows / 18dp blocks |
| blur | **never** | imagery only, API 31+ |
| parallax | off (already gated) | on where it exists |
| skeleton shimmer | fade the skeleton out, then fade content in | shimmer (existing) |

So Phase 0's token table gains a dialect switch, and every phase below is
specified once with the lite variant where it differs.

### Duration scale

| Token | Value | Used for |
|---|---|---|
| `micro` | 110ms | press shrink |
| `quick` | 160ms | exits, fades, chrome hide |
| `base` | 220ms | chrome show, selections, tab crossfade |
| `enter` | 280ms | blocks, cards, headers |
| `settle` | 200ms | spring return |
| `stagger` | 12ms × index, cap 96ms | list rows (standard only; lite fades the container) |
| `travelRow` | 10dp | row rise (standard only) |
| `travelBlock` | 18dp | block rise (standard only) |

Rules:
- Exit is always faster than enter (≈0.7×) and always accelerate.
- One axis per transition. Tab switch = X axis; content reveal = Y axis; dialog =
  scale+fade. Never two axes at once. **Lite: opacity only, no axis.**
- Blur only on imagery (covers, page loads), never on text rows, never during a
  scroll fling. Max radius 8dp; hard cap 24dp already exists. **Lite: never.**
- Anything above 320ms is a bug unless it's a deliberate hero moment.
- Nothing-style restraint: motion answers an action; it never plays on its own
  to decorate a screen. No hover scale, no looping shimmer in lite.

### Lite design deviations this audit also found (decisions, not auto-fixes)

The Nothing system forbids blur, skeleton screens, and card radii above 16px.
Lite currently has all three. Listed here so they are decided, not forgotten:

| Finding | Lite today | Nothing spec |
|---|---|---|
| Dialog/window blur | `withBlurBehind` used in lite flows | no blur |
| Loading placeholder | `SkeletonView` shimmer | `[LOADING...]` text, no skeleton |
| Panel/card radius | `bg_panel` 20dp, `bg_dialog` 28dp, `bg_list_card` hairline rows | ≤16dp cards |
| Divider usage | hairline rows in lists | allowed only in data-dense lists |

Changing these is restyling, not motion, so it stays out of Phase 0–6 unless you
ask for it.

---

## 3. Phases

Each phase ends with a build (`assembleLiteDebug`, plus `assembleStandardDebug`
when shared code changes) and a one-line "what to look at on device".

### Phase 0 — foundation (no visible change except reduce-motion fixes)
- New `MotionTokens.kt`: the table above as `const`/vals; `Motion.kt` re-pointed
  at it, no behaviour change at default durations.
- Remove both `animateLayoutChanges="true"` XML flags; install a
  `LayoutTransition` instead, created only when `MOTION_ENABLED`, with
  `APPEARING`/`DISAPPEARING`/`CHANGE_APPEARING`/`CHANGE_DISAPPEARING` durations
  from tokens.
- Audit: every `ValueAnimator`/`animate()` call site gated on `MOTION_ENABLED`
  (SkeletonView, ReadingCharts, ReaderActivity, MainActivity, SettingsActivity
  each have 1–5 references — verify none is unguarded).
- Acceptance: reduce-motion ON ⇒ zero animation app-wide, including tab panels
  and browse tab layout changes.

### Phase 1 — lists and data changes
- `ItemEntrance`: cap stagger at 96ms, expose `reset()` already; add
  `applyChange(view, kind)` for row-state changes (read → unread, download
  progress) using `micro` + color/tint crossfade.
- Adapter swaps (filter/sort/category): instead of instant `notifyDataSetChanged`,
  fade the list container out → swap → stagger in, only when the dataset actually
  changed (guard on content hash to avoid replaying on every rebind).
- Empty states: `animateVisible` on the empty block + the list container (they
  currently just appear).
- Skeleton → content: crossfade (`alpha` on skeleton, stagger on rows) instead of
  the current hard swap.
- Acceptance: filter/sort/category change reads as a transition, scroll stays at
  60fps, no row re-entrance on plain scroll.

### Phase 2 — navigation
- Tab switch: incoming panel enters on X (from the direction of the nav item) +
  fade; outgoing exits on X opposite, `quick`. Crossfade stays for same-axis
  cases. Duration derived from tokens.
- Nav pill: drive icon/label tint with a short `Micro` color animation so the pill
  and the ink move together (today ink snaps).
- Nav rail (sw840dp): mirror of the above on Y.
- Back: keep system back anim (Phase 6 tunes it).

### Phase 3 — Details
- Choreographed entrance: cover `popIn` (small overshoot) → title/meta `enterUp`
  staggered by 40ms → action row `enterUp` → chapter list stagger. Today all of
  these fire at once.
- Header parallax: keep blurred-scrim behaviour; gate the parallax to
  non-lite (already) and to `MOTION_ENABLED` (verify).
- Action pills: state morph on favorite toggle — `micro` scale pulse + tint
  crossfade, no layout change.
- Selection bar: slide up from bottom + fade, `base`; dismiss `quick`.
- Chapter row: read-state transition `micro`; download badge pulse on completion.

### Phase 4 — Reader (biggest visible win)
- Page turn: crossfade 120ms between pages (paged mode) with no layout reflow;
  webtoon strip keeps instant scroll (no motion, by design).
- Chapter change: fade out current pages `quick` → progress → fade in `base`.
- Chrome: keep pattern, retune to `base`; add auto-hide on page turn (opt-in
  pref already exists? if not, no new pref — keep behaviour).
- Zoom: settle animation to fit on double-tap (`base`, DECELERATE).
- Seekbar: thumb press feedback (scale 1→1.15) — pairs with the new lite thumb.
- Acceptance: reading 10 pages has no dropped frame; chrome never overlaps the
  new-token padding.

### Phase 5 — Settings and sheets
- Section entrance: `enterUp` staggered per section on first build only
  (not on every `buildLiteSettings()` rebuild).
- Accordion panels: animate height (`ValueAnimator` on `layoutParams.height`)
  with `base` in / `quick` out, gated.
- Switches: track/thumb already drawable-based — add a 120ms thumb slide only if
  the stock `Switch` doesn't already animate (verify on device; likely it does,
  in which case leave it).
- Sliders: value label crossfade on change (`micro`).
- Sheets (bottom-anchored): slide up `base` + scrim fade; dialog keeps scale+fade.

### Phase 6 — window transitions
- Activity open/close: current standard set (slide 4%p + scale 0.98) is heavy;
  retune to a single-axis 2%p translate + fade, `enter`/`quick`.
- Lite: same grammar, existing `lite_open_*`/`lite_close_*` retuned to tokens.
- Dialog: keep 0.92→1 scale, add scrim fade in the same window anim.
- Back gesture (predictive back, API 33+): out of scope unless requested — it
  needs manifest opt-in and changes activity lifecycle handling.

### Phase 7 — performance pass
- Frame budget: no `RenderEffect` allocation during scroll (already quantized);
  add a "no blur within 250ms of a fling" guard.
- Overdraw: `bg` painted on root + child = double black; measure and drop one.
- Cold-start: motion must never delay first frame (all entrances start after
  layout, none block `onCreate`).
- Acceptance: `dumpsys gfxinfo` jank count on a device (you'd have to run this).

---

## 4. Clean install: stop shipping the previous library

### What actually happens now (verified)

1. `App.onCreate` (`App.kt:46-66`): if `lite_enabled` and
   `!SettingsTransfer.hasAutoImported(...)` → `SettingsTransfer.importFromStandard(this)`.
2. `SettingsTransfer.importFromStandard` (`SettingsTransfer.kt:117`) calls the
   **standard** app's content provider (`com.mangaflow.app.settings`,
   signature-permissioned).
3. `SettingsProvider.call` returns `SettingsTransfer.snapshotJson` which is
   `{format, version, prefs, library}` — **the entire library** (§63-74).
4. `applySnapshotJson` applies prefs **and** calls
   `App.library.importJson(...)` (`SettingsTransfer.kt:97-102`).
5. `LibraryStore.importJson` (`LibraryStore.kt:621`) backs up the current data to
   `pre_import_backup` and then **replaces** favorites, history, bookmarks,
   reading log and read-chapters with the snapshot's.

So: a same-signature *update* keeps data (normal). A **fresh install** (uninstall
first, or a build signed differently, or a second flavor) pulls your full
standard-app library in on first launch. That's the "comes with my previous
library" effect.

Note: if the provider can't be reached, `importBundledDefaults` seeds
`lite-defaults.json` — that file contains **prefs only**, no library, so it is not
the cause.

### Options

| | Behaviour | Cost |
|---|---|---|
| **A** | Lite never auto-imports the library: automatic first-launch import carries **prefs only**; library stays manual (Settings → Import) | smallest change, one flag on the snapshot call, keeps the sync feature for settings |
| **B** | No automatic import at all; first launch starts from bundled defaults, everything else manual | most predictable, loses "lite matches my setup on first run" |
| **C** | Keep as-is, add a one-time prompt ("Import library from MangaFlow?") | most UI work, best honesty, still requires a dialog + prefs state |

Recommendation: **A**. It keeps the useful part (source, reader mode, theme) and
removes the surprising part (your whole library appearing). Implementation is a
`library: Boolean = true` parameter through `snapshotJson`/`applySnapshotJson` +
one call-site change in `App.kt`, plus a new boolean in `settings_sync` so an
already-imported install isn't re-imported with the old behaviour.

Deliberately **not** doing: wiping the library on versionCode change. That would
destroy user data on a normal update — never.

---

## 5. Risks / non-goals

- No AndroidX ⇒ no `ItemAnimator`/`TransitionManager`; all list motion is manual
  and must be written per adapter.
- `lite` and `glass` share res by copy — every layout/drawable tweak is two edits.
- No device ⇒ nothing here can be signed off by me. Each phase needs your eyes.
- Non-goals: predictive back, Compose motion, ViewPager-style pager physics,
  haptics expansion (already 17 sites).

## 6. Order and verification

```
P0 → build lite + standard → reduce-motion smoke test (device)
P1 → build lite            → library filter/sort + scroll (device)
P2 → build lite            → tab switching (device)
P3 → build lite + standard → details open + favorite + chapter list (device)
P4 → build lite            → read 10 pages, change chapter (device)
P5 → build lite            → settings open + accordion + slider (device)
P6 → build lite + glass    → open/close screens, dialog (device)
P7 → build all three       → gfxinfo (device)
```

Commands (from `AGENTS.md` / `t3.json`):

```sh
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
cd android && JAVA_HOME=/opt/homebrew/opt/openjdk@17 ./gradlew assembleLiteDebug   # + assembleStandardDebug
```

Glass currently cannot be fully built on this machine: Gradle 9.6 fails to
compile its build scripts under JDK 27 (major version 71) and JDK 21 is not
installed. Resource-only validation works:
`cd liquid && JAVA_HOME=/opt/homebrew/opt/openjdk@17 ./gradlew processGlassDebugResources`.

## 7. Open decision

Phase 4 (library) needs one answer before implementation: **A**, **B**, or **C**
above. Everything else in this plan is independent of that choice.

---

## 8. Progress log

- **2026-12-30 · decision**: fresh-install library behaviour = **A** (settings
  only, library manual). Start order = P0 + P4.
- **2026-12-30 · P0 partial**: `MotionTokens` (durations) + `ACCELERATE` easing
  added to `Motion.kt`; `animateVisible` exit now uses tokens + accelerate.
  `animateLayoutChanges` removed from `activity_main.xml` (navDock) and
  `view_browse_tab.xml` (searchDeck); new `View.applyMotionLayoutTransition()`
  installs the same transition in code, gated on `MOTION_ENABLED`.
- **2026-12-30 · library (A)**: `SettingsTransfer.snapshotJson(context,
  includeLibrary)`; provider arg `ARG_PREFS_ONLY`; `importFromStandard(context,
  includeLibrary)`; `App.onCreate` now auto-imports **prefs only**. Manual
  Settings → import still transfers the library.
- **2026-12-30 · P4 partial**: reader page changes are now an opacity-only
  crossfade (`ReaderActivity.swapPage`) — old page fades out (`QUICK`), bitmap
  swaps, new page fades in (`BASE`). Generation-guarded; no `withEndAction`
  (a cancel would strand the view at alpha 0). Blur removed from page loads.
- **Not done yet**: P1 lists/adapter change animation, P2 tab axis + ink tint,
  P3 details choreography, P4 chapter-change + chrome retune, P5 settings
  entrance/accordion, P6 window transition retune, P7 perf pass. Lite dialect
  (`PathInterpolator(0.25,0.1,0.25,1)`, fade-only) is specified but not yet
  wired into the primitives.

### 2026-12-30 · round 2 (implemented)

- **Lite dialect wired**: `LITE_MOTION` (set from `lite_enabled` in
  `App.onCreate`), `EASE_LITE = PathInterpolator(0.25, 0.1, 0.25, 1)`,
  dialect-aware `EASE_IN` / `EASE_OUT`. In lite every primitive now fades in
  place: `enterUp` travel 0, `popIn` scale 1, `ItemEntrance` no travel/scale,
  `fadeIn` no blur, nav pill no overshoot, `pressScale` release no spring.
  Standard/mihon behaviour is unchanged except token-driven timings.
- **Token coverage**: all durations in `Motion.kt` now come from
  `MotionTokens` (no literals left in the primitives).
- **P6 window transitions**: lite/glass `lite_open_*`/`lite_close_*` are now
  alpha-only (220/150/200/150ms); `lite_dialog_*` scale 0.96 + fade, no bounce.
  Standard `slide_in_right/left` cut from 4%p + 0.98 scale to a single-axis
  2.5%p at 260ms; `slide_out_*` are translate-only at 180ms (no fade → no black
  flash). Applied to `android` and mirrored to `liquid/src/glass`.
- **Verified**: `assembleLiteDebug`, `assembleStandardDebug`, `assembleMihonDebug`
  all BUILD SUCCESSFUL. Glass resources re-link clean
  (`processGlassDebugResources --rerun-tasks`) and the packaged `lite_open_enter`
  is alpha-only.
- **Still deferred, with reasons**: P1 adapter change animation and P3/P5
  choreography (settings rows, details entrance) are load-bearing layout work
  that cannot be judged without a device — animating them blind risks stuck
  alphas and replayed entrances on every rebind, which is worse than no motion.
  P4 chapter-change + chrome retune is the next safe slice. P7 needs a device
  for `gfxinfo`.
- **Known deviation**: lite dialogs still use `withBlurBehind` (Nothing forbids
  blur). Removing it is a one-line gate in `Ui.kt` once you confirm you want
  plain fade dialogs.

### 2026-12-30 · round 3 (Details page, P3 slice)

- **Staged header entrance** (`animateHeaderEntrance`, fires once on first bind):
  cover row → favorite/read/download (40/100/160ms) → About card (220ms) →
  chapters heading (280ms). Lite fades each block in place; standard rises.
  Replaces the old actions-only `popIn` trio.
- **Cover**: lite/glass now use `bg_cover_frame` (transparent + hairline stroke,
  16dp) instead of the filled `bg_cover`, and drop the 12dp elevation shadow —
  flat on AMOLED black, matching lite's other covers. Standard keeps its
  elevation (its bg_cover/bg_cover_frame are theme-matched there).
- **Synopsis expand**: height now animates between measured endpoints (220ms
  expand / 160ms collapse, `EASE_IN`), retarget-safe on spam-toggle, restores
  `WRAP_CONTENT` at the end. Chevron retuned to the same motion tokens/curve.
- **Progress line**: tweens to its value (sweep-in on first bind, slide on mark
  read/unread), cancel-and-retarget, gated by `MOTION_ENABLED`.
- **Favorite feedback**: lite now dips the heart icon alpha 1→0.35→1 instead of
  the standard 1.25× scale + spring pulse, per the fade-only dialect.
- **IDs added** (`coverRow`, `chapterHeadingRow`) in main, lite and glass
  `view_details_header.xml`, verified present in the built APK.
- **Verified**: lite + standard BUILD SUCCESSFUL; glass resources link clean.
  Still no device, so the entrance pacing, cover frame, and synopsis height
  need your eyes on hardware.
