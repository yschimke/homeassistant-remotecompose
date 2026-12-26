# Evals: an AI that draws a custom card

"Ask your AI" has the home's own AI write an *adapter* for a custom card Terrazzo can't draw
([how that works](../../docs/architecture/card-adapters.md)). These evals ask a real one, in a
throwaway Home Assistant with demo devices, and keep what it wrote.

| Card | Why this one |
| --- | --- |
| `house-plan` | [House Plan](https://github.com/Matysh/houseplan-card). Hard: its rooms and devices are in its integration, and its source is 9.6 MB. An adapter written by hand is there to compare with. |
| `battery-state` | [Battery State Card](https://github.com/maxwroc/battery-state-card). A list, coloured by level. |
| `bar` | [Bar Card](https://github.com/custom-cards/bar-card). Bars, coloured by limits in the card's configuration. |

[`cards.mjs`](cards.mjs) pins each card to one release by its hash.

Terrazzo knows House Plan already, and still asks the AI here: an adapter the home wrote is kept,
but the one that ships is what the home draws.

## Run it

Needs Docker, Java 21, Node 22 and `unzip`. Without `--check` it needs `ANTHROPIC_API_KEY` too, and
spends its credit.

```sh
./gradlew :design-server:installDist
node evals/card-adapters/run.mjs --check                          # free: a script plays the AI
node evals/card-adapters/run.mjs --cards bar --max-cost 0.5       # Haiku, what Home Assistant picks
node evals/card-adapters/run.mjs --models claude-haiku-5-5,claude-opus-5-6 --max-cost 5
```

A run stops once it has spent `--max-cost` dollars; the request under way is still paid for.

On GitHub, "Card adapter evals" does the same by hand, and `--check` runs on pull requests that
touch this.

## What comes out

In `build/card-adapters/<card>-<model>/`: `result.json` (done or not, why, the time and the cost),
`adapter.json` and `transcript.md`, what the AI looked at and in what order.

"Done" says only that the adapter draws something. Whether it draws the *right* thing is for a
person: look at a picture of it beside the real card, and check each reading. A first version of the
House Plan adapter looked right and showed the fridge's temperature as the kitchen's.
