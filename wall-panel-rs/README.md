# Wall panel in Rust

A Home Assistant wall panel for the ESP32-S3 that plays Terrazzo's card designs. It talks to the
[wall display API](../docs/architecture/wall-display-api.md) and draws with a Rust RemoteCompose
player.

| Crate | What it is | Needs the player |
|---|---|---|
| [`terrazzo-wall-client`](crates/terrazzo-wall-client) | The wall display API as a state machine: which request to make next, and what an answer changes on screen. `no_std`, and does no I/O itself. | no |
| [`terrazzo-wall-panel`](crates/terrazzo-wall-panel) | The client and the design it says to show: live values, taps, paging and a status line, drawn on any `DrawTarget`. `no_std`. | yes |
| [`boards/esp32s3-touch-lcd-7`](boards/esp32s3-touch-lcd-7) | The firmware for Waveshare's 7" 800x480 board. | yes |

The player's repository isn't public. The two crates that need it are workspaces of their own,
each with its own lock file, so the client builds without it.

## Status

A start, not a panel you can use yet. The firmware builds, but hasn't run on a board or against a
real Home Assistant.

- Tile, heading, gauge and entities cards draw right. The thermostat's does too, but for its white
  handle, which stays at the start of the dial: the player doesn't rotate drawings yet.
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

## Checks

Here, and in `crates/terrazzo-wall-panel`:

```sh
cargo fmt --all --check
cargo clippy --all-targets -- -D warnings
cargo test
```

In `boards/esp32s3-touch-lcd-7`, `cargo clippy --release -- -D warnings` and the build. CI can't read
the player's repository, so it checks only the client.

To see each test design as the board draws it, in `crates/terrazzo-wall-panel`:

```sh
cargo run --example render <directory>
```
