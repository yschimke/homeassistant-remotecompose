# The home chat: Home Assistant's agent, one tap from the launcher

A quick way to talk to the home, without opening a dashboard first. It is the same agent as the
[dashboard chat](dashboard-chat.md): the conversation agent the person set up in Home Assistant,
with its own model and key. Android phones and tablets only for now.

| Way in | What opens |
| --- | --- |
| **Home chat** in the launcher | A half-height window over the home screen (`ChatActivity`, `ChatSheet`). Its handle drags it to full height or away |
| **Keep as a bubble** in the chat's menu | An Android bubble with the same chat (`ChatBubble`, `ChatBubbleActivity`) |
| **Set up a chat agent** in the dashboard's menu | The window, on the guided setup |

![Choosing an AI provider, the numbered steps for Claude, choosing the agent, a reply with cards, and an A2UI choice](images/home-chat.png)

## One chat, two windows

There is one chat, always there, with **Reset** beside its name to start over. No list of chats to
manage.

`HomeChats` is one object for the process. It holds the thread, the conversation and a reply on its
way, because Android destroys a bubble's activity each time the bubble collapses. It has a session
of its own, connected only while a window shows the chat or a reply is awaited (at most three
minutes); five seconds cover the move from the window to the bubble. The last 100
lines are kept on the phone, out of backups (`HomeChatStore`), as words only: the cards under a reply
showed what was live then. Reset or signing out removes them, and signing out the bubble too.

A bubble is a conversation notification. Android turns bubbles off for each app to begin with, so
the first **Keep as a bubble** explains that and opens the setting. A reply that lands while the
bubble is collapsed marks it and notifies.

## A turn

`terrazzo/assist` with `home: true`: the integration tells the agent it is chatting about the whole
home rather than an open dashboard (`assist_chat.home_prompt`), and with `spoken: true` to answer in
a sentence or two without markdown. An integration from before `home_chat` in `terrazzo/agent/info`
gets the plain turn, which works with no dashboard named. The agent's own instructions may be narrower
(an agent set up to design dashboards), so the prompt says it is here for the whole home.

Home Assistant forgets a conversation five minutes after its last turn. So that one chat stays one
chat, the app sends its last 20 lines (`history`), and the integration retells them to the agent only
once Home Assistant has forgotten.

Replies are drawn as in the dashboard chat (`ChatLine`): markdown, the cards `show_controls` picks
(Remote Compose, live, behind the app's controls lock) and A2UI's basic components from `show_ui`.
A draft the agent makes when asked to change a dashboard opens in the app for review.

## Voice

The mic button starts a conversation (`VoiceConversation`): listen, ask, read the reply aloud,
listen again, until **Stop** or a silence. Leaving the window stops it; a question already sent
still gets its reply in the thread. Speech is the phone's own (`DeviceSpeech`): Android's on-device
recognizer where there is one, else the phone's speech service, and its text-to-speech voice. So it
works with nothing to set up.

Home Assistant's own speech engines (an Assist pipeline's STT and TTS) could be offered as a choice.
The pipeline can't run the turn itself, as it has no place for the prompt or the A2UI reply, so they
would sit on each side of `terrazzo/assist`.

## Guided setup

`agentSetupStep` picks the one next step from what Home Assistant says, and the window asks again
each time the person comes back to it. It says which step of three this is:

1. **Terrazzo in Home Assistant**, installed or updated.
2. **An AI provider**: Claude, ChatGPT, Gemini or Ollama, with a link to Home Assistant's own page
   that adds it and one to where its key is made, as numbered steps for the one they pick. The key is typed into Home Assistant, never into
   Terrazzo.
3. **The agent**, and whether it may switch the devices shared with Assist
   (`terrazzo/agent/options`, `terrazzo/agent/choose`: administrators only). Choosing also turns
   **Terrazzo dashboards** on for it, which the chat needs.

Someone who isn't an administrator is told to ask one. The demo has no agent, and says so.

## Not yet

- Replies arrive whole, not word by word.
- The web, desktop and iOS apps have the dashboard chat only.
- With the app in the background Android may pause it, and a reply then shows when it is next open.

## The controls lock

The chat has the app's own controls lock in its header (`ControlsLock`), the one in the dashboard's
top bar: unlocking in either unlocks both, and "Start with controls unlocked" sets how both start.
While it is locked the cards don't switch, and neither does the agent. The dashboard chat follows it
too.

Each message says so (`controls_locked`), and the integration enforces it rather than trust the
model (`llm_api.locked_tools`): for that turn, every tool its integration doesn't mark as only
reading answers that the controls are locked. Terrazzo's own tools still draft and show; applying a
draft waits. It works through Home Assistant's chat log, as every AI integration there does; an agent
that ran tools outside it would only be told. An integration too old for `home_chat` isn't told.

## Tests

| What | Where |
| --- | --- |
| Setup steps, the voice loop, the panel | `AgentSetupStepTest`, `VoiceConversationTest`, `HomeChatTest` (`app-ui`) |
| The commands | `HaClientAgentEditsTest` (`ha-client`) |
| The bubble's notification, the phone's recognizer, the kept chat | `ChatBubbleTest`, `DeviceSpeechTest`, `HomeChatStoreTest` (`app`) |
| Prompts, agent options, capability | `assist_chat_test.py`, `onboarding_test.py`, `capabilities_test.py` |
| The lock, against a real Home Assistant and a model that tries anyway | `installed-agent-ha.test.mjs` |
