# Terrazzo

Terrazzo is an app for Home Assistant, on your phone and your computer. Sign in and the dashboards
you already have are there, live and ready to tap. You don't rebuild anything, and the app needs
nothing added to Home Assistant.

![Three phones showing demo dashboards in three styles: a plain one with a thermostat, glowing Nixie weather, and hi-fi meters](https://raw.githubusercontent.com/yschimke/homeassistant-remotecompose/main/docs/images/phone-dashboards.png)

[**Try the live demo**](https://ha.coo.ee/demo/) in your browser, with no account and no Home
Assistant.

| Get it for | |
| --- | --- |
| Android phone or tablet | [Google Play](https://play.google.com/store/apps/details?id=ee.schimke.harc) |
| Windows, Linux, or a Mac with Apple silicon | [Latest release](https://github.com/yschimke/homeassistant-remotecompose/releases/latest) |
| Home Assistant itself (optional) | [Add the integration](#add-terrazzo-to-home-assistant) |

The desktop installers aren't signed yet, so Windows and macOS warn before opening them. On Arch Linux,
[install with pacman](https://github.com/yschimke/homeassistant-remotecompose/blob/main/docs/desktop-linux.md).

New here? Read [the guide](https://yschimke.github.io/homeassistant-remotecompose/guide/).

## What you can do with it

### Keep your home on your home screen

Put any card on your phone's home screen as a widget. A light, a thermostat or a door is then one
tap away, without opening the app. The card fits itself to the size you give it. Widgets need
Android 16.

![One thermostat card at five widget sizes](https://raw.githubusercontent.com/yschimke/homeassistant-remotecompose/main/docs/images/phone-widgets.png)

### Have your dashboards on your desktop

The desktop app keeps your dashboards in a sidebar, in a window of its own or full screen. It signs
in through your browser and remembers you.

![The desktop app showing a made-up home: dashboards in the sidebar, then weather, lights, a lock and a thermostat](https://raw.githubusercontent.com/yschimke/homeassistant-remotecompose/main/docs/images/desktop-dashboard.png)

### Ask your home

"Is everything here closed?" Type it, or say it on Android, and get an answer with live cards you
can tap. The agent is one you choose in Home Assistant: Claude, ChatGPT, Gemini, or a local model
through Ollama. While the app's controls are locked, the agent can look but can't switch anything.

![The chat over a demo dashboard: suggested questions, then a reply with live cards](https://raw.githubusercontent.com/yschimke/homeassistant-remotecompose/main/docs/images/ask-your-home.png)

### Change a dashboard by describing it

"Put the heating first, then the lights." The agent drafts it, and you see the draft drawn with your
own cards and current values. Choose **Apply** to keep it, and **Undo** to go back. Claude Code and
other AI apps can draft for you too.

![Two waiting drafts, and one open with Ask for changes and Apply](https://raw.githubusercontent.com/yschimke/homeassistant-remotecompose/main/docs/images/dashboard-drafts.png)

### Give it your own look

Pick a style for every card: plain Home Assistant, glowing Nixie tubes, hi-fi meters, an LCD panel
and more. One card can also have a design of its own.

## Add Terrazzo to Home Assistant

The app works without this. Add the **Terrazzo Remote Compose** integration for:

- agents: asking your home, and changing dashboards by describing them;
- notifications while the app is closed, and widgets that follow changes sooner;
- Terrazzo's card designs on your dashboards in the browser, and full-screen wall panels.

It needs Home Assistant 2026.11 or newer, and works on Home Assistant OS, Container and Core.

<!-- ha-marketplace:exclude-start -->
[![Open your Home Assistant instance and open a repository in the Marketplace.](https://my.home-assistant.io/badges/marketplace_repository.svg)](https://my.home-assistant.io/redirect/marketplace_repository/?owner=yschimke&repository=homeassistant-remotecompose&category=integration)

Or in Home Assistant, go to **Settings → Marketplace → ⋮ → Add from link** and enter
`https://github.com/yschimke/homeassistant-remotecompose`.
<!-- ha-marketplace:exclude-end -->

Setup, agents, wall panels and updates are in
[the integration guide](https://github.com/yschimke/homeassistant-remotecompose/blob/main/docs/HOME_ASSISTANT.md).

## Privacy

Your dashboards, your entities and your sign-in go only to your own Home Assistant. There are no
ads. The Android app sends the developer crash reports and basic usage data; the desktop app
doesn't. Card designs download from the developer's server. An agent, if you add one, sees what you
ask and what it looks up to answer. The details are in the [privacy policy](https://yschimke.github.io/homeassistant-remotecompose/privacy/).

## Help

Terrazzo is a hobby project by one developer. Please
[report problems and ideas](https://github.com/yschimke/homeassistant-remotecompose/issues).

<!-- The rest is for developers of this repository; the Marketplace page leaves it out. -->
<!-- ha-marketplace:exclude-start -->

## Developers

Building the apps, the module layout and the published libraries are in
[Developing Terrazzo](docs/development.md).
<!-- ha-marketplace:exclude-end -->
