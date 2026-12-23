# Adaptive Card Layouts

> _Design philosophy for rendering Lovelace cards across the dashboard,
> launcher widgets, and Wear widgets — preserving as much of the
> Home Assistant reference design as the canvas allows._

## The problem

The rc-converter encodes one composition per card type. That composition
was authored against Home Assistant's reference dimensions: tile at
180×43, gauge at ~160×160, entities at 320×N. When the same composition
has to render at a host-determined canvas — a 1×1 launcher cell, a
200×60 Wear chip — the runtime either clips, scales, or (as the current
`Fixed`-mode placeholder does) drops down to centred text.

The text fallback is the path of least resistance. It's also the wrong
default. A gauge stripped to text is indistinguishable from a sensor; a
tile loses the icon-state pairing that makes it tappable; a lock loses
the locked/unlocked pictogram that reads at arm's length. Users can
read the number, but not what kind of thing they're looking at.

The screenshot that motivated this document — a `sensor.living_room`
gauge rendering as `21.4 °C` text in every Fixed-mode cell — is the
failure mode in concentrate.

## Two modes

A card is recorded in exactly one of two modes (`CardSizeMode`):

- **`Wrap`** — the template decides what to show; the document's
  intrinsic size flows back to the host. Used by the in-app dashboard.
  Matches the HA reference rendering. _Authoritative._

- **`Fixed`** — the host fixes the canvas; the document adapts at
  playback by switching between recorded layout tiers. Used by the
  launcher widget and the Wear widgets. Adaptation is encoded
  via `RemoteStateLayout` keyed off
  `RemoteFloatContext.componentWidth()` / `componentHeight()`, so the
  user resizing a widget swaps tiers without re-encoding the document.

Wrap is the design we'd ship if every surface had an infinite canvas.
Fixed is a controlled degradation of that design — never a different
design.

## Principles

The short, reviewable list every design follows is
[design-principles.md](../design/design-principles.md); this section is
the card-ladder reasoning behind it.

### 1. Identity before density

The first thing a card communicates is _what kind of thing it is_.
The gauge **is** its dial. The tile **is** its icon + state-colour
pairing. The lock **is** its locked/unlocked pictogram. Strip the
density (range labels, names, severity captions) before stripping the
shape that announces what kind of card you're looking at. Text-only is
the last fallback, never the first compact tier.

### 2. Reflow before remove

When space tightens, the first move is to reorient — move elements
sideways, switch axes, tighten padding. Not to delete them. A gauge
that can't fit `dial-on-top + text-below` in a square cell can fit
`dial-on-left + text-on-right` in a wide-thin one. Same data, repacked.

Removal only kicks in when reflow is exhausted: there is no axis on
which both elements fit, even at minimum size.

### 3. Aspect-aware breakpoints

A 200×60 cell and a 144×144 cell both pass "≥ 140 dp wide" but ask for
totally different layouts. The first wants a horizontal row; the
second wants a column or square. Break on width **and** height (or
their ratio), not just width.

The rule this serves is principle 1 of
[design-principles.md](../design/design-principles.md): content follows
area, arrangement follows aspect. Halve the height and double the width
and the card shows the same content, in a row.

The `RemoteSizeBreakpoint` helper today reads only `componentWidth()`.
A 2D variant is a prerequisite before any worked-example ladder below
can do its job.

### 4. Compact ≠ stripped

A compact tier is a _redesigned_ layout, not a subset. The compact
tile, the mini-arc gauge, the icon-only lock chip — each is a
deliberate compact form, designed to look intentional at its size.
Reviewers should look at the smallest tier and feel "yes, that's how
this card looks tiny", not "that's the broken version".

### 5. Tiers describe what fits, not size labels

Don't think _small / medium / large_. Think:

- **Minimum viable identity** — smallest pill that still says what
  _kind_ of card this is. Usually icon-only or shape-only.
- **Identity + value** — adds the live state to identity.
- **Compact info** — adds the name. Most launcher widgets land here.
- **Full** — HA reference. Wrap mode.

Each card declares its own ladder; three rungs is typical, five for
heavyweight cards (gauge, entities, weather-forecast).

### 6. The matrix reference shape matches the content layout

Every card has a _natural launcher shape_ — the cells the card wants
to occupy when it has no further constraint. That shape is the
**base** of the matrix preview and the geometry the converter's
`Full` tier targets. Phone launcher widgets install at **1×1**, independently
of this reference shape, and resize upward through the converter's tiers.
One shared provider serves every card and imposes no maximum resize dimensions;
the launcher owns the available grid and reports the actual capture size. The
setup preview samples up to 4×4 cells. A one-cell entities or glance card shows
the first entity's icon and current state, then reveals list content on resize.
Wear sizing follows its own host contract.

It is **not** the wrap-mode dimensions. Wrap mode is the _expanded_
form — a stack-of-elements layout pinned to a wide dashboard slot.
A gauge's natural launcher shape is a horizontal pill (arc + text
side-by-side, ~`2×1`), not a vertical-stack square (`2×2`). A tile's
launcher shape is a row (`2×1`), not a column. Picking `baseGridSize`
to match the wrap-mode aspect ratio shoves the card into a layout
nobody asked for and makes the matrix's `−1` / `+1` neighbours look
wrong.

Rule of thumb: pick the `baseGridSize` that matches the card's
**Reflowed** tier — the layout it adopts when the launcher gives it a
typical pinned-card-shaped slot. That's also what the matrix's
"middle" cell shows, and what the `±1` neighbours bracket.

### 7. Earn the canvas — enrich upward, don't only degrade downward

The ladder is **bidirectional**. The principles above describe what to
_drop_ as the cell shrinks; this one describes what to _add_ as it
grows. A bigger widget must show **more** — more data, a larger key
element, finer chrome — never the same content floating in a pool of
empty space.

The failure mode is concrete and visible in the matrix today: `tile`,
`entity`, `button`, `entities`, and `weather-forecast` all render their
largest preview cell as the base layout pinned to the top-left with the
bottom 50–70 % of the cell blank. The card degrades gracefully but does
not _enrich_ — the user paid for a `4×2` and got a `2×1`'s worth of
information.

