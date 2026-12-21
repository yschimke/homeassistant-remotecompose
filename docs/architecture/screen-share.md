# Show the agent: sharing the app's screen with an agent

Status: **built** (integration, `ha-client`, `app-ui`; the Android app, desktop and the web all
use the same session screen). Builds on [agent-sessions.md](agent-sessions.md) (edit sessions),
[dashboard-editing.md](dashboard-editing.md) and the draft render an app already shares
(`terrazzo/edit/render`, `get_draft_render`).

## The problem

An agent drafting a dashboard can't see what the person's app draws. `get_draft_render` shows the
newest draft's preview, but not the dashboard as the phone draws it, a design that falls back to
a plain tile, a card that clips, or a screen the agent didn't make. Until now the person took a
screenshot by hand and pasted it into the agent's chat
([agent-friction-log.md](../agent-friction-log.md), 2026-12-19 #13, #14).

## What it does

In an open edit session, the app's screen can travel to the agent, two ways, both only by a tap:

1. **Show the agent** (the person starts it). The session screen's top bar has a *Show the agent*
   button while an outside agent works on the session. One tap captures the screen and sends it.
   The conversation says "Shared the app's screen with the agent", and an agent waiting in
   `await_feedback` gets it at once, as a note carrying a `screenshot_id`.
2. **The agent asks** (`request_screenshot`). The session screen shows a prompt: "Claude asks to
   see your screen", the agent's reason, and **Share screen** / **Don't share**. Nothing is
   captured until **Share screen** is tapped. **Don't share** answers "declined". A request nobody
   answers expires after ten minutes.

Never automatic, never in the background: a capture runs only in the tap's own handler, on the
screen in front of the person, and only while the app is in the foreground showing that session.

## Where it flows

```
agent ──MCP /api/terrazzo/mcp──▶ Home Assistant (terrazzo) ◀──WebSocket── the person's app
 request_screenshot ─▶ pending request on the session ─▶ subscribe event ─▶ prompt
 (waits ≤25 s)                                                              │ tap Share screen
 ◀─ MCP image content ◀─ image kept in memory ◀─ terrazzo/edit/screenshot ◀─┘ capture, downscale
```

- **Integration** (`custom_components/terrazzo`): a session keeps its `screen_shares` (who asked,
  why, when, and pending, shared, declined or expired) with the session as usual. The image bytes
  are kept **in memory only**, like a shared draft render: at most three per session and ten in all,
  gone on a restart and when the session expires or is pruned. WebSocket commands: `terrazzo/edit/screenshot` (the image,
  and the request it answers if any) and `terrazzo/edit/screenshot_decline`. Capability
  `screen_share: 1` in `terrazzo/info`.
- **MCP tools** on Terrazzo's own MCP server (`/api/terrazzo/mcp`), not on Home Assistant's LLM
  API:
  - `request_screenshot(session_id, reason)` asks the person and waits up to 25 s. It returns the
    screen as MCP **image content** (`image/png`), or `{"status": "declined"}`, or
    `{"status": "pending", "screenshot_id": …}` to wait on.
  - `get_screenshot(session_id, screenshot_id)` returns a shared image, or waits up to 25 s more
    for a pending request. It also fetches what the person shared unasked: the `screenshot_id` on
    a note from `await_feedback` or `get_edit_session`.
- **Why not Home Assistant's LLM API.** It hands a tool result to the model as JSON text, so it
  can't carry images (friction log, 2026-12-19 #1). Home Assistant's own conversation agent, which
  answers the dashboard chat, therefore can't see a screen. The app offers *Show the agent* only
  while an outside agent (a harness over MCP: Claude Code, Codex, …) works on the session, and a
  shared screen never starts a Home Assistant agent turn. The relay on the design server
  (`/api/agent/mcp`) isn't used: dashboard sessions moved to Home Assistant, and a screen has no
  reason to leave the home except to the agent that asked.

## Privacy and consent

- **One tap per image.** A request is a prompt, not a permission: approving one request shares one
  image, and the next request asks again. There is no "always allow".
- **Who can answer.** Anyone who can see the session (the same rule as leaving a note). The agent
  has no tool to answer its own request: approval comes only over the app's WebSocket, as the
  signed-in person.
- **What is captured.** The app's own drawing of its window content, not the device screen: never
  the status bar, notifications, the keyboard, other apps or system dialogs. The app's own pop-up
  windows (dialogs, menus, sheets) are separate windows and aren't in it either. The prompt and the
  button hide themselves for the capture frame.
- **Blanked content.** While capturing, anything marked with `Modifier.privateInScreenshots()`
  (`app-ui`, `ScreenShare.kt`) draws as a plain block. Use it for a secret shown in the clear, such
  as a revealed token or code. Password fields need nothing more: they draw obscured.
  Cards are shared as drawn, alarm panels and locks included. Their keypads never show the code
  typed, the capture happens at the tap rather than while typing, and an agent in the session can
  already read the entity's state over MCP. Blanking them hid the Security dashboard, the screen
  an agent most needs to see, and protected nothing.
- **Secure windows.** On Android, a window with `FLAG_SECURE` isn't captured at all: the app says
  "This screen is protected and can't be shared" and sends nothing.
- **Size.** Downscaled so the long side is at most 1800 px (this repository's image limit), and
  sent as PNG of at most 1.4 MB, smaller again if it doesn't fit. Home Assistant refuses anything
  else (not a PNG, over 1.5 MB, or larger than 1800 px).
- **Where it goes.** Only to Home Assistant, over the app's existing connection, and from there to
  an agent signed in to that Home Assistant's MCP server as a user who can see the session. It is
  never written to disk or to the design server.

## How a capture works

`ScreenCapturer` (`app-ui`, `shared/ScreenShare.kt`) records the screen into a graphics layer at
`ScreenCaptureRoot`, the same technique as the draft render. A capture sets `capturing`, waits for
the root to draw and record again (so private content is blanked and the chrome left out in what
is recorded, not only on screen), reads the layer, and scales and encodes it (`screenshotPng`).
`AgentEditScreen` puts its own root around itself when the host has none, so every host that shows
the session screen can share it.

## Tests

- `home-assistant/test/screen_share_test.py`: requests, consent, expiry, the note, the PNG checks,
  memory bounds, and the MCP tools' image content; that Home Assistant's LLM API doesn't offer them.
- `home-assistant/test/installed-edits.test.mjs`: in a real Home Assistant, the agent's
  `request_screenshot` waits, the person's WebSocket share answers it, and the MCP result carries
  the same PNG as image content; Don't share and Show the agent too.
- `app-ui` `ScreenShareTest` (desktop): the prompt, Share screen, Don't share, Show the agent only
  for an outside agent, the size limit, and an alarm panel shown in the captured image.
- `app` `ScreenShareRobolectricTest`: the Android capture (downscaled, private content blanked,
  the button left out) and a `FLAG_SECURE` window refused.

## Limits and what's next

- On Android the prompt shows in the session screen. A request made while the person is elsewhere
  in the app waits there (and expires after ten minutes); a notification for it is not built yet.
- The dashboard chat (Home Assistant's own agent) doesn't offer it: that agent can't see images.
- An image captures the session screen as the app draws it at that moment; the person picks what
  is on screen before tapping.
