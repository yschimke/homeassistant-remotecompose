# Agent chat on mobile: plan

Status: **proposal**, for review. It builds on [dashboard-chat.md](dashboard-chat.md) (the
`terrazzo/assist` turn) and [agent-sessions.md](agent-sessions.md) (edit sessions and drafts).
A parallel effort is adding [A2UI](https://a2ui.org) (agent-sent declarative UI); the
[questions for that work](#questions-for-the-a2ui-work) are at the end, and this plan should
change where A2UI answers them better.

## The problem

On a phone the chat is where a person decides whether a dashboard change goes in. Today it is a
plain text thread over the dashboard:

- A draft arrives as a sentence ("I've drafted…") and a link to the session screen. The person
  has to leave the chat to see what changed, and come back to say yes.
- While the agent works (up to a minute: several tool calls and retries) the chat shows a
  spinner and nothing else.
- Replies are plain text: no lists, no emphasis, no entity names that look like the cards.
- The person types every answer, even "yes, apply it" or "no, only the top row".
- Nothing says which agent and model is answering, or whether a draft from an outside agent
  (Claude Code, Codex, over MCP) is waiting.
- Longer, repository-level work ("build a new card type for this") can't happen in this chat at
  all, and there is no hand-off to an agent that can do it.

## What is already in place

| Change | What it gives the chat |
| --- | --- |
| #1982 | One adaptive chat button: **Ask**, **Resume** (a live session on this dashboard), **Review draft** (a draft not yet seen), plus **New chat** |
| #1983 | `apply_draft` for the agent, only for a draft the person has seen (`terrazzo/edit/seen`), so "apply it" in chat works and an agent can't apply what nobody looked at |
| #1984 | The sessions list shows where (dashboard and view), a preview of the drafted cards, age, which agent (harness or Home Assistant agent) and model, and **Close** |
| #1985 | Private `user:` card designs draw on Android, so a draft that uses one previews correctly |

In flight: `agent/chat-draft-card`, steps 1–3 and 5 below.

## Proposal, in order

### 1. The draft as a card in the thread

When a turn drafts (`drafted: true`, a `session_id`), the reply carries a **draft card** inline:

- A preview of the changed cards, drawn by the same renderer as the dashboard (Remote Compose
  documents, the person's designs), cropped to the section or view that changed, not a
  screenshot.
- A one-line summary of what changed and where ("Garage section: camera and door state card
  with up/down buttons").
- Actions: **Apply**, **Ask for changes**, **Discard**.
  - **Apply** sends `terrazzo/edit/seen` for that draft, then applies it. Same admin check,
    revision conflict check and undo as the session screen; the chat never gets a weaker apply.
  - **Ask for changes** focuses the composer with the draft as context.
  - **Discard** closes the session.
- Card states after the fact: **Applied · Undo**, **Replaced** (a newer draft superseded it),
  **Discarded**, **Out of date** (the dashboard changed underneath; offers a redraft).

Showing the card counts as *seen* only once its preview has actually drawn, so `apply_draft`
from the agent ("yes, apply it") knows the person looked at this; for a draft they haven't seen,
the agent has to pass on their words
([agent applies on request](dashboard-editing.md#agent-applies-on-request)).

### 2. Visible progress

- **Step chips** under the pending reply, from the turn's `steps` (`agent_turn.describe_step`)
  and the session's `agent.status`: "Read Security dashboard", "Found designs", "Drafted".
- **Streaming text** once Home Assistant's chat log deltas (`async_get_chat_log`) are wired;
  until then, chips are the progress.
- **Markdown** in replies: lists, emphasis, code, links. Entity ids render as chips with the
  entity's friendly name and state.

### 3. Suggested replies

Up to three tappable replies under the last agent message ("Apply it", "Make the buttons
bigger", "Show me the view"). Text-only first: the agent returns them as a list in the turn
result; the app sends the chosen one as an ordinary message. This is the most obvious place
for structured agent UI (see A2UI below).

### 4. Who is answering

The chat header names the agent and model (from `terrazzo/agent/info` and the session's
`agent`), and says when another agent holds the session ("Claude Code is drafting here").

### 5. Continue in Claude (Android)

For work this chat can't do, an overflow action opens the Claude app with a prepared prompt:

```
claude://code/new?q=<prompt>&repo=yschimke/homeassistant-remotecompose&mode=plan
```

- The prompt names the dashboard (`url_path`), the session id, the person's request and the
  tools by name rather than by connector, which people name themselves. The new session knows
  nothing else, so the prompt also says to stop if those tools are missing, to read
  `get_card_guide` first, to edit only the dashboard (never run actions or change a device's
  state) and, with no request, to ask before drafting. **No tokens or URLs with credentials**; the
  agent signs in to Home Assistant its own way.
- **Without the connector**, Claude is told to stop and say how to add it: a custom connector at
  `https://claude.ai/customize/connectors` for Home Assistant's `/api/terrazzo/mcp`, signed in
  as the person's Home Assistant user, then a new session (connectors are read when a session
  starts). When the app knows Home Assistant's `https://` internet address, the prompt ends with
  the full MCP address; a LAN address is left out, since a cloud session can't reach it.
- Prefill only: the person still presses send in Claude.
- Falls back to `https://claude.ai/code/new?...` when the app isn't installed (query support on
  the universal link is unverified; test before shipping).
- It is a Claude Code link: it needs Claude Code access and can't pick a project or connector.
  There's no plain-chat equivalent with a prompt on mobile.
- **Codex** has no documented prompt-prefill link (only a desktop "copy chat deep link"), so
  there is no Codex button. Revisit if one appears.

Sources: [Claude deep links](https://support.claude.com/en/articles/14898120),
[Codex commands](https://learn.chatgpt.com/codex/reference/commands).

### 6. Room for the chat

**Built:** the chat is chat-forward, not a tiny window. Its thread takes all the height it's
given, bubbles and cards grow to the width (`DashboardChat`, `ChatPlacement`):
- **Phone** (under 600dp): an open chat is the whole screen, edge to edge.
- **Wide** (900dp and up, desktop and the web): it opens **docked**, a pane beside the dashboard
  (36% of the width, 380–560dp), which narrows to make room (`DashboardWithChat`). The header's
  toggle **floats** it instead: a tall panel (460dp wide, up to 900dp high) over the full-width
  dashboard, and back. The typed message survives the move; the dashboard keeps its state.
- **Between**: floating only.

The [home chat](home-chat.md), which has no dashboard under it, is a half-height window.

Still to come here: a phone bottom sheet with peek and half heights that respects IME insets, so the
dashboard stays visible above it and a draft can be previewed behind it; Android docking on
tablets and foldables.

### 7. Voice

**Built** for the [home chat](home-chat.md), with the phone's own speech services. For Home
Assistant's: the Assist pipeline around `terrazzo/assist` (STT, then the turn with screen context,
then TTS),
as planned in [dashboard-chat.md](dashboard-chat.md#why-not-home-assistants-own-assist-dialog-or-pipeline).

### 8. Notify when a draft is ready

A push notification when a session gets a draft the person hasn't seen, opening straight to the
draft card. Useful when an outside agent is working while the phone is in a pocket.

## Libraries

No single library gives a rich chat across all four hosts (Android, web, Wasm, desktop), so the
chat chrome (thread, composer, sheet, draft card) stays ours, in `app-ui`, on the component
system. Pieces worth taking:

| Need | Candidate | Notes |
| --- | --- | --- |
| Markdown in replies | `com.mikepenz:multiplatform-markdown-renderer` (m3) | Compose Multiplatform; built on `org.jetbrains:markdown`, which `rc-components` already uses |
| Streaming markdown (once replies stream) | [KMP Markdown](https://github.com/zly2006/Markdown), [llm-typewriter](https://klibs.io/project/NadeemIqbal/llm-typewriter) | Incremental rendering of a token flow; unvetted |
| Agent-sent UI | none needed yet | If A2UI here is mainly one component type that carries a Remote Compose document (see below), every host already renders it with the Remote Compose player it uses for cards. A Compose A2UI renderer ([AndroidX A2UI Compose](https://developer.android.com/develop/ui/compose/agentic): alpha, A2UI 0.9.1, Android only; or a multiplatform port) only earns its place if we adopt A2UI's general component catalog |

Not adopted: Stream's AI components (Android only, tied to Stream's chat service), AG-UI clients
such as `agui-compose` (a different protocol), and `compose-agent-render` (Koog-based; worth
reading for tool-call and reasoning-trace layouts).

## Constraints that hold throughout

- **First frame shows current data** ([live-card-updates.md](live-card-updates.md)): the draft
  preview binds live values like any card; no tween from a stale bake.
- **Component system** ([card-component-system.md](card-component-system.md)) for the card's
  chrome and text.
- **Apply stays admin-only, conflict-checked and undoable**, whichever surface triggers it.
- **Agent-chosen UI never calls a service by itself.** An agent picks *which* entities a chat
  card shows (`show_controls`); Terrazzo writes the card config, so no agent authors a tap
  action or service call. Buttons in agent UI only send a message or act on a draft.
- **Cards in the chat may carry actions and service calls; the host checks each one before it
  fires.** A card the agent chose to show is drawn by the dashboard's `CardSlot`, and every tap on
  it goes through the host's gate (`rememberChatCardDispatcher`), never straight to Home Assistant.
  The gate follows the app's controls lock (see
  [slider-controls.md](slider-controls.md#the-apps-controls-lock)), which is app-wide for the
  session: `sessionWriteMode` over Settings' "Start with controls unlocked", locked by default.
  - **Locked (the default):** a tap on a control runs nothing. It gets the dashboard's reject cue
    and the "Controls are locked" snackbar with **Unlock**, which unlocks the app session and runs
    the tap.
  - **Unlocked:** the tap runs through the dashboard's dispatcher, exactly as on the dashboard.
    Relocking from the top bar relocks the chat too. One flag, no separate chat lock.
  - **High-risk actions** (`HighRiskActions`: a garage door) ask for their own confirmation, naming
    the device, even while unlocked; Unlock never replays one. Lock and `alarm_control_panel`
    cards don't act from the chat whatever the lock says (`mcp.READ_ONLY_DOMAINS`).
  - **Showing the lock is the host's choice, not always.** The phone badges a locked card that
    has a control, and leaves one that only shows (a sensor, a camera) unbadged. A document may
    also draw its own lock (`HaControlLockMode`), but doesn't have to: the gate holds either way.
  - **Web and desktop** have no controls lock, as their dashboards have none: a chat card's tap
    runs as on the dashboard, but a high-risk one still asks first, and lock and alarm cards only
    show (`app-ui` `ChatCards.kt`).
  - An agent that wants to switch a device itself still goes through Assist's own tools and their
    exposure rules.

## Questions for the A2UI work

1. **Which of these should be agent-sent UI rather than fixed app UI?** Candidates: suggested
   replies (3), choices ("which camera?"), small forms ("which rooms?"). The draft card (1) is
   probably fixed app UI, because its Apply must go through `seen` → apply and can't be
   something an agent describes freely. Agree?
2. **Where do A2UI messages travel?** Options: a new field on the `terrazzo/assist` result and
   on session `messages` (so outside agents over MCP can send them too), or a separate stream.
   Sessions already persist messages; persisting UI there keeps history replayable.
3. **Trust.** What may agent UI do? Proposal: it can only send a message back, or reference a
   draft by id. No actions that call services, no URLs opened without a tap and a visible host,
   no inputs that look like a password field.
4. **Rendering.** Two shapes, not yet decided:
   - **A2UI only for rich content.** Text turns stay as today (markdown speech, plus suggested
     replies as a list); A2UI messages carry mostly one custom component holding a Remote
     Compose document, drawn by the same player as the cards. No A2UI renderer needed.
   - **Every agent turn is an A2UI message**, the plain back and forth too. Then the chat needs
     a renderer, but only for a small basic set we own in `app-ui`: Text (markdown), Button
     (action: send a message, or reference a draft), Choice, Row/Column, Card, plus the Remote
     Compose component. That is a few composables on the component system, not a library, and
     it works on every host. Gains: one message format for Home Assistant agents and outside
     agents, suggested replies and choices are ordinary Buttons, and session history replays
     exactly. Cost: the text path changes shape, and agents that don't speak A2UI need Terrazzo
     to wrap their speech (question 5).

   **Decision: the first.** Agents think and answer in text, and want the person's answers as
   text too, so the back and forth stays text both ways: markdown speech out, plain messages in.
   A2UI is an attachment an agent adds when a picture says more (a draft, a card, a choice drawn
   as cards), mostly one Remote Compose document. A tap on it comes back to the agent as an
   ordinary text message ("Apply the draft", "Use the second layout"), not as an A2UI event the
   agent has to parse. Suggested replies stay a plain list of strings on the turn.
5. **Who attaches it.** Home Assistant agents (OpenAI, Gemini, Ollama, …) won't emit A2UI.
   Proposal: Terrazzo attaches it from tool results (a `submit_draft` turn gets the draft's
   Remote Compose render), so no agent has to write A2UI; agents that do speak it may add their
   own, under the trust rules in question 3. **Built:** the app declares the catalogs it draws
   (`a2uiClientCapabilities` on `terrazzo/assist`), and a model is offered `show_ui` (A2UI's
   basic catalog) only when that catalog is declared; it decides whether to use it, and its taps
   come back as text ([assist-rich-ui.md](assist-rich-ui.md#built)).
6. **Remote Compose inside A2UI.** If the main type is a Remote Compose document: who produces
   it (the agent through a Terrazzo tool, such as a draft render, rather than writing documents
   itself), how its named values bind to live data (same contract as cards), how a tap in the
   document becomes an A2UI action back to the agent, and how big a document may be in a
   message.
