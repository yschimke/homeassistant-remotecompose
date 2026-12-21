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
directives, `states` built from `entityId` (some seeded from the design's own values), event-declared
host actions, recipe canvases, slot contexts (a card surface tells the cards it holds to drop their
own chrome) and unwrapping (a dashboard card lowers the one card it holds in its place).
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

### Cards, rows and readings

The repaired ha-cards designs on ui.coo.ee place these too:

| Component | Reads | Writes |
| --- | --- | --- |
| `ha-cards/dashboard-card` (the dashboard card a design's root holds) | one card in `content` | That card in its place, with the dashboard card's modifiers first: a whole card (button, tile, gauge, thermometer, any of the converted cards) draws its own chrome. Anything else in it, such as a heading or an entity row, sits on the card surface. |
| `ha-cards/card-surface` (`HaCardSurface`) | `content` | A box clipped to 12 dp on the `WearM3.surfaceContainerHigh` surface with the 1 dp `outlineVariant` border, holding its content (with no chrome of its own inside another surface); the cards it holds (button, tile, gauge, surface) draw no chrome of their own, only their padding, as inside the component. |
| `ha-cards/dashboard-section` | `content` | A full-width box holding its cards. |
| `ha-cards/heading` (`HaCardHeading`) | `title`, `subtitle` | The title at 22 sp, or the subtitle at 17 sp, weight 500 in `onSurface`, padded 8 dp above and below. |
| `ha-cards/metric` (`HaCardMetric`) | `label`, `value`, `unit`, `entityId`, `valueColor` | A column padded 8 × 6 dp: the label at 13 sp in `onSurfaceVariant`, then the value at 24 sp, weight 600, and the unit at 13 sp. With `entityId` set, one text follows `<entityId>.state`, seeded `<value> <unit>`. |
| `ha-cards/tile` (`HaCardTile`) | `name`, `state`, `entityId`, `icon`, `toggleable`, `isOn`, `activeColor`, `inactiveColor` | The card chrome padded 12 × 8 dp around a row of a 32 dp chip (the accent at 20 % behind a 20 dp glyph) and the name (15 sp, weight 500) over the state (15 sp). The accent and tap are the button's. |
| `ha-cards/entity-row` (`HaCardEntityRow`) | the tile's properties | A 48 dp row: a 20 dp glyph, the name at 15 sp, and the state text, or for a toggleable entity a 36 × 22 dp switch whose track tweens on `isOn`. The tap is the button's. |
| `ha-cards/gauge` (`HaCardGauge`) | `name`, `value`, `min` (0), `max` (100), `unit`, `entityId` | The card chrome padded 14 × 12 dp around a centred column: a 72 dp canvas of two 180° arcs, stroke 10 dp with round caps, the track in `outlineVariant` and the value's share in HA gauge blue; the value at 24 sp, weight 600; the name at 15 sp and, with a unit, the range `min – max unit` at 12 sp, both in `onSurfaceVariant`. With `entityId` set the arc follows `<entityId>.numeric_state` and the value text `<entityId>.state`. |
| `ha-cards/thermometer` (`HaCardThermometer`, standard presentation) | `name`, `value`, `unit` (°C), `entityId` | A row of the 26 × 68 dp thermometer glyph, filled from the bulb by the reading's share of −10..40 °C (14..104 for a unit of exactly `°F`) in the comfort ramp's colour (blue below 10 °C, cyan to 18, green to 25, amber to 30, red above; the same stops in °F), and the value (24 sp, weight 600) over the name (13 sp). With `entityId` set they follow `<entityId>.numeric_state` and `<entityId>.state`. |
| `ha-cards/remote-switch-button` | `checked` | remote-m3-catalog's recipe for `remote-m3/switch-button`, under this catalog's id (proven there). |

### Theme colours

A design's own colours, such as a `layout/box` background naming a `colorToken`, are lowered
through the book's theme, `remoteJson.colors`: a token it does not declare is refused with its path
(`the theme colour \`…\` is not one the catalog's Remote JSON theme declares`). It declares every
token a design can name in this catalog, each as the named colour the app's player resolves and
that colour's value in the catalog's default theme (Remote Material 3's default dark scheme, which
`DefaultRemoteHaTheme` carries):

- **The colour picker's theme roles** (UI Builder's `CANVAS_COLOR_TOKENS`, which it suggests for
  every colour when a catalog lists none): each Remote Material 3 role as `WearM3.<role>`, the name
  `RemoteMaterialTheme.colorScheme.<role>` writes, which the Remote Kotlin export reads and a Wear
  widget host supplies. `background`, `surfaceContainerLow`, `surfaceContainer`,
  `surfaceContainerHigh`, `primary`, `onPrimary`, `secondary`, `onSecondary`, `tertiary`,
  `onTertiary`, `onSurface`, `onSurfaceVariant` and `outlineVariant` (and `outline`,
  `primaryContainer`, `onPrimaryContainer` beside them); `transparent` is clear. `surface` and
  `surfaceContainerHighest` have no Wear Material 3 role, so nothing on a device supplies them and
  the Remote Kotlin export cannot write them either: they stay refused rather than drawn as a
  colour of the book's own choosing.
- **The card theme's roles** the app's design compiler draws (`UiBuilderDesignCompiler.COLOR_TOKENS`,
  docs/architecture/app-card-studio.md): each as the `WearM3.<role>` `HaTheme.asNamedRemote` writes
  it under, so a host that pushes those names re-themes both alike.

| Token | Named colour | Default |
| --- | --- | --- |
| `accent`, `placeholderAccent` | `WearM3.primary` | `#FFE9DDFF` |
| `cardBackground` | `WearM3.surfaceContainerHigh` | `#FF494453` |
| `dashboardBackground` | `WearM3.background` | `#FF000000` |
| `sectionBackground` | `WearM3.surfaceContainer` | `#FF332E3C` |
| `primaryText` | `WearM3.onSurface` | `#FFF6EDFF` |
| `secondaryText` | `WearM3.onSurfaceVariant` | `#FFCAC4D0` |
| `linkText` | `WearM3.tertiary` | `#FFFFDCC2` |
| `divider` | `WearM3.outlineVariant` | `#FF615D67` |
| `placeholderBackground` | `WearM3.primaryContainer` | `#FF4D3D76` |
| `unknownAccent` | `WearM3.secondary` | `#FFDEE0FF` |
| `night` | `__rc_ha_night` (no host sets it) | `#FF000000` |

`night` is no theme role: the app's compiler bakes it per published theme, black in a dark one and
clear in a light one. The book declares the default (dark) theme's black under a name of its own,
so a JSON export draws the night scrim in every theme.

**Who sets these names on a device.** Only a Wear widget host pushes `WearM3.*` colours (the
watch's scheme, `wear/.../CardWidget.kt`). The phone's players, the launcher widget and the shared
`app-ui` hosts push text, numbers and flags, never colours, so on a phone a named colour draws at
the value the document carries. UI Builder exports a design once, in the default (dark) theme, so
`ha.coo.ee` sets the card theme's roles per theme when it publishes: each theme's copy of the
design gets that theme's value for each of the ten `WearM3.<role>` names in the table above
(`ThemeRoleColours.forTheme`, design-server), as the library bakes each theme. The publish check
lets a phone card read those names only at its theme's value. A picker role with no HA role
(`onPrimary`, `onSecondary`, `onTertiary`, `outline`, `onPrimaryContainer`, `surfaceContainerLow`)
has no per-theme value, so a phone card naming one is still refused; a Wear widget may.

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
| Heading: title, subtitle; dashboard section; metric: plain, bound by `entityId`; entity row: plain | 0 of 51,200 each |
| Card surface; dashboard card holding a heading; a tile in a dashboard card and on a card surface; a button on a card surface; a card surface in a card surface; tile: plain, toggleable; gauge: plain, bound, no unit | 69 of 51,200 each, the card's corners |
| Entity row: toggleable, on and off | 4 and 6 of 51,200, the switch track's anti-aliased edge one level off |
| Thermometer: 21.5, 5 and 28 °C, bound by `entityId`; 45, 68 and 90 °F | 0 of 51,200 each |
| Theme colours: a 64 × 48 dp `layout/box` filled with each card theme role (`accent`, `cardBackground`, … `unknownAccent`), against a box filled with the role as the components read it | 0 of 51,200 each, and the same named colour and default |

The status chip's paddings and text style are also compared at density 2.

The picker's Remote Material 3 roles are compared by name and default with
[`native/theme-colors.rc`](evidence/remote-json-recipes/native/theme-colors.rc), Remote Material 3's
default scheme captured under Robolectric with
[`RemoteMaterialThemeCaptureTest.kt.txt`](evidence/remote-json-recipes/RemoteMaterialThemeCaptureTest.kt.txt).
card-designs' `RemoteJsonThemeColoursTest` captures each of the compiler's tokens as it draws it
with no theme provided and holds the book's name and value to it, `night` included.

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
- **A design's theme colours.** The builder writes a background's theme colour as the book's value,
  a literal, where the app's compiler and the Remote Kotlin export write the named colour: the same
  pixels in the default theme, but a host that pushes `WearM3.*` re-themes a recipe's own colours
  and not those. A Wear widget carries link text as `WearM3.primary` and the unknown-state accent as
  `WearM3.onSurfaceVariant` (`WearWidgetColors.asHaTheme`), where the catalog's components and this
  book use `WearM3.tertiary` and `WearM3.secondary`.
- **Not written:** the button's semantics (its role, the icon's content description), its control
  lock and launcher-widget numeric actions, and the bar meter's `attribute` (refused with its path).
- **The status chip's accent** is a colour tween on `isOn` even for a literal, where the component
  writes a constant colour: the same pixels. Its colours are named resources in the recipe's
  document; the component writes unnamed constants.
- **The text's theme and font scale.** `RemoteText` is captured outside `RemoteMaterialTheme`, as the
  Remote Kotlin export writes a design that reads no theme token. Sizes are written in dp at the
  document's density, as remote-m3's recipes do; the component's sp also follow the host's font
  scale.

- **Readings.** The gauge's and thermometer's value texts are seeded with the value as written,
  whole numbers bare, where the components format it with Home Assistant's rules for the unit; the
  first state push replaces it. The gauge draws HA gauge blue, not severity colours. The
  thermometer restates only the standard presentation with no stated range; its ramp is the fill
  drawn once per band, each opaque only while the reading is in it (a colour tween's fraction must
  be a declared state, not an expression), in colours named `__rc_ha_ramp_*`.
- **The entity row's switch** is a canvas track and thumb; an unavailable toggleable entity keeps
  it, and the state text the component writes hidden behind it is not written.
- **Unwrapping** keeps the dashboard card's modifiers on the card it holds; a dashboard card holding
  `ha-cards/uber-theme` is refused, as the theme has no recipe.

There is no `ha-cards/remote-slider` in this catalog: the name is the one the design server's tests
use for a component it refuses. The other HA cards (thermostat, the other measurements, the
card-type parts, `ha-cards/uber-theme`) have no recipe yet. Images, a box's `contentAlignment` and
collapsible layouts are the builder's own elements, and `kobento/document` belongs to the kobento
catalog: none is this catalog's to restate.
