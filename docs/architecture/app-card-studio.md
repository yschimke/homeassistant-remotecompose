# Card Studio in the mobile and desktop apps

Card Studio is **Ask your agent** for one card: the same flow as for a dashboard, on every host
(Android from a card's long-press sheet, desktop below each card, the web and Wasmo app). The
person writes what should change and sends it; their connected agent drafts it while they watch
([agent-sessions.md](agent-sessions.md)); **Use it** puts the design on the card, **Not this**
tells the agent to try again, **Stop** ends the request.

**Where it appears on Android.** The long-press sheet offers it only while an agent is connected
(labelled **Ask your agent**) or when **Settings → Designers → Card Studio** is switched on
(labelled **Card Studio**; `PreferencesStore.cardStudioEntry`, off by default, read in
`TerrazzoApp.kt` as `studioEntry`). With neither, the sheet has no Card Studio entry at all, so to
design a card yourself in UI Builder with no agent, turn that switch on first.

- **Connect once.** The first time, the screen shows **Connect an agent** above the request
  (as Settings do). After that a request goes straight to the agent: no code, nothing to copy.
- **Use it, with no browser.** The design server opens the agent's draft as the person's own
  design (`POST /api/studio/open` with the device token, recorded under its handoff), publishes
  it privately (`POST /api/my/designs`) and the card switches to it. Using a design needs the
  person's account: where the host can sign in (Android) the screen offers **Sign in with
  GitHub** once; asking never waits for it.
- **UI Builder is under More options.** **Design it myself in UI Builder** opens the earlier
  steps (sign in, edit in UI Builder, publish privately), and **Open the agent's draft in UI
  Builder** hands a draft over for hand editing. The choice is remembered
  (`CardStudioDefaults.mode`); **Ask your agent instead** goes back.
- **No API keys.** The earlier option of drafting with the person's own OpenRouter, Claude or
  OpenAI key is gone from the app; old settings that chose it open the agent flow.
- **No in-app web view on Android.** With a device token the app opens a draft with
  `POST /api/studio/open` and opens the returned UI Builder link in the browser, which
  shares the Custom Tab's sign-in. Desktop, with no app sign-in, keeps the embedded
  Chromium view and the `/studio/<token>` handoff page.

The editor itself is still the hosted web UI Builder; native CMP embedding is the
preferred next step (below). The shared provider client and draft gate are independent
of the editor host.

## Preview data and drafts

`CardStudioClient` uses the app's selected card and current `HaSnapshot`. Desktop
continues to observe the live snapshot while the studio controls are open; Android
starts with the snapshot captured when opening the card, then fetches a new snapshot
for seeding, refreshing or opening a draft. Refresh also updates the mobile card preview.
The editor gets the values captured when the draft is seeded; it does not stream the
whole home or keep updating its saved example data.

`cardPreviewData` restricts the request to the card's entity slots, maps real entity ids
to positional ids, filters card configuration fields, and keeps only `friendly_name`,
`unit_of_measurement`, and `device_class` attributes. Home Assistant access tokens,
entity-picture URLs, unrelated entities, and their attributes are never inputs to this
client. Card display text and entity values remain personal data: the UI explains which
provider receives them before sending a request.

A Remote Compose card (`custom:remote-compose-card`) is seeded as the card it wraps
(`studioCard`), because that is what every host keys, binds and draws its design as
(`RemoteComposeCardConverter.designDelegate`): a wrapped cover tile seeds `cover.s0.is_on`,
`cover.s0.state` and the rest of its slot, beside the shared `HA:` values, and the design's card
type is `tile`. The design server's card schema unwraps it the same way, for a request that sends
the wrapper itself. The wrapper's own fields (`design_id`, `card_style`, `device_id`) never leave
the device.

The design server adds three routes:

- `POST /api/studio/seed`: build a bound `ha-cards` document using the card schema and
  supplied values. Its random id identifies the original contract for later validation.
- `POST /api/studio/handoffs`: validate the draft against that original contract and
  return a capability link under `/studio/<token>`.
- `POST /api/studio/open` (`Authorization: Bearer <device token>`): the app's way in.
  Checks the draft against its seed as a handoff is, creates a fresh UI Builder design,
  shares it with the token's GitHub login, records it as theirs, and returns
  `{"url", "handoff"}` (the handoff id the publish step matches). 401 without a valid
  token, 410 when the seed expired, 502 naming the step that failed.
- `GET` / `POST /studio/<token>`: review the handoff and, after normal browser sign-in
  or edit-link authorization, create a fresh private UI Builder design. The builder
  performs its own catalog/schema validation. No existing design is overwritten.
  The `GET` page checks that UI Builder serves the draft's catalog *before* asking
  anyone to sign in, and says so instead of offering sign-in when it doesn't. A failed
  `POST` answers with the same page, naming the step that failed (catalog lookup,
  create, or share) without echoing the builder's response, and a **Try again** button;
  the cause goes to the server log.

Seed and handoff documents live in separate bounded, in-memory stores of 128 entries
each and expire after ten minutes. Responses containing drafts use `no-store`; the
handoff page escapes source text, sends no referrer, and contains no script. A handoff
is consumed only after a successful builder create/share operation. Opening a handoff
claims it atomically: a second concurrent request receives 409 instead of creating a
second design. Failures and cancellation release the claim so the person can retry.

The app accepts the existing design-library setting ending in `/designs/v1` as well
as the design server's base URL. The app offers **Refresh preview data** while keeping
layout edits. If a handoff reports an expired seed, the client fetches a new seed,
rebases the draft's id and initial values, validates that its binding types and catalog
are unchanged, and retries once. A changed contract requires resetting the draft;
repeated expiry never causes an unbounded retry loop. Missing routes, unavailable
builders and full preview stores produce actionable messages without echoing server
response bodies.

Both the design server and UI Builder must be deployed
with the new routes and the published `ha-cards` catalog before this app flow works.
The container includes `design-server/catalogs.json` and loads that catalog by default.
UI Builder 3.138.0 or newer passes the served catalog to its packaged renderer; older
bundles can export an "Unsupported component" image for `ha-cards/dashboard-card`.
Republish `ha-cards` when deploying the updated image: dashboard and launcher roots
use the Scaffold canvas adapter, whose `content` slot matches their declared slot.
Box reads `children` and would leave those roots empty.
If you override `UI_BUILDER_ARGS`, retain `--catalogs-file /app/catalogs.json`
and `--ui-builder-catalogs remote-m3,ha-cards` alongside your other flags.
The authorized browser handoff resolves the catalog revision and native runtime from
UI Builder's v1 catalog listing before creating the design. The draft's initial
`candidate` revision is not a published revision. Missing catalogs or failed lookups
refuse creation and leave the handoff available for retry; layouts and bindings stay intact.
Anonymous seed and handoff JSON APIs permit cross-origin browser calls without cookies;
the browser's authorized editor routes remain same-origin.
The preview page's `form-action` policy permits its own origin and the configured
builder origin, so browsers can follow the authorized form's redirect to a separate host.

For a matching staged or published catalog, set `STUDIO_RENDER_SMOKE_REQUIRED=1`
alongside `STUDIO_SERVER_URL` and `STUDIO_OPERATOR_TOKEN` when running
`node --test design-server/test/studio-browser.test.mjs`. This exports the same card
with two different light states and compares decoded pixels. A blank canvas or a
successful PNG containing an unsupported-component message fails the check.
The default CI handoff test uses the shared published catalog, which can still carry
the previous main policy while a catalog change is under review.

## Calling a provider

### Cloud agent draft sessions

> With a design server that runs the agent relay, the agent joins with a short code, drafts
> load by themselves, and the person talks to the agent in the studio: see
> [agent-sessions.md](agent-sessions.md). What follows still describes the session and its draft
> gate, and the pasted-capability flow an older server falls back to.

The cloud-agent option sends the selected card's sanitized preview and binding contract to the
configured upstream design server. It creates an in-memory session with separate random owner and
agent capabilities, valid for one hour; restarting that server also removes the session. The
owner capability can read and revoke the session, and the agent capability can read it and submit
a draft. The server never receives a Home Assistant token. The connection details include the
agent capability, so the person must share them only with their chosen agent. Anyone holding it
can read the preview data and submit drafts until the person revokes it or it expires.

The agent can connect to `/api/studio/agent-mcp` with its capability as a Bearer token and call
`get_card_request` and `submit_card_draft`. Clients without a configurable MCP connection can read
`GET /api/studio/agent-session` with the same capability, and submit
`POST` to the same path with a JSON object containing the last-read `revision` and complete
`document`. The server rejects stale revisions and applies the existing draft gate against the
original card contract. The person checks for a draft in Card Studio, opens it in UI Builder for
review, and publishes and installs it separately. This is a scoped JSON draft handoff, not an MCP
connection to Home Assistant or a live UI Builder editing session. It does not stream live Home Assistant values or
LED frames; preview data is a snapshot. A cloud agent needs network access to the upstream service.

<a id="pictures"></a>
For a design with pictures, the agent calls `put_card_asset` once per image with its key and
places the returned binding in the draft's `assets` map before submitting. The bytes come one of
four ways (`AgentAssetSources`), every one but base64 named by the picture's `contentDigest`
(`sha256:<hex>`, as a UI Builder binding carries it) and kept only when the bytes hash to it:

- `contentDigest` alone: a picture this server already holds in any live card session. A
  submitted binding whose digest the server holds needs no `put_card_asset` at all; the submit
  attaches it under the draft's key.
- `contentDigest` + `designId` (+ `assetKey`, default `key`): copied from that UI Builder design
  through the server's own UI Builder client and operator token
  (`GET /api/ui-builder/v1/designs/<id>/assets/<assetKey>`). The agent never names a host.
- `contentDigest` + `url`: `https://` on an allowlisted host (`AGENT_ASSET_HOSTS`, by default
  `preview.coo.ee`, `ui.coo.ee`, `ha.coo.ee`), default port, no user info, fetched with no
  credentials, no redirects, a 15 s timeout and the 1 MiB cap. The hosted UI Builder's own route
  is `https://preview.coo.ee/api/ui-builder/v1/designs/<id>/assets/<assetKey>`, keyed by the
  design's asset key (not the digest) and readable only by whoever may read the design.
- `imageBase64`: the bytes themselves, the last resort.

`designId` and `url` are fetched only by the agent relay (`/api/agent/mcp`); the per-session MCP
endpoint takes `imageBase64` or a held `contentDigest`. Each session holds at most eight images, 1 MiB each and 2 MiB total, in
memory until it is revoked or expires. A submission is accepted only when its image bindings
match the attached bytes. The owner retrieves images with its own capability and verifies their
digests before sending them to the authenticated private server; the private server verifies them
again and uploads them to UI Builder before returning the review link. This does not publish the
design or apply a dashboard change.

On a Home Assistant with the private design add-on, the app still uses that add-on to review and
publish; the configured upstream receives the limited preview for the cloud session. The seeded
draft is refreshed against the private server's own contract when opened there. The upstream and
the private add-on must both run a version that supports the relevant routes and catalog.

**A removed add-on.** The app records the add-on when it connects
(`PreferencesStore.privateDesignServer`), so one uninstalled while the app stays connected is still
recorded. Card Studio asks again (`HomeDesignServer.stillAvailable`, `terrazzo/design_server`) on
opening and whenever the add-on's route answers 404. When Home Assistant says the add-on is gone,
the app forgets it, which moves the design choice off it (`CardDesignChoice.withPrivateServer`).
The studio then uses the design server elsewhere (`initialServerUrl`, ha.coo.ee by default) and
retries the request that failed there. A Home Assistant that can't be asked keeps the add-on. A
refusal names the server that answered (`CardStudioException.server`), as in "Card Studio isn't
available at homeassistant.local:8123 (Card Designs add-on)".

The add-on names its editor by a root-relative path (`/ui-builder/<id>`: `run.sh` leaves
`UI_BUILDER_BROWSER_URL` empty). The app never opens that path itself: it asks the Terrazzo
integration for a one-time link (`terrazzo/design_server/open`, `HaClient.terrazzoDesignLink`),
which the browser spends at `/api/terrazzo/designs-open/<nonce>`. That sets the `ingress_session`
cookie and redirects to the page under the add-on's **ingress root**, `/api/hassio_ingress/<token>`
(`design_route.page_url`). Not the Supervisor's `ingress_url`: that is the panel's entry page, the
root plus `config.yaml`'s `ingress_entry` (`/designs`, the design server's front page), as
`/api/hassio_ingress/<token>//designs`. Joining a page onto it sent the browser to
`…//designs/ui-builder/<id>`, a design-server path with no such page.

