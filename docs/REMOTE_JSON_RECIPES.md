# Remote JSON recipes for `ha-cards`

The UI builder's JSON export lane (`RemoteDocumentJsonExporter` → `remotecompose-json` → `.rc`) is
what the hosted server's `export.rc` runs, on preview.coo.ee / ui.coo.ee and for ha.coo.ee. It runs
on a plain JVM and cannot call this catalog's components, so a component reaches that lane only
through a **recipe**: authoring JSON that restates what the real component writes. A component,
property, slot or event with no recipe is refused with its path, never dropped or approximated.

The recipes are declared in
[`ha-cards-catalog/ui-builder.policy.json`](../ha-cards-catalog/ui-builder.policy.json) as
`remoteJson`. compose-ai-tools (2.112.0 and later) publishes that block as
`statusSemantics.remoteJson` in the catalog's `ui-builder.json`, and the builder reads it from the
design's catalog. The engine and the template format are compose-ui-builder's
([`docs/design/REMOTE_JSON_RECIPES.md`](https://github.com/yschimke/compose-ui-builder/blob/main/docs/design/REMOTE_JSON_RECIPES.md),
`RemoteJsonRecipeBook`): this book uses its number, colour, string-choice and Boolean-default
directives, `states` built from `entityId`, event-declared host actions, and recipe canvases.
yschimke/remote-m3-catalog declares `remote-m3`'s book the same way.

## What has a recipe

Every `ha-cards` component the Sonos Era 100 designs drafted in UI Builder place (`button`, `icon`,
`bar-meter`, `status-chip`, `remote-text`), with every property they set:

| Component | Reads | Writes |
| --- | --- | --- |
| `ha-cards/remote-text` (Remote Material 3's `RemoteText`) | `text` (a literal, or string state), `fontSize` (a number, or number state), `fontWeight` (`normal`, `medium`, `bold`), `color`, `maxLines` (an integer, or a whole float such as `1.0`) | A text at the size in dp, weight 400/500/700 and colour given, and `RemoteText`'s own defaults where unset: 12 sp, weight 400, white. |
| `ha-cards/status-chip` (`HaCardStatusChip`) | `status`, `isOn` (unset is off), `entityId`, `activeColor`, `inactiveColor` | A row padded 8 × 4 dp holding an 8 dp dot and 12 sp text, both in a colour tween from the inactive to the active colour (HA grey and amber by default) on `isOn`. With `entityId` set, `isOn` and `status` follow `<entityId>.is_on` and `<entityId>.state`, declared by the recipe, as `HaCardStatusChip(entityId = …)` binds them. |
| `ha-cards/icon` (`HaCardIcon`) | `icon` (a key of `HaCardIcons`; an unknown key draws `home`), `color` (HA amber by default), `sizeDp` (an integer or float; 24 by default) | A box of that size holding a canvas that scales the glyph's 24-unit viewport onto it and fills the glyph in the tint. Each glyph is a path resource of the points `HaCardIcon` writes, named by key. |
| `ha-cards/bar-meter` (`HaCardBarMeter`) | `value`, `min` (0), `max` (100), `entityId`, `vertical`, `color` (HA gauge blue, `#FF03A9F4`) | A canvas: a fully rounded track in the `WearM3.outlineVariant` role, then the value's share of it, `(value − min) ÷ (max − min)` clamped to 0..1, left to right or bottom to top. Equal bounds (`min` = `max`) mean no stated range, as in `HaCardBarMeter`'s `rangeOrNull()`, so the share is `value ÷ 100`. With `entityId` set, `value` follows `<entityId>.numeric_state`. |
| `ha-cards/button` (`HaCardButton`) | `name`, `entityId`, `icon`, `showName` (true), `toggleable`, `isOn`, `activeColor`, `inactiveColor`, `action` | The card: a 12 dp rounded `WearM3.surfaceContainerHigh` surface with a 1 dp `WearM3.outlineVariant` border, padded 12 × 8 dp, around a column of a 48 dp icon chip (the accent at 20 % behind a 28 dp glyph in the accent) and, unless `showName` is false, the name at 15 sp, weight 500, one line, ellipsised. The accent is the active colour, or for a toggleable button a tween on `isOn` (`<entityId>.is_on`); with `entityId` set it dims while `<entityId>.is_available` is 0, as does the name. A tap sends what the component sends (below). |

### The button's tap

The recipe's `click` event declares the component's own host actions, with the payloads
`HaAction`'s and `HaEntityAction`'s serializers write (rc-components' `Json`, its default `type`
class discriminator holding the subclass's serial name):

| The button has | It sends |
| --- | --- |
| no `entityId` | nothing |
| `entityId` and `action` | `ha.entity_action`, `{"entityId":"<entityId>","action":"<action>"}` |
| `entityId`, `toggleable` | `ha`, `{"type":"ee.schimke.ha.rc.components.HaAction.Toggle","entityId":"<entityId>"}` |
| `entityId` only | `ha`, `{"type":"ee.schimke.ha.rc.components.HaAction.MoreInfo","entityId":"<entityId>"}` |

The proof compares these payloads with the ones in the component's own document.

## Evidence

[`evidence/remote-json-recipes/`](evidence/remote-json-recipes/) holds the native documents and
renders:

- `HaCardStatusChip`, `HaCardIcon`, `HaCardBarMeter` and `HaCardButton` are written on rc-players'
  creation API in `commonMain`, so the proof test captures them on the JVM itself
  (`captureCommonRemoteDocument`); `native/status-chip-*.rc` are copies for reading.
- `native/text-*.rc`: Remote Material 3's `RemoteText`, which links on Android only, captured under
  Robolectric with [`RemoteTextCaptureTest.kt.txt`](evidence/remote-json-recipes/RemoteTextCaptureTest.kt.txt)
  on remote-material3 1.0.0-alpha17 and androidx.compose.remote 1.0.0-alpha25, the versions this
  repository pins.

[`RemoteJsonRecipeProofTest`](../ha-cards-catalog/src/jvmTest/kotlin/ee/schimke/ha/cards/RemoteJsonRecipeProofTest.kt)
(`:ha-cards-catalog:jvmTest`, so `./gradlew test` runs it) exports its fixtures with the book
exactly as published, compiles them with the released compiler, and compares them with the native
documents: each text's style as the player decodes it, the paddings, the bound names, the colour
tweens and the buttons' host-action payloads. Both documents are then played by the Compose
Multiplatform player and compared pixel by pixel, with bound states pushed where a fixture binds
them ([`renders/`](evidence/remote-json-recipes/renders/): native above, recipe below).

| Document | Differing pixels (> 8/255) |
| --- | --- |
| Text: default, `maxLines = 1`, styled (18 sp bold `#FFF2EFEA`, `maxLines = 1.0`), medium (13 sp) | 0 of 51,200 each |
| Status chip: on, off, unset `isOn`; bound to states; bound by `entityId` with the design's colours, pushed on and off | 0 of 51,200 each |
| Icon: each of the 14 keys and an unknown key; `sizeDp` 40 as an integer and as a float | 0 of 51,200 each |
| Icon at density 2 | 0 of 204,800 |
| Bar meter: 45 of 0..100 in `#FF38BDF8`; 130 of 100..160; 140 (clamped); width only, no height; vertical; bound by `entityId`, seeded and pushed to 80; equal bounds (50 of 0..0, 30 of 40..40, vertical, and bound) read as 0..100 | 0 of 51,200 each |
| Button: plain; more-info; toggleable; the designs' entity action (no name, own colours); toggleable pushed on, off and unavailable | 69 of 51,200 each, all on the card's four rounded corners (below) |

The status chip's paddings and text style are also compared at density 2.

A real design (`sonos-era100-card.json`, the Sonos media card `eval-sonos-era100-opus55-v2`, in the
test resources) is exported whole, compiled and played (`renders/sonos-era100-card.png`): its texts,
its chip's and meter's bound states and its three buttons' taps are all in the document.

## What differs, and why

Each recipe lists its own gaps under `gaps`. In short:

- **The button's border** is a rounded `outlineVariant` background under the surface, inset by 1 dp,
  where the component writes a border modifier. The stock authoring parser writes `border` only in
  its legacy drawing (a stroke centred on the edge, half of it clipped away) and with a literal
  colour, never the named role. The anti-aliased pixels on the card's four corners differ by up to
  11/255; the proof allows the button 80 such pixels.
- **The icon glyphs** are path resources of `HaCardIcon`'s own points, named `__rc_ha_icon_<key>`
  (the engine expands no placeholder in an object key, so they cannot be per instance). An SVG
  `drawPath` would be shorter, but the stock parser pads its path data with trailing zeros, which
  the player's strict decoder refuses. The glyph is filled in the tint, where `RemoteBasicIcon`
  fills it black under a `SRC_IN` filter of the tint: the same pixels for an opaque tint.
- **The button's chip** is a canvas circle in the accent at 20 % alpha, where the component clips a
  background of the accent at 20 %: a colour reference has no alpha the format can scale.
- **`isAvailable`** is a recipe property the component does not have: it carries
  `<entityId>.is_available`, which the component binds itself. A design leaves it unset.
- **Motion and ambient mode.** The toggle's accent and the meter's value snap to a new state, where
  the components ease them (0.2 s, 0.45 s) and settle them in ambient mode (`host.ambient`).
- **Theme roles.** The surface, border, track and ink are the named `WearM3.*` roles the components
  read, so a host that pushes them re-themes both alike; the unavailable look's derived colours
  (`onSurfaceVariant` at 30 %, `onSurface` at 50 %) are literals.
- **Not written:** the button's semantics (its role, the icon's content description), its control
  lock and launcher-widget numeric actions, and the bar meter's `attribute` (refused with its path).
- **The status chip's accent** is a colour tween on `isOn` even for a literal, where the component
  writes a constant colour: the same pixels. Its colours are named resources in the recipe's
  document; the component writes unnamed constants.
- **The text's theme and font scale.** `RemoteText` is captured outside `RemoteMaterialTheme`, as the
  Remote Kotlin export writes a design that reads no theme token. Sizes are written in dp at the
  document's density, as remote-m3's recipes do; the component's sp also follow the host's font
  scale.

There is no `ha-cards/remote-slider` in this catalog: the name is the one the design server's tests
use for a component it refuses. The other HA cards (tile, gauge, thermostat, measurements, the
card-type parts) have no recipe yet.
