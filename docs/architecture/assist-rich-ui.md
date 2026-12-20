# Rich UI in Home Assistant chat: cards with live controls, over A2UI

> Status: **proposal**. Nothing here is built. The transport facts come from Home Assistant core
> `dev` (December 2026): `conversation/chat_log.py`, `assist_pipeline/default_pipeline.py`,
> `agent_pipeline.py` and `helpers/intent.py`. The Livery parts are built in
> [yschimke/livery](https://github.com/yschimke/livery) (`docs/A2UI.md`).

## Goal

Today Terrazzo's chat ([dashboard-chat.md](dashboard-chat.md)) changes dashboards and switches
devices, and its reply is plain text. The aim is the richest chat Home Assistant can have. When a
person asks about something ("is the heating on?", "show me the front door", "turn the kitchen
down a bit"), the reply should also show **the right card for that thing, with working controls**.
That includes things on no dashboard, and a thermostat with a brand design should show that
design.

- Each card is drawn by the client with the same design picks it already makes: `DeviceMatch`
  model over brand over role ([server-owned-card-designs.md](server-owned-card-designs.md)), and
  the person's own choices (`design_selections`). That is how a branded thermostat gets its own
  look, with nothing new.
- Values are live from the client's own Home Assistant connection, and a tap is the card's own
  action, run as the signed-in person. The agent never streams state, and it never sends layout
  bytes.
- It works first in Terrazzo's own apps, then, with small changes in their clients, in Home
  Assistant's web frontend and the official Android app.

## What Home Assistant already gives us (no core change needed)

| Fact | Where | Consequence |
| --- | --- | --- |
| Every chat log entry, including each **tool result** (`role: tool_result`, `tool_name`, `result: {data, error}`), goes to the run's `delta_listener` | `ChatLog.async_add_assistant_content`, the `delta_listener(self, content.as_dict())` calls | A tool's result is visible to whatever is listening to the turn |
| Both pipelines send each delta, except user turns, as `intent-progress {chat_log_delta}` on `assist_pipeline/run` | `default_pipeline.py` `chat_log_delta_listener`, `agent_pipeline.py` the same | **Any Assist client (the frontend dialog, the Android app) already receives a Terrazzo tool's result on the socket.** They ignore it today |
| An intent's `IntentResponse.as_dict()` carries `data.success` / `data.failed` targets (`IntentResponseTarget`: name, type, id) | `helpers/intent.py` | After `HassTurnOn`, `HassClimateSetTemperature` and the rest, a client already knows *which entities* changed, from the tool result or from `intent-end` of the default (non-LLM) agent |
| `IntentResponse.card` exists but is `{card_type: {title, content}}`, strings only | `helpers/intent.py` | Not usable for rich UI. It is a legacy "simple card", and nothing renders it |
| `ConversationInput` has `device_id`, `satellite_id` and `extra_system_prompt`, but no client capabilities | `conversation/models.py` | A tool can't tell whether the screen can draw UI. The workaround is below |

So the transport exists. What's missing is a convention for what goes in the payload, and a
renderer in each client.

## Design

### 1. A Home Assistant A2UI catalog, owned here (not in Livery)

Livery's rule is that it holds nothing app-specific. So the Home Assistant components live in this
repo as their own A2UI catalog, `https://ha.coo.ee/a2ui/catalog/ha-v1`. Clients advertise it next
to A2UI's basic catalog:

| Component | Properties | Client draws |
| --- | --- | --- |
| `HaCard` | `card`: a Lovelace card config (`{"type": "thermostat", "entity": "climate.hall"}`), optional `design` (a design id) | Exactly what a dashboard would draw for that card: the same converter, design key, bindings and actions |
| `HaEntity` | `entity_id`, optional `variant` (`compact`, `full`) | The best card for that entity, chosen by the client the way a room's entity card is (`RoomContent.entityCard`). This makes "show me X" work without the agent knowing any Lovelace |
| `HaEntities` | `entity_ids[]`, optional `title` | A small grid of `HaEntity`, for "the downstairs lights" |

These differ from Livery's per-contract components in one way, on purpose. **Values don't come
from the A2UI data model.** `HaCard` reads state from the client's own Home Assistant connection
and pushes it live, as dashboards do ([live-card-updates.md](live-card-updates.md)). The agent
therefore never has to send `updateDataModel` to keep a thermostat current, and the first frame
shows current data. Writes, such as a setpoint drag or a toggle, are service calls on the person's
own connection, with the same rules as anywhere else in the app (locks and alarms as on
dashboards, permissions as the user). A card's action can also be echoed to the agent as an A2UI
event (`{"name": "ha.action", "context": {entity_id, service}}`) when the agent wired one. That
lets "done, it's at 21°" follow a drag.

Non-entity content goes through Livery's generic projection: a contract per component, values in
the data model (`livery-a2ui`). Examples are a weather summary, an energy breakdown, or a choice
list the agent fills. The two kinds sit in one surface.

### 2. Who produces the A2UI: a tool, not the model

Small local models (Ollama) can't be relied on to write valid A2UI JSON. So the payload is built
**deterministically by a Terrazzo tool** in the "Terrazzo dashboards" LLM API (`llm_tools.py`):

```
show_controls(entity_ids? | area? | query?, purpose?)
  → ToolResult.data = {
      "shown": [{"entity_id": "climate.hall", "name": "Hall thermostat", "state": "heat 20.5°"}],
      "a2ui": {"version": "v0.9", "messages": [
        {"createSurface": {"surfaceId": "t-<turn>", "catalogId": "https://ha.coo.ee/a2ui/catalog/ha-v1"}},
        {"updateComponents": {"surfaceId": "t-<turn>", "components": [
          {"id": "c1", "component": "HaEntity", "entity_id": "climate.hall"}]}}]}}
```

- The model reads `shown`, a few short lines, and replies in words. It doesn't need to echo the
  UI. `a2ui` is small, because it holds references and no state.
- Entity resolution uses what `find_entities` already does, filtered to what the user may read.
- The tool's description tells the model to call it when the person asks to see, check or adjust
  something, and that the person will see the controls under the reply.

Two more producers, both optional:

- **Implicit result cards (client only).** When an Assist tool result has `data.success` targets,
  the client shows an `HaEntity` row for them ("Turned off 3 lights", with the three tiles). This
  needs no server or agent change, and it works with the default (non-LLM) agent too, through
  `intent-end`.
- **Agent-authored layouts**, for capable models: the agent writes the A2UI itself (basic catalog
  plus `HaCard`), and the tool checks it first (Livery's `validate_a2ui`, the same checks as
  `LiveryA2uiMessages.validate`).

### 3. Delivery, per client

| Client | How it gets the UI | Work |
| --- | --- | --- |
| Terrazzo apps (Android, web, desktop, Wear later) | `terrazzo/assist` reply gains `ui: [ {surfaceId, messages} ]`, collected by `ChatTurn.called` from tool results this turn. `terrazzo/info` capability `agent` → 4 | Ours: `DashboardChat` renders a surface under the agent's line, with `ee.schimke.a2uicmp` (CMP) or `androidx.a2ui` (Android) and `HaCard` over the existing card renderer |
| Home Assistant frontend Assist dialog | `intent-progress` → `chat_log_delta` with `role: tool_result` whose `result.data.a2ui` is present | Upstream: render it. The natural renderer is HA's own `hui-card` from a card config, so `HaCard` *is* a Lovelace card there. A2UI's Lit renderer (and Livery's `@yschimke/livery-a2ui`) covers the rest |
| Official Android app (Assist, Compose) | The same pipeline events | Upstream: render it. Implicit result cards are the cheapest first step, since the app already draws entity controls for its widgets, tiles and Wear |
| MCP clients (Claude, ChatGPT) through `mcp_view.py` | The same tool, returning an MCP Apps `ui://` resource next to text | Optional, later |
| Voice satellites | They ignore it | None |

**Capabilities without a core change.** A tool can't see client capabilities. So it always
includes `a2ui`, which is cheap, and clients that can't draw it drop it. Terrazzo's own command
also states "this screen shows controls" in its `extra_system_prompt`, so the model reaches for
`show_controls` there. The official app's `device_id` (its `mobile_app` device) could later tell
the tool more.

### 4. What to reuse from Livery

Reused as is:

- **The agent never sends Remote Compose bytes.** It picks components and data, and the client
  picks signed, installed designs. Our card designs already work this way.
- **Rendering never waits on the network.** An `HaEntity` whose design isn't cached draws the
  built-in style's design at once and swaps in the brand design when it arrives. That's
  `LiveryHost.placeholder`, first-frame budget and all.
- **The A2UI pin and the upstream gaps.** `androidx.a2ui` / `ee.schimke.a2uicmp` `1.0.0-alpha01`.
  Compose's `A2uiComponentScope` doesn't expose `surfaceId`, `componentId` or the surface theme.
  Livery has noted this, and it matters here too (analytics ids, brand colour).
- **Events carry `decisionId` `a2ui:<surface>/<component>`**, so card telemetry can tell a chat
  card from a dashboard card.
- **The MCP tools** `a2ui_component_schema` and `validate_a2ui`, for agent-authored layouts.

Done differently here: Livery binds values from the A2UI data model, and `HaCard` binds from Home
Assistant. Livery's `set` action writes the data model, and an HA card's control calls a service.
As card types move to Livery contracts ([livery-migration.md](livery-migration.md)), `HaCard` can
sit on `livery-a2ui-compose`'s `LiveryTemplate` path with a Home Assistant value source in place
of `ContractBinder`'s data-model dataset.

## Does Home Assistant core need to change?

**Not for a working version.** Terrazzo's apps need nothing from core, and the official clients
already receive the payload. What core lacks is a *documented, typed* place for UI in a reply.
Today it would be a convention inside one integration's tool result, which the frontend team may
reasonably not want to render. These are worth asking for, in this order:

1. **Architecture discussion** (`home-assistant/architecture`): "Rich content in conversation
   responses". Propose a typed part next to speech, either `AssistantContent.attachments` (mirroring
   `UserContent.attachments`) or `IntentResponse` cards as a list of Lovelace card configs. It
   would be streamed in `chat_log_delta`, kept in the chat log, and returned in `intent-end`.
   Lovelace card configs are the minimum, because the frontend can render them today with
   `hui-card`, and the default agent could attach a tile for its own targets. Offer A2UI as the
   envelope for layouts beyond one card. Lead with the working prototype and the screenshots.
2. **Client capabilities on `assist_pipeline/run` and `conversation/process`**: an optional
   `client_capabilities` (e.g. `{"ui": ["lovelace-card", "a2ui/v0.9"]}`), passed through
   `ConversationInput` to `LLMContext`, so tools and prompts know the screen can draw. This is
   small, and it's useful without the rest.
3. **Frontend feature request**: draw entity cards for a reply's `success` targets in the Assist
   dialog. This needs no protocol change, which makes it the easiest to accept, and it's useful
   on its own.
4. **Android app feature request**: the same in its Assist screen, and later rendering item 1's
   content.
5. **Upstream A2UI (androidx / a2ui)**: public `surfaceId`, `componentId` and surface theme on
   `A2uiComponentScope`. This is shared with Livery. Check whether Livery has already filed it.

Don't file items 1, 2 or 4 before Terrazzo's own chat shows it working. A discussion that comes
with an integration already shipping it, and screenshots of it, is far likelier to land.

## Order of work

1. `show_controls` tool and the `ha-v1` catalog schema (`custom_components/terrazzo`), with tests
   in `home-assistant/test` like `assist_chat_test.py`; `terrazzo/assist` returns `ui`.
2. `DashboardChat` renders surfaces in the app (Android first, then `app-ui`). `HaEntity` and
   `HaCard` go over the existing card renderer, and implicit result cards come from `steps`.
3. A chat that isn't tied to a dashboard (no `url_path`): the same command, so "show me the front
   door" works from the app's home screen.
4. Prototype rendering in a frontend fork from `chat_log_delta`, for the architecture discussion.
5. File the discussion and feature requests (above).

## Open questions

- **Size in the model's context.** The tool result goes back to the model too. Keep `a2ui` to
  references, or have the client fetch the surface by id (`terrazzo/assist/ui`) and leave the
  tool result as just `shown`.
- **Persistence.** Should a chat's cards still be live when it's reopened? The chat log keeps
  tool results only while the conversation is warm, so Terrazzo would keep surfaces on the edit
  session or in its own store.
- **Privacy on shared screens.** A wall display chat shows cards as the wall's user. That is the
  same rule as `wall.py`, but it should be stated.
