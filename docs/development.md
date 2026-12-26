# Developing Terrazzo

Terrazzo is built with Kotlin Multiplatform. It converts Home Assistant Lovelace cards into
[RemoteCompose](https://developer.android.com/jetpack/androidx/releases/compose-remote) documents,
which the apps, the widgets and the web card all play. The rendering modules are also published as
libraries. To use the apps, start at the [README](../README.md).

## Rendered previews

Full gallery (every card type, light + dark):
[**gist.github.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f**](https://gist.github.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f).

HA reference on the left, RemoteCompose on the right.

### End-to-end dashboard

A realistic vertical stack — heading + two tiles + entities (with
toggles) + glance. Each card is its own `.rc` document played in its
own `RemotePreview` host; the "dashboard" is a regular Compose `Column`
stacking those players. This mirrors the end-goal app where each
Lovelace card becomes an independent, live-updating Glance widget.

| theme | Home Assistant | RemoteCompose |
|---|---|---|
| light | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/ref_dashboard_home_light.png) | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/rc_dashboard_home_light.png) |
| dark | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/ref_dashboard_home_dark.png) | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/rc_dashboard_home_dark.png) |

### tile — light theme

| variant | Home Assistant | RemoteCompose |
|---|---|---|
| temperature sensor | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/ref_tile_temperature_sensor_light.png) | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/rc_tile_temperature_sensor_light.png) |
| light on | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/ref_tile_light_on_light.png) | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/rc_tile_light_on_light.png) |
| light off | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/ref_tile_light_off_light.png) | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/rc_tile_light_states_off.png) |
| lock locked | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/ref_tile_lock_locked_light.png) | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/rc_tile_lock_states_locked.png) |

### tile — dark theme

| variant | Home Assistant | RemoteCompose |
|---|---|---|
| temperature sensor | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/ref_tile_temperature_sensor_dark.png) | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/rc_tile_temperature_sensor_dark.png) |
| light on | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/ref_tile_light_on_dark.png) | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/rc_tile_light_on_dark.png) |

### other cards (light)

