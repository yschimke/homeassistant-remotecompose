# Card component system

How a Home Assistant card is assembled from shared parts: the theming rules every part follows,
the three-layer data hierarchy from a raw reading to a typed visual, and the presentation ladder
that lets one part (a thermometer, say) grow, shrink and change what it shows with the cell it is
played in.

It also covers the **uber themes** (§5): whole looks such as Material 3 Expressive, a Sony-style
Trinitron, a segment LCD, Braun, Nixie and a skeuomorphic studio Console, which change shape,
type and meter drawing as well as colour.

It sits between three other documents and leans on them rather than repeating them:

- [`design/STYLE_GUIDE.md`](../../design/STYLE_GUIDE.md) — the palettes and the theme roles.
- [`live-card-updates.md`](live-card-updates.md) — the binding contract every value must keep.
- [`adaptive-card-layouts.md`](adaptive-card-layouts.md) — the ladder philosophy and alpha010's
  breakpoint limits.
- [`card-information-hierarchy.md`](card-information-hierarchy.md) — what a card keeps and drops
  as its space shrinks (value, icon, name, secondary text, controls), per surface.

## 1. Theming rules

The tokens live in
[`HaTokens.kt`](../../rc-components/src/commonMain/kotlin/ee/schimke/ha/rc/components/HaTokens.kt).
A part is reusable across cards, a Wear widget and a launcher cell only if it follows all five.

| # | Rule | Token | Why |
|---|---|---|---|
| 1 | **Chrome colours come from the theme.** Card background, text, divider, link. | `haTheme()` → `RemoteHaTheme` | The four Terrazzo palettes, Material You and the launcher's system colours (`addThemedColor`) re-skin a part without a code change or a re-encode. |
| 2 | **Data colours are semantic and fixed across palettes.** An entity's state accent, a meter's band. | `HaStateColor` (rc-converter), `HaStatusColors`, `HaTemperatureColors`, `HaMeterColor` | A red warning is red in every theme; the palette describes the chrome, not the data. |
| 3 | **Text sizes come from the type scale**, chosen by what the text *is*. | `HaType` | One card's title and another's are the same size; a reading reads as a reading anywhere. |
| 4 | **Spacing and corners come from the scales.** | `HaSpace`, `HaShape` | Parts line up when composed. |
| 5 | **Parts draw no chrome.** Only a card draws the rounded surface, and only through `cardChrome`, which honours `ProvideCardChrome`. | `cardChrome`, `HaCardSurface` | The same part sits in a dashboard card, a stack-in-card, a Wear container (which brings its own shape) or a launcher cell without a card-in-a-card. |

### Type scale

| Role | sp | Use |
|---|---|---|
| `Micro` | 10 | axis ticks, the smallest widget captions |
| `Caption` | 12 | timestamps, range lines, a glance cell's state |
| `Label` | 13 | labels and secondary state (`secondaryText`) |
| `Body` | 15 | row names, a row's or tile's state, tile primary text (the card body) |
| `BodyLarge` | 16 | emphasised body, list items |
| `Title` | 17 | card titles and section headings |
| `ValueSmall` | 18 | a reading at a compact presentation |
| `Headline` | 22 | the heading card's title |
| `Value` | 24 | a card's primary reading (gauge, sensor, thermometer) |
| `ValueLarge` | 28 | a reading promoted on an expanded tier |
| `Display` | 32 | display numerals (a statistic, a thermostat target) |

The text roles are sized for a phone rather than for HA's desktop web: `Body` is 15 sp where HA's
card body is 13 px (Android lists use 14–16 sp). They were 11 / 12 / 13 / 14 / 16 for `Caption`
through `Title` until the card text was found too small on a phone; `Title` moved to 17 to stay a
step above `BodyLarge`. The scale is strictly ascending, so stepping a role down always shrinks
the text. An entity's state in a tile or an entities row is the value the card is read for, so it
is `Body` in `primaryText`, not a grey caption.

