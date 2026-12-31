# Card design server

Hosts a card design library for the app and a browser of its templates. Design and protocol:
[`docs/architecture/card-design-server.md`](../docs/architecture/card-design-server.md#the-server-design-server).

```sh
./gradlew :card-designs:generateCardDesigns :design-server:installDist
design-server/build/install/design-server/bin/design-server card-designs/build/card-designs
```

- Browser: `http://localhost:8080/`
- App setting ("card design server"): `http://<host>:8080/designs/v1`
- JSON: `/api/designs`, `/api/designs/<id>`
- Card embed: `/embed/v1/ha-card.js` (a `<ha-card>` for any web page, signed in to the viewer's own
  Home Assistant), its player `/embed/v1/rc-player.js` and a demo at `/embed/v1/demo.html` — see
  [`card-embedding.md`](../docs/architecture/card-embedding.md)

The `/designs` browser defaults to the first available mode of the selected theme. Console's
fixed palette is available in both light and dark host modes: `mode=light`, `mode=dark` and
`mode=all` each return the same console designs once, in the browser and `/api/designs`.
Their keys, blobs and previews stay unchanged. Other themes retain mode-specific filtering;
unsupported combinations link to available modes while preserving the other filters.

- Card schema: a design's page, `/api/designs/<id>/schema`; any card's JSON at `/schema` or
  `POST /api/schema`
- Designs by key: `POST /designs/v1/generate` with a `DesignKey` answers with that key's design:
  the library's, or captured on request on the JVM (mobile-app surface, card types with a
  converter) and served from `/designs/v1/blobs/` beside the library's. Any origin may call it
