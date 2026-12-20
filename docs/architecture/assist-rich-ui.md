# Rich UI in Home Assistant chat: Livery template cards over A2UI

> Status: **first slice built** (see [Built](#built)): `show_controls`, `show_ui` (A2UI's basic
> catalog), catalog negotiation on `terrazzo/assist`, its `ui` field, and the app's chat drawing
> them. The rest is a proposal. The Home Assistant transport facts come from core
> `dev` (December 2026): `conversation/chat_log.py`, `assist_pipeline/default_pipeline.py`,
> `agent_pipeline.py` and `helpers/intent.py`. The Livery parts are in
> [yschimke/livery](https://github.com/yschimke/livery): `docs/A2UI.md` is built, and
> `docs/REFERENCE_LISTS.md` is a proposal. The card contracts are this repo's
> [livery-migration.md](livery-migration.md).

## Goal

One kind of chat card for two jobs:

1. **Controlling the home.** Ask "is the heating on?" or "turn the kitchen down a bit", and the
   reply shows the right card for that thing, with working controls. That includes things on no
   dashboard. A thermostat with a brand design shows that design.
2. **Editing with Terrazzo.** Ask "add a card for the hall thermostat" or "try a bolder design",
   and the reply shows the draft's cards exactly as the dashboard will draw them. Design
   alternatives appear side by side, a tap picks one, and **Apply** and **Discard** sit underneath.

Both use Livery's A2UI model, in which an agent sends no layout bytes. A component is
**one template card**: the cacheable URL of its Remote Compose document, plus its data bindings.
A reply holds one card, or a few.

## The component: a Livery card, by contract

Each card type is already a Livery contract in the migration plan, `ha-card/<type>@1`. Livery's
A2UI projection (`LiveryA2ui.component`) makes one A2UI component of each, so `ha-card/thermostat@1`
becomes `HaCardThermostat`, and `ha-card/tile@1` becomes `HaCardTile`. The client advertises A2UI's
basic catalog plus the `ha-card/*` components it has templates for, as catalog
`https://ha.coo.ee/a2ui/catalog/ha-cards-v1`.

```json
{ "id": "hall", "component": "HaCardThermostat",
  "template": { "sha256": "61dbfb57…ade4" },
  "slots": ["climate.hall"],
  "card.name": "Hall",
  "ha": { "card": { "type": "thermostat", "entity": "climate.hall" } } }
```

| Part | What it is | Who decides |
| --- | --- | --- |
| `template` | `{sha256, url?}`: one exact document, content addressed, at `blobs/<sha>.rc` | Terrazzo, server side (below) |
| `slots` | the card's entities, as **references** (`ha/entity@1` ids) | Terrazzo, from the request |
| card inputs (`card.name`, `card.min`, …) | the card-scoped values, as literals or A2UI data-model paths | Terrazzo, or the agent |
| `actions` | per contract action (`s0.tap`, `s0.hold`, …): wired to an A2UI event, or left out | the agent, per use (below) |
| `ha.card` | the Lovelace card config the slots and inputs came from | Terrazzo. It is an extension property, see [Asks of Livery](#asks-of-livery) |

### The document: cacheable and trusted

- **Chosen on the server.** Terrazzo makes the same choice the dashboards make: per-person
  `design_selections` over device tags (model, then brand, then integration, then generic,
  `resolveFirst`) over the card style. It runs the same server-side selection as
  `POST /api/cards/resolve` (`SlotPlanner` over a server-side `TemplateRepository`). The client
  sends its chat width class in the turn, so the server picks the template for that size. This is
  how a branded thermostat arrives as its brand design.
- **Cacheable for good.** A sha256 names immutable bytes, so a template played once, or installed
  with the library (`install = Always`), plays from disk at once the next time. The second
  thermostat reply costs no network at all.
- **Trusted the Livery way.** The hash must be listed in a manifest the app trusts: the library's
  signed manifest, or the person's own catalog of UI Builder designs, signed by the add-on's key and
  limited to the `ha-card/` prefix. A URL or a hash is not trust in itself.
- **Where it is fetched from.** Usually `url` is left out, and the client fetches from its
  catalogs' `blobBase`, which on a home install is the Home Assistant proxy
  (`/api/terrazzo/designs/livery/v1/…`). Livery requires an HTTPS `url`, so naming one only works
  for the public library on `ha.coo.ee`, and a local Home Assistant on plain HTTP still works.
- **Never waits.** An exact hash that isn't on the device yet draws the app's fallback for the
  contract at once, held at the card's height. The document plays when it arrives (Livery §5.3).
  The client prefetches as soon as the tool result streams in, before the model has finished its
  sentence.

### The bindings: entities by reference, values from the client

- `slots` holds entity ids, not values. The client's Home Assistant store (one per server, fed by
  `state_changed`) fills `slots.0.*` and keeps the card live. The agent never streams state, and
  the first frame shows current data.
- A published template can't name a real entity. Only the host decides what a slot points at, so a
  card in a chat can read only the entities the reply named, as the person who is signed in.
- Card inputs can be literals, or A2UI data-model paths when the agent wants to change them in place
  (an edit preview's name, below). Livery pushes those as named values into the playing document,
  so a change animates and never reloads.
- Until Livery has reference lists (protocol level 9), the Home Assistant adapter fills
  `slots.N.*` itself through today's `slotBindings`. The A2UI message keeps the same shape either
  way.

### The actions: devices by default, the agent when it asks

Livery's rule decides each tap:

| `actions.<name>` | Result | Used by |
| --- | --- | --- |
| left out | The app's `ActionRouter` gets kind `app:ha-action`. The Home Assistant handler resolves the card's own Lovelace action from `ha.card` (toggle, more-info, a setpoint) and runs it as the signed-in person, under the usual rules (locks and alarms as on dashboards) | **Controlling the home** |
| `{"event": {"name", "context"}}` | an A2UI event to the agent, with the action's declared arguments | **Editing**: a tap selects a card or a design and switches nothing |

## Use 1: controlling the home

A deterministic tool in the "Terrazzo dashboards" LLM API builds the cards, because small local
models (Ollama) can't be relied on to write A2UI:

```
show_controls(entity_ids? | area? | query?)
  → { "shown": [{"entity_id": "climate.hall", "name": "Hall", "state": "heat, 20.5°"}],
      "a2ui": {"version": "v0.9", "messages": [createSurface, updateComponents([HaCardThermostat …])]} }
```

- The model reads `shown` and answers in words. `a2ui` is small, because it holds references.
- The tool builds the card config the way room cards are built (`RoomContent.entityCard`), then the
  contract, slots, inputs and template as above. No action is wired, so a tap controls the device.
- **Result cards** need no tool at all. When an Assist tool acts (`HassTurnOff`,
  `HassClimateSetTemperature`), its result lists the changed entities in `data.success`, and the
  client shows their cards the same way. That also works with the default, non-AI agent, through
  `intent-end`.

## Use 2: editing with Terrazzo

The edit tools (`submit_draft`, a new `preview_cards`, `publish_design`) return the same component
for the cards a draft adds or changes:

- **Exactly as the dashboard will draw it.** It is the same `template` sha256 the dashboard would
  pick for that card, with its slots bound to the real entities, so the preview is live.
- **Alternatives** are several components with the same slots and different `template`s, for
  example "your current design / the brand's / a bold one", from `find_designs`. Each design's
  `s0.tap` is wired to the event `choose_design {design}`, so a tap picks one and switches nothing.
- **Small tweaks don't need a new document.** "Call it Hallway" binds `card.name` to
  `/draft/hall/name`, and the agent answers with `updateDataModel`, so the same document redraws.
  A new design is a new sha256.
- **A design the person just made**: `publish_design` adds it to their personal catalog and returns
  its sha256, so the chat shows it at once.
- **Apply and Discard** are basic-catalog `Button`s whose events go to Terrazzo's edit session. The
  rule is unchanged: only the person, from their own signed-in client, applies a draft (an
  administrator, as now). The agent never does.
- A dashboard's in-place draft bar and the chat show the same documents, so the two can't
  disagree.

## Delivery, per client

| Client | Gets the UI from | Draws it with | Work |
| --- | --- | --- | --- |
| Terrazzo apps (Android, web, desktop) | the `terrazzo/assist` reply's new `ui` field, collected by `ChatTurn.called` (capability `agent` 4) | `livery-a2ui-compose` (`androidx.a2ui` on Android, the CMP port on desktop and Wasm), and `HaCard*` over `LiveryTemplate` with the Home Assistant value source and action handler | ours |
| Home Assistant frontend | `intent-progress` → `chat_log_delta` (`role: tool_result`), which core already streams | Lovelace's `hui-card` from `ha.card`, without Remote Compose. Livery's web A2UI (`@yschimke/livery-a2ui`, Lit) could later play the exact template | upstream |
| Official Android app | the same pipeline events | it has no Remote Compose player, so the cheapest first step is native entity controls from `ha.card` or `slots` | upstream |
| Voice satellites | nothing to show | none | none |

`ha.card` is therefore also the fallback for any client that can't play the template.

## Built

The first slice is the controls use, on Android, ahead of the Livery contracts:

| Piece | Where | What it does |
| --- | --- | --- |
| `show_controls` | `custom_components/terrazzo/chat_ui.py`, through `llm_tools.py` | Takes `entity_ids` (or `query`) and an optional `title`. It answers `shown`, the lines the model reads, and `a2ui`, one v0.9 surface (`createSurface` on `ha-cards-v1`, then a `Column` of `HaCard`s). It shows only entities the person may read, at most 6 cards, with the card type a new dashboard card would get (`DashboardDraft.suggestedTypes`) |
| Catalog negotiation | `terrazzo/assist`'s `a2uiClientCapabilities`, `chat_ui.catalogs_of`, `llm_api.py` | The app declares the A2UI catalogs it draws, as A2UI clients do (`{"v0.9": {"supportedCatalogIds": [...]}}`; v1.0's `{"1.0": …}` is read too). The agent is offered a UI tool only for a declared catalog: `show_controls` for `ha-cards-v1`, `show_ui` for the basic catalog. A client that declares nothing (Home Assistant's Assist dialog, its MCP Server, an older app) is offered neither and gets words only, and the model decides whether a declared one helps. The phone, web and desktop declare both |
| `show_ui` | `custom_components/terrazzo/chat_basic_ui.py` | For a model that can lay out a small surface itself (a few choices, a short form, a slider): `components`, a flat v0.9 list from the basic catalog with a `root`, and an optional starting `data` model. It answers one surface on `https://a2ui.org/specification/v0_9/catalogs/basic/catalog.json`, dropping and naming components outside the catalog (an `HaCard` is `show_controls`'), at most 60 components. It switches nothing: its buttons answer the agent in words |
| `ui` | `assist_chat.reply`, `ChatTurn.called` | The reply carries each `show_controls` surface (at most 4), next to `speech`. A reply with cards and no words says "Here you go." |
| The prompt | `assist_chat.screen_prompt` | Names only the UI tools the client draws: with `ha-cards-v1`, the chat is chat-forward, and the agent shows what it talks about with `show_controls` whenever the person asks about, checks or changes a device, and shows it again after switching it; with the basic catalog, it may lay out a choice, short form or comparison with `show_ui`. A client that declares neither hears of neither |
| A2UI model | `ha-client` `a2ui/A2uiSurface.kt` | Applies v0.9 messages in order (`createSurface`, `updateComponents`, `updateDataModel`, `deleteSurface`, and v0.8 components too). Resolves bindings (absolute, relative in a list template's item scope, v1.0's `@path`), `formatString`, and the checks (`required`, `regex`, `length`, `numeric`, `email`, `and`, `or`, `not`; one it can't run passes), writes an input's value back (`withValue`), and builds `action` events. `DashboardChatReply.surfaces` |
| Renderer | `app-ui` `ChatSurface.kt` | Draws A2UI's basic catalog: `Text`, `Image`, `Icon` (the catalog's names, or an `svgPath`), `Video` and `AudioPlayer` (as a link to open), `Row`, `Column`, `List` (and templates), `Card`, `Tabs`, `Modal`, `Divider`, `Button`, `CheckBox`, `TextField`, `DateTimeInput` (typed ISO text for now), `ChoicePicker` and `Slider`, and hands each `HaCard` to the host's `ChatCardRenderer`. It skips components it doesn't know. Inputs write their path in the surface's model on the device; a `Button` whose checks fail is disabled, and a tap reaches the agent as an ordinary message (its action's `message`, else its label, then the context's values: "Show it (room: hall)"), as [agent-chat-mobile.md](agent-chat-mobile.md) decides. An `openUrl` call opens an HTTPS link. Images load over HTTPS only, with no credentials or redirects, at most 2 MB |
| The phone's cards | `app` `ChatControls.kt`, `ChatControlCard` | The dashboard's own `CardSlot`: the person's card styles, the preloaded designs and live states, with taps through the dashboard's action dispatcher and relative times that move on. Taps follow the app's controls lock, with no chat lock of its own (`rememberChatCardDispatcher`, agent-chat-mobile.md): locked, the card shows a lock badge and a tap runs nothing, with the reject cue and "Controls are locked" with Unlock, which unlocks the app session; unlocked, taps run through the dashboard's dispatcher, and a high-risk one (a garage door) waits for its own confirmation. A lock or alarm panel card is read-only in the chat whatever the lock says, with no Unlock, as the MCP tools refuse them. More-info opens the entity sheet. Web and desktop draw the same cards with working controls (`app-ui` `ChatCards.kt`: the dashboard's design loader, picture cache and dispatcher), with no controls lock, as their dashboards have none, but the same gates: a high-risk tap asks "Run this on Garage door?" first, and lock and alarm cards only show. The thermostat, humidifier and media-control cards (`show_controls` maps climate, humidifier and media_player to them) work there too: a design's own steppers and transport buttons resolve to the card's own call for the live entity, as the phone plays them (`CardTemplatePlayback.resolveTap`, `libraryControlTap`), and what a design draws no part for, a thermostat's HVAC modes and a player's volume, shows as host controls beneath it (`CardHostControls`). The built-in card that stands in when no design loads has all of them: target temperature, HVAC mode, target humidity, play/pause, next/previous and volume. Each sends an `HaAction` through the same dispatch and checks. A host without a renderer falls back to `PlainChatCard`, which names the entities. A weather card shows today's conditions without the forecast strip (`show_forecast: false`) until the chat fetches forecasts as a dashboard load does. To-do lists and calendars are tiles for the same reason: their items and events aren't in their states. The agent picks only which entities; Terrazzo writes the card config, so the agent can't author a tap action |

**What isn't built yet:**
- In this slice, `HaCard` is one component (`card`, `slots`), and the app picks the template as
  a dashboard does. The per-contract components with an exact `template` sha256 come with the
  contracts.
- Edit previews, design alternatives, and result cards from Assist's `data.success`.
- A chat that doesn't need an open dashboard. Today the chat opens from any dashboard, but it
  shows cards for any entity in the home.

We use our own small renderer, not `androidx.a2ui` or its Compose Multiplatform port. Both are
alpha, pull the Compose 1.13 alphas, and the port has no iOS. Our renderer runs in `app-ui`'s
common code on every target. Its components map one for one onto A2UI's basic catalog, so it can
be swapped for the library once the library is stable.

## Other hosts: Home Assistant's apps, Claude, ChatGPT and Codex

None of these lets a third party register an A2UI renderer or component catalog. The way in
everywhere except Home Assistant's own apps is **MCP Apps**: a tool links a `ui://` HTML resource,
and the host draws it in a sandboxed frame. A2UI documents
[running its renderer inside an MCP App](https://a2ui.org/guides/a2ui-in-mcp-apps/). The page bundles
A2UI's Lit renderer, and an A2UI `action` becomes a `tools/call` through the App bridge
(`app.callServerTool`). For us, that page would bundle `@yschimke/livery-a2ui` (A2UI's Lit renderer
plus Livery's web player) and the same `HaCard` surface `show_controls` builds. Researched December
2026:

| Host | Rich UI from a third party | Notes |
| --- | --- | --- |
| Home Assistant frontend | none | Since 2026.4 the Assist dialog shows tool calls and their results under "Show details", on the desktop web interface only. It has no extension point for content in a reply. The way in is the architecture discussion and the feature request below |
| Home Assistant Android and iOS apps | none | Their recent Assist work is voice and wake words, and a redesigned iOS Assist screen. We found no card rendering. The feature request below applies |
| Claude (web, desktop) | MCP Apps | A `ui://` resource (`text/html;profile=mcp-app`) linked from a tool's `_meta.ui.resourceUri`, drawn in a sandboxed frame, which can call the server's tools back. Extra origins are declared in `_meta.ui.csp`. The [docs](https://claude.com/docs/connectors/building/mcp-apps/getting-started.md) give no way to register a renderer |
| Claude mobile | partly | Interactive connectors are listed for iOS and Android, but some views (side panel, full screen) aren't on mobile yet |
| Claude Code | none | It calls the tool and shows its text result |
| ChatGPT | MCP Apps | It supports the MCP Apps standard, with its Apps SDK (`window.openai`) as optional extras |
| Codex app (desktop) | MCP Apps, reportedly | Release notes mention embedded MCP app panels. Forum reports say widgets fail there, so treat it as unreliable |
| Codex CLI and IDE extension | none known | OpenAI asks tools to stay useful without their UI, for Codex |

So for Claude, ChatGPT and the Codex app, Terrazzo's MCP server (`mcp_view.py`) would offer
`show_controls` with a `ui://terrazzo/controls` resource, and keep its text result for hosts that
draw nothing. Three things need care:

- **Live state.** The frame can't hold a Home Assistant connection. It would refresh by calling a
  read tool back (`get_entity_state`), and switch through `turn_on` and the other switching tools,
  which already refuse locks and alarms. It would not get the app's live push.
- **Origins.** Designs and the player come from `ha.coo.ee`, declared in the resource's CSP. The
  person's Home Assistant is never contacted from the frame directly.
- **Trust.** The frame shows only what the MCP server's pinned user may read, as the server's
  other tools do.

One correction to the A2UI facts above: a2ui.org now marks v1.0 as current. It renames
`a2uiClientCapabilities` to `a2uiRendererCapabilities` and adds function calls. This slice speaks
v0.9, which is what the AndroidX and port renderers implement.

## Does Home Assistant core need to change?

**Not for a working version.** Core already streams every tool result to Assist clients
(`ChatLog` sends each entry to the run's `delta_listener`, and both pipelines forward it as
`chat_log_delta`), and `IntentResponse` already carries `data.success` targets. What it lacks is a
documented, typed place for UI in a reply. The legacy `IntentResponse.card` holds only a title and
some text, and nothing renders it. There's also no way to tell a tool what the client can draw.

What to ask for, once Terrazzo's own chat shows it working, with screenshots:

1. **An architecture discussion** (`home-assistant/architecture`): rich content in conversation
   replies, as a typed part next to speech. That could be `AssistantContent.attachments`, mirroring
   `UserContent.attachments`, or a list of Lovelace card configs. It would be streamed, kept in
   the chat log and returned in `intent-end`. Lovelace card configs are the minimum, because the
   frontend renders them today. A2UI is the envelope for anything bigger.
2. **Client capabilities** on `assist_pipeline/run` and `conversation/process` (for example
   `{"ui": ["lovelace-card", "a2ui/v0.9"]}`), passed through `ConversationInput` to `LLMContext`.
   Until then the tool always includes `a2ui`, which is cheap, and Terrazzo's own command says so
   in its prompt.
3. **A frontend feature request**: show cards for a reply's `success` targets in the Assist dialog.
   It needs no protocol change.
4. **An Android app feature request**: the same in its Assist screen.

## Asks of Livery

| Ask | Why | Status there |
| --- | --- | --- |
| Reference lists and host vocabularies (level 9) in the A2UI projection: `slots` as an array of ids whose fields the host fills | Entity references are the binding | proposal (`REFERENCE_LISTS.md`), already motivated by this repo |
| App extension properties on a generated component (`ha`), declared by the app, kept by `LiveryA2uiMessages.validate`, ignored by other hosts | `ha.card` holds the Lovelace actions, and is the fallback for clients without a player. The validator refuses unknown properties today | new |
| A chat width class in the A2UI query, or `template` plus `design` together, so a server-chosen hash can be re-chosen at another size | A card dragged to a wider pane | open question |
| Public `surfaceId`, `componentId` and surface theme on Compose's `A2uiComponentScope` | event ids and brand colour on Compose | noted in `A2UI.md` (upstream A2UI) |

## Order of work

1. Step 0 to 3 of [livery-migration.md](livery-migration.md#order): the `ha-card/<type>@1` contracts
   and a signed catalog. Both uses need the contracts.
2. `show_controls` and the `ui` field on `terrazzo/assist`, with tests next to
   `assist_chat_test.py`. The app's `DashboardChat` draws `HaCard*`, with the interim slot adapter.
3. Edit previews: `preview_cards`, `submit_draft`'s cards, design alternatives, and Apply and
   Discard.
4. A chat that isn't tied to a dashboard, from the app's home screen.
5. A frontend prototype from `chat_log_delta` with `hui-card`, then the discussion and requests.

## Open questions

- **Context size.** Tool results go back to the model. Keep `a2ui` to references, or have the
  client fetch the surface by id and leave just `shown` in the tool result.
- **Persistence.** Should cards still be live when an old chat is reopened? The chat log keeps tool
  results only while a conversation is warm, so Terrazzo would keep surfaces itself (on the edit
  session, for edits).
- **Shared screens.** A wall's chat shows cards as the wall's user, the same rule as `wall.py`.