Adopting the scale collapsed the sixteen sizes the cards had drifted to. Card titles were 15 or
16 sp and are all `Title` now (`adaptiveTitleSize` steps long titles down to `BodyLarge` and
`Body`); primary readings were 22 or 24 sp and are all `Value`. The clock face is the one
exception, because its numerals are sized to the card rather than to a role.

## 2. The data hierarchy

```
 Layer 1 · reading          Layer 2 · visual meter        Layer 3 · typed measurement
 ─────────────────          ──────────────────────        ───────────────────────────
 HaReading                  RemoteHaArcMeter              RemoteHaThermometer
   text   ← <id>.state      RemoteHaBarMeter              RemoteHaBattery
   value  ← <id>.numeric_   RemoteHaThermometerGlyph      RemoteHaMeasurement (by kind)
            state           RemoteHaBatteryGlyph            ↳ RemoteHaAdaptiveMeasurement
   unit, min, max, kind                                       (picks the presentation live)
        │                            ▲                                  ▲
        └── fraction(), color() ─────┘                                  │
            (in-document)                         presentation ladder ──┘
```

### Layer 1 — the reading

[`HaReading`](../../rc-components/src/commonMain/kotlin/ee/schimke/ha/rc/components/HaReading.kt) is
what Home Assistant says about one numeric entity, independent of how it is drawn: the formatted
text, the number, the unit, the scale, and the **kind** (`HaMeasureKind`: temperature, humidity,
battery, power, illuminance, percentage, generic).

It **owns the live-update contract**. `HaReading.live` binds the text to `<id>.state` and the
number to `<id>.numeric_state`, so it uses path 1 of [live-card-updates.md](live-card-updates.md)
and needs no `dataSignature`. Everything a visual derives from it is computed **in the document**
from those two bindings, so a new value tweens and recolours without a re-encode:

- `fraction()` gives `clamp((value − min) / (max − min), 0, 1)`, tweened.
- `color()` gives the kind's `HaMeterColor` rule as a select chain: `Fixed`, `Ramp` (temperature,
  with the stops converted for °F) or `LowIsBad` (battery).

A converter builds a reading with
[`haReading(entityId, entity, …)`](../../rc-converter/src/commonMain/kotlin/ee/schimke/ha/rc/HaMeasurements.kt),
which uses `formatState(entity)` for the text (exactly what the hosts push) and classifies the
kind from `device_class`, falling back to `unit_of_measurement`. The card's own `name:`, `unit:`,
`min:` and `max:` override the entity's. Without a range, the kind's typical scale applies:
−10–40 °C, 14–104 °F, 0–100 %, 0–3000 W.

### Layer 2 — visual meters

[`RemoteHaMeters.kt`](../../rc-components/src/commonMain/kotlin/ee/schimke/ha/rc/components/RemoteHaMeters.kt).
A meter draws a `0..1` fraction in a colour it is handed, and nothing else: no text, no chrome,
no entity. Each one:

- **fits the box it is given at its own aspect** (thermometer 1 : 2.6, battery 2 : 1, arc 2 : 1).
  The drawing is computed from the canvas `width` and `height` at playback, so the meter grows
  and shrinks with its cell continuously, inside a single tier and without a breakpoint;
- draws its **track in the theme's `divider`** and its value in the caller's colour, which can be
  an expression that changes with the live value;
- **prefers fills to strokes**, since a filled shape scales with the canvas while a stroke's width
  is fixed at capture.

The gauge card is now three presentations of `RemoteHaArcMeter`, where it used to be three
hand-copied canvases. Its severity bands moved to `HaStatusColors`.

### Layer 3 — typed measurements

[`RemoteHaMeasurement.kt`](../../rc-components/src/commonMain/kotlin/ee/schimke/ha/rc/components/RemoteHaMeasurement.kt).
A measurement draws a reading the way its kind deserves. The kind picks the visual
(`HaMeasureVisual`):

