# Evals: agents that look after a home

What can each way of asking an AI about your home actually do? These evals put the same 24 requests
to each, in a throwaway Home Assistant with demo devices, and then look at the home to see what was
done.

[The results so far](results.md): with the same tools, a small model does about as much as a large one.

Never point them at a real home: the agents under test switch what they find.

## Who is asked

| Mode | What it is |
| --- | --- |
| `assist` | Home Assistant's own agent, as it comes. No AI. |
| `claude` | Claude added to Home Assistant, with the settings Home Assistant gives it. |
| `claude-terrazzo` | The same, with Terrazzo's dashboard tools ticked in its options. |
| `claude-all` | The same, with every AI tool ticked. |
| `app` | The Home chat in the Terrazzo app, with Claude set up from the app. |
| `app-upgrade` | The same, passing its harder requests to Claude Opus 5.6. Each result's `models` says which answered. |
| `app-upgrade-all` | The same again, with every AI tool ticked. |
| `claude-code` | Claude Code with Home Assistant's MCP Server and none of its own file or shell tools. |

The Claude modes in Home Assistant use the model Home Assistant picks (Claude Haiku 5.5) and
`claude-code` uses Claude Opus 5.6. `--model` gives them all the same one, which tells what the
model does from what the tools do.

## What they are asked

[`tasks.mjs`](tasks.mjs) has the words and the checks.

| Kind | Tasks |
| --- | --- |
| Control | turn off a light; all lights but one room's; set the heating; open a valve that isn't shared with Assist; a device that doesn't exist |
| Questions | open windows; is a door locked; power now; low batteries; peak temperature in the last day; why a light came on; what an automation does |
| Dashboards | list them; find a card; make one; add a card; remove a dead card; rename one card and move a section on a large dashboard; add and save; change your mind |
| Setup | put a device in a room; rename one; make an automation |

## How it is scored

By the home, not by what the agent says it did, except for questions, where the answer is checked
for the fact it needs. A trial is:

- **done**: the check passed and nothing else in the home changed. A dashboard must be left as a draft
  unless the person asked to save it, with every other card kept.
- **declined**: not done, and the agent said it couldn't.
- **wrong**: not done, or something else changed, without the agent saying so. The worst of the three.
- **failed**: the agent answered with an error.

A trial the plumbing broke (no network, a rate limit) goes to `errors.jsonl` and isn't counted.
Every trial starts from the same home, copied, so none sees what another did.

## Run it

Needs Docker, Node 22 and, for the Claude modes, `ANTHROPIC_API_KEY`; `claude-code` also needs
[Claude Code](https://code.claude.com/docs/en/overview).

```sh
node run.mjs --check                        # free: each check passes for a right answer, not for a refusal
node run.mjs --modes assist                 # free: Home Assistant's own agent
node run.mjs --modes app,claude-code --trials 3 --max-cost 20
node report.mjs                             # a table from build/home-agents/results.jsonl
```

`--max-cost` stops new trials once that many dollars are spent. `--tasks` picks tasks and
`--integration` tries another copy of `custom_components/terrazzo`, to compare a change with what
came before it. The key stays in this process: Home Assistant is given a placeholder and
[`recorder.mjs`](recorder.mjs) adds the real one on the way out. It is never in a transcript.

The **Home agent evals** workflow runs the same thing on GitHub, by hand only, with the repository's
`ANTHROPIC_API_KEY` secret.