`Full` (= wrap = the HA reference) is **not** the ceiling. When the cell
is bigger than the natural shape, a card should reach for an **Expanded**
tier above `Full`: promote P4/P5 data that the compact tiers dropped
(a sensor's history sparkline, a tile's last-changed line, a button's
state value under the name), scale the key element to the available
room (a gauge dial that grows with the cell), or center the content so
the whitespace is balanced rather than dumped at the bottom. The
cheapest correct version of "earn the canvas" is **centering**; the
better version is **promoting the next data priority**. (Note the
alpha010 caveat in Known gaps: centring must be done _inside_ each tier
composable — `fillMaxSize` + self-centre — not via a wrapper's
`contentAlignment`, which is a no-op for `fillMaxWidth` children.)

### 8. No dead space

Every tier is responsible for the **whole cell** it is handed, not just
the rectangle its content naturally occupies. A composed layout either
fills the cell (key element scales, list grows more rows/cells) or
centers within it (so the margin is symmetric). A single row of content
glued to the top edge with a blank cell beneath it is a bug, not a
tier — it reads as "the card broke", which is exactly the reaction
Principle 4 (_compact ≠ stripped_) warns against, at the opposite end of
the size range.

This is the upward-size twin of "defaulting to text": text-at-the-top of
an empty cell is the large-canvas version of the same laziness.

## The degradation ladder (recipe)

Per card, declare an ordered list of layout variants from
most-detail to least-detail. At playback the runtime picks the
highest tier whose minimum dimensions fit the canvas:

0. **Expanded** — _bigger_ than the HA reference. Promotes a P4/P5
   field the `Full` tier doesn't show (history row, last-changed,
   secondary value) and/or scales the key element to the cell. Only
   reached on cells larger than the natural shape; see Principle 7.
1. **Full** — HA reference. Same as wrap mode.
2. **Reflowed** — same elements, repacked. Often a column-to-row
   swap. The cell where the user's screenshot lost its gauge belongs
   here.
3. **Identity + value** — drop the name; keep icon/dial + state.
4. **Identity** — icon/dial only. Colour, shape, badge convey the
   state.
5. **Value** — text chip. Last resort.

