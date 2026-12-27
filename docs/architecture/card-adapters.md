# Card adapters: drawing custom cards that have no converter

A dashboard can hold any `custom:*` card. One with no converter shows as a list of the entities its
config names, or as a "Not yet supported" placeholder. A **card adapter** lets a home draw such a
card without an app release.

![The placeholder, the design built from the adapter, and House Plan's own card, from the same test home](images/card-adapters/house-plan-comparison.png)

## The parts

| Part | What it does | Status |
| --- | --- | --- |
| Adapter | JSON that says how to draw one card type. Written once per type, and holds nothing of any home | Format and evaluator built (`ha-model`, `design/adapter`) |
| Builder | Ordinary code that combines an adapter with one card's config and its integration's data into a design | Runs in the Card Designs add-on; the integration asks it ([below](#building-one)) |
| Agent | Reads a card's source and writes its adapter | The home's own AI, run by the integration ([below](#having-one-written)). Tried with real models on three cards: [the evals](../../evals/card-adapters/README.md#what-we-found) |
| Approval | The person sees the design on the card and approves it before it is used | In the phone, desktop and web apps ([below](#approving-one)) |

One adapter ships with the add-on, written by hand: House Plan's `custom:houseplan-space-card`
(`card-designs/src/jvmMain/resources/card-adapters/`). For any other card an administrator can ask
the home's AI to write one, which that home keeps for itself.

## What an adapter can't do

Its author may be an agent that has read a stranger's source, so it is treated as untrusted:

- It is data. It has no URL, script, template or service call in it, and a field or expression the
  evaluator doesn't know refuses the whole adapter.
- `reads` may only name commands of the card's own `integration`, called `get`, `list`, `read` or
  `info`, with fixed parameters. The host must also check that this integration is the one that
  ships the card.
- It is never given a state or a reading. A shape names an entity, and the design binds that
  entity's slot (`light.s3.is_on`), so the values arrive from the home at playback.
- A tap opens the entity's details. It switches a `light` or a `switch` if the adapter asks for
  `"tap": "toggle"`; nothing else, so a lock, a garage door or a gate can only show its details.
- It always ends. `CardAdapter.Limits` caps the steps, list sizes, shapes, points and entities.

A design does hold what was drawn: the outline of the rooms, and the names of rooms and devices. It
holds no entity id. The list of entities behind the slots (`AdaptedCard.playbackCard`) and the
design both stay in the home.

## Having one written

Under a custom card that can't be drawn, the apps offer **Ask your AI** to an administrator whose
Home Assistant has an AI Task and the Card Designs add-on. They first say what it means: the AI reads
the card's code and the shape of its data, takes a few minutes, and spends the provider's credit.

![The offer, its explanation, the work under way and the design to approve, in the phone app](images/card-adapters/ask-your-ai.png)

`terrazzo/custom_cards/write` starts it, `writing` tells how it goes, and `forget` deletes what it
wrote (`card_writer_runs.py`). It is a Home Assistant AI Task, on the preferred AI Task entity, with
seven tools of its own and no others:

| Tool | What it gives |
| --- | --- |
| `search_source`, `read_source` | The card's JavaScript from this home's own files (`www`, HACS, or a custom integration), in pieces: House Plan's is 9.6 MB |
| `get_data_shape` | Runs a read command of the card's own integration and answers its shape |
| `edit_adapter`, `get_adapter` | Changes the adapter by path, and tells what each layer came to in the add-on's check |
| `finish`, `give_up` | End the work |

What the agent is given of the home is a **shape**: names and types, such as
`{"rooms": {"list of": {"name": "text", "area": "text: an area id"}}}`. A key appears only when the
card's own source has the word; any other is `<key>`. After an edit it also sees counts from the real
data: how many items a layer has, how many it drew, and how many entities of each domain it follows.
It never sees a value, a state, a name or an entity id.

It can't see the picture either, so the check also doubts what a person would notice at once: lines too
thick for the card, an entity or a colour that isn't one, the title drawn twice, the card's settings
the adapter never reads, and its own paths that found nothing. Without this, a real AI drew House Plan
as a black box and said it was done. One that keeps reading without drawing is told to draw, then
refused more source until it has.

The source is a stranger's text, so what it could make the agent do is limited to a bad picture:

- The agent has no tool that acts, sends or approves anything. An AI whose settings let it search the
  web or run code by itself is refused.
- A read command must be the card's own: a `get`, `list`, `read` or `info` command of a custom
  integration set up in the home, which the card's source names.
- The adapter is only data ([above](#what-an-adapter-cant-do)), and its design still needs each
  person's approval. The preview says to check it against the real card.

A run has 60 tool calls and 20 minutes. One that a reply limit cuts off is started again with what it
has written, up to four times in all. The adapter is kept in Home Assistant's storage
(`terrazzo.card_adapters`), one for each card type. One that ships with the add-on goes before it.
**Draw it again** in the preview replaces it, and an approved design stays until the new one is
approved.

One adapter serves every card of its type. If it can't draw another card of that type, that card
offers **Ask your AI** again, and the new adapter replaces the old one for both.

## Building one

An app sends `terrazzo/custom_cards/build` with the card's config (`dark` for the dark design,
`have` with the hash it already holds). The integration (`custom_card_builds.py`) then:

1. asks the add-on which card types it has an adapter for, and what each reads
   (`GET /api/custom-cards/adapters`, asked again after five minutes), else looks for one written in
   this home, which it sends along;
2. checks each read itself: a `get`, `list`, `read` or `info` command of the adapter's own
   integration, which must be set up in this home;
3. runs them as the person who asked, and lists the entities and devices they may see: names, areas,
   device classes and icons, never a state;
4. sends all that to the add-on (`POST /api/custom-cards/build`), which builds the design and keeps
   nothing;
5. answers the design, the card to play it as (`playback`: which entity each slot follows), what it
   leaves out, and a `design_id`. The last 16 designs are kept in memory, so the same card with the
   same data isn't built twice.

The `design_id` is `custom-card:` and the adapter's hash. Approving a design is choosing that id for
the card (`terrazzo/design_selections/set`), so moving a wall in House Plan updates an approved
design, while a changed adapter is a new design to approve.

The answer is `available: false` for a card with no adapter (`can_write` then says whether the home's
AI could write one), and without the add-on or with one that
is too old. A design that can't be built is an error that says why. Either way the card keeps what it
shows today. Only administrators can build, as only they can use the add-on.

The add-on's three routes (`check` is `build` for the agent: counts, and no design) exist only on a home's own design server (`TRUSTED_USER_HEADER`), never on
ha.coo.ee, so a card's config and its integration's data can't be sent there.

Measured on a throwaway Home Assistant 2026.12 with House Plan and 10 placed devices: 0.8 seconds
for the first design after the add-on starts, under 0.1 seconds for the next, 12 ms when unchanged.

## Approving one

The apps ask for a design of each custom card on screen that no converter draws, and again every
five minutes, as the home's own data may have changed (`CustomCards`, in `ha-client`). The card
looks as it always did, with "Terrazzo can draw this card" and **Preview** under it. The preview
shows the design with live values, says what it leaves out, and its taps do nothing. **Use this
design** records the approval in Home Assistant, for that person on all of their devices.

![The offer, the preview and the approved card, in the phone app](images/card-adapters/approval.png)

- An approved design is kept on the device, so it is drawn at the next start before Home Assistant
  answers. Signing out deletes it.
- When the adapter changes, the approved design stays and the new one is offered under it. A device
  that never had the approved one shows the plain card with the offer.
- To go back, long-press the card on the phone and choose "Stop using this card's design"; on the
  desktop and web, choose "Stop using this design" while customizing the dashboard.
- A design is played like a design server's: its document picks which of the card's own taps runs,
  and those come from the home (`playback`), so a design can't act on anything else.

Not covered: launcher widgets, the watch, the TV and iOS apps, and on the phone a custom card inside
a stack or grid card. Those keep what they show today.

## The format

```json
{
  "v": 1,
  "card": "custom:example-plan",
  "integration": "example",
  "reads": { "plan": { "command": "example/config/get" } },
  "let": { "rooms": { "get": "plan.rooms" } },
  "title": { "get": "card.title" },
  "bounds": { "flat": { "map": { "in": { "get": "rooms" }, "as": "r", "to": { "get": "r.outline" } } } },
  "margin": 0.1,
  "draw": [
    {
      "each": { "get": "rooms" }, "as": "room",
      "polygon": { "points": { "get": "room.outline" }, "fill": ["line", 0.4] }
    }
  ],
  "left_out": { "furniture": { "len": { "get": "plan.furniture" } } }
}
```

`bounds` gives the points that must fit; the card takes their proportions and scales to its width.
Lengths are in the card's own units. `source` may name where the adapter was read from, and
`left_out` counts what is not drawn, for the person who approves it.

A layer in `draw` has one shape, and may have `each` with `as`, its own `let`, and `when`. Inside
`each`, `index` is the item's place in the list, from 0:

| Shape | Fields |
| --- | --- |
| `polygon` | `points`, `fill`, `stroke`, `width` |
| `line` | `from`, `to`, `width`, `color`, `extend` (past its ends by half its width, to fill a corner) |
| `bar` | `from`, `to`, `width`, `entity`, `min`, `max` (0 and 100 without), `color`, `track`: as full as the entity's live number |
| `label` | `at`, `align` (`start`, `center`, `end`), `max_width`, `size` (`large` for a list's rows), `text`, `values` (up to three entities, each shown as its live state), `color` |
| `marker` | `at`, `icon`, `name`, `entity`, `shows_state`, `tap`, `on`, `off` |

A colour is `"#rrggbb"`, `"#rrggbbaa"`, a role of the card's theme (`surface`, `text`, `muted`,
`line`, `accent`, `active`, `alert`), a role with an opacity (`["line", 0.4]`), or by an entity's
state, `["when_on", <entity>, <on>, <off>]`, or its number,
`["below", <entity>, <number>, <below it>, <otherwise>]`, with at most 16 of these in one colour.

An expression is a literal, a list of expressions, or an object with one of these. One that lacks
what it needs gives null, and a shape without its place is not drawn.

| Expression | Gives |
| --- | --- |
| `{"get": "room.poly.0"}` | A value by path, from `card`, a read, a `let` or an item |
| `{"at": [e, key, …]}` | A field or item whose key is itself computed |
| `first`, `if`, `and`, `or`, `not`, `eq`, `lt`, `in` | Choices |
| `add`, `sub`, `mul`, `div`, `min`, `max`, `cos`, `sin` (degrees) | Numbers |
| `concat`, `{"after": [text, prefix]}` | Text; `after` is null without the prefix |
| `{"match": {"text": e, "cases": [[["lamp", "bulb"], e], …]}}` | The first case with a word in the text, ignoring case |
| `map` (`in`, `as`, `to`), `filter` and `find` (`where`), `index` (`by`) | Lists; `index` is a list by a key |
| `len`, `flat`, `entries`, `box` | A length, a list one level flatter, an object as `key` and `value`, the rectangle around points (`x y w h cx cy`) |
| `{"entities": {"device": e, "area": e, "domains": […], "device_class": e}}` | The home's matching entity ids, by the order of `domains`, diagnostic ones last |
| `{"entity": [id, field]}`, `{"device": [id, field]}` | `domain`, `device_class`, `name`, `icon`, `device`, `area`, `category`; `name`, `model`, `area` |

## House Plan

House Plan keeps rooms, walls and device positions in its integration, not in the card's config,
so it is the hard case. The adapter draws one floor: rooms, walls, columns, doors and windows (red
while their contact is open), room names, temperature and humidity, and every device with a saved
place, coloured by its state.

![Both floors of House Plan's own demo home](images/card-adapters/house-plan-demo-home.png)

What differs from House Plan's own card:

- A device House Plan places by itself, because nobody has moved it, is not drawn. One that has a
  marker is counted in `left_out`; one House Plan found by itself is not counted.
- A room with several thermometers shows no temperature, where House Plan shows their average. Only
  the sensors House Plan would count are used, so a fridge's thermometer isn't the kitchen's.
- Doors are gaps in the wall, not swinging leaves. Furniture, stairs, light strips, 3D, background
  pictures, light glow, vacuum trails, alerts and zoom are left out.
- Icon rules a person changed in House Plan's settings are not used, only its built-in ones.

A dense floor is hard to tap on a phone: marker size follows the distance between devices, down to
16 dp, and a tap target covers no more than the gap to its neighbour, below the usual 48 dp.

### Size and speed

One floor with 20, 60 and 150 lights at phone width, on a cloud machine's JVM with software
drawing. A phone was not measured.

| Devices | Design | First frame | Redraw after a light changes (median) |
| --- | --- | --- | --- |
| 20 | 27 kB | 46–51 ms | 7–8 ms |
| 60 | 70 kB | 96–139 ms | 10–11 ms |
| 150 | 165 kB | 265 ms | 16 ms |

A card that follows more than 200 entities is refused, and keeps its fallback.

## A simple card

[Battery State Card](https://github.com/maxwroc/battery-state-card) lists batteries from its config
alone. An adapter for it was written by hand through the agent's own tools, to see that they and the
format are enough: rows with a name, the live value, and a bar that turns yellow and red as it
empties.

![Its entities as Terrazzo listed them, and the design](images/card-adapters/battery-state-card.png)

Left out: sorting by level, as an adapter is never told a value, and groups that fold.

## Checking an adapter

`CardAdapterTest` covers the format, and `HousePlanAdapterTest` the House Plan adapter on a small
made-up home. `HOUSE_PLAN_RENDERS=<dir> ./gradlew :card-designs:jvmTest --tests
'*HousePlanAdapterTest*'` also writes its pictures.

It was also tried on 26 December 2026 on a throwaway Home Assistant 2026.12 with House Plan 2.2.1
installed, using the answers of its real commands: the picture at the top. After a light was
switched there, the same design showed its new state.
