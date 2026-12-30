# Lite redesign — reading the three references

Scope: **lite only.** Standard/mihon/glass keep their current look. Nothing here
is implemented outside `android/app/src/lite/` except two null-safe adapter
binds that no-op on the other flavors.

---

## 1. What the references actually say

### Reference A — red frame, black cards
- Canvas is pure black; the red is *outside* the app, i.e. the phone is an object
  on a red field. Cards are the only surfaces.
- Cards: flat fill, ~16dp radius, **no stroke, no shadow**, comfortable padding,
  visible gaps between them.
- Type: a **transitional serif** carries content ("Mon, 6th", "21", the CTA),
  **monospace** carries chrome (status bar time, weekday numbering is tabular).
- Numerals align in **two right-hand columns**: bright value, muted secondary
  ("22 | 12"). This tabular alignment is the most "designed" thing on screen.
- **Red marks state, not decoration**: Saturday/Sunday rows go red. Everything
  else is white/grey.
- One full-width card is a single centred action.
- Bottom nav is an **icon card**: two glyphs inside one rounded surface.

### Reference B — telemetry panels
- Hairline grid paper behind everything; mostly one flat colour (cream, or
  oxblood) with black or pink ink.
- Monospace uppercase with ` / `, ` :: `, ` | ` framing: `BMS / HUAC :: ORBITAL-07`.
- Data rows are `LABEL` → dotted leader → `63 %`, plus a small checkbox per row.
- Boxed tables with two-line headers (`SENSOR SEC` over `A: Sensor`).
- Dot-matrix glyphs used as illustration (star/asterisk, cloud, barcode).
- Status is a sentence in caps with middots: `SELF-TEST · SENSORS CALIBRATED`.

### Reference C — Nothing health
- #0A0A0A canvas, #1A1A1A cards at ~20dp radius, generous inner padding.
- Headline mixes **bold and light at the same size** ("Morning **Slava!**" then
  grey "Today You Need"), which is a type trick, not a size trick.
- The hero number is **dot-matrix (Doto) at display size** — 9,834 — with a tiny
  grey label under it.
- One orange chip (the date) is the only saturated thing on the screen.
- Charts are **thin vertical bars**, no axes, no gridlines.
- Nav: icon-only, one rounded capsule in the middle, small labels.

### The shared grammar
1. Black/near-black canvas, flat cards, no elevation.
2. Violent type-scale contrast: 56–90sp numerals against 9–10sp tracked caps.
3. Dot-matrix for numerals/illustration; serif for content; mono for telemetry.
4. **One** accent colour, used to encode state (weekend, alarm, unread).
5. Right-aligned tabular columns for any numeric metadata.
6. Telemetry framing (`/`, `::`, `·`, `[READ]`) instead of prose labels.

---

## 2. How that maps onto lite

| Reference idea | MangaFlow lite equivalent |
|---|---|
| Serif content voice | Library titles, chapter titles |
| Mono chrome | Section meta, timestamps, source names, status tokens |
| Doto numerals | Reading percent, chapter count, page counters |
| Cards (ref A/C) | Library rows (done), future: continue-reading, downloads |
| Dense hairline table (ref B) | Chapter list (done: rows stay dividers) |
| Red = state | Unread dot, `[NEW]`, failed downloads (never decorative red) |
| `[READ]` / `[NEW]` tokens | Chapter status column (done) |
| Two tabular right columns | Percent over timestamp (done) |
| Icon card nav | Existing nav dock (labels already mono caps) |

Deliberate split: **library = cards** (browsing, low density, one item at a
time), **chapters = table** (high density, you scan 200 rows). Mixing both keeps
screens distinguishable instead of "cards everywhere".

---

## 3. Implemented in this pass (lite only)

- `values/type.xml` — dot-matrix styles `Text.MangaFlow.Dot`, `.Dot.Display`,
  `.Dot.Token`. Doto (already bundled) is the machine voice: screen titles, hero
  numerals, page counters, state tokens. It has one weight and no italic, so it
  is never centred, never synthetically bold, and never below ~10sp. Serif
  (`Text.MangaFlow.Serif`) stays the content voice; Space Mono stays the
  telemetry voice.
- `drawable/bg_row_card.xml` — flat `surface` fill, 16dp radius, ripple mask.
- `item_library_list.xml` — rewritten: gutter wrapper so cards read as separate
  objects in a ListView, source name as the card's micro caps top slot, serif
  title, mono meta, right column = Doto percent over a mono caps timestamp, 2dp
  progress line.
- `item_chapter.xml` — rewritten: serif title, mono telemetry meta, unread pill
  on the right, unread dot shrunk to 5dp and kept red.
- `view_details_header.xml` — chapter heading is now a mono caps label over a
  Doto count (`applyLiteChapterHeading`), so the section reads
  `CHAPTERS / 123` instead of one bold sentence.
- `state` token — red **dot-matrix** text for `NEW`, faint for `READ`. No fill:
  the reference draws status as red dot glyphs on black.
- Dot-matrix applied across lite: screen titles (`screenTitle`, caps), stats
  values (8 cards, 30sp), reader page counter (`12 / 180`), details chapter
  count, chapter state tokens, and every caps section label via
  `Text.MangaFlow.Label`.
- `Ascii.kt` — `box()` and `line()` helpers, plain ASCII only (Space Mono and
  Doto lack box-drawing glyphs).
- `GridPaperDrawable.kt` — dot grid at an 8dp pitch, drawn not tiled.
- Empty states (library / history / downloads) — dot grid behind a boxed ASCII
  readout, replacing the centred prose.
- `MainAdapters.kt`, `DetailsActivity.kt` — null-safe binds for all of the above;
  `MainActivity.kt` — `applyLiteEmptyStates()` after the wraps are bound.

Verified: `assembleLiteDebug` and `assembleStandardDebug` BUILD SUCCESSFUL.
Ids and resources confirmed inside the APK (`sourceLabel`, `chapterCount`,
`pctText`, `state`, `font/doto` bound to `screenTitle`). Not device-verified.

---

## 4. Next passes (in order of visual payoff)

1. **Home/shelf hero** — reference C's composition: greeting line with bold+light
   mix, Doto count of titles, thin vertical bar chart of the last 7 days of
   reading (data already in `LibraryStore` reading log).
2. **Section overlines as telemetry** — `LIBRARY / 24 :: UPDATED 4H AGO` instead of
   the current plain app name, using the existing reading log timestamps.
3. **Downloads row** — split card: dark left with title, solid colour block right
   carrying size/percent (the `G 117` swatch analogue).
4. **Dot-matrix icon set** — a handful of vector glyphs (book, download, signal)
   to replace the flat white icons in nav and rows.
5. **Reader chrome** — mono page counter `PAGE 12 / 180`, `[FIT WIDTH]` tokens.
6. **Filter pills** — segmented `ALL | LIVE | ...` styling for the library filter
   and sort sheets.

Skipped on purpose: a grid-paper bitmap texture (the drawn dot grid covers it)
and anything requiring a device to judge (proportions, optical alignment).
