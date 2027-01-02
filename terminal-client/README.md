# Dashboards in a terminal

`terrazzo.py` shows a Home Assistant dashboard live in a terminal. It's one Python file with nothing
to install but [rcli](https://github.com/AshleyIngram/rcli), Ashley Ingram's RemoteCompose player for
terminals, which draws the cards.

For a phone or tablet as a desk panel, see [a dashboard as a live web page](panel.md).

![The public demo home in a terminal](images/demo-home.png)

## Try it

You need Python 3.9 or later, a JDK (21) to build rcli, and Linux or macOS.

```sh
git clone https://github.com/AshleyIngram/rcli && (cd rcli && ./gradlew :rcli-app:installDist)
export RCLI=$PWD/rcli/rcli-app/build/install/rcli/bin/rcli

curl -O https://raw.githubusercontent.com/yschimke/homeassistant-remotecompose/main/terminal-client/terrazzo.py
python3 terrazzo.py
```

That is the public demo home (`ha-demo.coo.ee`): made-up devices whose readings drift every 30
seconds. You can look but not change anything.

## Your own home

```sh
export HA_URL=https://homeassistant.example
export HA_TOKEN=…            # your profile > Security > Long-lived access tokens
python3 terrazzo.py --list
python3 terrazzo.py wall-panel
```

The home needs the Terrazzo integration (1.16.0 or later), and something to make the card designs:
the Terrazzo Card Designs add-on, or **Let wall panels use ha.coo.ee's card designs** in the
integration's options. That option sends the shown entities' names and states to ha.coo.ee:
[what is sent](../docs/architecture/wall-display-api.md#what-hacooee-is-sent). It then does
for a terminal what it does for a wall panel.

Whoever has the token can do what its user can. A Home Assistant user of its own, without
administrator rights, keeps that small.

## Buttons and keys

The bottom line has buttons to click: `[▲]` and `[▼]` change page, and `[≡]` lists the dashboards,
with the views of the one you're on. Click one to open it.

![The list of dashboards](images/dashboards.png)

| | |
|---|---|
| `d` | The list of dashboards. Arrows and Enter pick one, Escape goes back. |
| `n` `p`, arrows, space, Page Up and Down, the wheel | Next and previous page. Pages overlap a little. |
| `1` to `9` | That view of the dashboard. |
| Click | Tap. It asks first ("Toggle Kitchen? y/n"), then puts the card's own question if it has one. |
| `q` | Quit. |

`--no-ask` runs a tap at once, unless the card has a question of its own. Hold Shift to select text
with the mouse.

## Printing, curl and ssh

- `terrazzo.py --print` prints every page and exits. So does running it without a terminal, as in a pipe.
- `terrazzo.py --serve 8099` answers `curl "localhost:8099/?cols=$COLUMNS"`, and live with
  `curl -N "localhost:8099/?cols=$COLUMNS&rows=$LINES&watch=1"` (`page=` and `view=` count from 1; a
  path picks the dashboard). It is read-only, and listens on this machine only: anyone on it sees
  what the token sees.
- Over ssh, run it on the far machine: `ssh -t host terrazzo.py`.

## Limits

- A tap runs the card's own action, as on a wall panel. A thermostat's + and − don't set the
  temperature there: the [wall API](../docs/architecture/wall-display-api.md) never lets a design
  choose a service, and the card's own action is to open its details, which a terminal can't show.
- Camera pictures aren't drawn.
- rcli's stream can't be told that a number has become unavailable, so a gauge may show its design's
  example value beside the word Unavailable.
- A card without a design is left out, as on a wall panel.
- Icons are black in rcli's standard profile until
  [rcli#88](https://github.com/AshleyIngram/rcli/pull/88) lands. The Kitty profile, used when the
  terminal is Kitty (`--profile kitty` elsewhere), colours them.

## How it works

It polls the [wall display API](../docs/architecture/wall-display-api.md), which has each page's
design (`.rc`) and named values, and hands both to `rcli stream`. rcli answers with the terminal
output that differs, and with taps, which go back to the wall API. Nothing here parses a card.

## Tests

```sh
python3 terminal-client/test/terrazzo_test.py
```

They run the client in a pseudo-terminal against a stand-in Home Assistant and a stand-in rcli.
