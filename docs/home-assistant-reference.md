# Terrazzo in Home Assistant: reference

The details behind the [guide](HOME_ASSISTANT.md), which is the place to start: YAML, manual
installs, addresses, permissions and how each part works.

## Set up

Adding Terrazzo asks nothing: press **Submit** and it is ready. A Marketplace install opens this by
itself. After a manual install,
[start Terrazzo's setup](https://my.home-assistant.io/redirect/config_flow_start/?domain=terrazzo), or
go to **Settings → Devices & services → Add integration** and search for **Terrazzo**. Terrazzo can
be added once per Home Assistant.

Extras are under **Settings → Devices & services → Terrazzo → Reconfigure**:

- **Let Home Assistant's AI agents edit dashboards.** Tick the agents that may draft, and pick the
  one that answers Terrazzo's chat. Terrazzo turns on the **Terrazzo dashboards** AI tool in each
  ticked agent's own settings and keeps its other tools; unticking one turns it off again. The same
  screen raises the agents' [answer limit and tools](HOME_ASSISTANT.md#an-agent-in-home-assistant).
- **Connect Claude, ChatGPT or another AI app.** See
  [connecting a client](#mcp-server-for-ai-assistants).
- **Keep card designs on this Home Assistant (add-on)**, on Home Assistant OS and Supervised only.
  Terrazzo adds this repository to the add-on store and installs the private
  [Terrazzo Card Designs add-on](../design-server/addon/README.md). Without it, designs come from
  ha.coo.ee. An add-on that Terrazzo installed or found running is then kept at least as new as the
  integration: after an integration update, Home Assistant's next start backs the add-on up and
  updates it.

**Configure** holds the dashboard `/terrazzo` opens first, the Home Assistant user AI apps act as,
what they may do, the chat's agent, and whether
[displays that aren't browsers](#displays-that-arent-browsers) may use ha.coo.ee. The panel reloads straight away; no restart is needed.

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

## Marketplace installs and updates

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
   so a first install opens its [setup](#set-up) straight away, without a restart. Press **Submit**.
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
non-admin user for the display, so it sees and does only what that user may. The endpoints are in
[the wall display API](architecture/wall-display-api.md).

Cards are drawn by the [card design add-on](#your-own-card-design-server) when it is installed. A
home without it can use ha.coo.ee instead: turn on **Let wall panels use ha.coo.ee's card designs**
under **Settings → Devices & services → Terrazzo → Configure**. While a display shows a dashboard, Home Assistant sends ha.coo.ee
the cards on it with their entities' names, states and attributes, each time one changes. The
display's token, picture addresses, coordinates and what a tap does are left out
([the full list](architecture/wall-display-api.md#what-hacooee-is-sent)). The
option is off to start with: nothing is sent then, and these displays need the add-on.
This doesn't affect wall panels in a browser.

#### See and set up a panel

An ESP32 panel is a device in Home Assistant, under **Settings → Devices & services → Terrazzo**:

- **Screen** shows what is on its glass. Open it for a picture that follows the panel. The panel sends its
  screen only while somebody looks.
- **Page** says which page it is on, such as `1 of 5`.
- **Dashboard**, **Card style**, **Cards**, **Size**, **Text size**, **Dark mode** and **Keep the
  navigation bar** set it up. Automations can use them too.

The panel has the same settings on its own screen, as the dashboard **Panel settings** at the end of
its list.

Which views it turns through, and cards hidden on it, are set on Terrazzo's **Wall panels** page, which
also shows its screen live. Choose **Visit** on the panel's device page, or open `/terrazzo?wall_panel`.
The Terrazzo app has the same page under **Settings → Wall panels**. It takes an administrator.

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
`https://ha.coo.ee/designs/v1/`; without `design`, its resolver is asked for one
by what the card looks like: its type, options, icon and style, and each entity's domain, device
class, unit and icon. It receives **no HA credentials, entity ids, names, states or
actions**. A card the library has no exact design for, or whose icon follows more than on and off (a
cover, a lock), and a tile with `features`, is drawn by Home Assistant's own card. To keep design requests local too, set `library` to your own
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

## Dashboard editing

### Reordering cards without an agent

On Android, open **Edit dashboard** on your dashboard. Choose **Improve card
order** above a group of two or more cards. A single heading at the start stays in place. Groups with
internal headings are skipped.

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
  dashboard if you have permission and controls are unlocked.

### Handing a session to an outside agent

An agent connected over MCP can start a session itself, or pick up one of yours. On Android, open
**Review agent sessions** or **Ask your agent** from **Edit dashboard**. On the web, open **Agent
sessions** in the dashboard menu or **Earlier chats** in chat. Start or open a session, choose **Copy
request for an MCP agent**, and paste it into the connected client with your instructions.

A user that isn't an administrator can draft but not save, and can't see a new-dashboard session you
started under your own account: for a new dashboard, ask the client to start the session. An agent
can be given only **Terrazzo dashboards**, or **Assist** as well if it should operate exposed devices
at once. [Check what your model receives](#dashboard-agent) before starting.

Save any manual edits you want to keep before opening a session.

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

## Your phone, for a conversation agent (LLM API)

Terrazzo registers a second LLM API, **Terrazzo phone**, that offers a conversation agent what the
Android phone in your hand lets an assistant reach: other apps' App Functions and what apps shared
through App Search. It is **off** on the phone by default, and on a stock phone today Android keeps
both closed to Terrazzo, which the agent is told in words. It is there for the day Android opens
them.

- **Turn it on:** in the Terrazzo Android app, **Settings**, **Assistants**, **Offer this phone to
  Home Assistant's assistants**. Then choose **Terrazzo phone** in your conversation agent's
  options, as for **Terrazzo dashboards** above.
- **Its tools:** `phone_abilities` (what this phone allows and why not), `find_phone_functions`,
  `call_phone_function` and `search_phone`.
- **Whose phone:** only phones signed in as the conversation's user, and only while the Terrazzo
  app is open and connected.
- **Reads only.** The app runs functions that look things up and refuses the rest, until it can
  ask you first.

How it works and its limits: [phone-tools.md](architecture/phone-tools.md).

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
opens one full screen ([details](architecture/dashboard-editing.md#reviewing-a-draft)). See [changing a dashboard with an agent](#dashboard-editing) to open a session and hand it to a connected client.

**Showing the agent your screen.** While an outside agent works on an edit session, the session
screen in the app has **Show the agent**: one tap sends the app's screen to it. The agent can also
ask with `request_screenshot`; the app shows its reason with **Share screen** and **Don't share**,
and nothing is captured without that tap. `get_screenshot` returns a shared screen as an image.
The image is downscaled to 1800 px, password fields stay obscured, and Home Assistant keeps it
in memory only. Home Assistant's own conversation agent can't see images, so it
isn't offered ([screen-share.md](architecture/screen-share.md)).

**Connecting a client.** **Reconfigure → Connect Claude, ChatGPT or another AI app** makes a Home
Assistant user for the client, which isn't an administrator, and shows what to enter, once: an
address, username and password for an app that signs in, or a command and token for a command line
tool. Connecting a command line tool again replaces its token. What the client may do, and the limit
on locks and alarms, hold only in Terrazzo's MCP server: the user is an ordinary Home Assistant user,
so its password or token used elsewhere can control devices, locks and alarms included.

A cloud assistant connects from its provider's servers, so Home Assistant must be reachable over
HTTPS from the internet (Nabu Casa, or your own TLS and reverse proxy). Local agents can use the LAN
address. To connect by hand as another user, choose that user as **MCP server user** under
**Configure** and send their long-lived token in a header; for example with Claude Code:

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

## Notifications on the phone while the app is closed

With the integration installed, the Terrazzo Android app also receives `notify.mobile_app_<phone>`
messages while it isn't open. There is nothing to set up: the app registers when it next connects.
The message stays in Home Assistant; only a content-free wake goes through Firebase Cloud Messaging,
and the app then fetches the message from this integration with its own login. Without the
integration the app gets notifications only while it is connected. See
[notifications.md](architecture/notifications.md).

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
