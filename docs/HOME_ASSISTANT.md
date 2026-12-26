# Terrazzo in Home Assistant

Terrazzo is a **custom integration**, installed into Home Assistant Core's config
folder. It works with HA OS, Container and Core; no Supervisor add-on, public
backend or separate renderer service is needed. It draws Remote
Compose cards on your own dashboards, and serves an authenticated page at
**`https://YOUR-HA/terrazzo`** for wall panels, both from Home Assistant.
Use that URL as the start page in a wall-panel browser. Normal HA login runs first.

## Dashboard editing setup

**Try it before installing.** On Android, open **Edit dashboard** in the demo home or on your
own dashboard. Choose **Improve card order** above a group of two or more cards. A single
heading at the start stays in place. Groups with internal headings are skipped.

- Android can suggest moving a frequently used control to the top. It looks at the last 32
  control attempts on the open dashboard and suggests a card only after at least three uses
  and a clear lead in its group. Switching dashboards clears this in-memory list. It stays on
  your phone and is left out of copied requests. Tap **Improve card order** to preview.
- Try a local suggestion when one would change the order. You can also type a new order yourself.
- Or choose **Copy request** and paste it into your favourite assistant. The request lists
  numbers and broad categories. It omits entity IDs, names, states and credentials. Review the
  list before sharing it. If several cards have the same category, add a preference like
  “Put card 3 first.” Paste just the comma-separated numbers back into Terrazzo.
- Choose **Preview order**. **Undo edit** restores your previous draft. **Save** writes the
  dashboard if you have permission and controls are unlocked. Demo edits stay in the editor.

