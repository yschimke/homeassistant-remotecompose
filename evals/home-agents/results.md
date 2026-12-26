# How well Home Assistant's agents do everyday jobs

26 December 2026. Home Assistant 2026.12, 24 tasks: switching devices, questions about the home, editing dashboards, and settings. Every try starts from a fresh copy of the same made-up home, and the home is checked afterwards rather than the reply taken at its word.

The [README](README.md) says what is asked, how it is scored and how to run it yourself.

## Results

Tasks done of 24. Runs with three tries show the average.

| Agent | Model | Tries | Done | Cost per request | Typical time |
| --- | --- | --- | --- | --- | --- |
| Home Assistant's own agent, no AI | none | 1 | 3 | free | 1 s |
| Claude, as Home Assistant adds it | Haiku 5.5 | 1 | 5 | $0.0003 | 2 s |
| Terrazzo's chat, at first | Haiku 5.5 | 1 | 11 | $0.001 | 4 s |
| Terrazzo's chat, better guided | Haiku 5.5 | 3 | 17 | $0.001 | 3 s |
| **Terrazzo's chat, with its own history and automation tools** | Haiku 5.5 | 3 | **19.7** | $0.001 | 3 s |
| Terrazzo's chat, before those tools | Sonnet 5.6 | 1 | 18 | $0.018 | 5 s |
| Terrazzo's chat, before those tools | Opus 5.6 | 1 | 19 | $0.041 | 4 s |
| **Terrazzo's chat with every AI tool on** | Haiku 5.5 | 3 | **22.7** | $0.002 | 4 s |
| Terrazzo's chat's agent with every AI tool on | Sonnet 5.6 | 1 | 23 | $0.029 | 5 s |
| Terrazzo's chat's agent with every AI tool on | Opus 5.6 | 1 | 23 | $0.058 | 6 s |
| Claude Code with Home Assistant's MCP Server | Haiku 5.5 | 3 | 22 | $0.003 | 6 s |
| Claude Code with Home Assistant's MCP Server | Opus 5.6 | 1 | 22 | $0.085 | 10 s |

## What it shows

- **Tools matter more than the model.** With the same tools, Haiku does about as many tasks as Sonnet or Opus, for a small part of the cost.
- **Terrazzo's chat does the dashboard tasks** on Haiku: 53 of the latest 54 tries, with and without the extra tools. In the other one it moved the wrong section and said it had moved the right one. Terrazzo now tells it which section it moved, and the same task then passed 10 tries of 10.
- **What it misses without the extra tools** is renaming a device, moving it to a room, and opening a valve that isn't shared with Assist. Past values, why something happened and what an automation does used to be on this list; its own tools now answer them, 9 tries of 9.
- **No agent can create an automation.** Home Assistant has no tool for it.

## What to keep in mind

- One try is a rough number. A task or two either way is chance.
- "Every AI tool on" for Sonnet and Opus was measured in Home Assistant's own chat, not Terrazzo's.
- The question about the greenhouse's past temperature was unfair until the three rows with three tries in Terrazzo's chat: the test home had no hourly history. It could move other rows by one task.
- Two replies were right but worded in a way the checker missed; they are counted as done for Opus.
- Haiku can pass a hard request to Opus. It never did in the 144 tries where it could, so they don't show whether that helps.
- Claude only. OpenAI and Gemini were not measured.