| Kind | Visual | Colour rule |
|---|---|---|
| temperature | thermometer | comfort ramp: blue < 10 °C, cyan, green ≥ 18, amber ≥ 25, red ≥ 30 |
| battery | battery | green ≥ 30 %, amber, red < 15 % |
| humidity, power, generic | arc | fixed per kind |
| illuminance, percentage | bar | fixed per kind |

`RemoteHaThermometer` and `RemoteHaBattery` are the typed entry points; `RemoteHaMeasurement`
dispatches by the reading's kind. Adding a kind takes one enum entry with its visual, range and
colour rule. Adding a visual takes one glyph in Layer 2 and one branch in
`RemoteHaMeasurementGlyph`. The presentations below come for free.

## 3. Adaptive presentation

All measurements share one ladder (`HaPresentation`), so a thermometer and a battery shrink and
grow the same way. The ladder follows
[adaptive-card-layouts.md](adaptive-card-layouts.md)'s rungs and data priorities:

| Presentation | Shows | Priorities | Sizing |
|---|---|---|---|
| `Glyph` | the visual alone | P1 | sizes to its modifier |
| `Chip` | the visual over the value | P1 + P3 | fills its cell; for narrow cells (1×1 launcher) |
| `Compact` | small visual beside value + name | P1 P2 P3 | wraps; for wide-short cells (Wear S, 2×1) |
| `Standard` | card-sized visual beside value + name | P1 P2 P3 | wraps; the Wrap-mode dashboard default |
| `Expanded` | name, then the visual taking every spare dp, then the value at `ValueLarge` and the scale's range | P1–P4 | fills its cell; it *earns the canvas* (Principle 7) |

Two mechanisms make a measurement adaptive, and they stack:

1. **Continuous: the visual scales.** Inside any tier the glyph is drawn from the live canvas
   size, so a thermometer in a widget the user resizes grows and shrinks with no breakpoint.
