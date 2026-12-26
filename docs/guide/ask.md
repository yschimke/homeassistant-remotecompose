---
title: Ask your home
---

# Ask your home

Ask "Is everything here closed?" and get an answer, with live cards you can tap.

![The chat over a demo dashboard: suggested questions, then a reply with live cards](../images/ask-your-home.png)

## Set it up

You need [the integration](../HOME_ASSISTANT.md) and an AI agent in Home Assistant: Claude, ChatGPT,
Gemini, or a model on your own computer through Ollama.

On Android, open **Home chat** from your app list. It takes you through three steps: the integration,
the AI provider, and which agent to use. An administrator has to do this once.

On a computer, follow [the integration guide](../HOME_ASSISTANT.md#an-agent-in-home-assistant).

Claude, ChatGPT and Gemini need an API key from the provider. They charge for use, separately from
any subscription you have. The key stays in Home Assistant; Terrazzo never sees it.

## Ask

| Where | How |
| --- | --- |
| Over a dashboard, on Android | Tap the chat button at the top. "Here" and "these" mean what is on screen |
| From anywhere, on Android | Open **Home chat**. It opens over your home screen |
| Out loud, on Android | Tap the microphone. It listens, answers aloud, then listens again |
| On a computer | Choose **Ask** at the top, or press Ctrl+J (Command+J on a Mac). It opens beside the dashboard and stays as you move between them |
| Out loud, on a computer | Tap the microphone. Your Home Assistant turns speech into words, so it needs a [voice assistant](https://www.home-assistant.io/voice_control/) with speech-to-text |
| In the browser | Choose **Ask** at the top. Typing only |

Some questions to try:

- "Is everything here closed?"
- "Which lights are on?"
- "Is anything low on battery?"
- "How cold did the bedroom get last night?"
- "Why did the hall light come on?"
- "Which automations use the front door?"

It can look back up to 10 days. Only an administrator can ask about automations.

The chat remembers what you said. Choose **Reset** to start over. On a computer it also starts
over when you close the app.

A reply can take a minute. You can close the chat while you wait: the reply will be there when you
open it again. If one fails, choose **Try again**.

## Switching things

The agent can read everything the person asking may see in Home Assistant. To let it switch things
too, turn on **Let it switch devices** when you choose the agent.

It then switches without asking first, but only the devices you share with Home Assistant's Assist.
Share only what you are happy for it to use. On your phone, the lock at the top of the chat stops it:
while it is closed, the agent can look but can't switch anything.

An agent can be wrong. For something that matters, such as a locked door, look at the card rather than
the words.

## What it can't do

No agent can create an automation. Yours also can't rename a device or move it to another room, unless
you gave it [Home Assistant's own tools](../HOME_ASSISTANT.md#an-agent-in-home-assistant). Do those in
Home Assistant.

## Next

[Change a dashboard by describing it](change-a-dashboard.md) with the same agent.