In the shared Wasm app, including a Wasmo install without backend services, the configured design
server is used directly. Creating and retrieving the agent request does not need a Wasmo backend or
a design-server login; opening it in the hosted editor uses the existing browser sign-in handoff.
The Wasm dashboard does not yet install private custom card designs, and the studio says so. The
browser still needs its normal connection to Home Assistant for the selected card's data.

### Draft gate

There is no provider draft generation in the apps any more: the bring-your-own-key client
(`AgentCardDesigner`, OpenRouter / Claude / OpenAI with a key typed into the studio) is removed.
Drafts come from an agent, and moving that agent to Home Assistant's own is the plan in
[dashboard-chat.md](dashboard-chat.md#card-studio-next). The gate below stays
(`CardDraftValidation.kt`).

The local and server draft gates preserve the schema, catalog pin, id, state variables,
roots and existing live display bindings. They reject unknown bindings, unsupported
components, action payloads, missing children, cycles, repeated children and unreachable
nodes. The agent can rearrange the existing components and add text, rows and columns;
the full builder palette remains available to the person reviewing the draft.

Generated drafts do not modify the HA dashboard or install a new Remote Compose
template automatically. In particular, a provider must not generate Kotlin that the
mobile app compiles or executes.

## Using your design on the card

Once a design opened from the studio is saved in UI Builder, **Publish privately and
use it** (Android) puts it on the card, for that person alone:

1. The app reads the design server's device token from Settings (minted on the
   server's `/my` page). Without one the action explains where to get it.
2. `GET /api/my/studio` lists the UI Builder designs the server opened for that
   person, newest first, each with the card type it was seeded for. The server
   records a design when the signed-in browser opens a studio handoff (or seeds a
   schema or fork); UI Builder itself records the server as the owner. It also lists
   the `ha-cards` designs the person owns or edits in UI Builder directly (no card type), read
   from the builder's admin listing with `UI_BUILDER_ADMIN_READ_TOKEN`; a design in
   both is listed once, as the server recorded it.
3. `POST /api/my/designs` publishes this card's design: the newest one opened from a
   handoff this card's studio opened (the server records each design with its handoff
   token), else the only one of its card type, never a guess between several. It
   publishes under a variant of its own (`mine-` and a hash of its UI Builder id), so
   designs for two cards with the same key both stay, keyed by the card's design key
   as the dashboard draws it (keyed as the skin picker keys it). The server publishes it for that card in **each theme of its
   card style** (light and dark; Classic in every app palette), under one design id
   (`user:<UI Builder id>`), so the card keeps it when the dashboard changes mode or
   palette. In a card style it wasn't published for, the card
   draws the design as it is in Classic; publish again to give it that style's colours. Republishing replaces it,
   and the server keeps the replaced revision to restore
   ([card-design-server.md](card-design-server.md#a-persons-published-designs-history-pins-and-restore)).
   The studio publishes without a revision, so the design follows its UI Builder edits.
4. The app hands that id to `SkinInstallWorker`, which downloads the private
   manifest's assets with the device token and switches this card to the skin, as
   the card's style sheet does. It finishes even if the studio closes.

Publishing is refused unless the person may edit the design: the server made it for
them, or UI Builder lists them as its owner or an editor (`getDesignAccess`). The
server reads designs with UI Builder's operator token, which opens every design, so
without this check one person could publish another's private design, photos and
all, into their own manifest.

### Agents publish too

An agent editing a dashboard through the Terrazzo integration's tools (Home Assistant's
LLM API and MCP Server, or `/api/terrazzo/mcp`) publishes the same way, so the person
isn't a step between the agent's design and its draft. Their one step stays applying
the draft in the edit session.

- `find_designs` lists the caller's designs in this Home Assistant's Card Designs add-on
  under `your_designs`: what `GET /api/my/studio` returns, joined with
  `GET /api/my/designs` for whether each is published, and for which card types and card
  styles.
- `publish_design` takes a design (`user:<id>`, the UI Builder id, or its URL in the
  add-on) and the card it is drawn on (`entity_id` and `card_type`, or the draft's card
  `config`), then:
  1. `POST /api/cards/resolve` with the card and its entities' states gives the card's
     exact design key, from the app's own converter on the server.
  2. `POST /api/my/designs` publishes it under that key with the app's variant
     (`mine-<hash>`): every theme of one card style (Classic by default, `card_style`
     for another), private, refused unless the person may edit the design.
  It returns `design_id` `user:<id>`, `draws`, and a ready `custom:remote-compose-card`
  config. That config names `card_style` when the style isn't Classic, because an omitted
  style draws as Classic and a published key matches only its own theme. `your_designs`
  configs do the same.
- `publish_design` never calls the share route. It refuses to republish a design the
  person shared, since that would change what everyone sees. It never saves a dashboard
  and never switches a device.
- `submit_draft` warns about a `user:` id of theirs that isn't published, and its `next`
  names `publish_design`, only when the agent has that tool and an add-on to publish to.

The logic is `custom_components/terrazzo/addon_designs.py`, tested against a fake add-on
in `home-assistant/test/publish_design_test.py`.

**How the integration calls the add-on as the person.** An agent's tool call has the
person's Home Assistant user, but no token of theirs to forward, and the add-on's nginx
lets a non-ingress caller in only with a token Core accepts. Minting one, from a new
refresh token or from one of theirs, would leave a long-lived credential or borrow a
session that isn't the call's. Instead `design_server.async_as_user` goes the way the
admin-only panel does:

1. It asks the Supervisor for an ingress session for that user (`POST /ingress/session`,
   as the one-time panel link already does). The session is in memory, is used again for
   a few minutes, and lapses 15 minutes after its last use.
2. It calls `http://supervisor/ingress/<token>/api/my/…` with only that session's cookie.

The Supervisor's gateway sets `X-Remote-User-Name` itself, and strips any the caller sent.
It refuses anyone but an administrator for an admin-only panel. nginx trusts the gateway
as it trusts every ingress request, so its token check is unchanged, and the request
reaches only the design server's app API (`design_route.APP_PATHS`), never UI Builder.
The tool is therefore admin-only, as the panel is, and checks that before asking the
Supervisor.

#### What a published key fits

The integration only offers a ready config for a design (`find_designs`'s `your_designs`,
`submit_draft`'s fit warnings) when one of its published keys would draw that card in the app.
`mcp.card_design_properties` mirrors the shape the app keys a wrapped card by when the card picks
a design by id (`CardDesignTemplates.selectedDesignKeyFor`). That shape is the card's own
converter's `framedDesignProperties`, or a plain `tile` of its one entity when that converter
can't key the card, as with a button on a cover. `mcp.published_key_fits` then applies
`DesignKey.accepts`. The card type and card style have to match. The key and the card must have
**exactly the same property names**: a property the card has that the key lacks fails, and so
does one the key has that the card lacks. Each value must be equal, or published as `*`.

| Card | Config keys allowed | Domains | Properties, and where each comes from |
| --- | --- | --- | --- |
| tile | type, entity, name, icon, color | light, switch, sensor, binary_sensor, cover, alarm_control_panel, person, device_tracker, update, sun, event, button | entity properties (below); `color`: config `color` trimmed, when non-empty and without `;`; `unit`: attribute `unit_of_measurement`, only for a `sensor.` whose reading draws a meter (device class temperature, humidity, moisture, battery, power or illuminance, or else a unit of °C, °F, W, kW, lx or %; never device class energy) |
| entity | type, entity, name, icon | light, switch, sensor, binary_sensor | entity properties |
| button | type, entity, name, icon, show_name | light, switch, sensor, binary_sensor | entity properties; `show_name`: `0` when config `show_name` is false, else `1` |
| gauge | type, entity, name, unit, min, max, severity (green, yellow, red only), needle | any | `domain`: the entity's domain; `has_unit`: `1` when config `unit` or attribute `unit_of_measurement` is set, else `0` |

The entity properties come from `EntityDesign.entity`:

- `domain`: the entity id's domain.
- `device_class`: the `device_class` attribute, for sensor, binary_sensor, cover, event and button
  only, and only when it is set.
- For light, switch, sensor and binary_sensor: `icon`, the `icon` attribute trimmed and
  lowercased, and `card_icon`, config `icon` trimmed.
- For every other domain: `state_icon`, the glyph the tile draws now.

Every card's properties go through `framedDesignProperties`, which works on the config without
its layout keys (`grid_options`, `layout_options`, `view_layout`). It also adds `unavailable=1`
when the card's entity is unavailable or unknown. An absent value leaves its property out, and a
card whose entity isn't in the home has no key at all.

`state_icon` is the one property the integration can't compute, because it needs the app's icon
tables (`HaIconMap.resolveName`). `mcp.UNCHECKABLE_PROPERTIES` lists it: its name is checked, but
any value passes, and `publish_design`'s resolve, which keys the card on the design server, has
the final word. If a converter gains a property, add it to the mirror, or list it there.

**Hosted designs (not yet).** A design on hosted UI Builder (ui.coo.ee) is refused with a
pointer to Card Studio. Publishing one needs the person's GitHub identity on ha.coo.ee,
which the integration doesn't hold. That would plug in beside the add-on path, in
`addon_designs.AddonDesigns`: its `request` is the only part bound to the add-on, so a
linked device token sent to ha.coo.ee's `/api/my/…` could drive the same two calls.
`mcp.design_ref` already tells hosted designs apart.

### Building the template

UI Builder's `export.rc` is a build feature of compose-preview-server, and the hosted
builder doesn't serve it. When the export isn't available the design server builds
the template itself (`UiBuilderDesignCompiler`, `:card-designs`), capturing it on the
JVM exactly as the library is captured. It draws:

- `layout/box`, `layout/column`, `layout/row`, and the card containers
  (`ha-cards/dashboard-card`, `ha-cards/remote-card`, `ha-cards/dashboard-section`);
- `asset/image`, with the design's uploaded pictures baked in (as PNG) under names
  of the design's own (`asset_<key>`), within a byte budget for the target
  (`imageBudget`): 512 KB for a phone card, 128 KB for the Wear app, about 50 KB for a
  launcher or Wear widget. The first fit wins, best first: full size in full colour,
  then 5 and 4 bits a channel (a photo's PNG roughly halves each step, with little to
  see), then smaller sizes, all pictures scaled alike. A photo card of two pictures
  is about 400 KB on a phone, down from 770 KB, and under 50 KB for a widget;
  launcher and Wear widgets take designs built here once they publish for those
  surfaces (today launcher widgets capture on the phone, and Wear widgets need
  UI Builder's export);
- `ha-cards/remote-text`;
- the `size`, `width`, `height`, `offset`, `padding`, `alpha`, `scale`, `rotate`,
  `background` and `fillMax*` modifiers, and the `remoteCall` of RemoteModifier's
  `graphicsLayer` (`rotationX`, `rotationY`, `rotationZ`, `scaleX`, `scaleY`, `alpha`,
  `transformOriginX`, `transformOriginY`, `cameraDistance`) for what the catalog's
  modifiers can't say: a turn in perspective above all. UI Builder checks a
  `remoteCall` against RemoteModifier's real functions, so it is the one extension
  point a design can carry.

Any modifier value (and a text's `text`) may be a literal, a state variable
(`{"type": "state"}`), a clock value (`{"type": "system"}`: `time.minuteOfDay`,
`time.dayOfYear`, `time.utcOffset`, `time.hour`, …) or an expression in UI Builder's
own ops, with its arities: arithmetic, `min`/`max`/`clamp`, trigonometry,
`radians`/`degrees`, `smoothstep`, `lerp`, comparisons, and `select` between two
numbers by a boolean. They become Remote Compose's own operations, so the player
evaluates them live: the card follows state and the clock with no re-encode.

State variables become named values in the `USER` domain, so one named for a card
binding (`cover.s0.is_on`) is the value the app pushes: the card follows Home
Assistant without a re-encode.

#### Shared values: `HA:<entity_id>.<value>`

A design names its card's own entities by slot (`cover.s0.is_on`), so it fits every
card of its shape and carries nobody's entity ids. Some entities need no slot,
because every Home Assistant has them under the same id. They have a named-value
domain of their own, `HA:`, beside the card's own `USER:`: a design reads one as a
state variable named `HA:<entity_id>.<value>`, which becomes the document's
`HA:sun.sun.elevation`, and the app pushes them, under those full names, to every
design beside the card's own values (`HaSharedValues`, `:ha-model`). A player takes
a pushed name with a domain as it is and puts a bare one in `USER:`; the AndroidX
View player, whose setters only write `USER:`, gets the full name on its document
view. No other domain is drawn: a state variable in one is refused.

| Name | Type | Value |
| --- | --- | --- |
| `HA:sun.sun.state` | text | `above_horizon` or `below_horizon` |
| `HA:sun.sun.is_available` | bool | false when the sun integration is off or `sun.sun` is unavailable |
| `HA:sun.sun.above_horizon` | bool | the sun is up |
| `HA:sun.sun.elevation` | float | degrees above the horizon; negative at night, below −6 after civil dusk |
| `HA:sun.sun.azimuth` | float | compass bearing in degrees |
| `HA:sun.sun.rising` | bool | true before solar noon |
| `HA:sun.sun.next_dawn.minute_of_day`, `next_rising`, `next_noon`, `next_setting`, `next_dusk`, `next_midnight` (each `.minute_of_day`) | float | the next one as the minute of the local day (0–1440), the scale of `time.minuteOfDay` |

Only the entities in that list are shared, so a design can't read an arbitrary
entity of the home it plays in. Publishing refuses a design that reads an `HA:` value
outside the list, naming the ones it may read, or that declares a shared value with a
type other than the one the app pushes (the player would drop it).

Without the data (the sun integration off, `sun.sun` unavailable, or an attribute
missing) every value reads **daytime**, so a design shows its day look rather than
going dark or computing with NaN, and needs no guard: `above_horizon` true, the
elevation 45°, the azimuth 180°, and a day that never ends (sunrise and dawn at
minute 0, sunset and dusk at 1440, noon at 720), so asking whether the clock is
between sunrise and sunset gets day too. Only `is_available` says the data is
missing.

Designers find them in three places: a seeded UI Builder design declares every shared
value as a state variable, with its daytime value to design against; the
server's schema (`/api/schema`, and the `/schema` page) lists them under `shared`, with
what each means; and this table. The app pushes them; a Wear widget doesn't yet, so
publishing for the Wear widget profile still refuses them.

Day and night, for one: a scrim's alpha is `1 - smoothstep(-6, 6,
HA:sun.sun.elevation)`, faded through civil twilight, so a card darkens at the home's
real dusk. Home Assistant computes the elevation for the home's own location, and the
app pushes each new value as Home Assistant updates it.

A design that must work with nothing pushed (a widget) can compute the elevation
from the clock instead: the declination comes from `time.dayOfYear`, the hour angle
from `time.minuteOfDay`, `time.utcOffset` and the longitude, and the elevation is
`degrees(asin(sin φ·sin δ + cos φ·cos δ·cos H))`. That needs a latitude and longitude
in the design, and it ignores the equation of time (up to about 15 minutes out).

Move things with transforms, not sizes. A state-driven `offset`, `scale` or
`rotate` is drawn as one `graphicsLayer` per element (a player takes only one), so it
tweens on change (never on the first frame). A `size`, `width` or `height` that reads
state snaps instead: the player measures when a value changes, so a tweened size
would be measured at its old value and land one change late. A door that folds up is
one picture tilted about its top edge in perspective: a `graphicsLayer` call with
`rotationX` = `select(is_on, 86, 0)`, `transformOriginY` 0 and `cameraDistance` 32,
so its bottom swings out and up, widening as it nears, and is almost edge-on under
the lintel when open. A black box with the same layer and an `alpha` that rises as it
opens shades it as its face turns down. (Without perspective, a picture scaled from
1 to almost 0 with an offset of half the height it loses shrinks towards its top
edge the same way, flat.)

Colours adapt to the theme. A colour is a literal (`#RRGGBB`) or a `colorToken`
naming a card theme role (`cardBackground`, `primaryText`, `secondaryText`,
`divider`, …), `accent` (the palette's hero colour, `placeholderAccent`) or
`night` (black in a dark theme, clear in a light one). A design is captured once per
theme it publishes for, so each token resolves in that theme: light and dark, and
every palette of the card style. A photo card can tint a picture with a translucent
`accent` box drawn over it (with the same transforms, so it moves with it) and dim
itself at night with a `night` box at partial alpha over everything. Anything
else (events, predicates, other components, and any property other than a text's
`text` that reads state) is refused naming the node, rather than drawn approximately. A template built here may use only operations the library
design it varies already uses; a UI Builder export is held to the app's profile.

## Native CMP and agent sessions

The CMP editor does **not** need to impersonate an agent harness. A design host owns the
document, its storage and its revision; an agent proposes edits. The host applies those
edits through the same reducer/protocol path a person uses.

The current `compose-ui-builder` checkout already has useful pieces:

- `ui-builder-host-jvm` exposes `OfflineUiBuilderSession.projectDocument` and
  `OfflineUiBuilderSessionView`, including local storage and an embedding API used by
  desktop and the IDE host.
- `JvmLocalAgentHost` and `LocalAgentRunner` discover local Codex, Claude Code and
  OpenCode executables, use the user's existing local login, remember provider session
  ids, and resume conversations. They currently send design snapshots as restricted
  chat context; they explicitly do not expose a hosted MCP editing session.
- The editor exposes `UiBuilderAgentHost`, `UiBuilderChatHost` and the protocol's
  revisioned submissions. A provider adapter can use those instead of emulating a CLI.

Native integration has two remaining prerequisites: the editor and its artwork/renderer
SDK currently target JVM and Wasm, with no Android target, and the JVM host's known
offline catalogs do not yet include `ha-cards`. Its platform services also use JVM
clipboard, files, process execution and rendering APIs. Adding Android is a real port,
not a dependency substitution.

A practical native sequence is:

1. Define an Android-capable host boundary in `compose-ui-builder`, with local document
   storage, clipboard/image/font platform implementations and an explicit `ha-cards`
   capability source. Keep JVM subprocess runners on desktop.
2. Embed the existing CMP editor on desktop and Android through that boundary, with the
   selected card's schema and values. Cache catalogs and drafts for local design work.
3. Adapt the direct provider clients to the editor's chat host. The application owns
   conversation history; provider requests need no fake coding-agent identity.
4. For multi-step editing, expose a small set of revisioned tools: inspect the current
   card, propose/apply a design operation, and render/check the preview. Implement a
   bounded tool loop in the host, or connect to a real remote agent that calls those
   tools. Reject stale revisions and keep a person's acceptance before publishing.
5. Optionally expose the same tools through a scoped local MCP bridge for a desktop
   CLI session. Mobile connects to a remote agent or calls providers directly; it does
   not try to spawn Claude Code or Codex processes.

This preserves one local design authority while allowing direct APIs, desktop CLI
sessions and hosted agents to use the same editing contract. Web remains an option
after native embedding is available.

## Desktop packaging

The web host uses Compose WebView 2.0.3 / KCEF. It initializes Chromium only when the
editor opens, keeps initialization alive across card navigation, and offers the system
browser if initialization fails. Chromium's installed files and browser profile live
in `~/.terrazzo/browser`. The first launch may download its native runtime; packaging
the Java application does not pre-install that runtime.

KCEF's original JogAmp 2.5.0 dependencies were not released to Maven Central. Both
JogAmp halves are pinned together at 2.6.0, with their official native-library
aggregates from Central, so no extra Maven repository is required. Desktop rendering
still needs a native smoke test on each supported platform before release.