**For full dashboard drafts**, follow the [Marketplace steps](#install-and-update-from-the-marketplace)
on your phone or computer as an administrator. Confirm you're signed into the same home as the
phone. Skip Card Designs for now if you only need editing.
Choose either or both options in **AI assistants**. You can return here via **Reconfigure**.

**Continue on a computer.** Open `https://YOUR-HA/terrazzo`, pick the dashboard and choose **More options →
Set up dashboard editing**. Switch between **HA chat** and **External app** to check each
independently. Use **Configure Terrazzo** for integration settings. After saving, return to
the dashboard and choose **Check setup again**. An enabled MCP server still needs a client
to sign in. Use **Copy MCP address** and test with the client as described below.

### Chat in Terrazzo

1. Pick an existing **conversation agent** for dashboard chat. Choosing it enables **Terrazzo
   dashboards** and keeps its other tools. This affects other places you use that agent, too.
2. If none is listed, finish setup and open **Settings → Devices & services → Add integration**.
   Add a provider such as Anthropic (Claude) or Ollama. Cloud providers may require separate API
   billing. Create a conversation agent with a tool-capable model, then return to Terrazzo →
   **Reconfigure**. An AI task entity alone won't answer chat. Your default voice pipeline can stay as it is.
3. For a dedicated designer, give a separate conversation agent only **Terrazzo dashboards**.
   Enable **Assist** as well only if you want it to operate exposed devices immediately.
   [Check what your model receives](#dashboard-agent) before starting.

### Work in Claude Code, Codex or another MCP client

1. You can leave dashboard chat empty. Set **User for AI apps outside Home Assistant** to a
   dedicated non-admin user with access to the dashboard. This user can draft but cannot save.
   Leave **External assistant permissions** on **Dashboard drafts only**. For a new dashboard,
   ask the connected client to start the session. A separate non-admin account cannot see a
   new-dashboard session you started under your own account.
2. [Connect your client](#mcp-server-for-ai-assistants) to this home's Terrazzo MCP endpoint.
   A local client can use the LAN. A cloud connector needs an externally reachable HTTPS address.
   Sign in as the selected user. Ask the client to list dashboards to check access.
3. On Android, return to **Edit dashboard** and choose **Check setup again** if needed.
   Open **Review agent sessions** or **Ask your agent**. On the web, open **Agent sessions** in
   the dashboard menu or **Earlier chats** in chat. Start or open a session, choose **Copy request
   for an MCP agent**, and paste into the connected client with your instructions. If HA chat
   is enabled, it can also answer session comments. Give the external client its instructions directly.

**First edit to try** — “Group the lights in this view into a compact section. Leave the other
cards alone.” Review the draft in Terrazzo before applying it as an administrator. Use **Undo**
to revert it. Save any manual edits you want to keep before opening a server session.

## Install and update from the Marketplace

Terrazzo installs from Home Assistant's **Marketplace** (Settings → Marketplace),
built into Home Assistant 2026.11 and newer. Home Assistant 2026.11 or newer is
required. Each release attaches the built integration as `terrazzo.zip`; the
Marketplace downloads that asset and unpacks it into
`/config/custom_components/terrazzo/`. The source checkout does not include the
built renderers, which is why only releases install.

Terrazzo is not in the Marketplace catalog yet, so add it from a link:

1. With My Home Assistant set up,
   [open the repository in your Marketplace](https://my.home-assistant.io/redirect/marketplace_repository/?owner=yschimke&repository=homeassistant-remotecompose&category=integration).
   Or go to **Settings → Marketplace → ⋮ → Add from link** and enter
   `https://github.com/yschimke/homeassistant-remotecompose`. A repository added
   from a link needs a GitHub connection; the Marketplace asks for one with
   GitHub's device sign-in.
2. Select **Install** on **Terrazzo Remote Compose**. Terrazzo has a config flow,
   so a first install opens its [setup](#set-up) straight away, without a restart.
3. Open `/terrazzo`.

If you used `yschimke/homeassistant-remotecompose-out` in HACS before, remove it
from the Marketplace's repositories and add this one: both install the same
`terrazzo` domain, and the Marketplace refuses a second repository for a domain
that is already installed. That repository no longer gets releases.

If you installed manually before, back up the existing integration outside
`custom_components` and your YAML first, then add the repository and install the
selected release. Keep your existing `terrazzo:` settings; they are imported on
start, so no second configuration is needed.

New releases show up under **Settings → Updates** as an update entity, with the
release notes. For a repository added from a link, the Marketplace checks for new
releases every 48 hours. Install the update, then restart HA at a convenient time
(the Marketplace raises a repair with a restart button) and refresh
wall-panel/browser tabs. You can automate `update.install` for the Terrazzo update
entity, but it does not replace the required restart. Confirm the entity ID in
your instance rather than copying a guessed ID.

## Manual installation

Download `terrazzo-home-assistant.zip` and `SHA256SUMS-home-assistant.txt` from a
[GitHub release](https://github.com/yschimke/homeassistant-remotecompose/releases)
that includes both. Verify the checksum before extracting. For an agent/operator
with GitHub CLI, choose the published tag explicitly:

```sh
TAG=vX.Y.Z  # replace with a published release containing the plugin assets
mkdir -p /tmp/terrazzo-download
cd /tmp/terrazzo-download
gh release download "$TAG" --repo yschimke/homeassistant-remotecompose \
  --pattern terrazzo-home-assistant.zip --pattern SHA256SUMS-home-assistant.txt
sha256sum --check --ignore-missing SHA256SUMS-home-assistant.txt
unzip -l terrazzo-home-assistant.zip
# After backing up any previous integration outside custom_components:
unzip terrazzo-home-assistant.zip -d /config
```

`/config` means your HA configuration directory; use the mounted config directory
for Container/Core. The manifest must end up at
`/config/custom_components/terrazzo/manifest.json`. The Marketplace ZIP, `terrazzo.zip`, has a different
layout: do not extract `terrazzo.zip` into `/config`.
For a first install, restart HA and [set it up](#set-up).
For a manual update, back up and replace the entire old `terrazzo` directory with
the verified package rather than overlaying it, then check configuration, restart
and refresh browser tabs. A successful **Home Assistant plugin** workflow also
retains these packages in its `home-assistant-plugin` artifact for testing; use
published releases for normal installations.

## Set up

After a manual install and restart, add the integration (a Marketplace install opens this flow by itself):
[start Terrazzo's setup in your Home Assistant](https://my.home-assistant.io/redirect/config_flow_start/?domain=terrazzo),
or go to **Settings → Devices & services → Add integration** and search for
**Terrazzo**. Setup asks for the **Dashboard to open first** at `/terrazzo`: a Lovelace dashboard from the list, or any
dashboard URL path typed in. Leave it empty to start on the dashboard picker.

Setup then walks through two more steps:

- **Card designs** (Home Assistant OS and Supervised only, while the add-on isn't running): install
  the private [Terrazzo Card Designs add-on](../design-server/addon/README.md) from here. Terrazzo
  adds this repository to the add-on store, installs and starts the add-on, and shows progress
  while the image downloads. Choose **Not now** to keep using ha.coo.ee's designs. If the install
  fails, setup says why and carries on without it. An add-on that setup installed or found running
  is then kept at least as new as the integration: after an integration update, Home Assistant's
  next start backs the add-on up and updates it.
- **AI assistants**: tick the AI agents (Anthropic, OpenAI, Google Gemini, Ollama, …) that may
  edit dashboards, and pick the one that answers the dashboard chat. Terrazzo turns on the
  **Terrazzo dashboards** AI tool in each ticked agent's own settings and keeps its other tools;
  unticking one turns it off again. The same step sets the **MCP server user** for AI apps outside
  Home Assistant and shows the address to give Claude, ChatGPT or Claude Code: Terrazzo's own
  [MCP server](#mcp-server-for-ai-assistants), `…/api/terrazzo/mcp`.

Choose **Reconfigure** on the Terrazzo integration to run these two steps again, for example after
adding an AI integration.

Open `/terrazzo`. The existing shared WASM app loads the chosen Lovelace
configuration and live entities over HA's authenticated WebSocket API. Existing
dashboard selection, card rendering and service dispatch are reused. Do not copy
HA tokens into URLs or card configuration.

To change these settings later, open the integration and choose **Configure**.
The panel reloads straight away; no restart is needed. Terrazzo can be added
once per Home Assistant instance.

### Configuring in YAML

Releases before the setup screen were configured in `configuration.yaml`, and
that still works:

```yaml
# configuration.yaml
terrazzo:
  dashboard: wall-panel  # optional initial Lovelace dashboard; omit to show the picker
```

On start, the block is imported into the integration's entry, so nothing else
is needed after an upgrade. YAML is applied again on every start and replaces
changes made with **Configure**, and Home Assistant shows a repair notice saying
so. To manage Terrazzo from the UI instead, delete the `terrazzo:` block and
restart: the entry keeps the settings it last imported.

## Choose any supported dashboard

`/terrazzo` opens the dashboard picker unless `terrazzo.dashboard` sets an initial
choice. That setting is a default, not a restriction: use **Dashboards** or the
dashboard title's switcher to open another dashboard. Choices come from HA's
Lovelace dashboard list, including dashboards hidden from the sidebar, and are
checked for a readable configuration with explicit views. HA still enforces the
signed-in user's access.

Bookmark `/terrazzo?dashboard=wall-panel` to open a particular named dashboard.
Use `/terrazzo?dashboard=` to open the picker even when YAML sets an initial
dashboard. No token belongs in either URL.

HA also has built-in pages such as Home and Energy which are not ordinary
Lovelace configurations. These cannot be rendered by Terrazzo. Frontend-generated
Lovelace strategies also need HA's JavaScript frontend, so they are excluded from
the picker. The unnamed Overview is offered only if its actual configuration has
explicit views; Terrazzo does not invent a Home entry. A dashboard *named* Home
with normal Lovelace views works. Unsupported/unavailable bookmarked dashboards
show an explanation; choose another through **Dashboards**. If none are supported,
create a Lovelace dashboard with explicit views in HA first, then reconnect.

## In the sidebar

Home Assistant's own dashboards are the only ones in its sidebar: they draw the same Remote Compose
cards, through [the Lovelace card](#add-a-remote-compose-lovelace-card). Terrazzo adds one item,
**Drafts**, which administrators see while a dashboard has a draft open. It opens the drafts inbox
(`/terrazzo?drafts`).

`/terrazzo` itself is not in the sidebar. It stays at its address for wall panels, bookmarks and
links to a draft.

Earlier versions could add a Terrazzo copy of each dashboard to the sidebar (**Top-level sidebar
dashboards**). That setting is gone. If you used it:

- The copies' addresses (`/terrazzo-<url_path>`) still work, out of the sidebar.
- A default dashboard set there goes back to the one Home Assistant had before.
- A dashboard that Home Assistant hides, so only the copy showed it, has left the sidebar. A repair
  names each one. Turn on **Show in sidebar** for it in **Settings → Dashboards**.
- `top_level_dashboards`, `sidebar_dashboards` and `default_dashboard` in YAML are still accepted.

## Look and layout

The panel draws in Home Assistant's own theme: its light or dark mode, and with
the **Classic** card style its primary, background, card and text colors, so it
sits with the rest of Home Assistant and follows a theme change. The other card
styles (Braun, LCD, Console) restyle the whole page, not just the cards.

There is no footer, so dashboards get the full height. The dashboard's title is
its switcher: open it to go to any other dashboard. The header's **Settings**
button holds the card style, which stays chosen in that browser until you change
it again, and its full-screen button hides Home Assistant's sidebar and header
(the browser's own bars too). Leave full screen with the same button or Escape.
For a tablet that should always start full screen, use `kiosk` below.

## Wall panels

A tablet on the wall wants a few things a phone doesn't. Turn them on in the URL
the tablet opens, so only that device gets them:

```
https://YOUR-HA/terrazzo?dashboard=wall-panel&wall
```

`wall` turns on everything below with its default. Each setting also works on
its own, and overrides `wall` when both are given (`0` turns one off):

| Setting | Default with `wall` | What it does |
| --- | --- | --- |
| `kiosk` | on | The first tap goes full screen, hiding Home Assistant's sidebar and the browser's bars. Browsers only allow full screen after a tap, so the panel shows **Tap to start full screen** until then, and again if full screen is left. That tap doesn't reach the dashboard. |
| `keep_awake` | on | Keeps the screen on while the panel is open, through the Screen Wake Lock API. Browsers allow it only on **HTTPS** pages; over plain `http://` use the tablet's or kiosk browser's own keep-awake setting. |
| `return_after` | `120` | Seconds without a tap before the panel goes back to the dashboard it started on, its first view and the top of the page. It happens only after someone used the panel, so an untouched panel never reloads. |
| `screensaver_after` | `600` | Seconds without a tap before a black screen with the time and date. The clock moves every minute against burn-in. The tap that wakes the panel doesn't reach the dashboard. |

For example, `?dashboard=hallway&wall&screensaver_after=0&return_after=60` gives
a full-screen, always-on hallway panel with no screensaver, back on its first
view a minute after use.

### Displays that aren't browsers

A display with a RemoteCompose player but no browser (an ESPHome panel, an e-paper frame) reads
the same dashboards from `/api/terrazzo/wall/v1/` with a long-lived access token in an
`Authorization: Bearer` header: the dashboard list, each dashboard as a 12-column grid of cards,
each card's `.rc` and named values with a long poll for changes, the fonts designs name,
pictures scaled to the size it asks for, and taps. Make the token under a
non-admin user for the display, so it sees and does only what that user may. Cards need the
[card design add-on](#your-own-card-design-server). The endpoints are in
[the wall display API](architecture/wall-display-api.md).

## Verify and roll back

After installation or an update, check HA logs for integration load errors, open
`/terrazzo`, confirm a live entity changes, and test an action on a safe test entity.
If you use the Lovelace card below, verify it separately too. Actions use the
signed-in user's permissions. A restart interrupts HA; arrange the restart with
the instance owner when an agent installs or updates it.

To roll back from the Marketplace, pick an earlier release from the menu of the
Terrazzo repository there, restart HA and refresh tabs. Only releases with a
`terrazzo.zip` asset install. For a manual
rollback, restore the backed-up integration directory (outside `custom_components`
until replacement), or replace it with a checksum-verified older manual ZIP.
Restore YAML only if it changed. Keep a backup of the last known working package.

## Add a Remote Compose Lovelace card

Setting Terrazzo up adds `/terrazzo-static/remote-compose-card.js` to
**Settings → Dashboards → Resources** as a JavaScript module, so the card is in
the card picker as **Remote Compose** on every dashboard, and on dashboards sent
to Home Assistant Cast. It is added once: if you delete it, Terrazzo leaves it
deleted, and removing the integration deletes it again. A resource you already
had for the card is kept. The address ends in the installed release (`?v=1.8.0`),
which Terrazzo updates when Home Assistant restarts after an update, so a page
you reload runs the new card rather than the browser's copy of the old one.

When Lovelace resources are maintained in YAML, Terrazzo can't edit them; add
the card yourself:

```yaml
lovelace:
  resources:
    - url: /terrazzo-static/remote-compose-card.js
      type: module
```

After an update, reload the page twice: Home Assistant shows the browser's copy
of the old card on the first load. Or end the address in `?v=` and the release,
and change it with each update.

In a dashboard's editor, **Add card** lists **Remote Compose** with a live preview. Its visual
editor sets the Home Assistant card it draws (tile, button, entity or gauge, its entity and name)
and the card style. A thermostat card is drawn too when its YAML sets a thermostat design's
`design_id` (the dashboard agent's `find_designs` offers one for every climate entity). When you pick an entity under **By entity**, and a design was made for that
entity's device (a printer, a boiler), the design is offered under **Community**, below Home
Assistant's own suggestions; entities with nothing made for their device get none. Matching runs
in your browser against `https://ha.coo.ee/designs/v1/suggestions.json`, which only an
administrator's pages (the people who can edit dashboards) fetch; no device or state leaves Home
Assistant. See
[the card picker plan](architecture/lovelace-card-picker.md).

Or add this card in YAML, replacing the entity with your own:

```yaml
type: custom:remote-compose-card
card:
  type: tile
  entity: light.kitchen
  name: Kitchen
  tap_action:
    action: toggle
# Optional: home-assistant (the default, to match the cards around it) or another card style.
card_style: home-assistant
# Optional: a design chosen by id, in every card style and mode it has (what a suggestion sets).
# design_id: library:tile
# Optional: use your own design library and a fixed template hash.
# library: https://your-design-server/designs/v1/
# design: <64 lowercase hexadecimal characters>
```

`design_id`, `design` and `template_url` exclude each other. A private design
(`user:…`, published to your own card design account or add-on) is loaded through your Home
Assistant, with your session, as the phone app loads it. Link the account once from the phone
([private designs](#private-designs-from-hacooee-on-every-device)).

When no design can draw the card, Home Assistant's own card is shown in its place, with its own
taps: a card type Remote Compose has no design for, a chosen design this home can't load, or a
design server that doesn't answer. If you chose the design, administrators also see why it is
missing, below the card.

### Theme colours

A card with `card_style: home-assistant`, or with none, takes the active Home Assistant
theme's colours: card background and border, text, dividers, and state colours
(`--state-light-active-color`, `--state-icon-color` and the rest), looked up as Home
Assistant's own cards do, so a theme set on one view counts too. Changing the theme
recolours the card in place. A variable the theme leaves unset, or sets to something that is
no colour (a gradient), keeps the design's own colour. Only colours follow: corner radius,
border width, shadows and fonts stay the style's.

Every other `card_style` keeps its own palette, and so does a colour a design sets on purpose (a
photo, a remote's keys). `library` has to serve designs made since this was added; an older one
draws the default Home Assistant colours.

The TS player and embed are packaged locally. The default design library is
`https://ha.coo.ee/designs/v1/`; without `design`, its resolver receives the card
configuration and style to select a template. It receives **no HA credentials or
entity states**. To keep design requests local too, set `library` to your own
server and `design` to the SHA-256 of a compatible values-free template. That
server needs CORS permission for the HA origin if it is on another origin.

Alternatively, load a compatible RC template directly by URL, without a design
library or resolver:

```yaml
type: custom:remote-compose-card
template_url: /local/cards/kitchen.rc
card:
  type: tile
  entity: light.kitchen
  tap_action:
    action: toggle
```

Place that file at `/config/www/cards/kitchen.rc`, or use an absolute HTTPS URL
with CORS permission for your HA origin. Relative paths resolve against the HA
page. Do not combine `template_url` with `design`. Template requests omit cookies,
authorization and the page referrer; do not put credentials in the URL. Only
HTTP(S) is accepted, subject to browser mixed-content restrictions. A direct URL
uses whatever bytes its publisher currently serves when the card loads; use
`library` plus `design` for SHA-256 integrity verification instead. URLs are not
polled for changes. The document must use the same host-supported slot bindings
as library templates; arbitrary snapshot exports are not automatically live.
Live values and actions still come from `card` and HA, never from the URL server.

The standalone web embed accepts the same option as a `template-url` attribute
on `<ha-card>`.

`tile`, `button`, `entity` and `gauge` cards are drawn from live named bindings; other cards need a
`design_id`, or are drawn by Home Assistant. A gauge's range, severity bands and range line come from the binding
recipe its template carries (`meta.binding_recipe`), computed here from the card's own `min`,
`max`, `severity` and `unit`. Templates declaring data bindings that the host cannot populate,
including a gauge template captured before recipes, leave the card to Home Assistant.
Snapshot-only designs (history, forecast, baked lists) are not supported by this custom card. It updates values, availability and theme
from HA's `hass` property and refreshes relative timestamps on the embed's timer.
Remote Compose chooses the appearance; the card's own Lovelace configuration
chooses its action. Service calls use `hass.callService`, including full HA targets;
confirmation, more-info, same-origin navigation and HTTP(S) URL actions are handled
by the adapter. An action's `confirmation:` is also asked in the Android app, on its launcher
widgets, on the watch and on `/terrazzo`, which don't know the person's Home Assistant user and so
ask everyone, `exemptions` or not. Other clients run the tap at once unless they ask for the
question, as a wall display can (`"ask": true`). A widget doesn't ask
before a tap that only opens the app or a page. Unsupported actions resolve to no action. Only tap is supported
by the current RC templates; hold and double-tap are not implemented.

### Cards and sections that hide

On a normal dashboard Home Assistant applies `visibility:` itself. The Android app, `/terrazzo`, the
watch and wall displays honour it too, on cards, on sections and on the cards of a stack or grid:

- `state`, `numeric_state`, `user`, `screen`, and `and` / `or` / `not` of them. Any other condition
  (`time`, say) can't be checked, and hides nothing.
- `screen` is checked against the whole window's width, as Home Assistant checks it, not the room a
  card gets. It understands the `min-width` and `max-width` ranges the dashboard editor writes.
- For a Remote Compose card, set `visibility:` on the card itself, beside `design_id`. Terrazzo also
  honours it on the wrapped `card:`, but Home Assistant's own dashboards don't look there.
- A hidden card or section leaves no gap, and a section whose cards are all hidden loses its heading.
- A card pinned to a launcher widget or the watch stays, whatever its own `visibility:` says; the
  cards inside a pinned stack still come and go. `screen` hides nothing on either.
- The watch's list of a dashboard's cards has no sections, so there only a section's `user`
  conditions count.

`visibility:` arranges a dashboard. It isn't access control: the dashboard's configuration still
reaches every user who can open it.

### Watch faces

A card can also play a Wear OS watch face someone published on
[ui.coo.ee](https://ui.coo.ee) (the Watch Face Push site the Faces app installs from):

```yaml
type: custom:remote-compose-card
card:
  type: watchface
  face: aurora               # the design id the site lists at /api/watchface-push/v1/designs
  # server: https://ui.coo.ee # optional: ui.coo.ee (default) or preview.coo.ee
  # size: 450                 # optional: the face's side in pixels, 64 to 1024
  # sweep: false              # optional: tick the second hand (wall panels do by default)
  # seconds: false            # optional: leave the second hand out
```

The design server downloads the face's APK, checks it against the hash the site published,
compiles its Watch Face Format XML to a Remote Compose document and serves that by its SHA-256.
The face reads the player's own clock, so it ticks with nothing pushed from Home Assistant; what a
watch would supply (battery, steps, heart rate, complications) shows the face's defaults. Only
public faces are listed, and only from the sites the design server allows (`WATCHFACE_SERVERS`).
Wall displays draw the same card, made for their player like any other (a 6 x 6 grid cell by
default). The card is square: `height` defaults to `size`.

## Authorization and lifecycle

The integration serves public **static code**, like HA's frontend. It holds no
server-side admin credential, and apart from the opt-in [MCP server](#mcp-server-for-ai-assistants),
which is off until you choose its user, it exposes no new entity, dashboard or service API.
The `/terrazzo` panel is a normal HA frontend route and uses the signed-in user's
short-lived access token. The same-origin iframe gets a token through a function
on its own frame element; refresh tokens remain inside HA's frontend. Each WASM
reconnect asks for a current token. Removing the panel destroys the child and
its sockets. Directly opening a static WASM asset does not confer a session.

HA continues to enforce user permissions on dashboard reads, entity subscriptions
and service calls. The custom card creates no OAuth session or extra WebSocket:
it sees exactly the `hass.states` supplied by HA. Device registry access is already
optional in the shared client. HA permission errors remain errors; this package
does not retry with privileged credentials. Visibility rules are not an additional
security boundary; use HA user permissions for access control.

The WASM panel reuses the shared renderer's supported card set; custom third-party
Lovelace cards do not become WASM components. In particular, the TS custom card
runs inside native Lovelace; a WASM dashboard containing that custom type may
show the existing unsupported-card message. More-info and navigation actions
in the panel are forwarded to the parent HA frontend.

## Web installs on another site

Terrazzo outside Home Assistant (a Wasmo app, GitHub Pages, any other HTTPS site) reaches HA over its
websocket, which needs nothing extra, but loads camera and entity pictures with `fetch`, which needs
HA to allow the site's origin (CORS). When such a page connects, the integration checks that origin
and, if HA doesn't allow it, raises a repair: **Allow Terrazzo at `https://…` to load images**.

- The origin comes from the sign-in itself: HA issued the connection's token to that page through
  its OAuth sign-in, so a page can't ask on another site's behalf. Long-lived tokens, the app and
  HA's own pages raise nothing.
- Fixing the repair (an admin, under **Settings → Repairs**) adds the origin to HA's HTTP settings,
  keeping every other setting and origin, and restarts Home Assistant. Once HA is back the
  integration confirms the change; if HA doesn't start with it, HA reverts it after five minutes as
  usual.
- It needs Home Assistant 2026.10 or later, which keeps CORS in its HTTP settings store and no
  longer reads `http: cors_allowed_origins` from YAML. On an older HA the repair is not raised; add
  the origin under `http:` in `configuration.yaml` instead.
- Nothing is changed while another HTTP settings change is waiting to be confirmed.

## Notifications on the phone while the app is closed

With the integration installed, the Terrazzo Android app also receives `notify.mobile_app_<phone>`
messages while it isn't open. There is nothing to set up: the app registers when it next connects.
The message stays in Home Assistant; only a content-free wake goes through Firebase Cloud Messaging,
and the app then fetches the message from this integration with its own login. Without the
integration the app gets notifications only while it is connected. See
[notifications.md](architecture/notifications.md).

## Private designs from ha.coo.ee on every device

A design you publish from UI Builder to your ha.coo.ee account (`design_id: user:…` on a
`custom:remote-compose-card`) is private to that account. You don't have to sign in on every
device to see it. Once the Terrazzo app on your phone is signed in to card designs (Settings →
Card designs), it gives its device token to this Home Assistant the next time it connects
(`terrazzo/design_account/link`). This needs a Home Assistant administrator, and only happens for
ha.coo.ee. After that, the web panel, the desktop app and other phones signed in to this Home Assistant
load the account's private designs through `/api/terrazzo/account-designs`, using their own Home
Assistant login.

- Home Assistant checks the token with ha.coo.ee before it keeps it. It stores the token in
  `.storage/terrazzo.design_account` and never gives it back to a client:
  `terrazzo/design_account` reports only the account's login and a fingerprint of the token.
- The proxy is read-only and goes only to ha.coo.ee. It serves a manifest that Home Assistant
  builds from the account's own design list (`GET /api/my/designs`), and only the blobs that list
  names. It checks each blob against its hash. It forwards no other path, and it caps the size of
  every answer.
- Every user signed in to this Home Assistant can draw the linked account's private designs,
  just as they see the dashboards that name them. The phone never replaces another account's
  working link. An administrator removes the link with `terrazzo/design_account/unlink`.
- Until an account is linked, a card with a private design shows "Sign in to card designs in the
  Terrazzo app on your phone to link this Home Assistant" and draws its built-in design.

## Your own card design server

The **Terrazzo Card Designs** add-on runs the design server and UI Builder that ha.coo.ee runs, on
this Home Assistant and private to it: add this repository in the add-on store and install it (see
[design-server/addon](../design-server/addon/README.md)). Its library follows ha.coo.ee's; the
designs you make are kept here, under your Home Assistant username, with no GitHub account.

With the integration installed too, the Terrazzo app finds the add-on when it connects
(`terrazzo/design_server`) and uses it in place of ha.coo.ee: it fetches designs and opens Card
Studio through `/api/terrazzo/designs` with its own Home Assistant login, and a design opens in the
browser through a one-time link (`terrazzo/design_server/open`, administrators only) that signs the
browser in to the add-on's ingress. Settings shows which server is in use. The add-on's **Card
designs** panel opens the same pages from Home Assistant's sidebar.

## MCP server for AI assistants

Terrazzo can also answer the [Model Context Protocol](https://modelcontextprotocol.io), so an AI
assistant (Claude, ChatGPT, Gemini or a local agent) can find your entities, read them, switch
lights, switches, scenes and scripts, and read your dashboards. It is **off** by default and is
**pinned to this one Home Assistant and one of its users**:

- Open the integration, choose **Configure**, and set **MCP server user** to the person the
  assistant acts as. **Off** turns it off again at once; no restart is needed.
- Keep **Dashboard drafts only** to read permitted entities and dashboards, work in edit
  sessions and submit drafts. You review and apply changes in Terrazzo. Choose **Dashboard
  editing and device control** only if you also want immediate device actions (`turn_on`,
  `turn_off`, `toggle`), publishing designs (`publish_design`) and applying reviewed drafts
  (`apply_draft`), subject to the user's permissions.
- Existing enabled installations retain the full tool set on upgrade. Reconnect after changing
  permissions to refresh the tool list. The server checks each call even with a cached list.
  This setting limits only Terrazzo's MCP endpoint. A Home Assistant token may give the client
  wider access through other APIs. The Home Assistant conversation agent has separate settings.
- The endpoint is `https://YOUR-HA/api/terrazzo/mcp` (MCP's Streamable HTTP transport). It only
  ever acts on the Home Assistant serving it; there is no setting that points it anywhere else.
- It accepts Home Assistant access tokens of that user and nobody else: a long-lived access token
  from the user's profile (**Security → Long-lived access tokens**), or a token from Home
  Assistant's own sign-in. Tokens of any other user are refused, even an administrator's. Wrong
  tokens count towards Home Assistant's login-attempt ban.
- Everything runs with that user's Home Assistant permissions; a non-administrator only sees and
  controls what HA allows them. Pick a dedicated, non-administrator user if you want to limit
  what an assistant can reach. Locks and alarm panels can be read but never switched.
- Browser pages from other origins are refused. Terrazzo stores nothing for it: no tokens, no
  conversations.

The full tool set includes `find_entities`, `get_entity_state`, `turn_on`, `turn_off`, `toggle`, `list_dashboards`
(with each dashboard's `/terrazzo` link) and `get_dashboard` (its Lovelace configuration).

For editing a dashboard there are `list_edit_sessions`, `start_edit_session`, `get_edit_session`, `get_card_guide` and
`submit_draft`, and `find_designs` lists harc's card designs made for an entity's device or kind,
each as a ready card config. Given a UI Builder design's URL (`https://ui.coo.ee/<id>`) or
`user:<id>`, `find_designs` answers with the `design_id` it draws by (`user:<id>`) and whether the
app can draw it yet: a UI Builder design draws only once it is published to Card Studio.
`submit_draft` takes `edits` ([JSON Patch](https://www.rfc-editor.org/rfc/rfc6902) operations that
name only what changes) or the whole `config`, so an assistant whose replies are kept short can
still change a large dashboard. It refuses a draft that adds an entity your home doesn't have; a
card your dashboard already had for one stays, with a warning.
`submit_draft` takes a draft whose `design_id`s it can't find in the card design library, with a
`warnings` list saying which won't draw.

With the **Terrazzo Card Designs** add-on, an administrator's own designs there (the ones its UI
Builder opened from Card Studio) are listed by `find_designs` under `your_designs`, each saying
whether it is published, and `publish_design` publishes one for them, privately, for the card it
is drawn on: the add-on's own *Publish privately*, in each theme of one card style (Classic by
default). So the agent can draft with your design without you publishing it first; you still
apply the draft. `publish_design` never shares a design (and refuses to republish one you shared),
never saves a dashboard and never controls a device. `submit_draft` points the agent at it for a
`user:` design of yours that isn't published yet. Designs on hosted UI Builder (ui.coo.ee) are
refused: you publish those yourself in Card Studio. How it reaches the add-on as you is in
[Card Studio: agents publish too](architecture/app-card-studio.md#agents-publish-too).

The assistant submits drafts to an edit session, and a person previews one and applies it with
their own Home Assistant administrator account, only while the dashboard is still as it was when
the session started. You can also tell your agent to apply a draft (`apply_draft`), whether or not
you have looked at it: for one your account wasn't shown, the agent has to pass on what you said,
which is kept with the session. Undo works as usual ([agent applies on request](architecture/dashboard-editing.md#agent-applies-on-request)).
Home Assistant lets only administrators save dashboards anyway, so an MCP server user who isn't
one can draft but not apply. Sessions are kept for a day after their last change.
Every waiting draft is in the inbox in the app's top bar, and the assistant can give you a link that
opens one full screen ([details](architecture/dashboard-editing.md#reviewing-a-draft)). See [dashboard editing setup](#dashboard-editing-setup) to open a session and hand it to a connected client.

**Showing the agent your screen.** While an outside agent works on an edit session, the session
screen in the app has **Show the agent**: one tap sends the app's screen to it. The agent can also
ask with `request_screenshot`; the app shows its reason with **Share screen** and **Don't share**,
and nothing is captured without that tap. `get_screenshot` returns a shared screen as an image.
The image is downscaled to 1800 px, password fields stay obscured, and Home Assistant keeps it
in memory only. Home Assistant's own conversation agent can't see images, so it
isn't offered ([screen-share.md](architecture/screen-share.md)).

**Connecting a client.** A cloud assistant connects from its provider's servers, so Home
Assistant must be reachable over HTTPS from the internet (Nabu Casa, or your own TLS and reverse
proxy). Local agents can use the LAN address. For a client that lets you set headers, use the URL
with `Authorization: Bearer <long-lived token>`; for example with Claude Code:

```sh
claude mcp add --transport http terrazzo https://YOUR-HA/api/terrazzo/mcp \
  --header "Authorization: Bearer $HA_TOKEN"
```

Clients that sign in with OAuth (for example a custom connector in the Claude or ChatGPT apps)
are pointed at Home Assistant's own sign-in: an unauthenticated request answers `401` with
`WWW-Authenticate: Bearer resource_metadata=…` ([RFC 9728](https://www.rfc-editor.org/rfc/rfc9728)),
whose authorization server is this Home Assistant (`/.well-known/oauth-authorization-server`,
PKCE, client ID metadata documents). Sign in there as the MCP server's user. Whether a particular
client completes that flow depends on its OAuth support; the long-lived token always works.

The protocol layer is `custom_components/terrazzo/mcp.py`; `home-assistant/test/mcp_test.py`
covers it and `home-assistant/test/installed-mcp.test.mjs` runs it inside a real Home Assistant.

## Dashboard agent

Terrazzo uses one of Home Assistant's own conversation agents to chat about and edit dashboards;
the apps have no AI provider or key of their own. Any AI integration's agent works (OpenAI, Google Gemini, Anthropic, Ollama,
OpenRouter, …), with its own provider and key. While one is chosen, the Terrazzo apps and the panel
chat with it from each dashboard's **Ask {agent}** button (with **Earlier chats** in that chat to
pick a session back up; it reads **Resume** or **Review draft** while a session on that dashboard
is in use or has a draft waiting), **Edit dashboard** in the dashboard's menu stays the editor, and **New
dashboard** at the bottom of the dashboard switcher asks it to build one from your entities.

- **Chat from the dashboard.** With an agent chosen, every dashboard has **Ask {agent}** in its
  corner (on Android, **Edit with {agent}** in its ⋮ menu). Its chat knows which dashboard and view you are looking at and what their cards show.
  With **Assist** also on for the agent, "turn these off" switches the lights you can see. Asking
  for a change to the dashboard draws a draft in place, which you apply with **Apply**. See
  [dashboard-chat.md](architecture/dashboard-chat.md).
- **Quick prompts (Android).** The chat button at the top of a dashboard opens the home chat over it,
  with prompts to tap that fit what is on it. Ask about "these" or "here", or anything in the home.
- **Home chat (Android).** The app adds a second launcher icon, **Home chat**: a half-height window
  to ask about the home or switch things, typed or spoken, without opening a dashboard. **Keep as a
  bubble** in its menu leaves it floating over other apps. See
  [home-chat.md](architecture/home-chat.md).
- **Set it up from the phone.** **Home chat** walks an administrator through it: adding Claude,
  ChatGPT, Gemini or Ollama to Home Assistant, choosing the agent, and letting it switch the devices
  you share with Assist. The key goes into Home Assistant, never Terrazzo.
- **Turn it on by hand.** In the AI integration, open its conversation agent's options and turn on
  **Terrazzo dashboards** among the APIs it may control. Turn on **Assist** too if the chat should
  also switch devices. Then
  open Terrazzo, choose **Configure**, and pick that agent as **Dashboard agent**. Empty turns it
  off. Pick a model that supports tool calling.
- **Help setting it up.** While no agent is chosen, an administrator's dashboard menu offers **Set
  up a chat agent**, which opens the guided setup on Android and Terrazzo's settings elsewhere. If the chosen agent doesn't have Terrazzo
  dashboards on, Terrazzo raises a repair (Settings → Repairs) linking to that agent's integration,
  the menu offers **Finish setting up** the agent, and the chat says what to tick instead of asking
  the model; both clear once it is on. Others see neither: they can't change it.
- **Upgrading from 0.1.100 or earlier.** Terrazzo used to call Google Gemini, OpenRouter or an
  OpenAI-compatible service itself, with its own key and model. Those settings, the key included,
  are removed on upgrade and the chat is off until an agent is chosen; a repair says so and names
  the integration that replaces the service you used (OpenRouter's own, Google Generative AI, or
  Ollama).
- **No key in Terrazzo.** The provider and its key stay in that AI integration. The apps learn only
  that an agent answers and its name (`terrazzo/agent/info`).
- **Every session.** The agent answers every edit session: a new session gets a first turn (a first
  draft, for a new dashboard), and each message or card comment another. It can change a
  dashboard's structure (views, sections, their order), change any card (pin a comment to it), or
  build a new dashboard from your areas and entities.
- **As the person chatting.** Each turn runs as the person who started the session, with their
  Home Assistant permissions only: the dashboard tools read the entities and dashboards they can
  see, and like any agent it only drafts. The person sees each draft drawn with their own cards
  and live states and chooses **Apply** (or **Create it** for a new dashboard, which then appears
  in Home Assistant's dashboards and sidebar). Only an administrator can apply; **Undo** puts a
  dashboard back, or deletes a dashboard it created.
- **What it's sent.** Each turn sends the agent's service the session's request, the conversation
  so far, and what the tools return: the dashboard's configuration and the names and states of the
  entities it looks up. Use a provider you are comfortable sharing that with, or a local model
  (Ollama).

`custom_components/terrazzo/dashboard_agent.py` runs the turns and `agent_turn.py` writes what the
agent is told (`home-assistant/test/agent_turn_test.py`);
`home-assistant/test/installed-agent-ha.test.mjs` runs it inside a real Home Assistant, with Home
Assistant's Ollama integration talking to a fake Ollama server.

## Your own conversation agent (LLM API)

Terrazzo also registers its dashboard tools as a Home Assistant **LLM API**, **Terrazzo
dashboards**, so a conversation agent you already use can edit dashboards with its own provider and
key: OpenAI, Google Gemini, Anthropic, Ollama or any other LLM integration.

- **Turn it on:** open that integration's conversation agent options and, under the APIs it may
  control (*Control Home Assistant*), choose **Terrazzo dashboards** (beside **Assist**, or
  instead of it). Then ask Assist, by text or voice, to change a dashboard.
- **In the panel and apps too:** choose the same agent as Terrazzo's
  [dashboard agent](#dashboard-agent), and editing a dashboard in the Terrazzo panel or app chats
  with it there, with each draft drawn beside the conversation.
- **Its tools:** `list_dashboards`, `get_dashboard`, `find_entities`, `get_entity_state`,
  `home_overview`, `find_designs`, `publish_design`, `get_card_guide`, `list_edit_sessions`,
  `start_edit_session`, `get_edit_session`, `submit_draft`, `apply_draft`, `get_draft_render`,
  `get_preview_data` (what a dashboard shows now, for an agent to [draw in its
  chat](dashboard-preview.md)) and `send_message`. They are the MCP server's, without switching (Assist does that, for exposed
  entities) or waiting on notes. `publish_design` works for an administrator with the Card
  Designs add-on; Home Assistant's MCP Server set to read only leaves it and `apply_draft` out.
- **It drafts; you decide.** It works through edit sessions like any agent: each draft appears in
  the Terrazzo panel and apps, drawn with your cards and live states, and an administrator applies
  it there, or tells the agent to (`apply_draft`). The agent says where to
  look.
- **Whose view:** each tool runs as the conversation's user, with their permissions. It reads
  every entity that user may read, not only those exposed to Assist, so choose it for agents and
  people you trust with that. A conversation without a user (some voice satellites) is refused.
- **Home Assistant's MCP Server** can serve the same tools to an outside agent: add the **Model
  Context Protocol Server** integration, then in its options (*Configure*) turn off *All LLM APIs*
  and choose **Terrazzo dashboards** (Home Assistant 2026.11 and later; before, its setup form
  asks).
- **New tools need a reconnect.** An MCP client reads the tool list once, when it connects. After
  a Terrazzo update adds tools (0.1.111 added `publish_design`, `get_draft_render` and
  `send_message` to the MCP Server), an agent that was already connected still lacks them:
  reconnect its MCP client (or start a new session), then check `tools/list`. The list the
  integration offers is `MCP_TOOL_NAMES` in `llm_tools.py`.

`custom_components/terrazzo/llm_tools.py` holds the tools and prompt (tested by
`home-assistant/test/llm_tools_test.py`), `llm_api.py` registers them, and
`home-assistant/test/installed-llm-api.test.mjs` plays them through the MCP Server in a real Home
Assistant.

## Build and verify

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

## Publishing (maintainers)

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
this guide; deploying the updated site is a separate operation.
`marketplace-validate.yml` runs hassfest and the HACS action, the checks the
Marketplace catalog asks for. Catalog inclusion (a pull request to `hacs/default`)
is optional and is not performed by this workflow.