| card | Home Assistant | RemoteCompose |
|---|---|---|
| `button` | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/ref_button_light_on_light.png) | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/rc_button_states_on_light.png) |
| `entities` | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/ref_entities_living_room_light.png) | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/rc_entities_living_room_light.png) |
| `glance` | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/ref_glance_overview_light.png) | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/rc_glance_overview_light.png) |
| `markdown` | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/ref_markdown_notes_light.png) | ![](https://gist.githubusercontent.com/yschimke/09c6fbeb83f71b4de3442a410010ee3f/raw/rc_markdown_notes_light.png) |

## Why this exists

HA's frontend is lit-element web components that read a live `hass` object
and call services. Every public "render a Lovelace card to PNG/other"
project runs the real frontend inside a headless Chromium (Puppeteer) —
nobody has re-implemented the card set natively. That is the gap this
library fills: take a card config + an HA state snapshot and emit a
RemoteCompose byte stream that any RC player can render (Android apps,
Glance widgets, Wear launcher tiles, ESP32 devices, etc.).

## Module layout

| Module | Target | Role |
|--------|--------|------|
| [`ha-model`](../ha-model/) | KMP (Android + JVM + iOS) | Dashboard / view / section / card config + HA state snapshot types, kotlinx-serialization. |
| [`ha-client`](../ha-client/) | KMP (Android + JVM + iOS) | Ktor WebSocket client, shared `CardGenerator` chain, and temporary recorded-card generator; exports `TerrazzoKit` for Apple hosts using Ktor Darwin. |
| [`rc-components`](../rc-components/) | Android | Tier-1 `RemoteHa*` composables — RemoteCompose-native cards (RemoteString / RemoteColor / actions). |
| [`rc-components-ui`](../rc-components-ui/) | Android | Tier-2 plain Compose-UI wrappers (`HaTile`, `HaButton`, …) embedding the Tier-1 composables via `RemotePreview`, so apps can drop them into a normal Compose tree without seeing RemoteCompose types. |
| [`rc-converter`](../rc-converter/) | Android | `CardConverter` strategy + one impl per card type. Emits RemoteCompose content. |
| [`previews`](../previews/) | Android | `@Preview` fixtures per card type, rendered by the `ee.schimke.composeai.preview` plugin for pixel-parity iteration. |
| [`demo-app`](../demo-app/) | Android | Sample app: fetch a real dashboard, render via `remote-player-compose`. |
| [`ios`](../ios/) | iOS / SwiftUI | Dashboard app using `RcNativePlayerUIKit`, with bundled demo cards, live named bindings, and offline caching. |

## Using the libraries

`ha-model`, `ha-client`, the `rc-*` rendering modules, `rc-converter`, `room-ui` and `ha-embed` publish to Maven
Central as `ee.schimke.ha:<module>`, pinned together by `ee.schimke.ha:ha-bom`. What each is for,
and what is not published yet, is in
[docs/architecture/library-publishing.md](architecture/library-publishing.md).

To show a person's Home Assistant cards in an app of your own, start with `ha-embed` and
[its guide](embedding.md).

## Key library references

Versions live in [`gradle/libs.versions.toml`](../gradle/libs.versions.toml)
(`remote-compose`, `remote-material3`).

- `androidx.compose.remote:remote-creation-compose` — the
  authoring DSL. Alpha, API shifts between releases.
- `androidx.compose.remote:remote-player-compose` — playback
  inside a Compose app.
- `androidx.wear.compose.remote:remote-material3` —
  **Wear-only** mirror of Wear Material3. Not used for phone cards; for
  phone-sized HA cards we build on core RC primitives + hand-written
  Material3-flavoured wrappers.
- `ee.schimke.composeai.preview` — the Gradle plugin that renders
  `@Preview` composables to PNG outside Android Studio. Drives the
  pixel-parity loop; see the `compose-preview` skill.

## Rendering strategy: why 1-by-1, not automatic

Short answer: automatic conversion isn't feasible from a JVM/Android
process. Cards don't expose a shared render IR we can intercept — each is a
self-contained `LitElement` that pulls from `hass.states`, subscribes to
history/statistics via WebSocket, and uses per-type CSS. The only way to
"run" them is in a browser.

So the approach is hand-written converters verified against real output:

1. **Fetch** a reference screenshot for every card config we care about
   (use [`hass-lovelace-screenshotter`](https://github.com/itobey/hass-lovelace-screenshotter)
   or a Puppeteer script) — these go under `references/<card-type>/<name>.png`.
2. **Write** a `CardConverter` and a `@Preview` fixture with the same config
   + snapshot.
3. **Render** with `compose-preview show --json` — output lands under
   `previews/build/compose-previews/renders/`.
4. **Diff** against the reference; iterate on the converter until pixel
   delta is under threshold. A `diffimg` / `resemblejs`-style check in CI
   gates regressions.
5. Move to the next card type.

Start with `tile` (scaffolded), then `entities` / `glance` / `gauge` /
`button` — these cover the bulk of real dashboards. `picture-elements`,
`map`, and the graph cards are hard; `iframe` and custom cards are
explicitly out of scope.

## Local setup

One-time bootstrap to wire the repo's `.githooks/` (ktfmt pre-commit
check) into your clone:

```sh
./gradlew installGitHooks
```

## Running the previews

```sh
compose-preview doctor             # verifies Java 21 toolchain
compose-preview list               # lists all @Preview entries
compose-preview show --json        # renders and prints PNG paths
compose-preview render --filter tile
```

## Fetching HA config

`HaClient` (in `ha-client`) wraps the WebSocket commands the converter
needs:

- `lovelace/config` → `Dashboard` (resolved JSON — strategy dashboards are
  resolved client-side today; we do not).
- `get_states` → `Map<String, EntityState>` for the current snapshot.

Auth is a long-lived access token (HA Profile → Security → create token).

## Open questions / TODOs

- Pin the RemoteCompose alpha once API churn slows. The `Render` bodies in
  `rc-converter/cards/*` are stubbed at the draw-call boundary for this
  reason.
- Custom cards (`type: custom:…`) have no shared schema — each needs a
  hand-written converter. Start with the HACS top-10 (Mushroom, button-card,
  mini-graph-card, ApexCharts).
- Strategy-based dashboards need client-side resolution; not implemented.
- Theming: HA uses CSS custom properties via `--ha-<name>`. Remote components read
  `RemoteMaterialTheme.colorScheme`; the current HA-role projection covers shared card chrome,
  while richer HA-specific CSS role mapping remains future work.
- Hosting: this library is agnostic about where it runs. A HA-side deployment
  (serves `.rc` bytes over HTTP) and an Android-side deployment (fetches
  config + renders locally) are both viable; keep the converter pure so
  both work.

## Desktop builds

Desktop installer checks run on pull requests and retain their packages as workflow artifacts. The **Desktop installers** workflow can also build any ref without publishing, or rebuild an existing release by supplying its tag. Manual builds stay build-only unless **publish** is explicitly selected; automated tagged releases publish all platforms. Release assets include SHA-256 checksums, and their filenames identify the application version and architecture. Installer metadata offsets the semantic major version by one to satisfy macOS packaging requirements while keeping upgrades monotonic.

On Arch Linux, install from the project's pacman repository so `pacman -Syu` keeps it up to date: see [docs/desktop-linux.md](desktop-linux.md).

Local packaging: `./gradlew :app-ui:packageDistributionForCurrentOS`. Override the app version with `-PdesktopVersion=0.1.0`.

See [desktop workspace behavior and shortcuts](desktop-experience.md).

## Web app

The production Wasm app is deployed by **Wasm website** to [GitHub Pages](https://yschimke.github.io/homeassistant-remotecompose/). Pull requests build the same production distribution and exercise browser flows before deployment. Existing documentation and Android authentication pages remain available alongside the app.

The `/demo/` entry (or `?demo=1` on the root Wasm app) opens a generic dashboard with inline design controls, live public demo data when available, and an explicit fake-data fallback. The design-server image also packages this entry for `ha.coo.ee/demo`; its edge route must be deployed with the image. Live public demo reads, source switching and explicit fake-data fallback follow the [demo data-source contract](demo-data-source.md).

Local build: `./gradlew :app-ui:wasmJsBrowserDistribution`. Serve `app-ui/build/dist/wasmJs/productionExecutable` over HTTP on localhost or over HTTPS; opening `index.html` directly from disk does not work.

Use an HTTPS Home Assistant URL and a long-lived access token from your profile. The browser connects over WSS, authenticates, loads your dashboards, and subscribes to state changes. Tokens remain in memory for the current session. Browser access requires a reachable Home Assistant endpoint with a valid TLS certificate. Supported entity, entities, tile and markdown cards use shared Compose UI; specialized Android card converters are not yet available on Wasm.

Browser checks: `python -m pip install playwright==1.62.0`, `python -m playwright install chromium`, then `python scripts/test-wasm-browser.py app-ui/build/dist/wasmJs/productionExecutable`. Set `CHROMIUM_PATH` to use an existing Chromium installation.

## Home Assistant integration: build and verify

```sh
./gradlew :app-ui:wasmJsBrowserDistribution :design-server:embedResources
python3 scripts/package-home-assistant.py
python3 -m unittest discover -s home-assistant/test -p '*_test.py'
npm install --no-save --prefix embed playwright@1.56.1
npx --prefix embed playwright install chromium
node --test home-assistant/test/card-config.test.mjs home-assistant/test/frontend.test.mjs
```

The focused browser suite loads real RC bytes and the TS player with HA's native
`ha-card` tag already registered, asserts a canvas tap's service call, compares
pixels before/after a live update, clears a removed entity, surfaces authorization
failure, and exercises the panel token refresh/cleanup. Before/after captures are
in [the evidence folder](evidence/home-assistant-plugin/README.md).

CI builds the production WASM distribution, packages it, installs it into a fresh
real Home Assistant Container, onboards a synthetic user and verifies both the
`/terrazzo` WASM dashboard and the native Lovelace custom card, including actions.
It uploads the installable ZIP and browser screenshots. The integration's reference
configuration is in `home-assistant/test/`. Longer Kotlin builds run in GitHub CI.

This runtime keeps the host boundary from the
[dashboard editor work](https://github.com/yschimke/homeassistant-remotecompose/pull/834)
and the [UI Builder Lovelace plan](https://github.com/yschimke/compose-ui-builder/pull/898):
HA owns configuration, entities and authorization; renderers consume its documents.
It adds no second dashboard storage or editor implementation.

API references: [HA custom panels](https://developers.home-assistant.io/docs/frontend/custom-ui/creating-custom-panels/),
[HA custom cards](https://contributors.home-assistant.io/frontend/custom-ui/card/).

## Home Assistant integration: publishing

The integration uses the repository's release version. Release Please updates
`custom_components/terrazzo/manifest.json` together with the application version.
After the release PR is reviewed and merged, Release Please creates the tag and a
**draft** GitHub release and calls `release-build.yml`. Its Home Assistant job calls the
same `home-assistant-plugin.yml` checks used for PRs, at that exact tag. It:

1. Rejects a tag that does not match the source integration version.
2. Builds both renderers, verifies both ZIP layouts and checksums, and runs the
   frontend and installed-Home-Assistant browser checks using the Marketplace ZIP.
3. Uploads the tested `terrazzo.zip`, `terrazzo-home-assistant.zip`, and
   `SHA256SUMS-home-assistant.txt` to that existing GitHub release only after all
   plugin checks pass. Screenshots remain in the separate
   `home-assistant-plugin-evidence` workflow artifact.

`release-build.yml` publishes the draft (its **Publish the GitHub release** job)
only after the Home Assistant packages, the desktop installers and the
Android/Apple assets are all attached, and checks the Marketplace files are there
first. Until then the Marketplace, `releases/latest` and update entities keep
offering the previous release, so no one is offered a version without its
`terrazzo.zip`. If an asset job fails, the release stays a draft: re-run the failed
jobs, and the publish job runs after them.

PRs and main builds never publish plugin assets. A build-only manual run can
check any ref; for a tagged build enter its tag. To recover missing publication,
run **Home Assistant plugin** manually, select the release tag, and explicitly
check **publish**. It requires an existing stable `vX.Y.Z` tag and GitHub release,
rebuilds/tests that tag, and does not overwrite existing release assets. A release
still in draft after that is published with `gh release edit vX.Y.Z --draft=false`,
or by re-running the release workflow's failed jobs. Investigate
partial uploads before retrying; never replace an already distributed package
with different bytes under the same version. A bare tag push gets a draft release
created for it, published the same way.

Check the Home Assistant job before announcing availability; the release goes
public on its own once every asset job has passed. The site at `ha.coo.ee` shows the short install steps and links to
[the guide](HOME_ASSISTANT.md); deploying the updated site is a separate operation.
`marketplace-validate.yml` runs hassfest and the HACS action, the checks the
Marketplace catalog asks for. Catalog inclusion (a pull request to `hacs/default`)
is optional and is not performed by this workflow.
