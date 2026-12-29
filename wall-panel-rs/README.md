# Wall panel in Rust

A Home Assistant wall panel for the ESP32-S3 that plays Terrazzo's card designs. It talks to the
[wall display API](../docs/architecture/wall-display-api.md) and draws with a Rust RemoteCompose
player.

| Crate | What it is | Needs the player |
|---|---|---|
| [`terrazzo-wall-client`](crates/terrazzo-wall-client) | The wall display API as a state machine: which request to make next, and what an answer changes on screen. `no_std`, and does no I/O itself. | no |
| [`terrazzo-wall-panel`](crates/terrazzo-wall-panel) | The client and the design it says to show: live values, taps, paging and a status line, drawn on any `DrawTarget`. `no_std`. | yes |
| [`terrazzo-wall-slots`](crates/terrazzo-wall-slots) | The way back from a trial of the firmware: it selects the other app slot for the next boot. `no_std`. | no |
| [`boards/esp32s3-touch-lcd-7`](boards/esp32s3-touch-lcd-7) | The firmware for Waveshare's 7" 800x480 board. | yes |

The player's repository isn't public. The two crates that need it are workspaces of their own,
each with its own lock file, so the client builds without it. So are the slots, which need a chip
or, in their tests, a stand-in for its flash.

## Status

A start, not a panel you can use yet. On a board, the firmware has started and joined Wi-Fi.
Nothing after that has been seen there yet.

- Tile, heading, gauge, entities and thermostat cards draw right, with hard edges.
- The board's font is a plain one, with a hollow box for the characters it lacks.
- There are no pictures (cameras), no fonts of a design's own and no settings screen, and nothing is
  fetched ahead of a switch. The C++ client in [`wall-client/`](../wall-client) does the first and
  the last two.
- The firmware talks plain `http`, so the access token crosses the network unencrypted. The rest of
  its limits are at the top of its [`main.rs`](boards/esp32s3-touch-lcd-7/src/main.rs).

## Building the firmware

It needs the Xtensa toolchain from [espup](https://github.com/esp-rs/espup), with Rust 1.98.1 or
older for now, and access to the player's repository. If cargo can't sign in to that but git can, set
`CARGO_NET_GIT_FETCH_WITH_CLI=true`.

```sh
cd boards/esp32s3-touch-lcd-7
export WIFI_TEST_SSID=… WIFI_TEST_PASSWORD=…
export HA_URL=http://192.168.1.10:8123 HA_TOKEN=…
export HA_DASHBOARD=wall-panel   # or leave it out for the default dashboard
cargo build --release
```

The password and the token end up in the firmware as plain text: don't commit or share a build.
`cargo run --release` flashes it with [probe-rs](https://probe.rs) and shows its log.

## Trying it on a panel that runs ESPHome

ESPHome's bootloader starts any ESP-IDF app in either of its two slots, so its network update can
install this firmware. This firmware takes no such updates itself, so build it with `trial-boot`:
the first thing it does is select the other slot again. The next restart, by a power cut or
otherwise, brings ESPHome back.

```sh
boards/esp32s3-touch-lcd-7/image.sh ~/.config/wall-panel.env ~/wall-panel.bin --features trial-boot
```

The settings file has the `export` lines from above, and [espflash](https://github.com/esp-rs/espflash)
makes the image.

- A panic restarts the panel, and so does a watchdog when either core gets stuck for 20 seconds.
  So does Wi-Fi that can't be joined, or gives no address in a minute.
- The next trial starts by saying how far the last one got and why it stopped, for ten seconds. A
  power cut in between clears that. The panel's USB serial port has it as it happens.
- If the firmware stops before it has selected the other slot, a restart tries it again. Only a
  bootloader with ESP-IDF's rollback goes back by itself. ESPHome builds one by default now, but an
  update over the network normally leaves the bootloader as it was, so an older panel may not have
  it. Then it takes USB.
- If there is nothing to go back to, the screen says so for ten seconds.
- Without `trial-boot`, a bootloader with rollback goes back at the next restart as well: the
  firmware doesn't tell it yet that it works.

The slots and the record have been tested in memory. On a board, a bootloader with rollback has
gone back to ESPHome. The watchdog and the restart haven't been seen there.

## Checks

Here, and in `crates/terrazzo-wall-panel` and `crates/terrazzo-wall-slots`:

```sh
cargo fmt --all --check
cargo clippy --all-targets -- -D warnings
cargo test
```

In `boards/esp32s3-touch-lcd-7`, `cargo clippy --release -- -D warnings` and the build, both with and
without `--features trial-boot`. CI can't read the player's repository, so it checks only the client
and the slots.

To see each test design as the board draws it, in `crates/terrazzo-wall-panel`:

```sh
cargo run --example render <directory>
```