A card doesn't have to populate every rung — `entities` skips the
identity-only tier (it's a list card; the rows _are_ the identity);
a `tile` may have no Expanded tier and instead just **center** its
`Full` content on a large cell. The ladder is per-card, not a fixed
cascade. But every card must have an answer for both ends: a legible
identity at the smallest cell (Principle 1) **and** a filled or
centered layout at the largest (Principles 7–8).

> **alpha010 reality check.** Runtime tier selection currently fires on
> a _single_ breakpoint per card (#224) — nested ladders collapse to
> tier 0 at playback. So "Expanded / Full / Reflowed / …" is the design
> target, not something a converter can encode as 4 live rungs today.
> In practice each card picks the **one** transition that buys the most
> (e.g. gauge: Wide↔Stacked; entities: dense↔expanded list) and uses _centering_
> rather than a distinct tier to satisfy Principle 8 at the large end,
> which costs no extra breakpoint. Revisit when a true multi-rung /
> aspect gate lands.

## Worked examples

### tile

| Tier | Min size | Layout |
|------|----------|--------|
| 1. Full | 180 × 40 | icon · name · state — HA reference |
| 2. Reflowed wide-thin | 80 × 40 | icon · state inline, no name; tinted background still carries on/off colour |
| 3. Identity chip | 56 × 56 | icon-only square, tinted by state |
| 4. Text chip | smaller | centred state |

On a Wear slot every container passes the width gate, and the small one (a ~44dp content box) is
too short for the full tile's two body lines (56dp with padding). Wear surfaces declare
`LocalFixedCanvasAxis = Height`, and the tile gates on height there instead: below 56dp it takes
`RemoteHaTileCompact` (the name a step down to `Label` over the body-sized state, tighter padding),
at or above it the full tile.

A tile's `features:` (HA's `target-temperature`, `climate-hvac-modes`, …) are the first thing it
drops. They draw under the tile on the dashboard (Wrap), each row a 42dp control under a 12dp gap,
so `naturalHeightDp` grows by 54dp a row. A launcher cell shows them only behind a single
`RemoteMinSizeGate` sized to that height (≥ 96dp wide): a roomy cell (2×2 and up) gets the full
tile with its features, anything shorter the compact tile, whose encode-time colours and unclipped
icon keep it a safe state-layout sibling. The width ladder's icon-only tier is not reachable for
such a tile (one gate per card, #224). A launcher widget, captured for its size, needs no gate
(`LauncherFeatures`): the control under the compact tile from 95 dp tall, at the end of the row from
240 dp wide, and under a hero from two rows; a 1×1 widget shows the icon chip. The arc-dial family (thermostat, humidifier, light) does the same with
a two-line compact Wide row, and the short Wide rows (gauge, alarm panel, media control) keep their
vertical padding to 2dp so both lines fit the small slot.

### entity

| Tier | Min size | Layout |
|------|----------|--------|
| 1. Full | 180 × 40 | icon · name · state row |
| 2. Reflowed two-line | 80 × 40 | icon top, state below; no name |
| 3. Identity chip | 40 × 40 | icon only |
| 4. Text chip | smaller | state |

### gauge

| Tier | Min size | Layout |
|------|----------|--------|
| 1. Full | 160 × 160 | half-arc top, value+unit centred, name + range below — HA reference |
| 2. **Reflowed wide** | 200 × 60 | mini arc on left (square ratio), value · name stacked on right. _This is the layout the screenshot was missing._ |
| 3. Reflowed compact square | 80 × 80 | arc with value floating in the centre; no name, no range |
| 4. Severity ring | 48 × 48 | coloured ring at the active severity tier (green / yellow / red); colour signals trouble even without a value |
| 5. Text chip | smaller | "21.4 °C" |

### button

| Tier | Min size | Layout |
|------|----------|--------|
| 1. Full | 180 × 80 | icon centred, name below, ripple action target |
| 2. Icon-and-name square | 56 × 80 | icon top, name below |
| 3. Icon-only | 40 × 40 | icon (tinted by state when toggleable) |
| 4. Text chip | smaller | name |

### entities

Every Fixed-mode tier is a list of whole rows (icon · name · state); the
size buys more rows or bigger rows, never a strip of glance cells. One
gate per card, on the axis the host's canvases differ along
(`LocalFixedCanvasAxis`):

| Host | Tier | Gate | Layout |
|------|------|------|--------|
| Wear (`Height`) | Small | `h < 80` | the first 2 rows, compact (18dp icon, `Label` text), no title |
| Wear (`Height`) | Large | `h ≥ 80` | title over the first 3 rows (4 without a title), `Body` text |
| Launcher (`Width`) | List | narrower than 260dp, or too short for the expanded rows | the Wrap list with dense (4dp) rows |
| Launcher (`Width`) | Expanded | `w ≥ 260` **and** `h ≥ 20 + title 28 + 36 × rows` | the same rows spread over the widget's height: 28dp icon, `BodyLarge` name, `ValueSmall` value |

- **Wear** gates on height with `RemoteSizeBreakpoint`: every slot is the
  same width. The rows in both tiers share the slot's height and centre in
  their share (`RemoteHaEntitiesFitted`), and each name ellipsises beside
  its value, so labels never run together. The old glance strip ran its
  unbounded labels into each other across the slot and dropped every row
  on the small one.
- **Launcher** gates with `RemoteMinSizeGate`, a single `min(w, h · r)`
  expression, so it is still one gate (#224). The height minimum is
  computed from the row count, so a long list keeps the dense rows until
  the widget can hold all of them expanded. A launcher capture knows its
  size, so both gates select the tier at capture time there.
- **Bindings.** Every tier's toggle rows read the live `<entity>.is_on`
  booleans, so a baked card-design template (launcher or Wear) draws each
  entity's real on/off state rather than its placeholder's. No document
  registers one twice: the two Wear tiers share one set of looks created
  outside the gate (`entityLooks`), and a launcher capture records only the
  tier its size selects. When both launcher tiers are recorded (the matrix,
  no capture size), the expanded rows take the captured entities' state
  instead (`entityLook(…, live = false)`).

(No identity-only tier — entities is a list, the rows _are_ the
identity.)

### Picture family (`picture`, `picture-entity`)

The **image is the identity at every size** — so it fills and crops the
cell (`ContentScale.Crop`, HA's `cover`) rather than letterboxing into a
band, with the name/state as a translucent bottom **scrim** rather than a
column row that steals height. Base shape ~`3×2`.

| Tier | Min width | Layout |
|------|-----------|--------|
| Wrap (dashboard) | width pinned | height follows the live width at HA's `aspect_ratio` (default 16:9; 1:1 in a `square` grid), image fill-crop + scrim |
| Beside | Wear Small (`h < 80`) | the image at the left, name over state beside it: a strip would leave the image a sliver |
| Identity | `w < 180` | image fill-crop fills the whole cell; **name dropped** — only the state badge sits over the image (a captured launcher widget keeps the name from `120 dp`) |
| Full | `w ≥ 180` | image fill-crop fills the whole cell + name + state scrim |

Implemented as a **single-threshold width-axis** `RemoteSizeBreakpoint`
in `PictureEntityCardConverter`: below the gate the converter passes
`showName = false` (state badge only), at/above it the full name+state
scrim returns. Both Fixed tiers pass `fillHeight = true` so the card
grows to the whole cell instead of the `naturalHeightDp` band. The plain
`picture` card has no entity state, so it just fills the cell in Fixed
mode (no breakpoint). Matrix: `CardPreviewMatrix_PictureEntity` (bakes a
landscape sample bitmap via an Inline `PictureImageStrategy` so the
fill-crop is visible — square/tall cells crop the sides, nothing
letterboxes).

Wrap mode has no aspect-ratio modifier to lean on, so `RemoteAspectRatioBox`
sizes the height from a `componentWidth()` expression at playback: one
captured document is 16:9 at 360 dp and at 700 dp. `aspect_ratio` accepts
HA's forms (`16:9`, `4x3`, `1.78`, and `50%` = height as a share of width);
`picture-glance` applies it to its image area, above the entity strip.

### Grid (`grid`)

Principle 1 for a container: the same cards, arranged by the frame's width.
HA's `columns` (default 3) is the **most** cells per row; each child also
declares the narrowest cell it still reads in
(`CardConverter.gridMinCellWidthDp`: button 80 dp, tile and the picture
family 140, Compact cards 120, Full cards 240), and the grid takes the
widest minimum among its children. A grid that can't give `columns` cells
that much lays out fewer, wider ones, wrapping to more rows — one per row if
even one doesn't fit. Rows are plain weighted `RemoteRow`s (no FlowLayout),
and a short last row keeps the column width.

The per-row count is a playback decision behind a **single** width gate
(`HaGridLayout.plan`): `min(columns, cards)` at or above the width those
cells need, else the count that fits a 320 dp phone. Cells read their width
from the grid (`LocalGridCellWidthPx`, `(width − gaps) ÷ perRow`) rather
than from their own weighted box. `square: true` (HA's default) makes
button-like cells (`gridSquareCell`) square and gives picture cards a 1:1
default; tiles and list cards keep their own height. Verified at playback by
`GridLayoutPlaybackTest`.

### Bulk / time-series family (`history-graph`, `statistics-graph`, `logbook`, `todo-list`, `calendar`, `markdown`)

These cards render a list/graph into widget cells. At small cells they
need an **identity tier** (the P1 essence, not the whole list); at large
cells the full list/graph fills by drawing more of the data it already
has. Base shape ~`3×2`.

| Card | Identity tier (`w < 180`) | Full (`w ≥ 180`) |
|------|---------------------------|------------------|
| history-graph | first spark + latest value | every series row |
| todo-list | **"N left"** counter + title | active/completed rows |
| calendar | next event (dot · when · summary) | full agenda |
| logbook | latest entry (icon · name · state) | full entry list |
| markdown | title + first line | full block list |

Each is a **single-threshold width-axis** `RemoteSizeBreakpoint`
(`thresholdsDp = [180]`, the shared `BULK_IDENTITY_THRESHOLD_DP`): tier 0
draws a card-specific identity composable (`RemoteHa*Identity`, shipped
beside the full composable in `rc-components`), tier 1 the full card.
Wrap mode always renders the full card (HA reference). On **Wear** these
are `SmallOnly` per `WearCardDataTier` (their P1 binds to P4/P5 data the
data-layer can't carry), so the watch only ever sees the identity tier —
which is exactly what the gate selects at the Wear cell width. Matrices:
`CardPreviewMatrix_HistoryGraph` / `_TodoList` / `_Calendar` / `_Logbook`
/ `_Markdown`.

> The full tier still tops out at the data it's given — a 2-series graph
> or a 3-item list leaves blank space in a `4×3` cell. That's the same
> "earn the canvas" gap the tile / entity / gauge cards have (see Known
> gaps); the genuine **Expanded** end ("draw more rows/series/events")
> needs a richer payload, not a layout change.

## Data priorities

The degradation ladder above says _what composition_ to draw at each
canvas size. **Data priorities** answer the orthogonal question: when
the renderer has every layout but not every field, which fields stay
on screen?

Every card's data inventory falls into five priority bands. **P1** is
what makes the card a card — drop it and the user can't tell what
they're looking at. **P5** is the first thing on the chopping block
when the canvas tightens.

| P | Field role | What dropping it costs |
|---|---|---|
| **P1** | **Identity + key value.** The visual element (icon, dial, pictogram) plus the live state that motivates the glance. | Card becomes indistinguishable from a blank chip — defeats the glance entirely. |
| **P2** | **Disambiguating name.** Entity-specific label like "Living Room" or "Front door". | Two same-type cards look identical; the user can't tell which lamp is on. |
| **P3** | **Unit + qualifying state.** The suffix that turns the number into a reading (°C, %, min), or the secondary value that gives the primary one intent — target temp, brightness level, track title. | The number is meaningless without context, or the user sees current state without the intent. |
| **P4** | **Chrome and history hints.** Range labels (0–100), last-changed timestamps, severity captions, trend arrows, dividers, status sub-text. | Card loses polish but still reads. First to drop on tight surfaces. |
| **P5** | **Bulk content.** List rows, forecast days, sparkline samples, calendar events, log entries — anything time-series or N-of-many. | Card collapses to its identity row only. List/graph cards stop _being_ list/graph cards; acceptable only if the alternative is overflow. |

The ladder rungs map onto these directly:

- **Full** carries P1 + P2 + P3 + P4 + P5.
- **Reflowed** keeps P1 + P2 + P3; P4 compresses, P5 trims.
- **Identity + value** keeps P1 + P3; P2 drops.
- **Identity** keeps P1; everything else drops.
- **Value** falls back to the textual P1 + P3 with no visual — last resort.

**Rule of thumb:** drop priorities right-to-left as the canvas
shrinks. Never drop P1 — if the canvas can't carry the identity,
switch to a smaller identity (icon-only chip) before stripping it.

The order a converter drops parts in per surface — and when a name may
go — is [card-information-hierarchy.md](card-information-hierarchy.md):
a single-entity card keeps its name down to the Wear Small container.

### Per-card data inventory

| Card | P1 (identity + key value) | P2 (name) | P3 (unit / secondary) | P4 (chrome) | P5 (bulk) |
|---|---|---|---|---|---|
| tile | tinted icon + state | name | unit | last-changed | — |
| entity | icon + state | name | unit | — | — |
| button | tinted icon | name | — | — | — |
| gauge | half-arc + value | name | unit | min/max, severity | — |
| light | tinted icon + on/off | name | brightness | colour swatch | — |
| picture-entity | image | name | state badge | overlay scrim | — |
| sensor | icon + state | name | unit | trend arrow | history sparkline |
| statistic | icon + value | name | unit, period | trend | — |
| thermostat | mode icon + current temp | room name | target temp + HVAC action | min/max range | controls strip |
| humidifier | icon + current humidity | room name | target + action | min/max range | controls strip |
| alarm-panel | shield icon + state | panel name | — | last-changed | keypad |
| media-control | art + play/pause | speaker name | track title | artist, progress | seek bar |
| bambu-spool | filament swatch + name | tray label | remaining % | material code | — |
| heading | text | — | — | — | — |
| markdown | text body | title | — | — | — |
| clock | clock face | — | timezone | — | — |
| picture | image | name (overlay) | — | — | — |
| entities | first row | title | — | dividers | additional rows |
| glance | first cell | title | unit chip | — | additional cells |
| area | name + dominant entity | area name | summary count | — | per-entity grid |
| picture-glance | image | title | — | — | entity chip strip |
| picture-elements | image | — | — | — | positioned overlays |
| entity-filter | matched count | filter label | — | — | matched rows |
| vertical / horizontal / grid stacks | first child's P1 | first child's P2 | — | — | additional children |
| weather-forecast | current icon + temp | location | unit | feels-like, humidity | forecast days |
| logbook | latest entry | title | — | timestamps | older entries |
| history-graph | spark + latest value | title | unit | y-axis labels | history series |
| statistics-graph | bar + latest value | title | unit, period | y-axis labels | stat series |
| todo-list | counter | title | — | — | item rows |
| calendar | next event icon | title | event time | venue | additional events |
| bambu-print-status | progress arc + % | printer name | layer x/y, time remaining | nozzle/bed temps | thumbnail, sub-stages |
| bambu-print-control | progress + status | printer name | action buttons | — | extended controls |
| bambu-ams | active tray colour + filament | AMS name | remaining % | tray index | per-tray rows |

### Wear data-layer reality

The wear data-layer proto (`LiveValues` in `WearSyncProto.kt`) carries
**state + friendly_name + unit + device_class** per entity, and nothing
else. Mapped onto the priority bands:

- **P1** (state) ✓
- **P2** (friendly_name) ✓
- **P3** (unit) ✓ — _but only for cards whose P3 is the unit suffix_,
  not those whose P3 is a secondary value (target temp, brightness,
  track title, media position).
- **P4** ✗ — no last-changed, no trend, no severity, no progress fields.
- **P5** ✗ — no history, no forecast, no list payloads, no calendar
  events, no todo items.

That's the only data a Wear widget sees today. Two consequences
follow.

**1. Cards whose identity needs P4 / P5 are small-container cards on
Wear.** Their P1 is bound to a payload the data layer can't carry, so
at the large container they would render as their stripped tier with a
lot of empty space. The set today is **`heading`, `markdown`, `clock`,
`weather-forecast`, `logbook`, `history-graph`, `statistics-graph`,
`todo-list`, `calendar`**. The list lives in
[`WearCardDataTier`](../../wear/src/main/kotlin/ee/schimke/terrazzo/wear/widget/WearCardDataTier.kt),
which sets the preview convention below. It no longer hides a widget
size: the phone assigns no widget slots, and the watch offers each
synced card at both sizes, with the user choosing a widget's card on
the watch.

**2. Cards whose P5 is a list of additional _entities_ can fill the
large container** by feeding more entities through the data-layer
(each carries its own P1 + P2 + P3). `entities`, `glance`, `area`,
`picture-glance`, `picture-elements`, `entity-filter`, and the
`*-stack` cards all benefit from a richer fixture at the large size
and a leaner one at the small size — same composition, different
payload, demonstrating how the renderer's ladder picks up the
breakpoint.

The per-card preview convention in
[`CardSlotWidgetPreviews.kt`](../../wear/src/main/kotlin/ee/schimke/terrazzo/wear/widget/CardSlotWidgetPreviews.kt)
follows directly from those two rules:

- **Small-only** `@Preview` for the low-data card types listed above.
- **Separate `*Small` / `*Large` fixtures** (the small one stripped,
  the large one filled) for list-shaped cards.
- **A single shared fixture, both `@Preview` sizes**, for single-entity
  cards (tile, button, gauge, thermostat, etc.) — the data is the
  same; the renderer's own ladder picks the right tier.

A reviewer scanning the wear preview list should see this shape
mirrored: one small entry for each low-data card, a small+large pair
for each multi-entity card, and a matching pair for single-entity
cards.

## Implementation guidance

### Where the variants live

Compact-tier composables are **card-specific** and ship next to the
full composable in `rc-components`. The mini-arc gauge belongs in
`RemoteHaGauge.kt` as a sibling of the full version; the icon-only
tile chip in `RemoteHaTile.kt`. Generic helpers like
`CompactStateChip` are the _value-fallback_ tier (rung 5), not the
compact tier — they exist so cards without a deliberate identity-only
form still degrade safely.

### Where the ladder is declared

Each converter's `Render` in Fixed mode wraps its content in a single
breakpoint helper that takes the ladder thresholds and a tier-keyed
content lambda. The thresholds are co-located with the converter so a
reviewer can read the full ladder in one place — no breakpoint
constants scattered across helper files.

### Threshold conventions

- Thresholds are **minimum dimensions** for the variant to look right,
  derived from the variant's smallest legible composition. Not "small
  starts at X dp".
- Both width and height. The 2D form is the default; width-only is
  shorthand for "this card's layout doesn't reflow vertically".
- Conservative — pick the dimension at which the variant still looks
  composed, not the one at which it stops crashing.

### Launcher widgets: decide at capture, in both directions

A launcher widget is re-captured on every resize at its exact size
(`LocalWidgetCaptureSizeDp`), so a card there is not limited to one
playback gate (#224): it can read the size and pick its layout at
capture. Use that to scale **down** without cutting the value short and
to scale **up** without floating small content in a big cell. The rules,
as the cards apply them today:

- **The value is never ellipsized.** Shrink type before cutting it
  (`21.…` is no value at all). One launcher column (`57 dp`) sets the
  value at label size and drops the name and range first: the
  measurement `Chip`, the gauge's `narrow` stacked tier, the heading
  stepping down to a subtitle.
- **Density before identity in a short cell.** A glance drops its
  title when the title would cost it a row of cells it has; cells per
  row come from the width (`60 dp` a cell, four at most from `320 dp`),
  rows from the height, the rest left for a bigger widget.
- **Short is not small.** A wide one-row widget is a row: the reading
  beside its name (`Compact` / `Standard`), not an empty panel, and its
  controls at the end of the row: a dial's steppers, a tile's slider or
  buttons, the media transport, the ARM buttons.
- **A roomy cell gets a hero** (`HaHeroScale.forCell`, from two
  columns × two rows, `120 × 150 dp`): the same identity, name and value,
  set larger and centred — the icon hero for a tile, entity or button,
  the `Expanded` measurement for a sensor reading, the value promoted and
  the line given the height for a sensor with history, the gauge's value
  at the hero size. The scale steps with the cell's **short** side
  (`< 200`, `< 260`, above), so a tall narrow widget stays as modest as a
  square one of its width.
- **The cell is the card.** A row-rooted tier insets itself as a card's
  padding would, or its value meets the widget's edge.
- **Centred by default.** `LauncherWidgetContent` wraps every card in
  `CenteredCell`, so a card that doesn't fill its widget sits in the middle
  rather than against the top edge. A card that fills the cell measures
  first and leaves the spacers nothing, so this costs the cards that already
  fill (or self-centre) nothing.
- **Show what fits, whole.** A list or graph shows the rows its height holds
  (logbook, calendar, map, history and statistics graphs), a grid or
  horizontal stack the cells its width and height hold at 48 dp
  (`HaGridLayout.fit`, more to a row when the widget is short), a picture
  glance or area the chips its width holds. The last row is never cut in
  half at the bottom edge, and no chip is pushed past the right one.
- **Grow the key element.** A graph gives its plots the spare height, a
  clock sizes its time to the cell, weather adds the forecast days from
  three columns and two rows, markdown steps its type up when the widget
  has twice the note's height, a statistic its value and its trend, the
  media player its art.
- **One column is its own form.** `57 dp` holds no row beside an icon:
  weather is its icon over the temperature, the gauge its arc over its
  text, to-do its count over "left", calendar and logbook their next or
  latest entry, markdown its title and first line a step smaller.
- **No `spacedBy` beside a weighted child.** The RemoteCompose row shares
  out a `weight(1f)` child's width before taking the `spacedBy` gaps, so
  the row runs one gap per child past its end (the media player's play
  glyph, the arc dial's value, the picture glance's last chip). Put the gap
  on the weighted child as padding.

Off a launcher (Wear, a sized dashboard slot) the hero is not captured:
those keep their playback gate. `LauncherGridSweepTest` renders every
built-in card type on Android's grid from `1×1` to `4×3` into
`rc-converter/build/launcher-sweep/` (with `report.tsv`) and fails on any
render whose pixels show content cut by the right or bottom edge, or a cell
of two rows or more with its content pinned to the top. A card with no
launcher design is captured directly, as `TerrazzoWidgetProvider` does.

### Wear widgets: one capture, both hosts, both containers

A Wear widget's template is captured once and played in every host's Small
and Large container (Pixel's squircle, Galaxy's stadium), so a card can't
choose its layout at capture: it gates on **height**, once (#224), at
`WEAR_SMALL_MAX_HEIGHT_DP` (80 dp).

- **Small** (about 44 dp of content) holds two short lines, never a title
  over a list: `RemoteHaSummaryLine` (caption title over one value line) for
  calendar, to-do and logbook; compact statistic and clock; glance cells as
  icon over state; a note's title over one line; a camera's picture beside
  its name and state. A single-entity card keeps its name
  ([card-information-hierarchy.md](card-information-hierarchy.md)): tile
  and button take the icon beside the name, entity the row, light the dial
  beside the name over the value.
- **Large** draws the card bigger, not the phone card in the middle: the wide
  hero (`RemoteHaWideHero`, icon beside name over a large value) for tile,
  entity and button; the standard measurement for a sensor; a 72 dp arc dial.
  Size it for the **narrowest** host: Galaxy's stadium leaves about 160 dp.
- **The container says the state** (`ContainerTint`): warm heating, cool
  cooling, amber light on, red triggered or problem, green armed — the accent
  a quarter of the way into the dark surface, so text keeps its contrast.
- Review Wear widgets in the host previews (`WearWidgetHostsPreview`), which
  draw each widget on both hosts as the watch frames it.

### Validation

Every card with a ladder has a `CardPreviewMatrix_<Card>` preview
showing all six cells (app + 3×widget + 2×wear). A tier change lands
when the matrix passes review at every size — the matrix is the
source of truth, not individual @Preview entries.

### Design-review checklist

Run every card (or shared layout family) through these five questions
at each of the three launcher sizes (`base−1`, `base`, `base+1`) plus
both Wear containers. They are the rubric a matrix review is graded
against; a card that can't answer all five isn't done.

1. **Hierarchy of data.** Is there a clear P1→P5 order on the cell —
   one dominant key element, a secondary value, then chrome? Or do
   competing elements read at the same weight? (Map to the per-card
   data inventory above.)
2. **Enrichment with size.** Does the card show _more_ as the cell
   grows — more rows, a promoted field, a larger key element — or just
   the same content with more whitespace? (Principle 7.)
3. **Key-element retention.** Is the one element that says _what kind
   of card this is_ (gauge dial, tile icon, weather glyph, lock
   pictogram) present at **every** size, including the smallest tier?
   If the smallest tier is a text chip, the icon was dropped too early
   (Principle 1 + the "hiding the icon first" anti-pattern).
4. **Space usage.** Does each tier fill or center within its cell, with
   no content glued to one edge over a blank half-cell? (Principle 8.)
5. **Appropriate sizes.** Does the advertised size ladder match what
   the data can fill? A card whose content tops out at `2×1` should not
   default a `4×2` base, and the matrix `±1` neighbours should both look
   intentional. If `base+1` is mostly empty, either the base is wrong or
   the card needs an Expanded tier.

A "no" on any row is a design bug, tracked per shared layout family in
the issues filed off the widget design review (see the layout-family
breakdown below).

### Shared layout families

Cards are not redesigned one-by-one — they cluster into a handful of
**shared layouts**, and the ladder/enrichment work lands once per family
and is reused. The families today:

| Family | Key element | Cards | Shared composable(s) | Ladder state |
|---|---|---|---|---|
| **Icon + state row/tile** | tinted icon | `tile`, `entity`, `sensor`, `statistic` | `RemoteHaTile` (+`RemoteHaIconChip`), `RemoteHaEntityRow` | all four: `Full↔IconChip` (Full self-centred via `CenteredCell`) |
| **Icon-centred button** | large tinted icon | `button` | `RemoteHaButton` / `RemoteHaToggleButton` / `RemoteHaButtonIcon` | `icon-only ↔ icon+name` (2-D gate) |
| **Arc-dial control** | the arc/dial | `gauge`, `thermostat`, `humidifier`, `light` | `RemoteHaGauge*`, `RemoteHaArcDial*`, `RenderArcDial` | thermostat/humidifier/light: Wide↔Full (width); gauge: Wide↔Stacked (height) — all via shared `RemoteSizeBreakpoint` |
| **Multi-entity list/strip** | first row/cell | `entities`, `glance`, `area`, `picture-glance`, `entity-filter`, `*-stack` | `RemoteHaEntities`, `RemoteHaEntitiesFitted`, `RemoteHaGlance` | entities: dense↔expanded list (launcher), compact rows by height (Wear); others: none |
| **Hero + supporting detail** | condition/art/shield + value | `weather-forecast`, `media-control`, `alarm-panel` | `RemoteHaWeatherForecast*`, `RemoteHaMediaControl*`, `RemoteHaAlarmPanel*` | all three `Wide↔Full` |
| **Bulk / time-series** | spark/list head | `history-graph`, `statistics-graph`, `logbook`, `todo-list`, `calendar`, `markdown` | per-card + `RemoteHa*Identity` | `Identity↔Full` (width `180`); Wear `SmallOnly` |
| **Picture / image** | the image | `picture`, `picture-entity`, `picture-elements` | `RemoteHaImage*`, `RemoteHaPictureEntity` | picture-entity: fill-crop + `Identity↔Full` (width `180`); picture: fill-crop; `picture-elements`: none |

The "Arc-dial control" family is the reference implementation. The shared
`RenderArcDial` width-ladder gives thermostat, humidifier, and `light` a
clean Wide-row↔Full-card transition with the dial retained at every size;
`gauge` rides the same `RemoteSizeBreakpoint` helper on the height axis
(Wide↔Stacked) so it inherits the `immediateSwap` overlay workaround
rather than a hand-rolled `RemoteStateLayout`. The open work is bringing
the other families up to that bar — see the per-family issues.

### Typed measurements (thermometer, battery, …)

The reading → meter → typed-measurement hierarchy in
[card-component-system.md](card-component-system.md) implements this ladder once for every
measurement kind (`HaPresentation`: `Glyph` → `Chip` → `Compact` → `Standard` → `Expanded`).
`RemoteHaAdaptiveMeasurement` picks `Compact` ↔ `Expanded` with one 2-D gate
(`RemoteMinSizeGate`, 120 × 132 dp), and the visual itself is drawn from the live canvas size, so
it scales continuously inside either tier. The sensor card's narrow Fixed tier uses `Chip` for a
temperature or battery sensor: the thermometer is the identity, not a generic tinted icon.

## Anti-patterns

- **Defaulting to text.** Never the first move; rarely the right
  move. The screenshot is the cautionary tale.
- **Hiding the icon first.** The icon is the cheapest visual identity
  — hide name and value before the icon.
- **Treating size as a numeric budget.** Don't allocate dp ranges to
  tiers ahead of designing the variants. Declare layout variants
  first; the breakpoint picks the highest one whose minimum
  dimensions fit.
- **Pinning the base to wrap-mode dimensions.** Wrap mode is the
  expanded form. The base is the card's natural launcher shape
  (typically the Reflowed tier).
- **Width-only breakpoints by default.** Aspect matters. Wide-thin
  and tall-square cells of the same width want different layouts.
- **Ad-hoc thresholds.** Collect ladder thresholds in one place per
  card so reviewers can audit all transitions in a single read.

## Known gaps (today vs the philosophy)

The current state is the placeholder, not the philosophy:

1. `RemoteSizeBreakpoint` now takes a `BreakpointAxis` — `Width`
   (default) or `Height`. Two playback realities, both confirmed against
   the matrix preview, constrain how it's used: (a) only a **single**
   threshold fires — multi-rung ladders lower to nested
   `RemoteStateLayout`s that alpha010 collapses to tier 0 (#224); and
   (b) a gate only reads a **stable** value on the axis the surface
   *pins* — launcher/matrix cells pin width and wrap height, so a height
   gate mis-selects there (it works where height is pinned, e.g. the
   Wear gauge). A multi-rung or `RemoteBoolean.and()`-composed aspect
   gate remains blocked (#224). A **single-expression** 2-D gate does
   work, though: `min(w, h · minW/minH).ge(minW)` is one boolean off one
   float, true only when `w ≥ minW` **and** `h ≥ minH`, so it sidesteps
   the `.and()` / nested-state-layout collapse — `ButtonCardConverter`
   (#352) uses it to send narrow-tall (`1×1`) and wide-short launcher
   cells to the icon-only tier while wide-and-tall cells keep the name,
   something no single width- or height-only gate can do. (A Wear slot
   takes a height gate instead: its Small container puts the name beside
   the icon, card-information-hierarchy.md.) Net:
   `entities` uses the same `min` form on launchers (expanded rows only
   when every row fits) and a height gate on Wear; per-card ladders pick
   the one pinned axis (or the single-`min` 2-D form) that best
   discriminates their variants — see `GaugeCardConverter` /
   `ButtonCardConverter`.
2. The icon-+-state family (`tile`, `entity`, `sensor`, `statistic`)
   now lands on `Full ↔ RemoteHaIconChip`: the smallest cell keeps the
   tinted icon (identity tier) instead of dropping to a text chip, and
   the `Full` tier self-centres (`CenteredCell`) so tall cells fill
   rather than top-glue. `button` ladders `icon-only ↔ icon+name`
   (`RemoteHaButtonIcon` ↔ `RemoteHaButton`, #352) — also an identity
   tier, no `CompactStateChip` text fallback. Still a single live
   breakpoint per card (#224) — the reflow / expanded rungs between
   identity and full are the design target, not encodable yet.
3. Runtime tier selection **does** fire — the matrix preview shows tile
   switching chip↔full and entities switching dense↔expanded rows per size. Two
   gotchas were shaped around: the `componentWidth()` named expression
   only materialises when a visible node references it (the transparent
   forcing-`RemoteText` in `RemoteSizeBreakpoint`), and the default
   `RemoteStateLayout` swap is a 300 ms `FADE_IN/FADE_OUT` whose
   mid-flight frame the in-process preview player captures, leaving the
   outgoing branch ghosting behind the incoming one. The breakpoint
   pins the swap to zero duration (`immediateSwap`) so only the selected
   branch is ever drawn. (Binding branch opacity via `alpha(select(…))`
   does **not** work — the derived float doesn't materialise (#224) and
   blanks the selected branch too.)
4. Compact-tier composables don't exist yet. The first card to land
   should set the file convention — the mini-arc gauge is a good
   candidate because it has an obvious reflow target and is the card
   the screenshot called out.
5. **`CompactStateChip` is now the last resort, not the second tier.**
   The icon families fixed this: `tile`, `entity`, `sensor`, `statistic`
   ladder `Full ↔ RemoteHaIconChip` and `button` ladders
   `icon-only ↔ icon+name` (`RemoteHaButtonIcon` ↔ `RemoteHaButton`,
   #352), so the `1×1` cell keeps the tinted icon instead of dropping to
   top-left text; the text chip only appears when even a `40×40` icon
   won't fit. (Historically `tile` / `entity` / `button` went
   `Full → CompactStateChip` at a single 120 dp gate — a Principle 1 /
   "hiding the icon first" violation, visible in the matrix at the time.)
6. **Large cells pad with whitespace instead of enriching (Principle
   7).** Was visible at `base+1` for the list / hero families
   (`entities` now spreads expanded rows over the cell;
   `weather-forecast`): content pins to the top-left and
   the bottom half of the cell is blank. The fix is an Expanded tier or
   centring (`No dead space`, Principle 8). **Caveat learned the hard
   way:** centring cannot be retrofitted by setting
   `contentAlignment = Center` on a wrapper `RemoteBox` — in alpha010 a
   `fillMaxWidth` (wrap-height) child is still pinned to the top of a
   centring box, so a wrapper-level alignment is a no-op (verified by
   re-rendering — pixel-identical). Where the child is **wrap-sized**,
   though, `fillMaxSize` + centre *does* work: the icon families
   self-centre via `CenteredCell` (#375), `button`'s `icon+name` tier
   centres a wrap-content column (#352), and the hero family (weather,
   media, alarm) fills its large cells with **weighted children /
   `SpaceEvenly` / `fillMaxHeight`** inside a `fillMaxSize` `RemoteColumn`
   (#355) — the forecast day columns, the media title/transport/seek
   bands and the alarm keypad all expand through the breakpoint (see #9).
   What does *not* work is a bare `RemoteRow` tier-root (it measures to
   zero height under a filled-height constraint and vanishes) or a
   `fillMaxSize` `RemoteBox` wrapper with `contentAlignment = Center` (the
   same no-op). The holdout is the arc-dial **Wide row**: on a tall cell
   (e.g. `3×3`) `RemoteHaArcDialWide` is a bare row that sits high with
   dead space below and can't be retrofitted without becoming a column
   (or a `RemoteBox` that fills *and self-positions its own drawing*, like
   `RemoteHaGaugeStacked`, which is the other shape that fills today, all
   confirmed by re-render in #353). Tracked per layout family in the
   design-review issues.
7. ~~**`light` is outside the arc-dial family.**~~ **Resolved.** `light`
   routes through the shared `RenderArcDial` ladder (Wide↔Full) with the
   bulb-ring dial retained at every size, and the on/off mode chip is a
   `Static` chip (a `Toggle` chip's nested `RemoteStateLayout` collapses
   to its captured branch inside the Fixed-mode breakpoint — #224 — which
   painted "Off" over the bulb on the full tier).
8. ~~**Gauge matrix shows the #309 overlay artifact.**~~ **Resolved.**
   `GaugeCardConverter` no longer hand-rolls a `RemoteStateLayout`; it
   routes through the shared `RemoteSizeBreakpoint` (height axis), so it
   inherits the `immediateSwap` workaround and the Wear L / widget cells
   render a single tier instead of double-painting `RemoteHaGaugeWide`
   over `RemoteHaGaugeStacked`.
9. **Two breakpoint quirks the `media-control` ladder hit (#355), both
   alpha010-specific:**
   - **A fill-size `RemoteRow` directly under a wrap-content `RemoteBox`
     captures blank.** The breakpoint wraps each tier in a wrap-content
     `RemoteBox` (`immediateSwap`), so a tier composable whose root is a
     `fillMaxSize` row (`RemoteHaMediaControl` was Box→Row) renders
     nothing. Nesting the row inside a `RemoteColumn` (Box→Column→Row,
     mirroring `RemoteHaWeatherForecast`) fixes it. Rule of thumb: a
     tier composable's fill child should be a column, not a bare row.
   - **The same `clickable` `RemoteAction` captured in *both* breakpoint
     branches blanks the larger tier.** `media-control`'s play/pause
     action appeared in both the Wide chip and the Full card; the Full
     tier then captured blank. `weather` (no actions) and the arc-dial
     cards (steppers only in the Full tier, never the Wide one) sidestep
     this by construction. The fix used: the Wide chip's play/pause is a
     **non-clickable glyph** — the tap target lives only in the Full
     tier. When adding a ladder to an interactive card, keep each
     `RemoteAction` in a single tier.
10. **Nested gates play, within limits (`AndroidX` player, alpha22).** A
    second gate inside a first one's branch now selects correctly at
    playback: the arc-dial family's launcher ladder is Wide ↔ dial-filled ↔
    Full on two nested `RemoteMinSizeGate`s, the gauge's stacked tier nests
    a width breakpoint for its one-column form, and the alarm panel's narrow
    tier nests two (`card-information-hierarchy.md`, launcher examples).
    Three rules came out of the matrix: wrap every nested gate's branch in
    `RemoteModifier.immediateSwap()` (`RemoteMinSizeGate`, unlike
    `RemoteSizeBreakpoint`, does not, and the default cross-fade paints the
    outer branch's other content over the selected one, #309); a launcher
    capture (`LocalWidgetCaptureSizeDp`) resolves every gate at capture, so
    nesting costs nothing there; and some documents carrying several tiers
    stop drawing altogether (the red warning triangle) — a
    `ConcurrentModificationException` in remote-core's
    `RootLayoutComponent.performPartialLayoutPass` during the first measure.
    Seen with a third button tier (icon row beside the chip), a second
    statistic tier and a gate under the alarm panel's full card; not with
    the dial, gauge or the alarm's narrow tier. Render the matrix after
    adding a tier; where a document breaks, decide the extra tier only on a
    launcher capture (the alarm panel's keypad check under its full card)
    or reflow inside the existing tier (the statistic's trimmed padding, the
    button's dense body).
