---
title: Get started on your computer
---

# Get started on your computer

The desktop app gives your dashboards a window of their own.

![The desktop app showing a made-up home: dashboards in the sidebar, then weather, lights, a lock and a thermostat](../images/desktop-dashboard.png)

## Install it

Download the file for your computer from the
[latest release](https://github.com/yschimke/homeassistant-remotecompose/releases/latest).

| Computer | File ending in |
| --- | --- |
| Windows | `windows-x64.msi` |
| Mac with Apple silicon | `macos-arm64.dmg` |
| Debian or Ubuntu | `linux-x64.deb` |
| Arch Linux | [Install with pacman](../desktop-linux.md) |

The installers aren't signed yet, so Windows and macOS warn before opening them. Only continue with a
file you downloaded from that page. To update later, install the newer file the
same way.

## Sign in

1. Enter the address you open Home Assistant with in a browser, such as `homeassistant.local:8123`.
2. Choose **Sign in with Home Assistant**. Your browser opens; sign in there and come back.

The app remembers you, using your computer's own password store.

An address on your home network works only while you are at home. Away from it, the app needs an
address that starts with `https`. Home Assistant Cloud gives you one.

## Use it

- **Dashboards** are in the sidebar. **Add ready-made** there offers new ones, filled in with
  your own devices.
- **Click a card** for the device's details: its controls and the last day.
- **Find a device** opens any device by name or room, even one that is on no dashboard.
- **Ask** opens a chat with [your home's agent](ask.md) beside the dashboard, once Home Assistant has
  one.
- **Controls work at once:** click a light's or switch's icon to switch it. The desktop
  app has no lock like the phone's.

| | Windows and Linux | Mac |
| --- | --- | --- |
| Find a device | Ctrl+K | Command+K |
| Open or close the chat | Ctrl+J | Command+J |
| First dashboard | Ctrl+1 | Command+1 |
| Edit dashboard | Ctrl+E | Command+E |
| Settings | Ctrl+, | Command+, |
| Full screen | F11 | Control+Command+F |

## Without installing anything

With [the integration](../HOME_ASSISTANT.md), the same dashboards open in any browser at `/terrazzo`
on your Home Assistant.
