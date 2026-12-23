# Dashboard previews

`preview` in the desktop app draws a dashboard config as the phone app does, from files, without
opening a window. An agent can use it to look at a draft it hasn't submitted, or at one card, with
the home's own states, instead of building the Android app and driving an emulator.

```
./gradlew :app-ui:createDistributable
P=app-ui/build/compose/binaries/main/app/Terrazzo/bin/Terrazzo
$P preview --dashboard draft.json --states states.json --out out
```

An installed desktop release works the same (`/opt/terrazzo/bin/Terrazzo`), and a `.deb` can be
unpacked with `dpkg -x` where nothing can be installed. A run takes about five seconds.

![The demo climate dashboard: the first screen as the phone opens it, then its first two full pages](images/dashboard-preview-demo.png)

## One card, everywhere it can be put

A card is also a launcher widget and a watch widget, where it has far less room. `preview` draws
each card there too, beside the app, and says what is wrong:

```
Terrazzo preview --dashboard card.json --out out
```

![A thermostat design that fits the app but leaves its launcher widgets half empty: each problem is outlined and named](images/widget-preview-thermostat.png)

The widgets come from the phone's and the watch's own code (`LauncherCardDesigns`, `LauncherDesigns`,
`WearContainerTemplate`, shared in `:rc-converter`), with the rc-players edits that make a design
playable there. So a design the launcher refuses falls back to the app's own card here as well, and
the picture says why.

| Marked as a problem | |
|---|---|
| The card stops short of the widget's frame | Transparent space above, below or beside it |
| The design is shrunk | A dashboard layout scaled under 60% to fit |
| Text is too small | Under 8 dp |
| Part of the card is cut off | Text over an edge or cut through, or a fixed-size part that gets less than it needs |
| Content sits at the top | With blank space under it, in two rows or more |
| The app's own card is drawn, not the design | With the reason the launcher or watch refused it |

Shortened text and a small card in a large widget are only remarks. The checks find mechanical
faults; whether the right thing is shown at each size still needs a look.

### Made-up states

Without `--states` or `--from`, every entity gets an ordinary made-up state, so a card can be tried
before it has a home. A draft of one card is also drawn in the situations its kind of entity goes
through: a thermostat heating, idle and off, a door open, closing and closed, a sensor at its
extremes, and any of them unavailable or with a very long name.

- `--situations auto` does that for a whole dashboard too, at about two seconds a card.
- `--situations none` draws only the states given.
- `--situations FILE` draws your own. Each goes over the states given, and says only what differs:
  `{"Boost": {"climate.hall": {"state": "heat", "attributes": {"current_temperature": 12}}}}`

An entity missing from states you did give is still reported as missing, since that is usually a
mistake in the draft. `--situations auto` fills it in for the widget pictures only, and says so.

`--widget-sizes 1x1,3x2` or `all` picks the launcher sizes, and `--no-widgets` leaves them out.

## A draft with the home's current values

An agent connected to the home needs one tool call and one command:

1. `get_preview_data` with the edit session's `session_id` (its newest draft) or a dashboard's
   `url_path`. It answers with a link to one file: the config, its entities' states, a week at most
   of history for its graphs, and its weather forecasts.
2. `curl -fsS '<link>' -o preview-data.json`, then
   `Terrazzo preview --from preview-data.json --out out`.

It then shows the person the pictures in the chat they're already in. `--dashboard edited.json`
beside `--from` draws a change that hasn't been submitted with the same values; `entities` in the
tool call adds the ones only that change uses.

The tool only reads, and only what the user the agent acts for may read. Access tokens and picture
addresses are left out. The link opens without a sign-in, since the machine that draws has none, so
its key is long and random, it gives one fixed copy of the data, and it stops working after ten
minutes. An agent whose machine can't reach the home passes `inline: true` and saves the answer
itself, with each graph line thinned to 48 points. The code is
`custom_components/terrazzo/preview_rules.py` and `preview_data.py`.

The rest of this page is for drawing without that tool: an older integration, or made-up states.

## Nothing is sent to the home

The preview reads files. It has no address, token or connection for Home Assistant, so a tap can't
reach a device. The only thing it may fetch is the published design a card names, by its key, from
the design server; `--no-designs` turns that off too.

## Input

- `--from FILE`: what `get_preview_data` gave, by link or inline. Nothing else is needed.
- `--dashboard FILE`: a Lovelace config, one view, or one card.
- `--states FILE`: today's states. Give it more than once to add up several files. It takes the
  answer of the template below, Home Assistant's `/api/states`, or `{"sensor.x": {"state": …}}`.
- `--history FILE`: for history graphs and statistics cards. The answer of Home Assistant's `get_history` tool, or
  `{"sensor.x": [["2026-01-01T00:00:00Z", 21.5], …]}`. Statistics cards draw only the former: ask
  it for the card's own `period` and window.

`--states-template` prints the templates that read just what the dashboard needs, one a line. Pass
each to Home Assistant's `render_template` tool, which only reads, and save the answers as they
come. They leave out access tokens and picture addresses. Home Assistant cuts an answer at 16384
characters, so the entities are split 20 to a template; `--batch N` changes that.

States are a home's real data. Keep the files out of repositories.

## Output

| File | What it shows |
|---|---|
| `view0-<path>-opened.png` | The first screen as the phone opens it (the same picture as `-1.png`) |
| `view0-<path>-1.png`, `-2.png`, … | The whole view, a screen at a time |
| `<card>-widgets-1.png`, … | One card on the launcher, the watch and in the app, a row for each situation |
| `report.json` | For each card: what drew it, its place and size, whether it is on the first screen, what it lacks, and each widget's problems |

The report's notes are printed too: an entity with no state or unavailable now, a card hidden by its
conditions, a design that wasn't found.

`--width`, `--height`, `--density` and `--font-scale` set the screen (412 dp wide unless told
otherwise), `--dark` and `--style` the look, and `--view` picks one view.

A view taller than the screen is split into pages; a larger `--height` puts it on one.

`--window` opens the draft in a window instead and redraws when the files change. Taps there are
printed as `(not sent)`.

## What differs from the phone

- Pictures aren't loaded: cameras, covers and picture badges show their placeholder.
- Without `--from`, a weather card has no forecast days, and `get_history` gives averages, so a graph
  is smoother than the app's.
- `get_preview_data` holds no long-term statistics yet, so a `statistic` or `statistics-graph` card
  needs `--history` as well. The numbers stay in the unit given; the app converts a graph's
  statistics to one unit.
- A private `user:` design isn't fetched: the app's own card is drawn, at its own height, and the
  report says so. Give its compiled document with `--design user:<id>=design.rc` to draw it.
- The app's bars and the section headings' pin buttons aren't drawn, and colours are the app's
  defaults rather than ones taken from a wallpaper.
- Medium-weight text is drawn in Regular: only Roboto Regular and Bold are bundled.
- Launcher widgets are drawn for Android 16, at a Pixel's cell size (89 x 101 dp). Other launchers'
  cells differ, and newer Androids take the wallpaper's colours. The document is the phone's, but
  the player here is rc-players' rather than the launcher's own.
- The watch is sent only the attributes its cards are known to need; here its widgets read them all.
