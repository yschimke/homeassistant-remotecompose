# Phone tools: offering the phone's App Functions and App Search to Home Assistant

Status: **built, not run on a device** (integration, `ha-client`, `terrazzo-core`, the Android
app). Off by default. On a stock phone today it reports that Android keeps both closed; it is here
so that the day Android opens them to another assistant, nothing else has to be built. Builds on
[assistant-access.md](assistant-access.md), which is the other direction: Terrazzo's own functions,
offered to the phone's assistant.

## The problem

Home Assistant's agents (Assist with an LLM, or any conversation agent) run on the server. They
can reach the home, but not the phone in the person's hand: its alarms, its settings, what other
apps offer. Android has two ways for an assistant to reach those:

- **App Functions**: functions that other apps declare (`androidx.appfunctions`).
- **App Search**: what other apps indexed and shared with the assistant.

Android decides who may use each, and today it says no to almost everyone:

| What | Who gets it |
| --- | --- |
| Listing other apps' functions | System roles; on some builds any app can read the list |
| Running another app's function | `EXECUTE_APP_FUNCTIONS` is a normal permission, but each call is checked against an allowlist of agents. Only the Google app was on it on the Android 17 QPR2 emulator image we looked at |
| Reading App Search data shared with the assistant | `READ_ASSISTANT_APP_SEARCH_DATA`, granted to the app that holds the assistant role |

So seeing and running are separate, and either can change with a system update, a role change or a
developer override (`adb shell cmd app_function set-temporary-caller <package>`). The app never
assumes: it asks the phone each time and reports what it was told.

## How it works

```
Home Assistant agent ── tool call ──▶ Terrazzo integration ── event ──▶ Terrazzo app ──▶ Android
                                       (phone_tools.py)     websocket   (assistant/Phone*.kt)
                     ◀── result ──────                     ◀── result ──
```

1. With **Settings, Assistants, Offer this phone to Home Assistant's assistants** on, the app
   subscribes to `terrazzo/phone/subscribe` with a **report** of what the phone allows. The
   subscription is the phone's presence: when the app goes away, so does the phone.
2. The integration registers an LLM API named **Terrazzo phone** (`llm.async_register_api`). Turn
   it on for a conversation agent in that agent's options, as with Home Assistant's own Assist API.
3. The agent gets four tools. Calls are sent to the phone as events on the subscription; the app
   answers with `terrazzo/phone/result`.

The integration offers this with capability `phone_tools` (revision 1) in `terrazzo/info`. An app
that doesn't see it subscribes to nothing.

### The report

Built by `PhoneAbilities.report` each time the app connects, cleaned by `phone_tools.clean_report`
(bounded sizes, and only a literal `true` opens anything):

| Field | Where it comes from |
| --- | --- |
| `sdk` | `Build.VERSION.SDK_INT` |
| `assistant_role` | `RoleManager.isRoleHeld(ROLE_ASSISTANT)` |
| `assistant_eligible` | Whether the app has what Android requires of a default assistant |
| `permissions` | `checkSelfPermission` for each of the six permissions that matter |
| `app_functions.supported` | An `AppFunctionManager` exists (Android 16 and later) |
| `app_functions.functions` | What `searchAppFunctions` returns, plus functions that only show in the App Search index. Each has `access`: `callable` when `isAppFunctionEnabled` answers, `listed` when the phone shows it but refuses the question |
| `app_search.kinds` | Each kind of document a global App Search returns, with a count |

### The tools

| Tool | What it does |
| --- | --- |
| `phone_abilities` | What this phone offers and, where it is closed, why in words |
| `find_phone_functions` | Search the phone's functions by words; returns parameters |
| `call_phone_function` | Run one on the phone |
| `search_phone` | Search what apps shared with the assistant through App Search |

A call goes to the phones of the **person talking to the agent** (the Home Assistant user of the
conversation), never to someone else's. With several phones, the agent names one by `device`.

### What the app refuses

- Anything while the switch is off: the app isn't connected, so the agent is told no phone is.
- Terrazzo's own functions: the agent already has the home.
- **Functions that look like they change something.** Only a function whose name reads as a
  lookup (`get…`, `list…`, `find…`, `search…`, `is…`, `has…`, `query…`, `read…`, `fetch…`,
  `lookup…`, `count…`) runs. Everything else is refused with a reason, until the app can ask the
  person first. This is a name check, not a guarantee: a function named `getAndDelete` would pass.
- Whatever Android refuses. A refusal is remembered for the function's app and shows as `listed`
  in the next report.

## Limits

- **App Search stays closed.** Terrazzo can't be chosen as the default assistant yet (it has no
  voice interaction service or `ACTION_ASSIST` activity), so it can't hold the role that grants
  `READ_ASSISTANT_APP_SEARCH_DATA`. The manifest asks for the permission, and the report says
  `assistant_eligible: false`. Making Terrazzo selectable is separate work.
- **Only while the app is open.** The phone is reachable while Terrazzo is connected to Home
  Assistant. Nothing wakes it.
- **Reads only**, as above.
- **Not on Terrazzo's MCP server.** These tools are for Home Assistant's own agents. An outside
  agent on the MCP endpoint doesn't get the phone.
- **Not run on a device.** The Python side and the pure Kotlin parts have tests. The calls into
  `androidx.appfunctions` and App Search compile but haven't run on a phone or emulator.

## Where the code is

| Part | File |
| --- | --- |
| Report cleaning, tools, routing (no Home Assistant imports) | `custom_components/terrazzo/phone_tools.py` |
| Websocket commands and the LLM API | `custom_components/terrazzo/phone_link.py` |
| Wire types | `ha-client/.../PhoneTools.kt`, `HaClient.phoneCalls` / `answerPhoneCall` |
| Session | `TerrazzoSession.servePhone` |
| Detection | `app/.../assistant/PhoneAbilities.kt` |
| Running calls | `app/.../assistant/PhoneCalls.kt`, `PhoneFunctionData.kt`, `PhoneFunctionShapes.kt` |
| Switch | `app/.../assistant/PhoneTools.kt`, `SettingsScreen.kt` |
