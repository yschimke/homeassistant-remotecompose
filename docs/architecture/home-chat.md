# The home chat: Home Assistant's agent, one tap from the launcher

A quick way to talk to the home, without opening a dashboard first. It is the same agent as the
[dashboard chat](dashboard-chat.md): the conversation agent the person set up in Home Assistant,
with its own model and key. Android phones and tablets only for now.

| Way in | What opens |
| --- | --- |
| **Home chat** in the launcher | A half-height window over the home screen (`ChatActivity`, `ChatSheet`). Its handle drags it to full height or away |
| **Keep as a bubble** in the chat's menu | An Android bubble with the same chat (`ChatBubble`, `ChatBubbleActivity`) |
| **Set up a chat agent** in the dashboard's menu | The window, on the guided setup |

![The launcher icon, choosing the agent, a reply with cards, an A2UI choice above the keyboard, and the bubble's contents](images/home-chat.png)

## One chat, two windows

`HomeChats` is one object for the process. It holds the thread, the conversation and a reply on its
way, because Android destroys a bubble's activity each time the bubble collapses. It has a session
of its own, connected only while a window shows the chat or a reply is awaited (at most three
minutes); five seconds cover the move from the window to the bubble. The thread is kept in memory
only: it goes with the process, and signing out clears it with the bubble.

A bubble is a conversation notification. Android turns bubbles off for each app to begin with, so
the first **Keep as a bubble** explains that and opens the setting. A reply that lands while the
bubble is collapsed marks it and notifies.

## A turn

`terrazzo/assist` with `home: true`: the integration tells the agent it is chatting about the whole
home rather than an open dashboard (`assist_chat.home_prompt`), and with `spoken: true` to answer in
a sentence or two without markdown. An integration from before `home_chat` in `terrazzo/agent/info`
gets the plain turn, which works with no dashboard named.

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
each time the person comes back to it:

1. **Terrazzo in Home Assistant**, installed or updated.
2. **An AI provider**: Claude, ChatGPT, Gemini or Ollama, with a link to Home Assistant's own page
   that adds it and one to where its key is made. The key is typed into Home Assistant, never into
   Terrazzo.
3. **The agent**, and whether it may switch the devices shared with Assist
   (`terrazzo/agent/options`, `terrazzo/agent/choose`: administrators only). Choosing also turns
   **Terrazzo dashboards** on for it, which the chat needs.

Someone who isn't an administrator is told to ask one. The demo has no agent, and says so.

## Not yet

- Replies arrive whole, not word by word.
- The web, desktop and iOS apps have the dashboard chat only.
- With the app in the background Android may pause it, and a reply then shows when it is next open.

## Tests

| What | Where |
| --- | --- |
| Setup steps, the voice loop, the panel | `AgentSetupStepTest`, `VoiceConversationTest`, `HomeChatTest` (`app-ui`) |
| The commands | `HaClientAgentEditsTest` (`ha-client`) |
| The bubble's notification, the phone's recognizer | `ChatBubbleTest`, `DeviceSpeechTest` (`app`) |
| Prompts, agent options, capability | `assist_chat_test.py`, `onboarding_test.py`, `capabilities_test.py` |
