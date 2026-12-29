# Wall panel in Rust

A Home Assistant wall panel for the ESP32-S3 that plays Terrazzo's card designs. It talks to the
[wall display API](../docs/architecture/wall-display-api.md) and draws with a Rust RemoteCompose
player.

| Crate | What it is | Needs the player |
|---|---|---|
| [`terrazzo-wall-client`](crates/terrazzo-wall-client) | The wall display API as a state machine: which request to make next, and what an answer changes on screen. `no_std`, and does no I/O itself. | no |

## Status

A start, not a panel you can use yet. The client doesn't fetch pictures (cameras) or fonts, has no
settings screen, and fetches nothing ahead of a switch. The C++ client in
[`wall-client/`](../wall-client) does the first and the last two.

## Checks

```sh
cargo fmt --all --check
cargo clippy --all-targets -- -D warnings
cargo test
```
