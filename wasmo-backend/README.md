# Terrazzo's server side on Wasmo

Settings shared by an owner's devices, and one Home Assistant sign-in for all of them, for the
[Wasmo app](../docs/architecture/wasmo-app.md). The browser calls it at `/api/wasmo/v1/`
(`app-ui/src/wasmJsMain/resources/terrazzo-backend.js` and `ha-oauth.js`). Without it the web app
keeps both in the browser.

It is an ordinary Wasmo app: `TerrazzoBackend` implements Wasmo's `Wasmo.Guest` and uses only
Wasmo's own interfaces. The common code has no Java in it, and CI compiles it for `wasmWasi`, so it
can become the archive's `app.wasm` once Wasmo runs those. Until then no Wasmo loads app code from
an archive, so the [yschimke/wasmo](https://github.com/yschimke/wasmo) fork compiles these sources
into its server from a pinned commit of this repository, for the install named `terrazzo`. A change
here therefore reaches a server only after that fork updates its pin.

## What Wasmo doesn't offer yet

The sign-in needs three things from the host, collected in [`SessionHost`](src/commonMain/kotlin/ee/schimke/terrazzo/wasmo/SessionHost.kt):

- web requests that can't be redirected or pointed at private addresses,
- the install's own URL from the host's configuration,
- a vault that encrypts with keys the app never sees.

The fork supplies them. On a host without them settings work, and `haSession` is `false` in
`capabilities`. The fork's
[HA-SESSIONS.md](https://github.com/yschimke/wasmo/blob/deploy/apps/services/HA-SESSIONS.md)
describes the sign-in protocol and how its keys are kept.

## Building

Wasmo doesn't publish its app interfaces, so this is a separate Gradle build that compiles against
a checkout of Wasmo, unmodified, at the commit in [`wasmo-commit.txt`](wasmo-commit.txt). It needs a JDK 25,
[`wkg`](https://github.com/bytecodealliance/wasm-pkg-tools), and for the tests a PostgreSQL on
`localhost` with user `postgres` and password `password`.

```
git clone https://github.com/wasmcomputercompany/wasmo ../wasmo
git -C ../wasmo checkout "$(cat wasmo-backend/wasmo-commit.txt)"
./gradlew -p wasmo-backend -PwasmoDir="$(realpath ../wasmo)" ktfmtCheck jvmTest compileKotlinWasmWasi
```

## Saved data

Existing installs were made by the shared service this came from, so the `wasmo_services_*` tables
and their version numbers must stay as they are. The next schema change is version 4.
