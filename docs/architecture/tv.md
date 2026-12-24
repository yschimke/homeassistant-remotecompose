# Terrazzo on a TV

`tv/` is for looking at a home from across the room: its dashboards, live, and its agent to ask
about them. It doesn't edit anything. Editing dashboards, setting up an agent and everything else
that wants a keyboard stays on the phone.

| | |
| --- | --- |
| **Dashboards** | Every dashboard in the menu, its views as tabs, its cards as the phone draws them. Any card opens large, with each entity's state and its last day: a chart for readings, the latest changes for doors and lights. A card that navigates goes where it points. |
| **Agent** | Beside the dashboard: prompts for what is on screen, talking, typing. Replies carry live cards. |
| **Slideshow** | Every view in turn, tall ones scrolling to their end, the screen kept awake. Any button leaves. |
| **Demo** | The phone's demo home, with no Home Assistant and no agent. |

## Signing in

A TV has no browser and a remote is no way to type a password, so the phone's browser does it
(`signin/`):

1. The TV serves a page on the home network while the sign-in screen is up, and shows its address as
   a QR code, with a six-digit code for typing it instead.
2. The phone picks a home found by the TV, or types an address, and goes to Home Assistant's own
   sign-in page.
3. Home Assistant sends the phone back to the TV's page with a one-time code. The TV swaps it for
   tokens (`HaAuthService.exchangeCode`) and keeps them in the phone app's `TokenVault`.

The password never reaches the TV. Starting a sign-in needs the code on the screen, which changes
after five wrong guesses; finishing one needs the random `state` that starting it made. The page's
address is the OAuth `client_id`. Home Assistant accepts an IP address there only from a private
network (`10/8`, `172.16/12`, `192.168/16`), so a TV on any other kind of address can't be signed in
this way.

## Controls

The app starts with controls locked, and locks them again whenever it leaves the screen. Unlocked, a
card's details have buttons for what a remote can work: on and off, brightness, covers, set points,
players, scenes and scripts. Anything `HighRiskActions` covers, such as a garage door, asks first.
Locks and alarms are only ever shown, as in the chat. Cards themselves never act: OK on a card opens
it, so nothing is switched by a stray press. The lock applies to the agent too, and the integration
enforces it ([home-chat.md](home-chat.md)).

## What is shared

The session, sign-in, cache, dashboard layout and card converters are the phone's
(`terrazzo-core`, `rc-converter`), as are the chat, its prompts and its voice loop (`app-ui`).
`tv/` has the screens, the focus handling and the pairing page. Controls reuse `app-ui`'s
`cardControls`.

Cards are played for the picture only (`CardPicture`), with live values through the same named
bindings, and a TV surface around them takes the focus.

## Limits

- A card with its own design (`design_id`) is drawn by the card converters, without the design.
- Locks and alarms can't be operated.
- An agent is set up on the phone; the TV says so when there is none.
- Talking needs the TV to have a speech recognizer. Without one the button isn't there.
- The TV uses the home's local address and has to be on the home network to sign in.
- History is read when a card is opened, and the chart doesn't grow while it stays open.

## Trying it

`android-simulator` runs it: `./gradlew :tv:assembleDebug`, then start
`tv/build/outputs/apk/debug/tv-debug.apk` as a TV and drive it with `key` commands (`DPAD_DOWN`,
`ENTER`, `BACK`). Debug builds take a session in place of signing in, as the phone does:
`--es terrazzo.test.base_url … --es terrazzo.test.access_token …`. Use a throwaway Home Assistant
with `demo:`, never a real home; its controls are real.

| Signing in | A dashboard |
| --- | --- |
| ![The sign-in screen with its QR code](../images/tv/sign-in.png) | ![A dashboard with the remote on a card](../images/tv/dashboard.png) |
| **Asking the agent** | **A card opened** |
| ![A question answered with live cards](../images/tv/agent.png) | ![A light's controls and latest changes](../images/tv/card.png) |
