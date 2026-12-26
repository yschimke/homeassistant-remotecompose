# Tile features

The controls a `tile` card's `features:` draw, and where ours differ from Home Assistant's. The
rules (which entities a feature is for, which buttons it has, when each is disabled) follow the
frontend's `hui-*-card-feature` of the same name. `TileContent.features` maps the config;
`TileFeatureControls` has the features that aren't special to a thermostat or a cover.
`TileFeatureControlsTest` has a line per rule.

| Feature | Drawn as |
| --- | --- |
| `target-temperature`, `media-player-volume-buttons` | stepper |
| `numeric-input`, `target-humidity` | slider, or a stepper with `style: buttons` |
| `light-brightness`, `light-color-temp`, `cover-position`, `cover-tilt-position`, `valve-position`, `media-player-volume-slider` | slider ([slider-controls.md](slider-controls.md)) |
| `fan-speed` | a button per speed up to 6 (off included), else a slider; `style` chooses |
| `climate-hvac-modes`, `alarm-modes`, `fan-oscillate`, `humidifier-toggle`, `toggle`, `valve-open-close` | a choice, the current one filled |
| `climate-preset-modes`, `climate-fan-modes`, `climate-swing-modes`, `climate-swing-horizontal-modes`, `fan-preset-modes`, `fan-direction`, `light-effect`, `humidifier-modes`, `water-heater-operation-modes`, `vacuum-fan-speed`, `media-player-source`, `media-player-sound-mode`, `select-options` | a choice when it is short, else a menu button |
| `cover-open-close`, `cover-tilt`, `lock-commands`, `lock-open-door`, `vacuum-commands`, `lawn-mower-commands`, `media-player-playback`, `counter-actions`, `timer-actions`, `update-actions`, `button` | buttons, disabled where the state gives them nothing to do |

All but `cover-open-close` are baked: the tile re-encodes when its entity changes
([live-card-updates.md](live-card-updates.md), path 2). Moving their selected and disabled states to
named bindings is an open row of [card-update-audit.md](card-update-audit.md).

A new feature drawn as a slider goes in `DragControls.kt` too, so launcher widgets and the watch's
list lock its card.

## Limits

- **A document can't open a menu.** Home Assistant's default for a mode feature is a drop-down. A
  few short options (they must fit a tile half a phone wide) are drawn as buttons. Any other list is
  one button with the current option, which opens the entity's details; `entityChoices` gives the
  phone's and the desktop's details the same lists. `style: buttons` or `icons` always draws every
  option.
- **A document can't ask for a code.** A lock or alarm that needs one is sent the command without
  it. Home Assistant then uses the entity's default code, or refuses the command if it has none.
  The alarm panel card has a keypad.
- `lock-open-door` asks through the host's confirmation, not with a second tap on the button.
- `update-actions` with `backup: ask` asks "Back up, then install?". Home Assistant's dialog can also
  install without a backup.
- `show_mute_button` on the volume features is ignored; `media-player-playback` has `volume_mute`.
- Not drawn: `area-controls`, `light-color`, `date-set`, `time-set`, `timer-presets`, the favourite
  positions and colours, the graphs and gauges (`bar-gauge`, `trend-graph`, `timer-progress`, the
  forecasts), and features added by custom cards.