- Card resolve: `POST /api/cards/resolve` with a card's config (optionally `states`, `cardStyle`
  and `dark`) answers with the design that draws it, its `.rc` and the values to push, for
  players with no card converters (UI Builder's canvas, the embed). Any origin may call it. With
  the states of every entity the card shows, the server runs its converter: the exact design
  (captured if the library lacks it) and the converter's own values (`exact: true`). Without
  them, when several shapes fit it picks the first (`exact: false`). A card that binds no entity
  (markdown, a clock) needs no states, and is never drawn with the library example's words. For a
  small player (`player`), `ownDesigns` lists the manifest entries of the caller's own designs its
  cards name by `design_id`; one this server lacks is answered with 409 and `missing`, and is sent
  as `data`
  ([wall-display-api.md](../docs/architecture/wall-display-api.md#a-persons-own-designs))
- Watch faces: `POST /api/cards/resolve` with a `{"type": "watchface", "face": "<id>"}` card
  answers with a Wear OS face published on a Watch Face Push site, compiled to `.rc` with
  compose-ai-tools' `dwf-remote-compose` and served from `/designs/v1/blobs/` (`WatchFaces`).
  `WATCHFACE_SERVERS` (comma-separated, https only) lists the sites it may fetch from, by default
  `https://ui.coo.ee,https://preview.coo.ee`; `WATCHFACES=off` turns it off
- Agent pictures: a card agent's `put_card_asset` may name a picture by digest and fetch it from an
  `https://` URL on `AGENT_ASSET_HOSTS` (comma-separated exact host names, by default
  `preview.coo.ee,ui.coo.ee,ha.coo.ee`; `off` fetches none), or copy it from a UI Builder design
  through the configured UI Builder. Bytes are kept only when they hash to the digest
- Design source: `/api/designs/<id>/source.uid`, a UI Builder document to fork a library design
  from. For a card type drawn from a checked-in design (`card-designs/ui-builder/designs/`), it is
  that design, exactly what the library draws. For the others, it is the card rebuilt from
  `ha-cards` components in the design's uber theme, close to the library design but not identical,
  since those templates are still captured from the app's converters
- Library sources: `/api/library/sources` (and `/api/library/sources/<cardType>.uid`), each migrated
  card type's current design: the one edited in UI Builder (`library-<cardType>`) once someone has,
  else the checked-in one. The scheduled `import-card-designs` workflow copies them back into the
  repository as a PR; CI rebuilds the library from them
  ([server-owned-card-designs.md](../docs/architecture/server-owned-card-designs.md))
- Editing the library: "Edit the library design" on a design's page, for `LIBRARY_EDITORS` (or,
  without GitHub sign-in, whoever holds the edit link), opens the card type's library design in UI
  Builder, created from the checked-in source the first time
- UI Builder: set `UI_BUILDER_BINARY` (the bundled `compose-preview-server`) or `UI_BUILDER_URL` +
  `UI_BUILDER_TOKEN`, open the printed edit link (or sign in with GitHub, below), then "Fork in UI
  Builder" on a design (it starts from the design's source) or "Design in UI Builder" on a pasted
  card — see [`card-design-ui-builder.md`](../docs/architecture/card-design-ui-builder.md)

## Publishing designs

Designs reach the server without a new image ([`card-design-server.md`, "Publishing"](../docs/architecture/card-design-server.md#publishing-designs-without-a-deployment)):

- **Channels.** `main` is the library apps sync; each open pull request gets `pr-<n>`, at
  `/designs/v1/channels/pr-<n>` (an app's card design server URL) and `/designs?channel=pr-<n>`
  (the browser, which lists every in-flight pull request). `GET /api/library/channels` lists them.
- **CI publishes.** `design-server.yml` runs `.github/scripts/publish-design-library.py` after the
  library passes its checks: `main` on a push to main, `pr-<n>` on a pull request, which it links
  in a comment. `design-library-channels.yml` deletes `pr-<n>` when the pull request closes, and
  `design-library-prune.yml` sweeps daily for the channels that event misses: a pull request
  merged by `github-actions[bot]` (auto-merge) fires no workflow (`publish-design-library.py
  prune`). Each
  publish uploads only the files the server lacks (`POST /api/library/channels/missing`, then
  `PUT /api/library/channels/<channel>` with a zip and `files.json`).
- **Library edits publish themselves.** A save to a library design in UI Builder is captured on
  this server and installed on `main` within `LIBRARY_EDIT_POLL_SECONDS`; previews follow.

```sh
DESIGN_SERVER_URL=http://localhost:8080 LIBRARY_PUBLISH_TOKEN=… \
  .github/scripts/publish-design-library.py publish card-designs/build/card-designs pr-123 --title "My change"
```

| Variable | For |
|---|---|
| `LIBRARY_STORE` | A writable directory for the published libraries (the image: `/data/library`). Without it, `DESIGN_LIBRARY` is served read-only |
| `LIBRARY_PUBLISH_TOKEN` | The bearer token CI publishes and deletes channels with; without it nobody can |
| `LIBRARY_TTL_SECONDS` | How long an app keeps a manifest before asking again (default 3600, revalidated by ETag) |
| `LIBRARY_LOADED_CHANNELS` | How many pull request channels stay loaded in memory at once, least recently used let go first (default 4) |
| `LIBRARY_EDIT_POLL_SECONDS` | How often library edits in UI Builder are checked and published to `main` (default 60; 0 off) |
| `LIBRARY_UPSTREAM` | Another design server (`https://ha.coo.ee`) whose published `main` this one follows: when it was built later than the local one it is installed, downloading only the files missing here (`LibraryMirror`). Needs `LIBRARY_STORE` |
| `LIBRARY_UPSTREAM_POLL_SECONDS` | How often `LIBRARY_UPSTREAM` is checked (default 3600) |

A mirror reads `GET /api/library/channels/<channel>/files.json` (each file by path, with its
SHA-256, and when the library was built) and `GET /api/library/channels/<channel>/files/<path>`.
Both are public: every file is already served through the client protocol.

Environment: `DESIGN_LIBRARY` (or the first argument), `PORT` (default 8080), `HOST`,
`LIBRARY_EDITORS` (comma-separated GitHub logins that may edit the library's designs) and the
`UI_BUILDER_*` settings above. A container image with the library baked in and UI Builder bundled:
see `Dockerfile`.

## Signing in with GitHub

Without GitHub settings, editing is one shared operator link, which is fine on your own machine. A
public server signs people in with GitHub instead. Each design someone seeds is created by the
server and shared with their GitHub account as editor, and with nobody else. Designs start private
in the builder.

| Variable | For |
|---|---|
| `GITHUB_CLIENT_ID`, `GITHUB_CLIENT_SECRET` | The design server's GitHub OAuth App. Callback: `<PUBLIC_URL>/my/auth/github/callback` |
| `PUBLIC_URL` | Where browsers reach the design server, e.g. `https://ha.coo.ee` |
| `SESSION_SECRET` | Signs the session cookie and the app's device tokens: a long random string |
| `HOST_SIGN_IN_URL` | Instead of the three above: reuse the sign-in of the Compose Preview server sharing this host, at this internal URL (see below) |
| `TRUSTED_USER_HEADER` | Instead of GitHub: the proxy in front has signed the person in and names them in this header (`X-Remote-User-Name` in the Home Assistant add-on, [`addon/`](addon/README.md)). Only for a server nothing else can reach |
| `GITHUB_USERS` | Optional: comma-separated logins allowed to design (default: anyone) |
| `UI_BUILDER_GITHUB_CLIENT_ID`, `UI_BUILDER_GITHUB_CLIENT_SECRET` | The bundled UI Builder's own OAuth App. Callback: `<UI_BUILDER_BROWSER_URL>/auth/github/callback` |
| `UI_BUILDER_COOKIE_SECRET` | Signs UI Builder's session cookie |
| `UI_BUILDER_BROWSER_URL` | Where browsers reach UI Builder, e.g. `https://builder.ha.coo.ee` |
| `UI_BUILDER_TOKEN` | The operator token the server creates and shares designs with. Set it, keep it secret |
| `UI_BUILDER_ADMIN_READ_TOKEN` | Optional: the builder's `--admin-read-token`, so the app's design list (`/api/my/studio`) also shows designs people made in UI Builder themselves. The operator token can't list them. For the bundled builder, pass the same value as `--admin-read-token` in `UI_BUILDER_ARGS` |
| `UI_BUILDER_ARGS` | Optional: more `compose-preview-server serve` flags for the bundled builder. The image defaults load `/app/catalogs.json` with `remote-m3,ha-cards`; retain those flags when overriding this value. |

You need two OAuth Apps because a GitHub OAuth App has one callback host. A GitHub App with both
callback URLs also works.

### Deploying at `ha.coo.ee`

`ha.coo.ee` is served from the same box as `preview.coo.ee`. Its deployment lives in the private
operator repository `yschimke/preview-coo-ee`:

- `deploy/image/docker-compose.yml` holds the `ha-designs` service.
- `deploy/image/ha.caddy` holds the `{$HA_DOMAIN}` block.

A merge there deploys itself (its `deploy/sync`). For publishing, the `ha-designs` service needs
`LIBRARY_PUBLISH_TOKEN` set to the same value as this repository's `LIBRARY_PUBLISH_TOKEN` Actions
secret; `LIBRARY_STORE` defaults to `/data/library` on its volume. Designs then reach the server on
publish; releases of the server code still go through the image and need nothing there:

- `.github/workflows/design-server.yml` publishes this image as
  `ghcr.io/yschimke/ha-card-design-server` (`latest` and the commit SHA) on every push to `main`.
- The box's Watchtower rolls `latest` within about 20 minutes.
- `/designs/v1/manifest.json`'s `generatedAtEpochMs` says which build is live.

One hostname, split by path:

- **This server:** `/`, `/designs*`, `/site/*`, `/schema`, `/embed/*`, `/studio/*`, `/api/designs*`,
  `/api/schema`, `/api/studio*`, `/my`, `/my/*` (the person's page and its GitHub sign-in,
  `/my/auth/github`), `/api/my/*` (the app's device-token API) and `/api/agent/*` (the agent
  relay: connecting an agent, its MCP server, sessions and their conversation). Also the library
  at `/designs/v1`, which is the app's card design server setting.
  - A path missing here reaches the preview server, which answers 404 without Ktor's `Server`
    header: that is how a route left out of `ha.caddy` shows up in the app ("Couldn't start
    connecting an agent: 404").
- **The preview server:** the card designer (`/ui-builder/*`, `/api/ui-builder/*`, `/auth/*`,
  `/mcp`) and the catalog (`/homeassistant-remotecompose/*` and the routes its pages load). Its
  builder profile white-labels them as the Home Assistant card designer.
  - Its sign-in owns `/auth/*`, which is why this server's sign-in lives under `/my/auth/`.

There it runs without its bundled UI Builder (`UI_BUILDER_BINARY` empty). `UI_BUILDER_URL` and
`UI_BUILDER_TOKEN` point it at the preview box's builder instead, and `UI_BUILDER_ADMIN_READ_TOKEN`
(the preview server's `--admin-read-token`) lets it list the designs people made there directly.

Publishing private designs from the app needs GitHub sign-in on top, and `USER_DESIGNS_DIR` on the
`/data` volume. On `ha.coo.ee` that is `HOST_SIGN_IN_URL=http://preview:8080`, reusing the preview
server's sign-in rather than an OAuth App of this server's own:

- `/my` sends a browser to `/auth/github/start?return=/my`, the preview server's. ha.coo.ee is one
  of its handoff site hosts, so GitHub returns to `preview.coo.ee` and the browser comes back with a
  host-only `cp_gh_auth` cookie. One sign-in covers UI Builder and `/my`, and so does signing out.
- This server reads who that is from the preview server's `GET /auth/github/whoami`, sending only
  that cookie, and only for requests that carry it.
- Device tokens are signed with `SESSION_SECRET` when set, or else a key made once and kept in
  `USER_DESIGNS_DIR` (`device-token-key`).
- The app gets its device token with "Sign in with GitHub" in Settings: an OAuth 2.0 code flow
  for native apps with PKCE (`/my/oauth/authorize`, `/my/oauth/token`), redirecting only to
  `rcha://auth-callback`, after a "Connect harc" confirmation. `/my` can still make one to paste.

The other way, its own OAuth App, takes the `GITHUB_*`, `SESSION_SECRET` and `PUBLIC_URL` settings
above with the callback at `https://<host>/my/auth/github/callback`.

- Without either, `/my` and `/api/my/*` answer 404.
- With them, editing the library in UI Builder needs `LIBRARY_EDITORS`: GitHub sign-in replaces
  the shared edit link.

Run on its own, with the builder bundled:

```sh
docker run -d --name ha-designs -p 8080:8080 -p 8724:8724 -v ha-designs:/data \
  -e PUBLIC_URL=https://ha.coo.ee -e UI_BUILDER_BROWSER_URL=https://builder.ha.coo.ee \
  -e GITHUB_CLIENT_ID=… -e GITHUB_CLIENT_SECRET=… -e SESSION_SECRET=… \
  -e UI_BUILDER_GITHUB_CLIENT_ID=… -e UI_BUILDER_GITHUB_CLIENT_SECRET=… \
  -e UI_BUILDER_COOKIE_SECRET=… -e UI_BUILDER_TOKEN=… \
  ghcr.io/yschimke/ha-card-design-server
```

Run that way, the bundled builder is its own instance rather than `preview.coo.ee`'s. That box restricts who is a
member, and a guest there can only read a design shared with it, while anyone designing a card
here has to edit. Its state lives in the `/data` volume.
