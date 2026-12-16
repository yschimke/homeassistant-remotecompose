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
`RemoteJsonRecipeBook`). yschimke/remote-m3-catalog declares `remote-m3`'s book the same way.

## What has a recipe

| Component | Reads | Writes |
| --- | --- | --- |
| `ha-cards/status-chip` (`HaCardStatusChip`) | `status` (a string literal, or string state), `isOn` (a Boolean literal, or bool state) | A row padded 8 × 4 dp holding an 8 dp dot and 12 sp text, both in HA amber when on and grey when off. Bound to the states `<entity>.is_on` and `<entity>.state`, it writes the same colour tween on `is_on` that `HaCardStatusChip(entityId = …)` writes. |
| `ha-cards/remote-text` (Remote Material 3's `RemoteText`) | `text` (a string literal, or string state), `maxLines` (an integer literal) | `RemoteText`'s own default style: 12 sp, weight 400, white, the default family. |

## Evidence

[`evidence/remote-json-recipes/`](evidence/remote-json-recipes/) holds the native documents:

- `native/status-chip-*.rc`: `HaCardStatusChip`, written on rc-players' creation API in
  `commonMain`, so it is captured on the JVM by the proof test itself (`captureCommonRemoteDocument`,
  density 1) and the copies here are for reading.
- `native/text-*.rc`: Remote Material 3's `RemoteText`, which links on Android only, captured under
  Robolectric with [`RemoteTextCaptureTest.kt.txt`](evidence/remote-json-recipes/RemoteTextCaptureTest.kt.txt)
  on remote-material3 1.0.0-alpha17 and androidx.compose.remote 1.0.0-alpha25, the versions this
  repository pins. `text-styled.rc` and `text-medium.rc` record what `fontSize`, `fontWeight` and
  `color` write, for when the format can read them (below).

[`RemoteJsonRecipeProofTest`](../ha-cards-catalog/src/jvmTest/kotlin/ee/schimke/ha/cards/RemoteJsonRecipeProofTest.kt)
(`:ha-cards-catalog:jvmTest`, so `./gradlew test` runs it) exports its fixtures with the book
exactly as published, compiles them with the released compiler, and compares them with the native
documents: each text's style as the player decodes it (size, weight, colour or colour reference,
family, alignment, line count), each padding, the bound names and the colour tween. Both documents
are then played by the Compose Multiplatform player and compared pixel by pixel
([`renders/`](evidence/remote-json-recipes/renders/): native above, recipe below).

| Document | Differing pixels (> 8/255) |
| --- | --- |
| Status chip, on (`status-chip-on`) | 0 of 51,200 |
| Status chip, off (`status-chip-off`) | 0 of 51,200 |
| Status chip bound to `media_player.kitchen`, pushed on and "Playing" | 0 of 51,200 |
| Status chip bound to `media_player.kitchen`, pushed off and "Paused" | 0 of 51,200 |
| Text (`text-default`) | 0 of 51,200 |
| Text, `maxLines = 1` (`text-maxlines`) | 0 of 51,200 |

The status chip's paddings and text style are also compared at density 2.

## What is refused, and why

Each recipe lists its own gaps under `gaps`. A real design (`sonos-era100-card.json`, a Sonos media
card drafted in UI Builder, in the test resources) is exported by the proof too: with these recipes,
every refusal it gets is a property below, a component without a recipe, or a lowering that is the
engine's (`draw/canvas`, row and column arrangement).

### Properties the recipe format cannot read yet

These are refused with their paths (`nodes.<id>.properties.<name>: the <component> recipe has no
lowering for it`). Each needs a directive the format does not have:

| Needs | Properties |
| --- | --- |
| A number property, scaled to the document (`$dp` reads a template literal only, `$int` an integer literal only) | `remote-text.fontSize` (every ha-cards design sets it), `remote-text.maxLines` held as a float, `icon.sizeDp`, `bar-meter.value`/`min`/`max` |
| A choice from a `string` property (`$switch` reads `enum` literals only; this catalog's choices are Kotlin `String` parameters, so designs hold them as `string`) | `remote-text.fontWeight`, `icon.icon` and `button.icon` (which pick the icon's path data) |
| A colour property (`#AARRGGBB` literal, with a default) | `remote-text.color`, `status-chip.activeColor`/`inactiveColor`, `button.activeColor`/`inactiveColor`, `icon.color`, `bar-meter.color` |
| A state name built from a property | `entityId` on every component (`<entityId>.is_on`, `<entityId>.state`, `<entityId>.numeric_state`). Bind the properties to those states instead: the status chip then writes what its `entityId` form writes. |
| A default for an unset Boolean (`$fraction` reads a set Boolean only) | an unset `status-chip.isOn` |

### Components without a recipe

- `ha-cards/button` draws an entity icon (`HaCardIcons`, a Material icon's path data), shows or
  hides its name on `showName`, and sends a host action on a tap (toggle, more-info, or the named
  `action`). It needs the choice and colour directives above, a conditional on a Boolean, and host
  actions, which the JSON lane refuses ("a host action is exported by the Remote Kotlin lane").
- `ha-cards/icon` needs the choice (its key picks the path data), colour and number directives.
  Its body would be a canvas drawing the icon's path, which compose-ui-builder's engine accepts as
  a recipe body from its next release (compose-ui-builder#1526); the canvas alone does not unblock
  it, since the key and the tint are what it cannot read.
- `ha-cards/bar-meter` needs the number and colour directives, and `entityId` the bound name.
- The other HA cards (tile, gauge, thermostat, measurements, the card-type parts) have none yet.

There is no `ha-cards/remote-slider` in this catalog: the name is the one the design server's tests
use for a component it refuses.

### The rest of the gaps

- **The status chip's accent** is a colour tween on `isOn` even for a literal, where the component
  writes a constant colour: the same pixels.
- **The status chip's colours** are named `__rc_ha_active` and `__rc_ha_inactive` in the recipe's
  document; the component writes them as unnamed constants.
- **The text's theme.** `RemoteText` is captured outside `RemoteMaterialTheme`, as the Remote Kotlin
  export writes a design that reads no theme token. Under a theme its default style is the theme's.
- **The text's font scale.** Sizes are written in dp at the document's density, as remote-m3's
  recipes do; the component's sp also follow the host's font scale.
