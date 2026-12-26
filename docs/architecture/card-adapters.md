# Card adapters: drawing custom cards that have no converter

A dashboard can hold any `custom:*` card. One with no converter shows as a list of the entities its
config names, or as a "Not yet supported" placeholder. A **card adapter** lets a home draw such a
card without an app release.

![The placeholder, the design built from the adapter, and House Plan's own card, from the same test home](images/card-adapters/house-plan-comparison.png)

## The parts

| Part | What it does | Status |
| --- | --- | --- |
| Adapter | JSON that says how to draw one card type. Written once per type, and holds nothing of any home | Format and evaluator built (`ha-model`, `design/adapter`) |
| Builder | Ordinary code that combines an adapter with one card's config and its integration's data into a design | `AdaptedCardDesigner` builds one; running it in the Card Designs add-on is not built |
| Agent | Reads a card's source and writes its adapter | Not built |
| Approval | The person sees a draft and approves it before it is used | Not built |

Only one adapter exists, written by hand: House Plan's `custom:houseplan-space-card`
(`card-designs/src/jvmMain/resources/card-adapters/`). Nothing in an app or the add-on uses it yet.

## What an adapter can't do

Its author will be an agent that has read a stranger's source, so it is treated as untrusted:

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

A layer in `draw` has one shape, and may have `each` with `as`, its own `let`, and `when`:

| Shape | Fields |
| --- | --- |
| `polygon` | `points`, `fill`, `stroke`, `width` |
| `line` | `from`, `to`, `width`, `color`, `extend` (past its ends by half its width, to fill a corner) |
| `label` | `at`, `max_width`, `text`, `values` (up to three entities, each shown as its live state), `color` |
| `marker` | `at`, `icon`, `name`, `entity`, `shows_state`, `tap`, `on`, `off` |

A colour is `"#rrggbb"`, `"#rrggbbaa"`, a role of the card's theme (`surface`, `text`, `muted`,
`line`, `accent`, `active`, `alert`), a role with an opacity (`["line", 0.4]`), or by an entity's
state: `["when_on", <entity>, <on>, <off>]`, at most 16 states deep or wide in one colour.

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

## Checking an adapter

`CardAdapterTest` covers the format, and `HousePlanAdapterTest` the House Plan adapter on a small
made-up home. `HOUSE_PLAN_RENDERS=<dir> ./gradlew :card-designs:jvmTest --tests
'*HousePlanAdapterTest*'` also writes its pictures.

It was also tried on 26 December 2026 on a throwaway Home Assistant 2026.12 with House Plan 2.2.1
installed, using the answers of its real commands: the picture at the top. After a light was
switched there, the same design showed its new state.