2. **Discrete: one gate picks the rung.**
   [`RemoteHaAdaptiveMeasurement`](../../rc-converter/src/commonMain/kotlin/ee/schimke/ha/rc/HaMeasurements.kt)
   plays `Expanded` in cells at least 120 × 132 dp and `Compact` (centred) in anything smaller.
   It uses the shared 2-D [`RemoteMinSizeGate`](../../rc-converter/src/commonMain/kotlin/ee/schimke/ha/rc/RemoteMinSizeGate.kt),
   the single-expression `min(w, h · minW/minH) ≥ minW` test that alpha010 evaluates correctly
   (#224). That is the same gate the button card uses, now shared. The tap target sits on the
   gate rather than in the tiers, because a `RemoteAction` captured in both branches blanks the
   larger one (adaptive-card-layouts.md, Known gaps #9).

A card with more rungs than the one live gate allows picks rungs per surface instead. The sensor
card's narrow Fixed tier uses `Chip` for a temperature or battery, so a 1×1 launcher cell shows a
thermometer over `21.5 °C` instead of a generic tinted icon (Principle 1: identity before density).

## 4. In the UI builder (`ha-cards`)

The [`ha-cards` catalog](../../ha-cards-catalog/) offers each layer as a builder entry, under a
**Measurements** group:

| Entry | Layer | Notes |
|---|---|---|
| `ha-cards/arc-meter`, `ha-cards/bar-meter` | 2 | bare meters for composing a card of your own; `entityId` binds the value |
| `ha-cards/thermometer`, `ha-cards/battery` | 3 | typed |
| `ha-cards/measurement` | 3 | `kind` picks the visual, and `auto` reads the unit |
| `ha-cards/thermostat` | 3 | a climate entity's 270° dial; live through `<id>.current_temperature` / `<id>.target_temperature`; a set-point knob beside a separate temperature window under `console` |
| `ha-cards/round-thermostat` | device | a round learning thermostat drawn as the thing itself (Devices group, beside `wall-thermostat`): face glow from `<id>.hvac_action_code`, eco leaf from `<id>.preset_code`, humidity from `<id>.current_humidity` |
| `ha-cards/round-thermostat-card` | device | the same dial with its − and + and name as a whole card, laid out in the document for the cell it is given (`HaCellSize`): the room temperature alone at 1×1, up to the full dial |

Every measurement takes `presentation`: one of the five rungs, or `adaptive`. The policy's
`allowedValues` are held to the code by `HaCardMeasurementsTest`. The starter templates use
`standard`: `component-thermometer` on its own, and inside both dashboard sections. A widget cell
wants `adaptive`, so it plays expanded at 2×2 and compact when resized smaller.

## 5. Uber themes

A palette (`ThemeStyle`, `HaTheme`) recolours the chrome. An **uber theme**
([`HaUberTheme`](../../rc-components/src/commonMain/kotlin/ee/schimke/ha/rc/components/HaUberTheme.kt))
is a whole design: palette, card and control shape, typeface, how a value is set, and its own
**family of instruments** (`HaVisualFamily`). A family is a different *design* of each Layer 2
visual, not a restyle of one drawing. An LCD thermometer has no bulb, a Trinitron gauge has a
needle, and a Braun thermometer has no fill. Every part reads the theme through
`LocalHaUberTheme`, and hosts provide it with `ProvideCardStyle(theme, palette, dark)`.

| Theme | Dial (gauge, arc) | Thermometer | Battery | Bar | Readout | Card · controls |
|---|---|---|---|---|---|---|
| `classic` (default) | smooth arc | liquid tube over a bulb | outlined, filled | rounded bar | plain | 12 dp, border · pill switch |
| `home-assistant`: built-in HA | thick, flat-ended half gauge, reading inside | liquid tube over a bulb | outlined, filled | rounded bar | regular-weight sans serif | 12 dp, 1 dp border · rounded thermostat ring with white target handle |
| `expressive`: Material 3 Expressive | thick arc, **track gap + stop dot** | **fat capsule**, gap and stop dot, no bulb | pill with gap and dot | capsule with gap | value on a **tonal pill** | 28 dp, borderless · 16 dp |
| `trinitron`: techy Sony | **VU meter**: hairline scale, index ticks, red peak zone, swinging needle | **LED level column** beside a tick scale, red past the peak | hairline frame of LED cells | LED strip | **tracked label ruled off above** the value | 2 dp, hairline · square knob |
| `lcd`: segment display | 12 blocks with ghosts | **framed column of bars**, no bulb, **hot bars in a red ink** | **phone battery**, four bars, red when low | chunky segments | value in a **recessed screen** | 4 dp bezel · square block switch |
| `braun`: Dieter Rams | half-circle dial, index ticks, **orange pointer** on a black hub | **tuning scale**: spine, ticks, orange pointer, red ticks past hot | hairline, softly rounded | tuning scale | plain | 18 dp, borderless |
| `nixie` | glowing filament over electrode dots | **IN-9 bargraph tube** in its socket | horizontal tube | tube | plain | 14 dp · 4 dp |
| `console`: skeuomorphic studio desk | **backlit VU meter** behind glass: cream face, the standard VU scale, red from 0 VU, needle and pivot bridge | **glass liquid column** and reservoir on an ivory enamel scale, red marks past hot | **lamp in a metal bezel**, red when low | fader | ruled plate | 6 dp **painted-metal panel** (sheen) · recessed keys and rockers with separate pilot lamps; dials are a **knob in a lamp ring**, clocks red LED modules behind smoked glass |

Ten additional community-inspired families (`mushroom`, `bubble`, `minimalist`, `cupertino`,
`catppuccin`, `obsidian`, `noctis`, `lcars`, `arctic`, `aeon`) each add their own live meter,
control-ring, switch and chart grammar in `MetersCommunity.kt`, `CommunityControls.kt` and
`Charts.kt`. Both modes, source-selection evidence, original design directions, licensing and
card/platform coverage are documented in [community-families.md](../design/community-families.md).
They share the same host binding and signature contracts as the original families.

How each part takes it:

- **Meters**: `RemoteHaMeters.kt` dispatches each visual to the family's drawing in
  `Meters<Family>.kt`, which draws from the shared kit in `MeterDrawing.kt` (`MeterLook` colours,
  `FitBox`, `ArcBox`). Every family stays live. Fills grow with the fraction, and needles and
  pointers are `rotate`d or placed by it. Segments light when the fraction passes their midpoint,
  as an in-document select.
- **Zones** (`HaMeterZones`) mark where a scale turns noteworthy. A reading gives its own: the
  temperature ramp's 30 °C hot end, and a battery's 15 % critical level. A gauge passes its red
  severity band. Families draw a zone as hot segments (LCD), a red peak zone (Trinitron) or red
  ticks (Braun).
- **Readout** (`HaReadoutStyle`) sets the value: plain, a tonal pill, a ruled plate, or a screen.
- **Card chrome and controls**: `cardChrome` takes the theme's corner and border, and the toggle
  switch takes its corner and square or round knob (`HaCardShapeStyle`). `HaSurfaceMaterial` says
  what they are made of: `Flat`, or Console's `PaintedMetal`, where `cardChrome` lays a fixed
  top-lit sheen over the card colour (so a live background still shows). `ConsoleControls.kt`
  draws recessed keys and rockers with a separate pilot lamp; the rocker seam and cap depth follow
  the same live on/off expression as the standard switch. Transport lamps indicate an available
  command, while switch lamps indicate on/off. Disabled transport controls remain inert.
- **Console clocks**: `ConsoleClock.kt` draws seven-segment LED modules behind smoked glass.
  Digits use the player's hour/minute/second fields and the existing zone-offset binding; the
  original time string remains the accessibility label. The date and title keep their bindings.
- **Skeuomorphism stays live and original.** Console draws light and material with gradient
  shaders (`RemoteBrush` linear and radial gradients, applied to a paint) and shadows as offset
  translucent shapes — all vectors, sized from the canvas at playback, with the needle, fader cap, liquid column
  and lamps moved by the live fraction. It is an original drawing of the 1970s-console genre; the
  only borrowed thing is the VU scale itself (ANSI C16.5), which is a standard. Don't trace a
  product's artwork: raster knobs from a CC-licensed gallery would also be legal with attribution,
  but they neither scale nor follow live values, so vectors are the rule.
- **Motion**: every theme moves by its family's motion scheme (`HaUberTheme.motion`, read with
  `haMotion()`): Material springs, physical ballistics or a discrete display. A part animates a
  `0..1` fraction on a token (`spatial*` to move, `effects*` to recolour), never a raw reading or
  seconds of its own. See [animation-first design systems](../design/animation-first-design-systems.md).
- **Text**: every `RemoteHa*` text takes `style = haTextStyle()`, the theme's font family and
  tracking. Readings take `fontWeight = haValueWeight()`. Text that sets its own style takes the
  family from `haFontFamily()`; naming `Serif` or `Monospace` for a theme's text would miss its font.
- **Fonts**: a theme sets `googleFont`, a [Google Fonts](https://fonts.google.com) family by its
  exact name, and `fontFamily`, the device face behind it. A card names the first as
  `google:<family>` and the player downloads it:

  | Where | How the font arrives |
  |---|---|
  | Phone and TV | Google Play services' font provider |
  | Desktop and web app | the public design server, cut to Latin letters and signs |
  | Lovelace card in a browser | Google Fonts, by the TypeScript player |
  | Launcher widget, watch | never: the system plays these, so `LocalHostDownloadsFonts` is false and the text uses `fontFamily` |
  | A card embedded in another app (`ha-embed`) | never: `inDeviceFonts` swaps in the device face, so that app fetches nothing new |
  | ESP32 wall panel | not yet: it draws in its own Roboto |

  A launcher widget or watch widget made from a design, which names the Google font, gets the device
  face when it is adapted (`withDeviceFonts`).

  Text draws in the default face until the font arrives. When picking one, check it has `°`, `²`,
  `³`, `µ`, `%`, `€` and `–`, and all the weights the theme uses. `home-assistant` names none, since
  Home Assistant's own font is Roboto. `CardStyleFontsTest` checks every style, and draws them.
- **Ink** replaces rule 2's semantic data colours on themes that are monochrome by nature (LCD,
  Nixie): readings, and entity icons and switches (`HaToggleAccent.themed()`). Such a theme keeps a
  second **hot ink** for its hot and low segments, the way real LCDs had coloured overlay segments.

**App themes.** A theme whose identity is the whole surface can set `appTheme`. The phone app
discovers it and draws every screen in the theme's palette and typeface, not only the cards: LCD,
Trinitron, Nixie, Console, LCARS and Catppuccin do. While such a style is on, Settings disables the
app palette choice and says why, and a single-mode theme (dark-only Trinitron) disables light /
dark too. The card style list labels these styles "Themes the whole app". Secondary screens (the
more-info and card actions sheets, card history) are skinned in the card style either way through
`ProvideScreenSkin`: its corners, borders, readout and chart grammar.

**Theme kits.** A theme no longer needs a family of its own. A *kit* is tokens, a component
grammar (`HaComponentGrammar`) and optional per-slot drawings (`HaComponentSlots`) over a bespoke
theme it `extends`: `ev-dash`, `aurora`, `engineered`, `cockpit` and `rugged` add no drawings. New components
(the lock, `RemoteHaLock.kt`) are drawn once from the grammar and work under every theme. See
[theme-kits.md](theme-kits.md).

`classic` is exactly the look the cards had before uber themes (`HaUberThemeTest` pins it), so
nothing changes until a host provides another.

**Following the active theme.** The Home Assistant style's designs write their chrome and state
colours as named colours (`HaHostColors`, `LocalHostThemeColors`), which the web card fills from the
Home Assistant theme in use; see [card-embedding.md](card-embedding.md#bindings). In this style only,
rule 2's state accents and gauge bands follow the theme too, as Home Assistant's own cards' do.
Everywhere else the values are the style's own.

**Built-in Home Assistant.** Select **Home Assistant** (`home-assistant`) and use the host's
existing light/dark toggle. This is one style with two palettes, independent of the app palette.
Card/dashboard surfaces, text and link colours were checked against the native demo's built-in
theme (HA 2026.10.2); light secondary text is `#5e5e5e`, dark is `#9b9b9b`, and the primary accent
is `#009ac7`. The border remains separate from the gauge track, which uses the dashboard background
as HA's gauge does. Readings use normal-weight platform sans serif (Roboto on Android), preserving
the shared `HaType` size roles. The gauge has a 12:40 stroke/radius proportion and flat ends,
with the live reading inside and the name below; compact widget layouts keep their existing
adaptive presentations. Thermostats retain their named current/target bindings and use a rounded
ring with a white target handle. Other controls, charts, thermometers and batteries reuse the
shared components. This matches the built-in visual language rather than importing arbitrary
user-installed HA themes or reproducing every Lovelace layout pixel for pixel.

Reference definitions: HA's [theme tokens](https://github.com/home-assistant/frontend/tree/dev/src/resources/theme),
[typography](https://github.com/home-assistant/frontend/blob/dev/src/resources/theme/typography.globals.ts),
and [gauge](https://github.com/home-assistant/frontend/blob/dev/src/components/ha-gauge.ts).
`HomeAssistantThemeRenderTest` checks gauge and thermostat graphics after host updates without
recapturing, in both modes, and can save before/after images with `-PlovelaceRenderEvidence=...`.
It exercises the production design-template path: current readings and target movement update
the same document, while target removal changes the structural template key and removes its
handle and stepper actions with a new document. The raw thermostat converter retains its existing
`dataSignature` re-encode path.
The `Uber_HomeAssistant_*`, `UberDials_HomeAssistant_*` and `UberCards_HomeAssistant_*` previews
cover both palettes for the catalog/PR render pipeline.

**In the app**, Settings has a **Card style** picker (`CardStylePref`, beside the palette).
Classic follows the app palette (`cardPalette` → `haThemeFor`), and every other style brings its
own. Dashboard cards and their section surfaces take it. It is part of the card's cache key, and
of its design key: Classic is `baked:<palette>:<mode>`, any other style `style:<id>:<mode>`, since
the app palette doesn't change it. The design server captures every style, and its manifest tags
each design with it ([card-design-server.md](card-design-server.md#server-api)).
Launcher widgets take the card style too (`LauncherLook`), and a card's own override. By default
they keep the launcher's system colours, with the style's instruments, type, shapes and ink on
them (`ProvideHaUberStyle`); Settings → **Launcher widget colours** → *Card style colours* draws
the style with its palette instead, as on the dashboard. The look is part of the launcher
template's key. Wear widgets use the watch's own card style.

In the builder, `ha-cards/uber-theme` is a container that takes a `theme` and `dark`.
`ha-cards/card-template` is the container a design that becomes a card design sits in: names and
titles inside it bind (`<entityId>.name`, `card.title`) as a template capture does.
`HaCardMeasurementsTest` keeps the policy's values in step with `HaUberTheme.all`. The showcase
previews are `Uber_*` in the `:previews` sheet, and the builder catalog shows Console itself in
`HaCard/UberThemeConsole`; the rest of the `:previews` showcases are in
[`UberThemePreviews.kt`](../../previews/src/main/kotlin/ee/schimke/ha/previews/UberThemePreviews.kt).

**Control dials and graphs.** The 270° dial of the thermostat, humidifier and light cards is
drawn per family too (`Dials.kt`; Console's knob in `MetersConsole.kt`), and so are graph rows
(`Charts.kt`): history sparklines, statistics bars and a text state's bar (one grammar
drawing for every theme, its colours the data's).

| Theme | Control dial | Sparkline | Bars |
|---|---|---|---|
| `classic` | round arc, dot at target | 2 px line on a hairline baseline | flat bars |
| `expressive` | fat arc, gap, stop dot, ringed target | thick line over a soft area in the track tone | capsules |
| `trinitron` | ring of 36 LED cells inside a ticked scale, white index | hairline trace on a dotted graticule, newest sample marked | stacked LED cells |
| `lcd` | 15 chunky blocks with ghosts, pointer bar | bar graph of segments with ghosts | chunky segments with ghosts |
| `braun` | hairline scale with ticks, pointer bar in the accent | hairline trace, the latest reading an orange dot | thin bars |
| `nixie` | electrode dots and a glowing filament, a lit bead at target | glowing filament | glowing columns |
| `console` | thermostat: plain set-point knob and printed scale, separate recessed readout; other dials: knob in a lamp ring | trace in a recessed screen | lamp-lit columns in a recessed screen |

**Controls and ink inside cards.** `haControlShape(classicDp, round)` gives a key, button, chip or
badge its shape under the theme: Classic keeps its own; the square-cornered themes (Trinitron,
LCD, Console) square controls off at their control corner; the soft ones keep circles and round
corners up to theirs. `haInk(color)` prints a marking accent (a calendar dot, the alarm keypad and
status ring, media controls, a dial's chip) in a monochrome theme's ink; given a capture-time
`Color`, it also makes it legible (`haLegible`): under any style but Classic an accent that
contrasts less than 3:1 with the card surface is mixed toward the primary text until it does, so a
green "Arm away" or a purple media accent doesn't sink into Console's blue panel. The alarm panel, media
control, calendar, area, picture, Bambu, weather and statistic cards take both.

**Wear and TV.** The Wear app has a **Card style** setting of its own (`WearPrefs.cardStyle`).
The activity plays dashboard, section and pinned cards through `WearRemoteCard`, including
container children, with the selected style and live bindings. Explicit phone card/type styles
are synced for all three lists; clearing them restores the watch choice. The persisted watch
selection is loaded before the first card capture.
Wear widgets apply it with `ProvideHaUberStyle`, which brings the instruments, type, shapes and
ink but keeps the watch's palette (the WearM3 colours its host updates); changing it (or the
watch theme) re-renders placed widgets (`refreshAllCardWidgets`). An explicit phone per-card or
per-card-type style override takes priority: the phone resolves `CardDesignOverrides.forCard` and
syncs `CardSummary.cardStyleOverride` with the pin, including when only the override changes.
Clearing it restores the watch-wide choice. An unknown style from a newer phone also follows the
watch choice. This field is persisted with the offline pin; the effective style is part of the
Wear template cache key. Variants, authors and device-specific server designs are still mobile
design selection features and are not transferred by this field. The TV kiosk has a card style
picker too (`TvPrefs.cardStyle`): its headline row is real cards (`TvKioskCards` — a light tile,
a thermostat and a humidity gauge from `TvDemoData.snapshot`), converted and played like the
dashboard's, so each style shows its own dials and meters there; the rest of the kiosk takes the
style's dark palette, corners, reading weight and ink.

**Feel and sound.** The app adds feedback for card actions on the host side, not in the
document: `rememberDashboardActionDispatcher(feedback = …)` cues each action that changes
something (`feedbackCueFor`: toggle on / off — read from the entity's current state — a key tap,
a confirm for an alarm, a reject when read-only mode drops an action or the call fails) and
plays it as a `HapticFeedbackConstants` haptic and, if the user turned **Interface sounds** on, a
quiet synthesised sound in the card style's voice (`SoundVoice`: a mechanical switch for Console,
a beep for LCD and Trinitron, a soft tick otherwise). The sounds are generated from code
(`FeedbackSynth.kt`), so there are no audio files to license. Navigation taps get nothing: their
ripple is enough. Remote Compose and the player also support in-document `HapticFeedback` and
`PlaySound` operations; a later step could let a card carry its own cue, which would reach
launcher widgets too.

## 6. Adoption checklist

When you add or change a part or a card:

1. No colour literals for chrome, only `haTheme()` roles. Data colours come from `HaStateColor`,
   `HaStatusColors` or a `HaMeterColor` rule.
2. No `N.rsp`: pick the `HaType` role for what the text is. Use `style = haTextStyle()` and,
   for readings, `fontWeight = haValueWeight()`, so uber themes reach the text.
3. A numeric reading is a `HaReading` built with `haReading(…)`, so its bindings are the hosts'
   and its derived values are computed in-document.
4. Draw with an existing Layer 2 meter before writing a new canvas. A new visual is a meter, not
   a card-private canvas: a `HaComponentSlot` with **one** grammar drawing (`GrammarMeters.kt`),
   which every theme draws in its own grammar. A theme that wants its own design of it overrides
   the slot. Never branch on `visualFamily()` in new code ([theme-kits.md](theme-kits.md)).
5. Give a measurement a presentation, or `RemoteHaAdaptiveMeasurement` in a Fixed-mode cell, and
   check the smallest and largest cells against adaptive-card-layouts.md's design-review checklist.
6. A new part that the builder should offer gets a `ha-cards` wrapper (scalar arguments only), a
   sticker and a policy entry.

### Console command and service surfaces

Every built-in Console button uses either `ConsoleControlFace` (a transport key with a pilot
lamp, or an on/off rocker) or `consoleKeyChrome` (a beveled key mount for text, number, selector
and compact icon controls). Apply the physical surface inside the existing target: do not add
a second action, change its label or reduce its touch area. Selected mode keys retain the
selection accent; disabled keys retain the original inert action and quiet ink.

`ConsoleTapeLabel` is the service label for unavailable or placeholder content. It accepts the
original `RemoteString`, so template labels keep their bindings. It owns no action. Availability
uses the existing visibility binding, and image notes sit behind the bitmap so successful loading
covers them. Tape is an instrument material: white paper with dark ink in either host mode.
See the [control audit](../design/evidence/console-controls-and-tape/README.md) for every owning path.
