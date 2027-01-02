# Wall panel in Rust

A Home Assistant wall panel for the ESP32-S3 that plays Terrazzo's card designs. It talks to the
[wall display API](../docs/architecture/wall-display-api.md) and draws with a Rust RemoteCompose
player.

## Trying it

No panel, no Home Assistant and no network at run time: this runs the panel's own code on a made-up
home, swipes and taps through it, and leaves a picture of each step in `target/frames`.

```sh
cd crates/terrazzo-wall-desktop && cargo run
```

It needs Rust 1.88, and access to the player's repository, which isn't public. If git can sign in to
that but cargo can't, set `CARGO_NET_GIT_FETCH_WITH_CLI=true`. Without access, `cargo test` in this
directory runs the same client against the same made-up home, but draws nothing.

| To try | It takes |
|---|---|
| Twice as large: `cargo run -- --scale 2` | The same, on a screen of 400 by 240 dp. |
| Other steps: `cargo run -- swipe tap:100,40 wait:30` | The same. See [`main.rs`](crates/terrazzo-wall-desktop/src/main.rs) for all of them. |
| What annoys on the screen: `cargo run -- --glitches` | The same. It says [what it found](simulator/README.md#what-annoys-on-the-screen), and saves the screen before, during and after. |
| The [public demo](../deploy/demo-ha/README.md), a real Home Assistant: `cargo run -- --demo swipe` | The internet, and no account. Everyone sees the same made-up devices, and it refuses taps. |
| Your own dashboards: `cargo run -- --server http://192.168.1.10:8123 --dashboard wall-panel swipe` | Home Assistant with the Terrazzo integration, and `HA_TOKEN`, or `HA_USERNAME` and `HA_PASSWORD`, in the environment. Taps are real there. |
| The firmware with the made-up home, [simulated](simulator) | The player, the [toolchain](#building-the-firmware), and QEMU built from source |
| The firmware with the made-up home | The board, its [toolchain](#building-the-firmware), and Wi-Fi |
| The firmware with the public demo | The same, and the internet |
| The firmware with your home | That, and an access token for Home Assistant |

## What is here

| Crate | What it is | Needs the player |
|---|---|---|
| [`terrazzo-wall-client`](crates/terrazzo-wall-client) | The wall display API as a state machine: which request to make next, and what an answer changes on screen. `no_std`, and does no I/O itself. | no |
| [`terrazzo-wall-frames`](crates/terrazzo-wall-frames) | Packs what changed on the screen for the live picture in the app. `no_std`. | no |
| [`terrazzo-wall-glitches`](crates/terrazzo-wall-glitches) | Finds [what annoys on the screen](simulator/README.md#what-annoys-on-the-screen), such as rows that jump or flicker, from its pictures. Only for debugging. `no_std`. | no |
| [`terrazzo-wall-home`](crates/terrazzo-wall-home) | Makes those requests of a Home Assistant: signs in, and keeps the connection open. The host opens it. `no_std`. | no |
| [`terrazzo-wall-sample`](crates/terrazzo-wall-sample) | A made-up home that answers those requests: designs, values that change, held polls, and taps that switch things. `no_std`. | no |
| [`terrazzo-wall-memory`](crates/terrazzo-wall-memory) | Who gets the chip's small, fast memory, so that a home of any size leaves the radio its share. `no_std`. | no |
| [`terrazzo-wall-remote`](crates/terrazzo-wall-remote) | What a panel lets someone with its key do over the network: the requests, the key and the answers. `no_std`, and does no I/O itself. | no |
| [`terrazzo-wall-slots`](crates/terrazzo-wall-slots) | Updates and the way back from a bad one, and a record of how the last run ended. `no_std`. | no |
| [`terrazzo-wall-panel`](crates/terrazzo-wall-panel) | The client and the design it says to show: live values, taps, paging, [what a tap on nothing shows](#getting-around) and a status line, drawn on any `DrawTarget`. `no_std`. | yes |
| [`terrazzo-wall-desktop`](crates/terrazzo-wall-desktop) | The panel without a panel. | yes |
| [`terrazzo-wall-cases`](crates/terrazzo-wall-cases) | What the firmware draws to [time drawing](simulator/README.md#how-long-drawing-takes): documents that move, and two made-up homes. | only to write the documents |
| [`boards/esp32s3-touch-lcd-7`](boards/esp32s3-touch-lcd-7) | The firmware for Waveshare's 7" 800x480 board. | yes |
| [`simulator`](simulator) | That board on a computer: runs the firmware unchanged, at the board's speed, with its memory, screen and touch. Not a crate. | no |

Those that need the player are workspaces of their own, each with its own lock file, so the rest
builds without it. So are the slots, which need a chip or, in their tests, a stand-in for its flash.

[`record.py`](crates/terrazzo-wall-sample/record.py) records the made-up home again, from the public
design server. A build with `SAMPLE_HOME=<folder>` has another recording of the same form in it, for
trying screens on a panel with nothing behind them. With the same setting,
`cargo test -p terrazzo-wall-memory -- --nocapture` says what internal memory that would leave the
radio.

## Getting around

Nothing on the screen is there only for this, unless you pin the bar: cards have all of it.

- **A swipe** to the left or right, from anywhere, turns to the next screen or the one before. After
  the last screen of a view comes the next view. Where a card led to another dashboard, a swipe to the
  right on its first screen goes back.
- On a slider or something that scrolls, a finger drags that. There a swipe starts within 24 dp of the
  edge of the screen.
- **A tap** does what the card says, and **a finger held** on a card opens its details.
- What a tap does something in is **marked as the finger comes down**: a button gets lighter or darker,
  and a card a ring, if the finger rests for 60 ms or lifts before, so that a swipe shows none. That
  goes straight to the glass, without waiting for the card to be drawn. Three
  dots say that the tap is on its way, if Home Assistant doesn't answer at once, and an exclamation mark
  that it failed. More taps can follow meanwhile, and are sent in turn.

  ![A button that is pressed, one whose tap is on its way, and one whose tap failed](renders/tap-marks/marks.png)

- A touch counts from where and when it began, also while a page is being drawn, which can take over a
  second. A tap meant for the page before does nothing, while a swipe still turns the page.
- The next page follows the finger that swipes, next to the one before, and settles once the finger is up.
  One that has come back a bit, or has gone less than 60 dp, leaves the page as it was. That takes a page
  that is drawn ahead, which is so within a few seconds after the last turn: otherwise the page turns once
  the finger has gone 60 dp. A bar that stays doesn't move. Values wait until the pages are still.

  ![Two pages side by side as a finger moves them, above a bar that stays](renders/swipe/held.png)

- **A tap on nothing**, such as the space between cards or a card without an action, shows a bar for
  5 seconds. It has buttons for back (where there is a way back), the dashboards, with the view's name and
  which screen this is of how many, a pin, the card style, previous and next. Arrows at the sides show
  which swipes go anywhere, and outlines what can be tapped. The next touch hides it, and still does its
  own job. The bar's previous and next buttons leave it there.
- **The bar's button with the view's name** and four small tiles opens a list of the dashboards that the
  panel's user can see, with the one in use outlined. A tap on one goes to its first screen. The list is
  asked for anew each time, so a new dashboard is there without a restart. It turns its pages and goes as
  the list of styles does. It leaves out dashboards without saved cards, such as an Overview that Home
  Assistant still makes by itself. With no other dashboard to go to, the name is no button.
- **The bar's Style button** opens a list of the card styles, with [those that suit a
  panel](#which-look-to-use) first and the one in use outlined. A tap on one shows this screen in it,
  with the bar there for another try. The panel keeps it for its next start. The list turns its pages
  with a swipe or its arrows, and goes after 30 seconds without a touch.
- **The bar's pin** keeps the bar on the screen, and turns blue. The cards then get the room above it: 48 dp
  less, which is 15 % of the height at a scale of 1.5, so a view may take more screens. A tap on nothing
  still shows the arrows at the sides and the outlines for 5 seconds. Another tap on the pin lets the bar
  go. The panel keeps this for its next start, and `PANEL_KEEPS_BAR` builds it in.

A tap that something in the design takes shows no bar, whatever comes of it. So on a screen that is
all one card with an action there is nowhere to tap for it, and a swipe is the way on.

![A home at a scale of 1.5, with the bar, the arrows and the outlines](renders/touch-overlay/middle.png)

![The public demo at that scale, with text at twice its size and the bar pinned](renders/pinned-bar/pinned.png)

![The bar with the dashboards' button, which has the view's name on it](renders/dashboards-list/bar.png)

![The list of dashboards it opens](renders/dashboards-list/list.png)

![The list of styles at a scale of 1.5 with text at twice its size](renders/style-picker/recommended.png)

The panel draws the list itself, so it needs no newer integration and no memory for previews, and is
there when a style can't be fetched: the bottom line says why, and the cards from before stay. The
made-up home was recorded in one style, so there the cards look the same in all of them.

## Status

On the desktop, every screen of the made-up home draws, and so do the public demo and dashboards
from a Home Assistant with the integration. On a board, the made-up home runs for hours, and updates,
safe mode and the panel's own server work. A Home Assistant over `https`, such as the public demo,
hasn't been seen on one yet: only its client on a computer, with the same TLS library.

- Tile, heading, gauge, light, button, entities and thermostat cards draw right, with hard edges.
- Nothing is blended. A colour of at least half opacity is dimmed as if it lay on black, and a fainter
  one isn't drawn. So a light theme comes out too dark in places.
- A card that the design server has no design for is left out. The log and the status say which.
- A section's title is left out where the card below it needs the whole screen.
- A design with more than 40 containers in each other isn't shown, and the status says so. Rows of
  cards in two columns take up to 35.
- Text is in Roboto, in the sizes and weights of the `home-assistant` card style. Another size gets the
  closest smaller one, or the player's plain font if none is near. `image.sh` builds
  in the sizes for every scale that the app can set: 407 KB of flash, where one scale takes 55 to 139.
  Other characters than those of western European languages get the plain font too, with a hollow box
  for what that lacks.
- The faces of the `rugged` and `trinitron` card styles are left out, unless built with
  `--features more-fonts`. They take 64 KB of flash. Without them, `rugged` has Roboto, and `trinitron`
  the plain font. [`make.py`](crates/terrazzo-wall-panel/fonts/make.py) makes all of them.
- A card that keeps its shape, such as one drawn over a photo, and is too high for the screen at its
  full width is laid out narrower, in the middle, with black on both sides.
- Translucent colours blend with what is under them, each shape on its own: two that overlap in one
  faded layer both show. A picture's own pixels show or don't, and nothing in between. A layer that
  is tilted has no perspective: it is drawn lower or narrower.
- A camera's picture is asked for again each minute. A large one takes the panel about a second to
  decode, during which it doesn't follow a finger, and is decoded again when its page comes back. One
  of over a megapixel is left out, and the log says so. So is a PNG that is interlaced.
- There are no fonts that a design brings and no settings but the card style and the pinned bar, and nothing
  is fetched ahead of a switch. The C++ client in [`wall-client/`](../wall-client) does the last two.
- The panel's key crosses the network unencrypted, and so does the access token if Home Assistant's
  address is an `http` one. Over `https`, it takes only a certificate from Let's Encrypt. The rest of its limits are at the top of its
  [`main.rs`](boards/esp32s3-touch-lcd-7/src/main.rs).

## Which look to use

Every card style, drawn with the panel's player at a scale of 1.5 with text at twice its size, and
timed in the [simulator](simulator), with a made-up home. These suit a panel best, best first. The
[settings dashboard](../docs/architecture/wall-display-api.md#the-settings-dashboard) offers them
before the others, and so does the panel's own [list](#getting-around). `PANEL_STYLE` builds in the
one that a panel has until another is picked on it.

| `PANEL_STYLE` | Why | A whole screen | A number changes |
|---|---|---:|---:|
| `home-assistant` | The strongest contrast and the largest gauges | 121 ms | 48 ms |
| `ev-dash` | The fastest, and its cards stand out from the black behind them | 105 ms | 36 ms |
| `classic` | Like it, with lighter cards | 120 ms | 41 ms |
| `ikea` | The largest values on a tile, and keys that look like keys | 137 ms | 49 ms |
| `braun` | Dials with a pointer. Names are smaller. | 108 ms | 41 ms |
| `lcd` | One colour, easy on the eye in a dark room. The only one that is also right in light mode. | 118 ms | 39 ms |

![The six, each with tiles, gauges, a thermostat and a list](renders/looks/recommended.png)

The others draw too, each with something against it:

- `rugged` and `console` take 1.5 s for a whole screen, up to 2.7 s.
- `aeon`, `arctic`, `bubble`, `catppuccin`, `cupertino`, `lcars`, `minimalist`, `mushroom` and `noctis`
  draw a gauge as a small dial or a bar beside its value, with the range in small print.
- `obsidian` cuts off a gauge's value.
- `aurora` and `expressive` cut off the names of tiles.
- `cockpit` and `trinitron` draw a thermostat's scale through its text.
- `engineered` and `nixie` have nothing wrong. They have smaller names on tiles or fainter ones.
- In light mode, the panel is still black between the cards, so headings can't be read in most styles,
  and `home-assistant` can't be read at all.

![Two gauges above two tiles in every style](renders/looks/all.png)

## Building the firmware

It needs the Xtensa toolchain from [espup](https://github.com/esp-rs/espup), with Rust 1.100 or
newer, and access to the player's repository.

```sh
cd boards/esp32s3-touch-lcd-7
export WIFI_TEST_SSID=… WIFI_TEST_PASSWORD=…
export PANEL_KEY=$(openssl rand -hex 32)   # to look after it over the network
export HA_URL=http://192.168.1.10:8123 HA_TOKEN=…   # leave these out for the made-up home
# or: export PANEL_DEMO=yes   # the public demo
# HA_IS_MADE_UP=yes lets the panel be tapped over the network. Only for a home that isn't real.
export HA_DASHBOARD=wall-panel   # or leave it out for the default dashboard
export PANEL_FONT_SCALE=1.33333   # text larger still: with a scale of 1.5, twice its size
export PANEL_STYLE=ev-dash   # the card style until one is picked on the panel: see above
export PANEL_NAME='Kitchen wall'   # what Home Assistant calls it until it gets a name there
export PANEL_KEEPS_BAR=yes   # the bar stays below the cards until its pin is tapped
export PANEL_SCALE=2   # everything twice as large, half as much across and down; 1.5 works too
cargo build --release
```

The password, the token and the key end up in the firmware as plain text: don't commit or share a
build. `cargo run --release` flashes it with [probe-rs](https://probe.rs) and shows its log.

## In Home Assistant

A panel registers itself with the Terrazzo integration when it starts, by its chip's address, and
says what it shows. What Home Assistant then tells it goes before what the build has: its card style,
whether the bar stays, and the dashboard it starts on. It can also be made to show a dashboard for a
while, and goes back when it hasn't been touched for that long. An older integration, and the public
demo, don't take this, and the panel works as before.
[How](../docs/architecture/wall-display-api.md#panels-home-assistant-knows).

On the desktop, `--panel desk-1` does the same.

In Terrazzo's app, an administrator finds the panels in the settings, under **Wall panels**: which views
each one shows, which cards it leaves out, how large it draws, and a live picture of its screen. The
picture is the panel's own pixels, sent while somebody looks, and it shows the finger on the glass too.
What is set there goes before the build's `PANEL_SCALE`, `PANEL_FONT_SCALE` and `HA_DASHBOARD`, and stays
in flash for the next start.

## Looking after a panel over the network

`image.sh` builds an update from two files outside the repository: one with the `export` lines for
Wi-Fi and Home Assistant, and one with `PANEL_KEY`. It uses
[espflash](https://github.com/esp-rs/espflash). `--sample` leaves Home Assistant out, and
`--demo` has the public demo instead. Beside the image it leaves the build's ELF, which has the same secrets in it.

```sh
./image.sh --sample ~/.config/wall-panel.env ~/.config/wall-panel-key.env ~/wall-panel.bin
./panel.py <address> ~/.config/wall-panel-key.env update ~/wall-panel.bin
```

[`panel.py`](boards/esp32s3-touch-lcd-7/panel.py) needs only Python. It also gets the panel's status
and a picture of its screen, turns its pages, tours every screen of a dashboard, restarts it, and pages it round for a while to look for
errors, lost memory and restarts. The requests are listed in
[`terrazzo-wall-remote`](crates/terrazzo-wall-remote/src/lib.rs). The key goes with each: without it,
the panel says nothing but 401. It takes taps from the network with the made-up home, and with the
public demo, which refuses them, but never with a real home behind it.

- **What goes over the air is packed**, as a weak signal can take minutes for a picture or an image.
  `panel.py` packs and unpacks it. A panel answers two requests at a time, so its status can be asked
  meanwhile.
- **An update** is written to the app slot that isn't running, and selected only once all of it is
  there with the right hash. The panel does that in safe mode, which `panel.py` sees to, so the
  screen is dark for a minute.
- **A new build is on trial** until it has joined Wi-Fi, its screen has worked for three minutes without
  a break, and it has answered a request with the key after that. It has five minutes. Any restart before
  that brings back the build before it, if the bootloader has ESP-IDF's rollback. `panel.py update` makes
  that request.
- **After a restart** the first view's pages come up from flash within a second or two, with "Saved
  values" on the bottom line until Home Assistant answers. They can be paged, but nothing can be
  tapped. The panel saves them half a minute after it starts, and then once an hour at most, if anything
  has changed, so the values can be older than they were at the restart. It writes only when nobody
  has touched the screen for half a minute, as some rows may flicker meanwhile. They are in the `nvs` data
  partition, unencrypted, without pictures. ESP-IDF's settings that were there are written over. A
  panel whose flash has no such partition of 136 KB or more starts without them.
- **The card style picked on the panel** is in that partition too, and so is whether the bar is pinned,
  written two seconds after the last pick. It goes before `PANEL_STYLE`, also after an update. If it is damaged, or none that the build
  knows, or the panel has crashed twice in a row, the panel starts in `PANEL_STYLE`. After
  crashes, the pick stays for the next start, until one is tapped in the list, which can be the one in
  use. Pages saved in another style aren't shown. Without such a partition, it lasts until the restart.
- **The bottom line of the screen** says why there is no Wi-Fi, once joining has taken 10 seconds,
  and for five minutes how the last run ended if it ended by itself. A longer text takes turns.
- **A panic restarts** the panel, and so does a watchdog when either core gets stuck for 20 seconds.
  If that leads nowhere, it resets the whole chip ten seconds later. So does a screen that has got no
  picture for ten seconds.
  The status then says why, and how far each core had got.
- **Safe mode** follows three such restarts in a row, each within five minutes of its start. It has
  no screen, only the status, the log, updates and restarts. A power cut or `panel.py … restart` ends it.

### When something is wrong

None of this needs the panel in front of you. `$P` is `./panel.py <address> <key file>`:

1. `$P report <folder>` saves the log, the status and the screen before anything else changes them.
   The next steps get them one at a time.
2. `$P status`. `crashes`, `last_stop` and `last_steps` say how the last run ended, `signal` and
   `links_lost` how the Wi-Fi is, `memory` what is left and was left at the least, `drawing_stack`
   how much of its stack drawing has used, `errors` which cards can't be shown, and `left_out` which
   there is no design for. `display` says whether the glass gets its picture (`is_on`), and how often it
   stopped (`stops`), a drawn picture wasn't taken in time (`missed`) or rows were out of step
   (`resyncs`). A build with `draw-on-demand` draws nothing ahead. `mode` is `safe` after three crashes in a row. With a Home Assistant, `home` says how far connecting got (`step`), how long
   each step took, and the last error.
3. `$P log > panel.log`. It has what the last run and this one printed, with the seconds since each
   started: Wi-Fi joins (the end of the access point's address, its channel and the signal) and why they
   failed, each step to Home Assistant, how long a tap took to show, what the least memory was
   in use for, restarts, and panics with where they came from. It survives a restart but not a power cut, and each run keeps only its newest 2.8 KB. So read it
   before you restart anything: a second restart loses the run that went wrong.
4. `./panel.py crash <folder> < panel.log` names the functions behind the addresses. `<folder>` is
   where `image.sh` put the image: it leaves each build's ELF file there. Keep those of the builds
   that panels run, and keep them to yourself, since they have the settings in them.
5. `$P snapshot screen.png` shows the screen, and `$P soak 15` pages it round to make a fault show.
   `$P bench` times the parts of drawing each screen, whole and after a change, on an image built with
   `PANEL_BENCH=yes`. Another build has no timers in it.
6. `$P restart`, or `$P restart safe` if it doesn't stay up. Then `$P update <image>`.

If it doesn't answer at all, the bottom line of its screen says why there is no Wi-Fi. Over USB,
`espflash monitor` shows the same lines as the log, beginning with those of the last run.

To move a panel from ESPHome, install the image with ESPHome's own network update. Until the first
update after that, ESPHome is still in the other slot. That update writes over it.

These need USB:

- A confirmed build that can't join Wi-Fi any more, because the network's name or password changed.
- A confirmed build whose start, Wi-Fi or server fails later on, since safe mode shares them.
- A build without a key.
- A damaged bootloader or partition table. Nothing here writes to either.

## Checks

Here, and in `crates/terrazzo-wall-slots`, `crates/terrazzo-wall-panel` and
`crates/terrazzo-wall-desktop`:

```sh
cargo fmt --all --check
cargo clippy --all-targets -- -D warnings
cargo test
```

In `boards/esp32s3-touch-lcd-7`, `cargo clippy --release -- -D warnings`, the build, and
`python3 -m unittest panel_test`. CI can't read the player's repository, so it checks only what
doesn't need it.

Before a panel gets an image, have the update code look at it, in `crates/terrazzo-wall-slots`:

```sh
WALL_PANEL_IMAGE=~/wall-panel.bin cargo test -- --ignored
```

To see each test design as the board draws it, in `crates/terrazzo-wall-panel`:

```sh
cargo run --example render <directory>
```
