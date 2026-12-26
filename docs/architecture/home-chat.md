# The home chat: Home Assistant's agent, one tap from the launcher

A quick way to talk to the home, without opening a dashboard first. It is the same agent as the
[dashboard chat](dashboard-chat.md): the conversation agent the person set up in Home Assistant,
with its own model and key. On phones, tablets, the desktop and the web; what follows is about Android
until [On the desktop and the web](#on-the-desktop-and-the-web).

| Way in | What opens |
| --- | --- |
| **Home chat** in the launcher | A half-height window over the home screen (`ChatActivity`, `ChatSheet`). Its handle drags it to full height or away |
| The chat button at the top of a dashboard | The same window inside the app, over the dashboard, for a [quick prompt](#over-a-dashboard) |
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

What the agent is told about the screen, the lock and the draft changes from message to message, so
its instructions do too. Claude refuses its own earlier thinking when that comes back under other
instructions or tools, so `llm_api.turn_log` drops it from Home Assistant's chat log whenever they
were written anew; what was said, and the tools' results, stay. This holds for every chat with the
agent: this one, the dashboard chat and edit sessions.

A provider's raw error is told in words (`agent_turn.plain_failure`) and logged whole in Home
Assistant. A long press on any message offers **Copy** (`CopyMenu`).

![An error in words, and the Copy menu on a message](images/copy-message.png)

Replies are drawn as in the dashboard chat (`ChatLine`): markdown, the cards `show_controls` picks
(Remote Compose, live, behind the app's controls lock) and A2UI's basic components from `show_ui`.
A draft the agent makes when asked to change a dashboard opens in the app for review.

## Over a dashboard

![The chat button in the top bar, the prompts it offers, the same with controls unlocked, and a reply](images/quick-prompts.png)

On a phone or tablet whose home has an agent, the dashboard's top bar has a chat button. It opens the
one home chat at half height, with the dashboard still in view, and offers prompts to tap that fit
what is on it (`quickPrompts`): "Is everything here closed?" where there are doors or locks. Prompts
that switch something, such as "Turn off the lights here", are offered only while the controls are
unlocked. They stay above the message box once the chat has begun.

Each message then also carries the dashboard's path, its view and the entities its cards show, as the
dashboard chat's do (`HomeChats.over`, `OpenDashboard`), so "these" and "here" work. The chat says
"Can see this dashboard" under the agent's name. A draft it made on one dashboard stays there when
the chat moves to another.

The button takes the place of the green "Connected" dot, so the title keeps its room; while the
connection is down, when the agent can't be asked, the dot is back. The dashboard chat, for changing
the dashboard, is **Edit with {agent}** in the ⋮ menu. The corner of the dashboard shows a button only
for a draft or session waiting for the person.

## Voice

The mic button starts a conversation (`VoiceConversation`): listen, ask, read the reply aloud,
listen again, until **Stop talking** or a silence. A panel (`VoicePanel`) takes the message box's
place: a disc that swells with the person's voice, turns while the agent thinks and beats while it
speaks, where a tap interrupts. The keyboard button goes back to typing. When nothing at all was
heard, the chat says so rather than closing quietly. Leaving the window stops it; a question already sent
still gets its reply in the thread. Speech is the phone's own (`DeviceSpeech`): Android's on-device
recognizer where there is one, else the phone's speech service, and its text-to-speech voice. So it
works with nothing to set up.

A computer has no recognizer every system shares, so the desktop app uses Home Assistant's own
speech engines (`AssistSpeech`): the preferred Assist pipeline's speech-to-text
(`assist_pipeline/run`, from `stt` to `stt`, with the microphone as 16 kHz audio over the WebSocket)
and its voice (`tts_get_url`). The pipeline can't run the turn itself, as it has no place for the
prompt or the A2UI reply, so they sit on each side of `terrazzo/assist`. With no speech-to-text the
chat says so and links to Home Assistant's voice settings; with no voice, replies are only shown.

## Waiting and failing

A turn may take up to three minutes. The line under the question says "Thinking…", then "Still
working on it…", then that the chat can be closed (`ChatWorking`). The message box stays open for
the next question. A failed reply offers **Try again**, which asks the same thing once more.

## On the desktop and the web

![The chat beside a dashboard on the desktop, listening](images/home-chat-desktop.png)

**Ask {agent}** in the header, or Ctrl+J (⌘J), opens the chat (`HomeChatPane`). In a window of 900 dp
or more it docks beside the dashboard, or floats over it; in a narrower one it covers the dashboard.
There is one chat for the window (`WindowHomeChat`), so it stays as the person moves between
dashboards, and it is told which one is open. A reply that lands while it is closed marks the button.
Enter sends and Shift+Enter starts a line; Escape stops talking,
then closes it.

It isn't kept when the app closes. The desktop has no controls lock, so the agent there can switch
what it is allowed to. The dashboard chat is **Edit with {agent}** in the ⋮ menu, as on the phone, and
opening one closes the other. With an integration from before `home_chat`, the corner button is still
there and this one isn't.

## Guided setup

`agentSetupStep` picks the one next step from what Home Assistant says, and the window asks again
each time the person comes back to it. It says which step of three this is:

1. **Terrazzo in Home Assistant**, installed or updated.
2. **An AI provider**: Claude, ChatGPT, Gemini or Ollama, with a link to Home Assistant's own page
   that adds it and one to where its key is made, as numbered steps for the one they pick. The key is typed into Home Assistant, never into
   Terrazzo.
3. **The agent**, and whether it may switch the devices shared with Assist
   (`terrazzo/agent/options`, `terrazzo/agent/choose`: administrators only). Choosing also turns
   **Terrazzo dashboards** on for it, which the chat needs. An agent on a small model can pass its
   harder requests to a bigger one, on by default at the first setup.

Someone who isn't an administrator is told to ask one. The demo has no agent, and says so.

## What the agent can look up

Besides states, the agent has two tools of Terrazzo's own (`home_past.py`), which only read:

- `get_history`: a number's lowest and highest value with when, or any other entity's changes, each
  with what caused it as the logbook knows it. It covers what the person asking may read, and names
  no cause they may not see.
- `get_automations`: what each automation does, or the ones a device has a part in. Administrators
  only, with webhook ids, tokens and passwords blanked.

Home Assistant's own tools for these also let an agent control every device and refuse everyone who
isn't an administrator, so the chat doesn't need them for this.

## When the agent falls short

Home Assistant's agents stop for reasons their replies don't explain. The integration
(`agent_help.py`) knows them, and the chat acts on them:

- **Ten rounds.** Home Assistant lets an agent use tools ten times in one message. Terrazzo tells it
  how many are left with each tool's answer, has it do a big job in parts of eight, and goes on by
  itself for up to three parts or 100 seconds.
- **Too hard.** An agent on a small model may pass a request on (`hand_over`) to a second agent of
  the same service on a bigger one: Claude, OpenAI or Gemini. Terrazzo adds that agent when an
  administrator turns this on (`terrazzo/agent/choose` with `stronger`); it is one conversation, and
  the next message starts with the small one again.
- **What stopped it.** After a failure the model is asked once more, without tools, to say what went
  wrong and what to try. The reply's `advice` carries the next step: a change Terrazzo can make
  itself (`fix`, made by `terrazzo/agent/fix`, administrators only) or a Home Assistant page
  (`path`). The app draws it as a button under the reply (`AdviceButton`).
- **Before it fails.** `terrazzo/agent/info` has the same `advice` for an administrator whose agent
  has short replies or a small model with nothing to pass on to; the empty chat shows it.

An older integration sends no advice, and the app draws none.

## Not yet

- Replies arrive whole, not word by word.
- iOS has no home chat, and the web has no microphone.
- The guided setup is only on Android.
- With the app in the background Android may pause it, and a reply then shows when it is next open.

## The controls lock

The chat has the app's own controls lock in its header (`ControlsLock`), the one in the dashboard's
top bar: unlocking in either unlocks both, and "Start with controls unlocked" sets how both start.
While it is locked the cards don't switch, and neither does the agent. The dashboard chat follows it
too.

Each message says so (`controls_locked`), and the integration enforces it rather than trust the
model (`llm_api.turn_log`): for that turn, every tool its integration doesn't mark as only
reading answers that the controls are locked. Terrazzo's own tools still draft and show; applying a
draft waits. It works through Home Assistant's chat log, as every AI integration there does; an agent
that ran tools outside it would only be told. An integration too old for `home_chat`
can't be told, so while locked the phone doesn't ask its agent and says why (`refusalWhileLocked`).

## Tests

| What | Where |
| --- | --- |
| The pane, its keys, and speech through Home Assistant | `HomeChatPaneTest`, `AssistSpeechTest`, `WindowCommandTest` (`app-ui`) |
| Setup steps, the voice loop, the panel, the prompts | `AgentSetupStepTest`, `VoiceConversationTest`, `HomeChatTest` (`app-ui`) |
| The commands | `HaClientAgentEditsTest` (`ha-client`) |
| The bubble's notification, the phone's recognizer, the kept chat | `ChatBubbleTest`, `ChatSpeechTest`, `HomeChatStoreTest` (`app`) |
| Prompts, agent options, capability | `assist_chat_test.py`, `onboarding_test.py`, `capabilities_test.py` |
| A chat that goes on as the screen changes, against a real Home Assistant and a Claude that checks its thinking | `installed-agent-thinking.test.mjs` |
| The lock, against a real Home Assistant and a model that tries anyway | `installed-agent-ha.test.mjs` |
