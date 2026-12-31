---
title: Terrazzo — Privacy Policy
permalink: /privacy/
---

# Terrazzo — Privacy Policy

_Last updated: 2026-12-30_

Terrazzo (`ee.schimke.harc`) is built and maintained by Yuri Schimke
(`yuri@schimke.ee`). Source code:
<https://github.com/yschimke/homeassistant-remotecompose>.

## Data we collect

Terrazzo connects to a Home Assistant server **you provide**: your
dashboards, entity state, and authentication credentials are stored on
your device and sent only to the Home Assistant URL you configure. None
of that data is sent to us or to any third party, with one exception, which
is off unless you turn it on:
[wall displays without the Card Designs add-on](#wall-displays-without-the-card-designs-add-on).

The Android phone and Wear OS apps also send the developer crash reports,
and the phone app sends basic usage and performance data, through Google
Firebase: see
[Crash reports and app analytics](#crash-reports-and-app-analytics).

The developer runs a **card design server**
(`https://ha.coo.ee/designs/v1` on Android, `https://ha.coo.ee` in the
desktop and web app, unless you change or clear it in Settings).
From that server we keep only anonymous, aggregate counts:

1. **Which designs are downloaded** (always, while a design server is
   set). When the app checks for or downloads card designs it sends a
   fixed label naming the app release, e.g.
   `Terrazzo/0.1.48 (android; surface=phone)` — every install of a
   release sends the same one. The server counts, per day, how many
   checks and downloads there were for each design (card type, variant,
   card style) and each app release. The desktop and web app put the
   same kind of label (`Terrazzo/0.1.51 (web; surface=web)`) in the
   download address, because a web page can't set its own label.
2. **Which designs draw your cards** (only if you turn on
   *Settings → Share anonymous card usage*; **off by default**). Once a
   day the app sends, for the previous day, which designs drew its
   cards — card type, design variant, card style, where it drew them
   (phone dashboard, home-screen widget, desktop or web app), and whether
   the design came from the server, the app itself, or neither — with a
   rough count per design (1, 2–5, 6–20 or 21+ cards). On Android the
   setting covers the dashboard and the home-screen widgets; the desktop
   and web app each have their own setting, kept on that computer or in
   that browser. The Wear OS and Android TV apps send no card usage.

What the design server does **not** collect from the apps: your IP address (it doesn't
record it), any device or install identifier, your Home Assistant
address, entity ids, names or states, dashboard contents, or anything
you type. Counts are only ever looked at in aggregate, and a count with
fewer than five requests or reports behind it is never shown.

**Retention.** Daily counts are kept for about 13 months, then deleted.
Counts waiting on your device to be sent are deleted once sent, and
deleted at once if you turn sharing off.

**Turning it off.** Usage sharing is off unless you turn it on, and you
can turn it off again in Settings at any time. On Android, clearing the
design server address in Settings stops all contact with the design
server (the app then uses only its own designs). In the desktop and web
app an empty address falls back to `https://ha.coo.ee` for designs, but
usage is never sent without an address set.

## Wall displays without the Card Designs add-on

This is about displays that aren't browsers, such as an ESPHome panel, which
read their dashboards from the Terrazzo integration in your Home Assistant. It
doesn't apply to the Terrazzo apps or to a dashboard open in a browser.

Such a display's cards are drawn by the Terrazzo Card Designs add-on, on your
own Home Assistant. If the add-on isn't installed, you can let your Home
Assistant ask the developer's design server (`https://ha.coo.ee`) instead, with
**Let wall panels use ha.coo.ee's card designs** in the Terrazzo integration's
options. This is **off by default**. When it is on, while a display shows a
dashboard, it sends the server the cards on it with their entities' ids, names,
states and attributes, and your time zone, each time one of them changes. It leaves out access
tokens, picture addresses, coordinates, your Home Assistant's address and what
a tap does. The server uses this to answer the request and doesn't store it.
For a card set to one of your own private designs, it also says which of the
designs in your linked card design account it is, but doesn't send the account's
sign-in with it.

To stop it, install the add-on or turn the option off again.

## Crash reports and app analytics

Release builds of the Android phone and Wear OS apps include Google
Firebase. Google processes this data for the developer, who uses it only
to find and fix problems and to see how the app performs. It is not used
for advertising, and the app does not have permission to read the
advertising ID.

- **Crash reports (Firebase Crashlytics, phone and watch).** When the app
  crashes it sends the error and stack trace, the app version, the device
  model, the Android version and state such as free memory, with random
  ids for the installation. An error message can contain text from the
  moment of the crash, such as your Home Assistant server's host name.
- **App analytics (Google Analytics for Firebase, phone only).** Google
  Analytics records app opens, sessions and updates with a random id for
  the installation, the device model, the Android version, the language
  and an approximate location (such as country or city) worked out from
  the network address. The app adds events about its own performance:
  memory use, memory-related shutdowns, and how often each type of card
  was redrawn and why. These events never carry entity ids, names or
  states, your Home Assistant address or tokens.
- **Card design diagnostics (phone only, off by default).** If you turn on
  *Settings → Send card design diagnostics*, the app adds events saying
  which card designs could not be drawn, and why.

Google keeps crash reports for 90 days
([Firebase privacy](https://firebase.google.com/support/privacy)), and
analytics data for the period set in the developer's Google Analytics
account. Crash reports and app analytics have no switch in the app;
uninstalling it stops them. The desktop, web and iOS apps do not include
Firebase.

## How Terrazzo communicates

- **Home Assistant server (you configure).** The app makes HTTP/WebSocket
  requests to the URL you set. Anything you can see in Home Assistant
  is what the app reads.
- **Authentication.** Terrazzo uses IndieAuth / OAuth2 against your
  Home Assistant server. The redirect scheme `rcha://` is handled
  in-app; tokens stay on your device.
- **Card design server (developer-operated, optional).** Described
  above: design downloads and, if you opt in, anonymous card usage.
- **Card fonts.** Most card styles use a font from Google Fonts, which is
  downloaded when a card first needs it. The Android phone and TV apps ask
  Google Play services for it. The desktop and web app ask the developer's
  design server, which gets it from Google, so Google doesn't see you. A
  Terrazzo card on a Home Assistant dashboard in a browser downloads it
  from Google directly, so Google sees that browser's network address
  ([Google Fonts privacy](https://developers.google.com/fonts/faq/privacy)).
  The request names the font and nothing about your home. The Home
  Assistant card style downloads none.
- **On-device assistants (optional, off by default).** On Android 16
  and newer, Settings → Assistants lets an assistant the system allows
  (such as Gemini) find and read your Home Assistant entities and
  switch lights, switches, scenes and scripts through the app. The
  entity names and states it asks for go to that assistant, under its
  own privacy terms; Terrazzo sends nothing to the developer.
- **Chatting with your home (only if you set up an agent).** What you
  type or say in a chat goes to your Home Assistant, which passes it to
  the AI agent you chose there, under that provider's terms. The Android
  home chat keeps its last 100 lines on your phone, out of backups, until
  you reset it or sign out. Terrazzo sends none of it to the developer.
- **Voice (Android phone, car and TV, only when you press the microphone).** Your
  device's own speech recognizer turns what you say into text. It runs on
  the phone where Android offers that; otherwise the phone's speech
  service, such as Google's, receives the audio under its own terms.
  Terrazzo keeps no recording and listens only while the chat shows
  "Listening". In a car it uses the car's microphone, only on the screen
  you open with the microphone button, and the same speech recognizer.
- **Notifications while the app is closed (Play builds, with the
  Terrazzo Home Assistant integration).** Home Assistant sends the
  messages you address to this device (`notify.mobile_app_…`) straight
  to the app while it is connected. When it isn't, the Terrazzo
  integration in your Home Assistant keeps the message there and asks the
  developer's push relay (a Google Cloud Function) to wake the app through
  Google's Firebase Cloud Messaging. The wake carries no part of the
  message — only the app's push token and a random id naming the device's
  Home Assistant registration; the app then fetches the message from your
  Home Assistant itself. The relay keeps nothing beyond Google Cloud's
  standard request logs and a per-device daily count held in memory to
  limit sending.
- **Session recordings (only when started).** *Settings → Developer →
  Record a session*, or a computer you have allowed to debug the phone,
  records what the cards and widgets show and what you tap, to find
  problems. The app says so while it runs. Access tokens, codes, your
  home's address and locations are left out; entity names, states and
  pictures are in it. The recording stays on the phone, out of backups,
  until you share it or that computer copies it. Nothing is sent to the
  developer.
- **Google Firebase (Android phone and Wear OS).** Crash reports, app
  analytics and the wake-up messages above, as described in
  [Crash reports and app analytics](#crash-reports-and-app-analytics).
- **No advertising.** The app contacts no advertising services.

## Permissions

The app requests the Android permissions it needs for the features
listed above (network, foreground service for live state, the
microphone the first time you talk in the home chat, etc.). Of these,
only network access is used to send the developer the data
described on this page.

## Children

The app is not directed at children under 13 and does not knowingly
collect data from them.

## Contact

- Questions: `yuri@schimke.ee`
- Issues: <https://github.com/yschimke/homeassistant-remotecompose/issues>

## Changes

This policy may be updated from time to time. Material changes will be
reflected by an updated "Last updated" date above and will be visible
in the file's
[git history](https://github.com/yschimke/homeassistant-remotecompose/commits/main/docs/privacy.md).
