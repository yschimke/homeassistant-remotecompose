---
title: Privacy and safety
---

# Privacy and safety

## What leaves your home

Your dashboards, your devices and your sign-in go between the app and your own Home Assistant. Four
other things can leave:

| What | Where it goes | Your choice |
| --- | --- | --- |
| Crash reports and basic usage data, from the Android app | The developer, through Google Firebase | No switch. The desktop app sends none |
| Requests for card designs | The developer's server, which counts downloads, not people | On Android, clear **Card design server** under **Settings → Developer** |
| What you ask an agent, and what it looks up to answer | The AI provider you chose | Only if you set one up. A model on your own computer keeps it at home |
| A signal that wakes the app for a notification or widget | Google, through the developer's relay. It carries none of the message | Only with the integration |

There are no ads. The [privacy policy](../privacy.md) has the details, and
[all of the code is public](https://github.com/yschimke/homeassistant-remotecompose).

## What a stray tap can do

**On your phone, nothing at first.** Controls start locked. A tap offers **Unlock**, and a lock, an
alarm or a garage door has to be tapped again after that.

**On a widget, lights and switches work at once.** Locks, alarms and garage doors ask first while the
app's controls are locked.

**On a computer and in the browser, controls work at once.** There is no lock there.

## What an agent can do

| Agent | It can | It can't |
| --- | --- | --- |
| In Home Assistant, as you set it up | Read everything the person asking may see, and draft dashboards. Switch devices you share with Assist, if you allow it | Switch anything from your phone while its controls are locked |
| In Home Assistant, with history, automations and logs turned on for it | Control every device, locks and alarms included, and change settings | Answer anyone who isn't an administrator |
| An AI app you connect, through Terrazzo | Read your home and draft dashboards. Switch devices if you allow it | Switch locks or alarms |

Keep the second kind for an agent that only you use.

**The sign-in you give an AI app can do more than that outside Terrazzo.** It is an ordinary Home
Assistant user, so whoever holds its password or token can control your devices, locks and alarms
included. Give it only to an app you trust. To cut it off, delete the user under **Settings → People
→ Users**.

## Leaving

Choose **Sign out** in the app. To end a sign-in from Home Assistant, open your profile there and
delete it under **Security**.
