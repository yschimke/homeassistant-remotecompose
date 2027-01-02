# Live card updates

A rendered card is a captured RemoteCompose (`.rc`) document — a static
byte stream. Home Assistant entity values change constantly, so every
card needs a path from "new entity state" to "what the user sees". There
are exactly **two** such paths, and every card must use one of them.

This document is the contract. **Path 1 is the default and the goal for every
card** ([design principle 10](../design/design-principles.md#10-named-slots-not-baked-values));
path 2 is for structure only, and each field a card re-encodes for is justified in
[card-update-audit.md](card-update-audit.md). A third, experimental way is assessed in
[card-player-extensions.md](card-player-extensions.md). When you add or change a card converter,
decide which path it takes and follow the rules below — otherwise the
card silently goes stale on live data (the failure mode is invisible in a
screenshot test, which renders a single frozen snapshot).

## The two update paths

### 1. Named bindings — the default, preferred path

The converter bakes **host-reproducible** named bindings into the
document via `LiveValues`, and a host pushes new values by name into the
running player with no re-encode. The player swaps the value in place;
the document bytes never move.

The contract — names baked by `LiveValues` (rc-components), values
derived by `HaLiveBindings` / `cardSnapshotBindings` (the host):

| Binding | Type | Host value |
| --- | --- | --- |
| `<id>.state` | string | `formatState(entity)` — the **formatted** display string |
| `<id>.is_on` | bool | `HaLiveBindings.isOn(id, state)`: the typed `HaEntity.isActive` (climate `heat`/`cool`/…, cover `open`/`opening`/`closing`, lock `locked`, media `playing`, …), else `state == "on"` or `"open"`. Converters seed `LiveValues.isOn` from the same function. |
| `<id>.is_available` | bool | `HaLiveBindings.isAvailable(state)`: false for `unavailable` / `unknown`. Entity rows, tiles, glance cells and buttons read it to dim the entity and swap its accent for a neutral one, so an entity going offline or coming back restyles without a re-encode. Converters seed it through `HaStateColor.toggleAccentFor` (false too for a configured entity missing from the snapshot). |
| `<id>.numeric_state` | float | parsed numeric state (gauges/arcs derive their sweep in-document) |
| `<id>.state_int` | int | domain-keyed variant (alarm panel today) |
| `<id>.name` | string | `HaLiveBindings.name`: the entity's `friendly_name`, else its id. A card showing the entity's own name (the logbook's rows) binds it, so a rename in Home Assistant needs no new document; a configured `name:` stays a literal. |
| `<id>.last_changed` | int | `HaLiveBindings.lastChanged`: HA's `last_changed` as whole Unix seconds, 0 when unknown. A document shows it relative to the player's own clock with `relativeTimeText` ("just now", "5 min ago", "3 h ago", "2 days ago", then the date), so the label keeps moving with no host timer and no push. Whole numbers keep the subtraction exact. rc-player redraws a document that reads the epoch every second; the AndroidX player shows the label as of its last draw, so a launcher widget keeps the label of its last update. |
| `<id>.last_changed_offset` | int | `HaLiveBindings.lastChangedOffset`: the UTC offset, in seconds, in force at `last_changed` in the host's display zone (the app's `HaClock` zone, the add-on's zone, the browser's); 0 when unknown. `relativeTimeText` adds it for the date line, so a change dated across a daylight-saving switch lands on its own day: the player knows only its offset now. |
| `<id>.current_temperature`, `<id>.target_temperature` | float | `HaLiveBindings.attributeFloats`: a climate entity's `current_temperature` and `temperature` attributes (its state is the mode, so it has no `numeric_state`). A missing attribute — a thermostat switched off has no set point — is pushed as `HaLiveBindings.ABSENT` (−9999, not NaN), so the document clears it instead of keeping a stale value. The `ha-cards/thermostat` builder dial computes its fractions and labels from them in-document |
| `<id>.current_humidity` | float | `HaLiveBindings.attributeFloats`: a climate entity's room humidity, `ABSENT` when it reports none. |
| `<id>.hvac_action_code`, `<id>.preset_code` | float | `HaLiveBindings.hvacActionCode` / `presetCode`: a climate entity's `hvac_action` and `preset_mode` as their positions in `HVAC_ACTIONS` and `CLIMATE_PRESETS` (wire keys, only appended to), 0 for none or an unlisted word. A document can't compare text, so the round thermostat (`ha-cards/round-thermostat`) glows while heating and shows its eco leaf from these. Always pushed for a climate entity. |

The golden rule: **a binding's value must be reproducible by the host
from the entity state alone, identically to what the converter bakes.**
`formatState` is the canonical formatter and the host runs it, so bake
`LiveValues.state(id, formatState(entity))` — never a bespoke per-card
string under `<id>.state`, or the host's `formatState` push will clobber
it. Format *in the document* (RemoteCompose ops on `numeric_state`) or
push a value the host can reproduce. If you can't, use path 2.

Hosts: in-process (`CachedCardPreview.pushSnapshotBindings`) and the
add-on stream (`addon-server` `StreamRoute`). Both read `HaLiveBindings`
so they stay in lockstep.

A card design template (library or someone's own) may also read the
**shared values** every home has under a fixed entity id, in a
named-value domain of their own beside `USER:`,
`HA:<entity_id>.<value>` (`HA:sun.sun.elevation`): `HaSharedValues`
derives them from the snapshot, and `CardDesignTemplates.playback` and
the shared `templateBindings` push them beside the slot bindings. They
follow the same rule: host-reproducible from the snapshot alone. See
[Shared values](app-card-studio.md#shared-values-haentity_idvalue).
The web card pushes the same ones (`sharedBindings` in `embed/ha-card.js`): keep the two in step.

### 2. Document re-encode — for baked content

Some content can't be a host-reproducible binding: a forecast strip, a
history sparkline, a to-do / calendar list, an arc fill
fraction, a per-card-formatted label. For these, the converter overrides
`CardConverter.dataSignature` to return a fingerprint of the
snapshot-derived content it bakes. The dashboard folds that signature
into the card's render cache key, so the document **re-encodes** whenever
the content changes — and skips the named-binding push for that card (so
the fresh formatted bake isn't clobbered by a raw value).

```kotlin
override fun dataSignature(card: CardConfig, snapshot: HaSnapshot): String =
  cardDataSignature(cardEntityIds(card), snapshot)
```

Hosts read the signature through `CardRegistry.cardDataSignature`, which asks the
registry-aware `dataSignature(card, snapshot, registry)`: a container (vertical / horizontal stack,
grid) folds in its children's signatures (`childrenDataSignature`, null only when every child is),
and a conditional answers with its shown card's. An entity filter always has one: which entities
match is baked into its document, so its signature is the matching ids plus the shown card's
signature (or, for a binding card, its entities' `cardDataSignature`). A re-encode card nested
in a grid therefore re-encodes the grid's document, while a grid of binding cards keeps the
binding push. Never call `converter.dataSignature(card, snapshot)` directly from a host.

Use a custom signature when the entity id isn't in a standard `entity:` /
`entities:` field (`cardEntityIds` won't find it — e.g. Bambu's
`printer:`), or to *exclude* a volatile attribute that would re-encode
every frame (e.g. `media_position` ticks every second — exclude it, the
progress bar is baked).

Re-encoding is more expensive than a binding push, doesn't animate, and
rules the card out of card designs, so path 1 is the default. Reach for path 2
only for structure that genuinely can't be a slot, and record each field and
its reason in [card-update-audit.md](card-update-audit.md). A missing binding
kind is not such a reason: add it (a `state_int` mapping, an attribute float,
a recipe) as the shutter cards did.

### Relative times

`formatState` shows a timestamp (`device_class: timestamp`, and `event` / `button` /
`input_button` / `scene` entities) as a relative time — `3 h ago`, `in 5 min` — and as a date
once it is a week or more away. That label moves with the clock, not the entity, so it is baked
by the host rather than computed in-document, and refreshed on a tick:

- Binding cards: a dashboard provides `LocalRelativeTimeTick` (`rememberRelativeTimeTick()`, every
  20 s); `CachedCardPreview` re-runs its push for cards whose entities `isRelativeTimeState`.
  Pushes are deduplicated, so a tick that rolls no label over writes nothing.
- Re-encode cards: `cardDataSignature` folds the current label in, and the dashboard re-reads
  the signature on the same tick.
- Previews, tests and hosts without a tick never refresh it on their own (the default tick never
  advances): their label is as of the last snapshot. Fixtures with fixed past timestamps render
  as dates, so screenshots stay stable.

## First frame shows current data; only updates animate

A card's first frame must already show the entity's current values. Motion
is for **changes** the user can watch happen — a toggle flipped, a gauge
moving to a fresh reading — never for a card arriving on screen. Scrolling
a long dashboard creates and disposes players constantly, so anything that
animates "into place" on load plays on every card, every scroll.

How the pieces keep to it:

- **The player starts settled.** rc-player's tween and spring runtimes
  take the first value they evaluate as both start and target; only a
  later change animates. So a document played with the right values from
  frame one never animates in.
- **Hosts seed values before the first frame.** A value delivered from a
  `LaunchedEffect` / `snapshotFlow` lands a frame late and becomes a
  "change" — a tween from whatever the document baked. `CachedCardPreview`
  pushes the current snapshot's bindings into the Compose player's named
  values when it creates them, `HaRcComposePlayer` seeds its player map
  from them synchronously, and `RemoteComposeCard` does the same for the
  shared hosts. Effects only carry *later* snapshots. This matters most
  for cached documents: their bytes hold the values of their first
  capture, which can be long stale by the time the card scrolls back.
- **Converters animate bindings, not appearance.** Wrap a bound `0..1` fraction in
  `animateRemoteFloat(fraction, haMotion().<token>)` so updates move by the card style's motion
  scheme ([animation-first design systems](../design/animation-first-design-systems.md));
  don't add an entrance animation (a sweep from zero, a fade or scale in)
  to a card or part. A tween that only ever starts from a constant is an
  entrance animation.
- **Re-encode cards (path 2) don't animate at all**: each data change is a
  new document, which starts settled.

`FirstFrameLiveValuesTest` guards the host side: a cached document replayed
under a newer snapshot must never draw the stale bake, frame by frame.

## Checklist for a new / changed converter

1. Does every dynamic value the card shows update on live data? Walk each
   `Remote*` value and ask "how does this change when HA changes?"
2. For each: is it a **host-reproducible** binding (`state`, `is_on`,
   `numeric_state`, `state_int`)? Bake it with `LiveValues`, using
   `formatState(entity)` for `<id>.state`.
3. Anything else: derive it **in-document** from those bindings (a
   fraction, a colour, a "· 40 %" suffix, which buttons are enabled), or add
   the binding kind it needs (step 6). Only structure — a list whose length
   changes, a series, a forecast strip — makes a card a **re-encode** card
   (`dataSignature`), and each such field goes in
   [card-update-audit.md](card-update-audit.md) with its reason.
4. Never bake a bespoke string under `<id>.state`. The host pushes
   `formatState` there; a custom string belongs under a different
   `LiveValues.named(id, "…_label", …)` suffix (refreshed by re-encode)
   or computed in-document.
5. Does the card arrive on screen already showing current data? Animate
   bound values on change only — no entrance animation (see
   [First frame](#first-frame-shows-current-data-only-updates-animate)).
6. New typed bindings (a new suffix, a new domain `state_int` mapping)
   must be taught to **both** hosts: add the derivation to
   `HaLiveBindings`, the push to `cardSnapshotBindings` /
   `pushSnapshotBindings`, and the emit to `StreamRoute`.

## Card matrix (current)

- **Binding (path 1):** the shutter cards (`custom:enhanced-shutter-card`,
  `custom:garage-shutter-card`: the door's height, motion arrow, which buttons show and work, and
  the "· 40 %" state line are computed in-document from `<id>.state`, `<id>.state_int`
  (`HaLiveBindings.coverStateInt`) and the `current_position` / `supported_features` floats; a
  card design gets the floats from the `cover` binding recipe, and only `assumed_state` is shape),
  entity, glance, tile (a plain one — a tile that bakes a
  `state_content` line, a climate `hvac_action` badge or `features:` re-encodes, see below; a
  metered sensor tile's glyph reads `<id>.numeric_state`, decided from `device_class` and unit so
  it is baked even while the sensor is unavailable, and on the design path the template's `tile`
  binding recipe rests a non-numeric slot at 0; a cover tile's default line, HA's `state` ·
  `current_position` ("Open · 70 %"), is computed in-document from `<id>.state` and the
  `<id>.current_position` float, which a card design gets from the `cover` binding recipe; a
  UI Builder design compiled for a cover tile that picks a number by `cover.s0.is_on`, such as a
  door's angle, follows that float instead, eased between reported positions, see
  [card-design-server.md](card-design-server.md#photo-with-controls)),
  area, entities,
  button (its `show_state` line is `<id>.state`), picture-entity (its `entity_picture` URL loads in place:
  the in-app capture bakes a placeholder per entity (`StablePictures`), the
  player's loader resolves it to the live URL, and a rotated camera token or
  new frame is a new image epoch for the same document — see "Measuring
  rebuilds" below), gauge
  (`numeric_state`; the severity band is picked in-document), markdown (`.state` tokens + Jinja `templateValues`),
  logbook (one row per configured entity: `<id>.name`, `<id>.state`, and `<id>.last_changed`
  shown relative to the player's clock, dated with `<id>.last_changed_offset`).
  Every typed measurement (thermometer, battery, arc / bar meters) is path 1 by construction:
  `HaReading` binds `<id>.state` and `<id>.numeric_state`, and the fill fraction and band colour
  are computed in-document ([card-component-system.md](card-component-system.md)). The
  `ha-cards/thermostat` builder component is path 1 as well, through the climate temperature
  floats; the `thermostat` *converter* still re-encodes (its accent follows `hvac_action`).
- **Web and desktop** draw a card no library design covers with the same converters
  (`ConvertedCard` over `ConvertedCards`), so both paths apply there too: a new signature
  re-encodes in the page, anything else is a named binding on the shown document.
- **Re-encode (path 2):** a tile with baked extras (`TileContent.bakes`: the climate /
  humidifier / valve default secondary line such as "Heat · 22.8 °C", any other configured
  `state_content`, the `hvac_action` badge, or `features:` whose stepped `set_temperature` payloads,
  selected mode and sliders' resting values are baked ([slider-controls.md](slider-controls.md)); its
  line goes under `<id>.state_label`, never `<id>.state`; on web and desktop a tile's
  `state_content` is path 1: it plays the plain tile's design, keyed with the tile's own icon, and
  pushes the composed line as `<slot>.state`),
  sensor (its history sparkline; on the design path the samples are `SeriesDesign` slot bindings),
  alarm-panel (its button row is the configured ARM states while `disarmed` and DISARM in every
  other state, as in HA; the status variants still switch on `state_int`, and on the design path
  the `disarm_row` property picks the template), entity-filter (which entities match),
  calendar, to-do, history-graph,
  statistics-graph, statistic, map, weather-forecast, thermostat /
  humidifier / light (arc fill + labels), media-control, Bambu (AMS /
  print status). Markdown also re-encodes on Jinja template changes via
  `templateValues`.
- **Static / self-driven:** heading, clock (RemoteCompose time ops),
  unsupported.
- **Wear container level** (not a card, the container around one on the watch): path 1. A battery,
  humidity or percentage sensor's container fills or rings with its reading from
  `<id>.numeric_state`, computed in-document; see
  [wear-container-design.md](wear-container-design.md).

## Entity icons

Cards draw Home Assistant's own icons, in Material Design Icons (`HaIconMap`, over core's icon
tables generated by `scripts/generate-ha-icon-tables.py`, drawn from the full MDI catalog in
`:rc-mdi-icons`). Many of them follow the entity's state, and a binding card's
document is captured once — often from a card design captured in another state — so each kind of
state-following glyph has its path:

- **On/off pairs** (a light's `lightbulb-off` / `lightbulb`, a door sensor's `door-closed` /
  `door-open`): path 1. `HaIconMap.entityIcons` gives both glyphs and the component bakes both,
  each tinted transparent outside its own state off `<id>.is_on` (`HaToggleAccent.activeIcon`).
  A component without an `is_on` binding draws `HaIconMap.resolve`, which for these entities is
  the pair's non-negated glyph whatever the state. `is_on` is false while the entity is
  unavailable or unknown too, where HA draws the rule's default — the on glyph for a light or a
  fan — so those pairs also show their on glyph while `<id>.is_available` is false. Widgets
  (Fixed mode) carry no availability binding, so there the glyph is chosen at capture.
- **Other state glyphs** (sun, alarm panel, weather, lock, cover, update, person, …): the
  converter bakes the current state's glyph and `cardIconSignature` changes with it. The app's
  dashboard folds that into the card's cache key, so the card re-encodes when the glyph changes
  while values keep arriving as bindings. Other hosts (TV kiosk, Wear, add-on stream, launcher
  widgets) don't fold it in yet, so there these glyphs refresh only on their next re-encode.
- **Numeric ranges** (a battery's level): `resolve` draws the level-independent glyph (`battery`);
  `HaIconMap.resolveForState` gives the level's glyph for content re-encoded with it.

Card designs never see a state-following glyph in their properties: `valuesNeverChangeTheProperties`
holds.

## Measuring rebuilds

Path 2, and every snapshot-derived part of the app's cache key (the icon and visibility signatures,
Jinja `templateValues`), rebuilds a card's document while it is on screen. In the
app that is the cost to drive to zero: a launcher widget re-encodes by design, an in-app card
should take live data as bindings. Three measures:

- **`CardRebuildReplayTest`** (`app/src/test`): an hour of demo mode's values, every card slot on
  every demo board, sampled every 10 s through the same key functions `CardSlot` and
  `CachedCardPreview` use. It writes `app/build/reports/card-rebuilds.md`: rebuilds per slot per
  hour by card type and reason, and whether each is an encode (converter cards). Run it after
  changing a converter.
- **`CardRebuilds`** (`rc-converter`): `CachedCardPreview` counts each second document a slot plays
  while it stays composed, by card type, reason (`CardSlot`'s `cardSlotRebuildReason`: `data`,
  `icon`, `visibility`, `template`; `picture` when a slot gains or loses a picture; or the user's own `config` / `theme` / `epoch`) and
  cost (`encode`, `decode`, `none`). The phone sends the ten most frequent buckets as `card_rebuild`
  Analytics events each time it goes to the background, with `fg_seconds` to make them rates.
- **`harc:rebuild`** trace sections, one per rebuild: `DashboardScrollJankBenchmark` reports them,
  and `LiveUpdateBenchmark` idles on the demo Security board for a minute, where every capture,
  decode or rebuild is live data that missed the binding path.

Pictures load in place. The player fetches a document's images once per (document, loader), so a
new `entity_picture` URL used to be a new document: on the demo boards the largest share of
rebuilds. Now the document doesn't name the URL. A template names its pictures by slot
(`rc-slot://`), and an in-app converter capture by entity (`CachedCardPreview(stablePictures =
true)` with content rendered from `StablePictures.snapshot`: `rc-entity-picture://<id>`); the
player's `SlotResolvingImageLoader` resolves either to the live URL as it loads. A new URL is a
new `imageEpoch` for `HaRcComposePlayer`, which fetches the same document's pictures again
through a new loader identity, drawing the last ones until they land. Only whether a slot has a
picture (an image or an icon) stays in the key (`StablePictures.presence`). The AndroidX View
player (a launcher widget, or the fallback) has no epoch: a launcher widget keeps the real URLs in
its key, and the in-app fallback replaces its View for a new picture.

Any rebuild still has to look seamless, so:

- **One player per card.** `HaRcComposePlayer` keeps the card's player across documents
  (rc-players 2.17.5): the new document draws the last one's pictures and size until its own load,
  and a picture already in Coil's memory is drawn on its first frame (`RcImageLoader.cached`, from
  `CoilBitmapLoader` and a template's `SlotResolvingImageLoader`).
- **Captures off the main thread.** A rebuild that has to capture (a converter card whose key
  moved) runs on `Dispatchers.Default` while the slot keeps drawing its last document, then swaps.
  Only a slot's first document is captured in place, so a card still arrives showing current
  data. Previews and tests (a frozen clock) capture in place.

## Known follow-ups

- History sparkline points are live only on the design path: a sensor or
  history-graph card played from its design binds `<slot>.numeric.<i>`,
  `<slot>.series_min` and `<slot>.series_span` (`SeriesDesign`), and a text
  state's bar its runs (`StateHistory`). A bar's window ends at "now" as of the
  last push, so between updates it stands still. A card
  outside its design's config keys (`TEMPLATE_CONFIG_KEYS`; layout keys such as
  `grid_options` never count, `framedDesignProperties`) still bakes its points
  and re-encodes on `dataSignature`.
