# Wall display API

A small HTTP API in the Terrazzo integration for wall displays that can play RemoteCompose but
shouldn't parse Lovelace or Home Assistant's state objects: an ESPHome panel (ESP32-S3/P4 with an
RC player), an e-paper frame, a kiosk tablet. [`terminal-client/`](../../terminal-client) plays it in a
terminal. It's served by Home Assistant itself, under
`/api/terrazzo/wall/v1/`, so it works wherever the integration is installed from the Marketplace
(formerly HACS). Rendering happens in the card design add-on, which already turns a card and its
states into a design (`.rc`) and its named values.

Code: [`wall.py`](../../custom_components/terrazzo/wall.py) (views and the live value hub),
[`wall_api.py`](../../custom_components/terrazzo/wall_api.py) (rules, no HA imports, tested by
[`wall_api_test.py`](../../home-assistant/test/wall_api_test.py)).

## What the device does

```
GET  /dashboards                          once: pick one (or use the `default`)
GET  /dashboards/{d}                      the grid; again when `etag` changes
GET  /values/{d}?cards=…&wait=0           every card's design sha + every value
GET  /blobs/{sha}.rc                      each design it doesn't have cached: immutable
GET  /fonts/fonts.json                     the named faces; each by hash, immutable
loop:
  GET /values/{d}?cards=…&since={cursor}  long poll: only what changed
  GET /pictures/{d}/{card}/{slot}?w=&h=   when a `<slot>.picture_url` changes
on tap:
  POST /actions/{d}/{card}                {"action": "<the `ha` host action's string>"}
on a finger held down:
  POST /details/{d}/{card}                {"action": "<the same>", "x":, "y":, "width":}
```

The device never sees a Lovelace card config, an entity's attributes, a formatter or a service
name. It sees boxes on a grid, opaque design hashes, `name → value` maps it pushes straight into
the player's named slots, and taps it posts back verbatim.

## Auth: a Home Assistant token in a header

Every endpoint is a normal Home Assistant API view, so auth is just

```
Authorization: Bearer <long-lived access token>
```

Make the token under the HA user's profile (**Security → Long-lived access tokens**). A dedicated
non-admin user per display is best: the display sees the dashboards that user may see (admin-only
dashboards are hidden), its taps run as that user (the logbook shows who), and revoking the token
cuts off the one device. Values only ever carry entities the user may read: an
entity outside the user's read permissions is resolved as missing, so the card shows it
unavailable, and each user's values are kept apart. No OAuth flow, refresh tokens or websocket handshake on the device.

The integration passes the same token on to the design add-on, which checks it with Core before it
answers (its nginx `auth_request`), so the integration keeps no credentials of its own. The token
never goes to ha.coo.ee ([below](#what-hacooee-is-sent)).

## Endpoints

All JSON responses are `Cache-Control: no-store` unless noted. Errors are
`{"message": "…"}` with 404 (no such dashboard/card), 422 (a strategy dashboard that has no
saved cards; take control of it first), 502 (the design server failed) or 503 (no design server, with the reason).

### `GET /dashboards`

```json
{"dashboards": [
  {"url_path": "wall-panel", "title": "Wall panel", "icon": null, "mode": "yaml",
   "default": true, "layout": "/api/terrazzo/wall/v1/dashboards/wall-panel"},
  {"url_path": "lovelace", "title": "Overview", "mode": "storage", "default": false, …}
]}
```

`default` is the integration's chosen dashboard (`terrazzo: dashboard:`), else Overview. Overview
is always `lovelace`.

### `GET /dashboards/{url_path}`: the grid

A simpler shape than Lovelace's: every view becomes sections of cards placed on HA's own 12-column
sections grid (row 56 px, gap 8 px), each with an id and a box. The device lays boxes out; it
doesn't need to know what a `grid_options` or a `vertical-stack` is.

```json
{
  "dashboard": "wall-panel", "title": "Wall panel", "etag": "3f1c0a…",
  "grid": {"columns": 12, "row_height": 56, "gap": 8},
  "values": "/api/terrazzo/wall/v1/values/wall-panel",
  "actions": "/api/terrazzo/wall/v1/actions/wall-panel",
  "views": [{
    "index": 0, "path": "home", "title": "Home", "icon": null,
    "type": "sections", "max_columns": 4,
    "sections": [{
      "title": "Kitchen", "column_span": 1,
      "cards": [
        {"id": "v0.s0.c1", "type": "tile", "x": 0, "y": 0, "w": 6, "h": 1, "auto_height": false,
         "entities": ["light.kitchen"],
         "card": "/api/terrazzo/wall/v1/cards/wall-panel/v0.s0.c1"}
      ]
    }]
  }]
}
```

- **Ids** are positions: `v<view>.s<section>.c<card>`, or `v<view>.c<card>` for a masonry or
  panel view. They are stable while the dashboard isn't edited; `etag` (also the `ETag` header,
  so `If-None-Match` gets a 304) changes when it is, and the device fetches the layout again.
- **Boxes** follow the sections view: `grid_options.columns`/`rows` when set, else HA's default
  for the card type (tile 6×1, button 3×2, heading 12×1, …), shelf-packed left to right. A card
  with no fixed height gets an estimate and `auto_height: true`: the document's own height wins.
  A masonry view stacks its cards full width; a panel view has its first card only.
- **`entities`** is informational (a device can show "unavailable" without its document); the
  values below already carry everything the document reads.
- A stack or grid card is one card: the design server draws its children in one document.

### `GET /values/{url_path}?cards=&since=&wait=`: designs and live values

One endpoint does both the initial load and the updates, for many cards at once:

| query | |
|---|---|
| `cards` | Comma-separated card ids; empty for every card on the dashboard. A device on one view passes that view's. |
| `since` | The `cursor` from the last answer; empty the first time. |
| `wait` | Seconds to hold the request when nothing changed (default 25, max 55, 0 answers at once). |
| `style`, `dark`, `palette` | The look: an `HaUberTheme` id (`classic` default), `dark=1`, a `ThemeStyle` palette. |
| `screens` | A view's index, instead of `cards`: that view a screen at a time (needs `width` and `height`). The answer then carries `screens`, the view's screen ids in order, whenever they changed after `since`. |
| `picture_max` | With `width` and `height`: the most of that screen one picture may take, in percent. A `picture-entity` card that would take more (at 16:9, the width it's drawn at) is drawn in a grid of as many columns as it takes to fit, so it's narrower and other cards fit with it. Its slots, and so `/actions` and `/pictures`, are unchanged. Without it, no picture is capped. |
| `panel`, `panel_since` | A [panel Home Assistant knows](#panels-home-assistant-knows): its id, and the `cursor` of what it was last told. The poll also ends when there is something for it, and the answer then has `panel`. |
| `home` | The panel's home dashboard (a `url_path`): the settings dashboard marks it. Other dashboards ignore it. |
| `card_background` | With a small player: the colour behind each card, as `rrggbb`. Only the `home-assistant` style takes it; every other keeps its own. |
| `layout` | How cards share a screen: `compact` (as without it) or `rich`, which fills screens with large cards. What the dashboard says of itself goes first: see [the rich layout](#the-rich-layout). Needs `width` and `height`. |
| `density`, `font_scale`, `width`, `height` | A small player's display (either alone is enough; the other is 1). Each design is then made for it on the design server (`PlayerFolding`): sizes written as numbers instead of expressions over the player's density and font size, `CoreText` as `TextLayout`, values the device won't push frozen, so a player that can't evaluate those (an ESP32 panel's rccore) draws it. Served under its own sha. `width` and `height` (dp, both or neither) also make each design's canvas the whole screen, for a device that shows one card at a time. With a `width`, a card whose layout depends on its width (a `grid`'s columns, a card's width tiers) is laid out for that width when its design is made, rather than by a size gate the player evaluates as it plays: the same picture, with fewer layout passes on a microcontroller. An ESPHome panel whose player lays out in dp sends `density=1&font_scale=1` and its screen's size in dp. |
| `profile` | What the small player can play, by a name the design server knows: `kobento-mcu` (the default: AndroidX's operations, without variables in float fields such as paddings and without `TextLayout` colours by id), `androidx`, `widgets-v6`, `widgets-v7`, `wear-widgets`. The design server adapts each design to it with rc-players' `adaptTo`. Anything that isn't such a name is ignored. A resolve request may also give `{"base": …, "without": ["op:CORE_TEXT", "feature:variable-float-fields"]}`. |

```json
{
  "cursor": "1762500000000-42",
  "etag": "3f1c0a…",
  "reset": false,
  "cards": {
    "v0.s0.c1": {"design": "9b2e…", "rc": "/api/terrazzo/wall/v1/blobs/9b2e….rc", "exact": true,
                 "values": {"light.s0.is_on": true, "light.s0.state": "On", "light.s0.name": "Kitchen"}},
    "v0.s0.c2": {"values": {"sensor.s0.state": "21.5 °C", "sensor.s0.numeric_state": 21.5}},
    "v0.s0.c3": {"error": "No design draws this custom:foo card yet."},
    "v0.s0.c4": {"hidden": true}
  }
}
```

- A **`conditional`** card is drawn as its inner card while its conditions hold (the same
  `state` / `state_not` / `numeric_state` / `and` / `or` / `not` the app evaluates; a condition
  only Home Assistant can evaluate is an `error`). The entities its conditions read re-resolve it.
  While they don't hold it answers `{"hidden": true}`: the device draws nothing for it (and skips
  it when cycling cards). When they hold again it comes whole, as a new design does.
- A card's **`visibility`**, and that of the section or Remote Compose card it is in, hides it the
  same way: `{"hidden": true}`, and left out of a screen or stack. It also reads `user` conditions,
  against the user whose token the device holds. A condition the server can't check (`screen`, `time`)
  hides nothing. The layout still lists the card.
- **Screens** (`screens=<view>`): the view's cards, in layout order, packed into screens of the
  player's `height` (grid rows of 56 dp and 8 dp gaps) and at most `SCREEN_ENTITIES` (12) entities, each drawn as one `vertical-stack` of
  its shelves (cards side by side on one row, as a `horizontal-stack`). A player that gives its
  `width` too gets screens that don't overlap, filled by how tall the cards are drawn, as the next
  item says, also when they are one column. For any other, screens overlap: each
  starts about 80% of a screen below the last (`SCROLL_STEP`), at a row of cards, so the last rows of
  one are the first of the next and paging reads as one continuous view; where the rows fall so a
  step would be under half a screen (a tall card), the next screen starts after this one. A heading
  never ends a screen with more to come. A screen id names its run of the view's cards, `v<view>.p<first>-<last>`,
  and is a card id everywhere else (`/cards`, `/actions`, `/pictures`). When a screen's stack has
  no design, the hub sets apart its cards that don't draw in a stack, and packs the view again (a card's own
  `*_action` settings are left out of what it asks a design for, as taps read them from the card):
  each such card is a screen of its own (`v0.p3-3`, drawn as that card), and the cards around it
  fill whole screens before and after it. A card with no design even alone is left out, and the
  view packed again without it: the screen runs on over it, and its id names it,
  `v<view>.p<first>-<last>x<index>…` (`v0.p2-7x5` is cards 2 to 7 but 5), so `/actions` and
  `/pictures` read the same stack the design was made from. A card left out is asked for again every
  five minutes, and at once when a device it could name changes, and comes back when it has a
  design. A screen of headings alone is dropped. So a page is never an
  `error` for a card no design draws, nor a thin run left over from a split.
- **Low screens.** A thermostat, humidifier or light is about 276 dp tall, with − and + under its
  dial. On a lower screen where the card is at least 340 dp wide, the design server is sent
  `controls: beside` with the card, and draws them beside the dial, which makes it about 230 dp
  tall. A panel drawn at twice the size, 400 × 240 dp on 800 × 480 pixels, needs that.
- **Names.** Some card styles set a tile's state at the end of its row (Expressive, Braun). Where that leaves
  too little room for a name, by its length, the design server is sent `state_position: below` with each
  tile of the screen as narrow, and draws the state under the name, hardly taller (`readable_names`).
- **Section columns.** A sections view on a screen wide enough stands its sections side by side,
  in as many columns as Home Assistant gives it: as many 320 dp columns (`SECTION_MIN_WIDTH`, with
  32 dp gaps) as fit the player's `width`, at most the view's `max_columns`. An 800 × 480 panel
  (776 dp left of its scroll bar) has two, so a section of half-width tiles shows four across the
  screen. Each section goes, whole and in order, into the first column with room for it, and
  otherwise starts the next screen, so these screens don't overlap. One taller than the screen is
  cut between its rows of cards, and runs on from column to column. One with a `column_span` above 1
  goes across the screen, below what is there. Room is counted by how tall the cards are drawn
  (`drawn_height`: measured from the designs for the common cards, a text's from its length, and
  the grid's rows for the others; a `font_scale` above 1 makes only their lines of text taller), and a screen has at most `SCREEN_ENTITIES` entities a column. A
  screen is a `horizontal-stack` of its columns, each the stack of its shelves, and a column with
  nothing on it holds an empty heading, so the others keep their width. A card set apart has a
  screen after those of its section, and the others keep their columns. Their ids end in
  `c<columns>`, then `b<index>k<column>` for each card from which on they are in another column, and
  `w<index>` where they go across: `v0.p0-8c2b0k0b5k1` has cards 0 to 4 on the left and 5 to 8 on
  the right. Without a `width`, or with room for one column, sections stack as before, but for
  a screen with room for two cards side by side: see [which cards share a screen](#which-cards-share-a-screen).
  A section spanning k of those columns holds its full-width cards k to a row (headings still
  across, narrower cards as they are): a wide section's picture beside its tiles, rather than each
  across a screen that has fewer columns than the dashboard was made for.
- A card hidden by its conditions takes no room: the screens are packed again when one hides or
  shows, and `screens` comes with the change. A screen that comes back to the list comes whole,
  as a device keeps nothing of one that left it. An entities card too long for a screen goes on beside
  itself and on the screens after, in parts (`v0.p1-2c2r7s1` is part 1 of card 2, 7 rows a column,
  under heading 1), so no row is lost.
- A view's header card is its first section, across the view.
- A history graph's readings come from the recorder: 48, evenly spaced over its hours, read at most
  every five minutes, with the state now as the last. The design server gets them as `history`, by
  entity. Two graphs of one entity on a screen draw the longer window's.
- For a small player (`width`/`height`) each card is simplified to what its template draws: a
  heading without its icon or badges, markdown without inline emphasis or links, and with a
  picture's words for the picture; a tile without its `features`, a list's rows without
  `secondary_info`. A tile's `state_content`, rows of any domain, buttons without an entity, and
  another entity's picture (`camera_image`) are drawn. An
  entity that doesn't exist, or that the user can't read, is sent as `unavailable`, so its card
  keeps its exact design, with that slot unavailable.
- Every value is the home's own. A card the design server can only match with a library design's
  example values (a custom card it has no converter for) answers an `error`, and a panel's screens
  leave it out and name it in `left_out`.
- A Bambu Lab card (`custom:ha-bambulab-*`: print status, print control, skip object, AMS, spool)
  names its printer, AMS or spool by device. The device registry says which entities are that
  device's, as in the apps (`resolveBambuPrinter`), and the card is resolved, and again when one of
  them changes, with the ones its design reads. It never shows another printer than the one it
  names: with several printers and no telling which, or one the user may not read, it has no
  design. Its buttons press that printer's. Two that draw the same of a printer (two print status
  cards, or an AMS and a spool card) can't share a document, whose values are named alike, so each
  has a screen of its own; a stack that holds both answers an `error`.
- A markdown card's template is rendered by Home Assistant (`helpers.template`), with the `config`
  and `user` its own card gives it, and the text is sent. What the template read is watched, so a
  change renders it again; one that reads the time, or every state there is, is rendered again on
  the first poll after a minute.
- A card whose **design** is new to the cursor (first poll, or its shape changed: an entity went
  unavailable, a light gained brightness) comes whole: `design`, `rc`, every value.
- Otherwise only **values that changed** after `since`. The names are the document's own named
  slots (`<domain>.s<N>.<field>`, plus converter bindings like a gauge's range). A document declares each in RemoteCompose's
  user domain, so the device pushes `light.s0.state` as `USER:light.s0.state` (a shared `HA:`
  value keeps its own domain). Types are JSON's: `true`/`false` booleans, integers
  without a point, floats with one, strings; `null` is a number with no JSON form (an
  unavailable reading, NaN).
- A design may also read the values every home shares, `HA:sun.sun.*` (elevation, azimuth, the
  sun's times as minutes of the local day). Only a card whose document declares one carries them.
  Each resolve sends `sun.sun`'s state (when the user may read it) and Home Assistant's
  `time_zone` beside the card's own, so they are this home's sun, not the daytime stubs a design
  reads without the data; a change to `sun.sun` re-resolves only the cards that read it.
- `<slot>.picture_url` is where to fetch a slot's picture (see [pictures](#get-picturesurl_pathcard_idslotwhfitformat)).
- **`reset: true`** means the cursor is from before a restart or a dashboard edit: the answer is
  full again, and if `etag` differs from the layout the device holds, it fetches the layout.
- The poll answers as soon as anything it asked about changes. A burst of state changes (a scene)
  is settled for 150 ms and answered once.

### `GET /blobs/{sha256}.rc`

The design's RemoteCompose bytes, `Cache-Control: private, max-age=31536000, immutable`. Designs
are content-addressed and shared between cards of the same shape (light tiles in one look share
one), so a device keeps a small flash cache by sha and almost never downloads after its first
boot. `If-None-Match: "<sha>"` gets a 304.

### `GET /cards/{url_path}/{card_id}`

One card resolved now, for debugging or a single-card device (a button, a badge):

```json
{"id": "v0.s0.c1", "type": "tile", "entities": ["light.kitchen"], "design": "9b2e…",
 "rc": "/api/terrazzo/wall/v1/blobs/9b2e….rc", "exact": true,
 "values": {…}, "tap": {"kind": "Toggle", "entity_id": "light.kitchen"}}
```

### `POST /actions/{url_path}/{card_id}`

A template's tap is a `HostNamedAction` named `ha` whose value is an `HaAction` JSON string. The
device doesn't parse it; it posts it back:

```json
{"action": "{\"type\":\"ee.schimke.ha.rc.components.HaAction.Toggle\",\"entityId\":\"light.s0\"}"}
```

or an empty body for a tap on the card itself. The server runs the card's own action, as the app
and the embed do (`CardTemplatePlayback.resolveTap`): the template only picks a slot; that slot's
`tap_action` from the card config runs, or HA's default for its real entity (toggle for lights,
switches, locks, …; more-info otherwise). A template can never choose the service or its data.

Some cards have controls of their own besides the tap: a thermostat's and a humidifier's + and −, a
light's brightness steps and power, a media player's buttons. A design is made once, for a made-up
entity (a thermostat set to 20), so its + always sends "set 20.5". The server takes from that only
which control it is (`CONTROLS` in `wall_api.py`), and steps the entity's set point as it is now, by
its own step and within its own range. The answer is the call it made:

```json
{"ran": "climate.set_temperature", "action": {"kind": "CallService", "domain": "climate",
 "service": "set_temperature", "data": {"temperature": 22.5}, "target": null, "entity_id": "climate.hall"}}
```

A set point's answer doesn't wait for the service, since a thermostat behind a cloud takes seconds
(`wall_pending.py`, as the app's `PendingSetPoints`). `/values` has the new target at once, on every
panel, and the next tap steps on from it. The service is called once, with the last target, when
nobody has pressed for a second. The target goes back to what Home Assistant reports when the service
fails, or after 30 seconds without a report of it. Every other action is answered when it has run.

```json
{"ran": "homeassistant.toggle", "action": {"kind": "Toggle", "entity_id": "light.kitchen"}}
{"ran": null, "action": {"kind": "Navigate", "path": "/wall-panel/lights"}}
```

`ran: null` is an action the device handles itself, from the card's config: `MoreInfo` (its
`dashboard`, when it has one, is the [details dashboard](#the-details-dashboards) to show),
`Navigate` (go to the view, or to another dashboard, that the path names), `Url`. 403 is a service
the user may not call.

A tap runs at once by default, whatever the config's `confirmation:` says. A device that can put a
question on its screen opts in with `"ask": true` in the body. An action with a confirmation for
this user then runs nothing and answers with the question:

```json
{"ran": null, "action": {"kind": "Toggle", "entity_id": "cover.garage",
 "confirmation": {"text": "Open the garage door?"}}}
```

On a yes the device posts the same body again without `ask`. `GET /cards`' `tap` carries the
question too, so a device can ask before its first post. Users the config lists under `exemptions`
never see one. For an action the device handles itself, asking is up to the device. The state change it causes reaches the device through its poll.

### `POST /details/{url_path}/{card_id}`

For a device that opens a card's details when a finger is held on it. It never runs anything:

```json
{"action": "<the `ha` host action's string there, or left out>", "x": 212, "y": 40, "width": 400, "font_scale": 1}
```

`x` and `y` are where on the card's document the finger is, and `width` is the document's, all in
dp. `font_scale` is the one its design was asked for with, or left out for 1. The entity is the one whose slot the action names. Without an action, as on a thermostat's dial
or a graph, it is the one drawn there. That is as near as the server's own packing knows, so it can
be wrong close to a card's edge.

```json
{"dashboard": "terrazzo-details.light.kitchen"}
```

`null` means that nothing there has details. It isn't a flag on `/actions` because an older
integration would ignore the flag and run the tap. Here it answers 404 without a `message`.

## Panels Home Assistant knows

A device can be one that Home Assistant knows, sets up and controls. Code:
[`wall_panels.py`](../../custom_components/terrazzo/wall_panels.py), with its rules in
[`wall_panel_rules.py`](../../custom_components/terrazzo/wall_panel_rules.py).

### `POST /panels/{id}`

The panel says who it is and what it shows: as it starts, before all else, and again each time what it
shows has changed for 0.3 s. The first one registers it. `{id}` is its own and always the same: 4 to
40 small letters, digits and dashes.

```json
{"since": "3.1798797419000", "name": "Kitchen wall", "model": "ESP32-S3-Touch-LCD-7", "version": "fed1a3042",
 "width": 800, "height": 480, "scale": 1.5, "font_scale": 1.33333,
 "style": "ikea", "dark": true, "keeps_bar": false,
 "dashboard": "wall-panel", "view": 0, "view_title": "Home", "screen": "v0.p0-5",
 "picked": {"style": "ikea"}}
```

`picked` is what was changed on the panel itself since the last report. It is kept with the settings.
The answer is `{"panel": …}`, with what the panel is told after the cursor `since`:

```json
{"cursor": "4.1798797419001", "watch": 0,
 "settings": {"name": null, "style": "braun", "dark": null, "keeps_bar": null, "start": null, "scale": 2, "font_scale": null, "layout": null},
 "commands": [{"id": 1798797419001, "kind": "show", "dashboard": "wall-panel", "view": "door", "seconds": 30}]}
```

- **`/values` carries the same** as `panel`, when there is something after `panel_since`. So a panel
  holds no second connection, and hears of a command at once. `"panel": null` is one that isn't known:
  it was deleted, or registered by another user. It registers again.
- **`settings`** come whole, and only when they changed. `null` is as the panel has it itself.
- **`show`** goes to a dashboard, or one of its views by path or number. With `seconds`, the panel goes
  back to where it was once it hasn't been touched for so long. Without, it stays. A command a panel
  doesn't know is left. One it didn't ask for within a minute is dropped, and so is what was for it
  before it started.
- **`watch`** is for how many seconds somebody looks at its screen from elsewhere.
- **A panel belongs to the user** whose token registered it. Another user's request can't be it while it
  is connected. It is when it holds a poll, or asked for something in the last minute.
- **Any other answer than 200** means no reports: an integration from before this has a 404, and the
  public demo refuses every `POST`. The panel works without, and tries again when Home Assistant was
  away. A home has at most 50 panels.

### `POST /panels/{id}/frame`: what is on the glass

While `watch` in an answer is above 0, somebody watches the panel in the app, and the panel posts the
pixels it has on its screen: all of them first, some rows at a time, then only the rows that changed. So the app shows
exactly what hangs on the wall, and follows a finger on it. The body is
[`terrazzo-wall-frames`](../../wall-panel-rs/crates/terrazzo-wall-frames)'s: `ROWS`, the width and
height (u16), the frame's number and the one it changes, or 0 for the first of a whole screen (u32), the finger's x and y
(u16, 65535 for none), how many spans of rows there are (u16), each span's first row and count (u16), and
then those rows as runs of RGB565 in zlib's format. All numbers are little-endian. The answer is
`{"watch": 60}`, in seconds: at 0 the panel stops. 409 is for a frame that changes one Home Assistant
doesn't have: send the whole screen again.

The last screen is in memory while someone watches, and then gone.

### Its device in Home Assistant

A panel is a device there, with entities for what it shows and is set to: its dashboard, view and page,
card style, dark mode, sizes, compact or rich cards, and the navigation bar. `sensor.…_page` says `1 of 5`,
the pages being those the panel turns through. The app says the same beside the picture (`page` and `pages` in `now`).

`camera.…_screen` is the panel's screen ([`camera.py`](../../custom_components/terrazzo/camera.py)). Home
Assistant asks for its picture when somebody opens it, and only then does the panel send its screen, until 15 seconds
after the last request. A panel that doesn't send within 8 seconds has no picture. Anyone who may read the
camera sees what hangs on the wall, unlike in the app, where that takes an administrator.

### A panel's own dashboard

An administrator manages panels in the Terrazzo app, over Home Assistant's websocket
([`wall_manage.py`](../../custom_components/terrazzo/wall_manage.py)):

| Command | What it does |
|---|---|
| `terrazzo/wall_panels/subscribe` | every panel, its settings and what it shows, as they change |
| `terrazzo/wall_panels/content` | the dashboards, views and cards a panel's user may see |
| `terrazzo/wall_panels/update` | changes settings: `scale`, `font_scale`, `layout` (`compact` or `rich`), `pages`, `hidden` and those above; `null` gives one back to the panel |
| `terrazzo/wall_panels/watch` | the panel's screen as PNGs of the rows that changed, and its finger |

`pages` are the views a panel turns through, in order and from any dashboards, and `hidden` are the cards
it leaves out. The panel knows neither. It is told to start on `terrazzo-panel.<id>`, a dashboard that is
made of them ([`wall_pages.py`](../../custom_components/terrazzo/wall_pages.py)), and asks for it like any
other. The saved dashboards don't change. `GET /dashboards?panel=<id>` lists it first. A card's link to
another view goes to the panel's own copy of it, if it has one. A card stays hidden while it is moved, and
after an edit as long as its type and entities are those of one card only. It is hidden on that view only:
the same view opened as the plain dashboard, such as by an automation, has it.

### A panel's settings on its own screen

`terrazzo-panel-settings.<id>` is a dashboard of ordinary cards for the entities above
([`wall_panel_settings.py`](../../custom_components/terrazzo/wall_panel_settings.py)): the sizes with a button each
way, compact or rich cards, dark mode and the bar, and a second view with every card style. So a panel plays it like any
other, and a tap runs the entity's own action. `GET /dashboards?panel=<id>` lists it last, and the device's
Dashboard entity offers it. A panel reads that list as it starts, so one that was on before an update offers it
after its next start. An entity disabled in Home Assistant has no card, and the sizes stop at 80 and 250 %, where the buttons
can still be hit.

It isn't [`terrazzo-settings`](#the-settings-dashboard), whose choices a device keeps itself.

## The details dashboards

`terrazzo-details.<entity_id>` is a dashboard the integration makes of one entity, as the app's
more-info sheet does. `/dashboards` doesn't list it, but `/dashboards/{url_path}`, `/values`,
`/actions` and `/details` answer for it, so a panel plays it like any other. 404 is an entity that
doesn't exist, or that the user may not read.

- **The entity**: a card with controls for a thermostat, humidifier, light, media player or weather,
  and otherwise a tile that only shows, so that a tap there can't open a garage door. Below it are
  the entity's attributes, and a Back button that navigates to `/<this dashboard>/back`. The device
  goes to where it came from.
- **Its history**: graphs of the last 24 hours and 7 days when it has numbers, which are its state or
  attributes such as a thermostat's temperatures. Weather has its temperature, humidity, wind and
  pressure, so on a small screen its last 7 days are on a second one. An entity whose state isn't a
  number also has a list of its last changes, in Home Assistant's own words for them.

A graph of attributes has a row for each, with a made-up entity (`sensor.terrazzo_reading_1`) that
only exists in what the design server is sent. It is sent no more than for any other card: the
readings, and the lines of the texts.

## The settings dashboard

`terrazzo-settings` is a dashboard the integration makes for each request rather than one a user
saved: `/dashboards` doesn't list it, but `/dashboards/terrazzo-settings`, `/values`, `/actions`
and `/cards` all answer for it, so a panel plays it like any other:

- **The first view**: a button for each dashboard the user can see, for light and dark, and for
  each theme (24, as `HaUberTheme.all` lists them, `wall_api.THEMES`), the panel's current ones
  (`home=`, `dark=`, `style=`) ticked. The themes that draw best on an ESP32 panel
  (`RECOMMENDED_THEMES`, [how they were chosen](../../wall-panel-rs/README.md#which-look-to-use))
  come first, under a heading of their own. A theme's button goes to its view.
- **A view per theme**: the theme's name, small cards with entities from the home dashboard's
  first view drawn in that theme (resolved in it, and in its only mode for a theme with one, not
  in the panel's), a button to use it and one back to the list. A view each, not a screen each: a
  panel loads every screen of the view it shows, and two dozen previews at once are more than one
  holds. For the same reason wall-client fetches nothing ahead from the settings dashboard.

A choice taps through as a `navigate` to `/terrazzo-settings/set/<key>/<value>` (`home`
`<url_path>`, `theme` `<style>`, `dark` `0`/`1`), which the device keeps and applies itself: the
integration stores nothing. A `button` with its own `tap_action` is drawn from the plain button's
design, as a `picture-entity` is: its action is read from the card (`/actions`), never from the
design.

## Icons, fonts and pictures

**Icons** need nothing: MDI icons are vector paths inside the design, captured with it (an on/off
design carries both glyphs and a value picks one).

### `GET /fonts/fonts.json` and `GET /fonts/{sha256}.{ext}`

A design may name a face no device ships (`RemoteFontFamily.Named`: `digital7`, `gspot`, from
`card-fonts/`). The manifest is the design server's, with a `url` per face:

```json
{"families": [{"name": "digital7", "role": "display",
  "fonts": [{"file": "digital7.ttf", "weight": 400, "style": "italic",
             "sha256": "4261…", "url": "/api/terrazzo/wall/v1/fonts/4261….ttf"}]}]}
```

A device fetches the manifest at boot (`Cache-Control: max-age=3600`), then each face it can use by
hash: immutable, checked against its sha256 here before it's served, and cached by hash like
designs. A player hands faces to its typeface loader by `name`; a device that can't load a face
keeps its own for that name, as a launcher widget does.

### `GET /pictures/{url_path}/{card_id}/{slot}?w=&h=&fit=&format=`

A design never carries an image URL: a picture slot is `rc-slot://<slot>/entity_picture`. This
endpoint is the device's loader for it. It finds `<slot>` (`camera.s0`) among the card's own
entities by position and domain (`CardDesignSlots.resolvePictureUrl`'s rule), checks the user may
read that entity, fetches its `entity_picture` (one Home Assistant serves, such as
`/api/camera_proxy/…` or `/local/…`, on its own loopback address with the device's token; an
`http(s)` one as it is, with no token) and scales it:

| query | |
|---|---|
| `w`, `h` | The box in pixels, 1–2048. Either may be left out: the other side follows the picture's aspect ratio. A picture is never scaled up. |
| `fit` | `contain` (default): all of it, inside the box. `cover`: the box filled, cropped at the centre. |
| `format` | `jpeg` (default once scaled, quality 80, alpha flattened onto black) or `png`. With no query at all, the picture as it came. |
| `fresh` | `1` fetches the picture from its source now (a tap on it). Otherwise one size of one entity's picture is fetched from its source at most once a minute, however many devices ask. |

The `ETag` is the answer's hash, so `If-None-Match` gets a 304 when the picture didn't change. The
long poll says when to fetch: every card value map also has a `<slot>.picture_url` for each slot
whose entity has a picture, for example
`/api/terrazzo/wall/v1/pictures/wall-panel/v0.c3/camera.s0?v=1a2b3c4d5e6f`. Its `v` changes with
the entity's picture URL (a camera's still moves with its rotating token). A camera's still
also changes behind the same URL, so the answer is cacheable for a minute, as long as the endpoint
serves it from its own cache; a device showing a picture asks again each minute. These names are the device's, not the document's: the player has no slot for
them, so they aren't pushed into it.

## Why long poll, not a websocket

Home Assistant's own websocket is the obvious transport, but on a microcontroller it's the
expensive part: an auth handshake, then `subscribe_entities` diffs of full state objects with
every attribute, which the device must still format exactly as the converter did. Our own
websocket would shrink the payload, but not the cost of keeping a TLS websocket client, its
reconnects and its framing on an ESP32.

The long poll is one `GET` on the HTTP client every ESP-IDF/ESPHome build already has:

- **Stateless on the device.** All it keeps is a cursor string. A dropped Wi-Fi, a deep sleep or a
  reboot just sends the old cursor (an incremental answer) or none (a full one).
- **Stateless-ish on the server.** The cursor is `epoch-seq`. Missed updates are never lost: a
  poll asks "after N", not "from now".
- **Battery devices** pass `wait=0` on a timer instead and get the same incremental answers.
- **Latency** is one round trip after a change, as with a websocket, and the poll ends on the
  first change, so a busy home doesn't hold answers back.

Server-sent events on the same hub would save the reconnect per change; they can be added if
polling ever shows up in a profile, with the same cursor as `Last-Event-ID`.

## Why the work splits this way

| Work | Where | Why |
|---|---|---|
| Lovelace config, strategies, visibility per user | Integration (Python) | It is in HA's process already: no extra API calls. |
| Layout: Lovelace → grid boxes | Integration (`wall_api.layout`) | Small and pure; the device gets boxes. |
| Card → design + values | Design server (`POST /api/cards/resolve`, JVM) | The app's own converters and formatters; values match the design byte for byte. |
| State changes → which cards | Integration (`state_changed` listener) | One listener for every display, no websocket to HA. |
| Diffing values, cursors | Integration (`ValueStore`) | So the device gets only what changed. |
| Tap → service call | Integration (`resolve_tap`) | The card config never leaves HA; templates can't pick services. |
| Drawing | Device (RC player) | Plays a document and pushes named values. |

A card is re-resolved only when one of its entities changes, and only while a display polls it; a
hub (one per dashboard, look and user) nobody polled for 10 minutes is dropped. Resolves of one card
run one at a time, each reading states once it starts, so a slow resolve never overwrites a newer
one.

## Requirements and limits

- **A design server.** The first of these that applies (`wall.py`, `_design_server`):
  1. `TERRAZZO_DESIGN_SERVER_URL` in Home Assistant's environment (for example
     `http://designs.lan:8080`), for a design server you run yourself.
  2. The **Terrazzo Card Designs** add-on (this repository's add-on store; design-server/addon), on
     Home Assistant OS/Supervised; the integration finds it through the Supervisor. While it is
     installed but stopped, or the Supervisor doesn't answer, values and cards answer 503 rather
     than going to ha.coo.ee: whoever installed it chose to keep their cards at home.
  3. `https://ha.coo.ee`, the public one, for a home without the add-on, once **Let wall
     panels use ha.coo.ee's card designs** is on in the integration's options. It is off to start
     with; values and cards then answer 503.

  The dashboard list, layout and actions work without any.
- **Card types** are the converters' (`docs/cards-todo.md`); others answer a per-card `error`
  and the device shows a placeholder.
- **Strategy dashboards** (the auto-generated Overview) have no saved cards: take control first.
- **`last_changed`** bindings read 0: the resolve request carries a state and its attributes only.
- **Pictures Home Assistant serves** are fetched from `127.0.0.1` on its HTTP port; an `http:
  server_host` that leaves out loopback breaks them.
- **Converter bindings that tick** (a clock's date) update when an entity changes or the document
  computes them itself; there's no timer on the server.

## What ha.coo.ee is sent

With that option on and no add-on, a card and its entities' states leave the home each time one of them changes
while a panel shows it, since the design server works out the values. (The Terrazzo apps don't do
this: they compute values themselves.) `wall_api.hosted_card` and `hosted_states` trim it:

| Sent | Left out |
|---|---|
| The card's config: type, entity ids, names, icons; of a markdown card, each word as a mark, put back into the answer here | Its visibility conditions, and what its actions do (service, target, data, code, address, confirmation): only that it has a `tap_action`, and of which kind |
| Each shown entity's name, state and attributes | Attributes that hold tokens, passwords, coordinates, addresses, network names or user ids; for a person, tracker or zone everything but name, icon and the like. An address, in a card or an attribute, becomes `withheld`; one inside a longer text loses its query |
| For a Bambu Lab card, the state of each printer sensor and button its design reads, with a unit, and a tray's colour and what is left; under a name of ours (`sensor.printer1_…`), with the printer's name | Its serial number, which is in the entity ids and often the device's name; the device's id; every other entity of the printer (access code, IP address, file name, camera) and attribute (a spool's tag) |
| The sun, only for a design that reads it, to a whole degree and ten minutes | Its exact position and times, which would place the home to about a kilometre |
| For a card set to a design of the linked account, that design's entry in the account's list (its hash, card type and version) | The account's token |
| The home's time zone, the style, the panel's size and player profile | The device's token, any Home Assistant address, and who is asking |
| A glyph request's characters (text the panel draws in a size its fonts lack) | |

An entity's state is sent as it is, so a sensor whose state is private is private no longer. Install
the add-on, or leave the option off, to keep it home. One limit: a card row that shows a left-out
attribute shows it empty.

## The rich layout

Packed as above, a tile is about 50 dp high: a card style shows in its border, its colour and its icon,
and its dials and meters never do. The `rich` layout gives a screen fewer cards and each more room. A
panel asks for it with `layout=rich`, and the config says otherwise with `terrazzo_layout: rich` or
`terrazzo_layout: compact` on the dashboard, a view, a section or a card. The nearest one wins: card,
section, view, dashboard, then the panel. The key never leaves Home Assistant.

A view with any rich card is packed this way (`_rich_screens`):

- Cards go in columns of at least 260 dp, in the view's order. What is left of a column is shared out
  among its cards, as evenly as it goes, so it is filled to the bottom and cards side by side are as high.
- A heading stands above its cards: across the top where the screen has the cards of one heading, else in
  their column. Where the cards leave no room for all of a screen's headings, they go one at a time, the
  one least missed first.
- A text that starts a screen may go across the top, above what it is about.
- A tile of a `climate` or `humidifier` entity is drawn as its dial, a sensor in percent as a gauge, and
  a measured one (`state_class: measurement`) as its graph of the last day, unless it has a
  `state_content`. With no readings it stays a tile. A `thermostat`, `light`, `gauge`, `sensor`,
  `weather-forecast`, `button`, `history-graph`, `picture-entity` or other `tile` is drawn for its place:
  a graph's lines grow with it, and a picture is cropped to it.
- The cards of a plain `grid` or stack are packed like any others when each of them can fill a place.
- An `entities` card too long for a column is cut into parts as long as each other, which share screens
  with other cards.
- Every other card (`entities`, `glance`, `markdown`, a stack with one of those in it), one shown on a
  condition, a card set to a design and one that is `compact` itself is as tall as it comes.
- Text is at most 1.15 times its size (`RICH_FONT_SCALE`), whatever `font_scale` says: any larger and a
  dial has no room beside it.

A card with a size is sent as `{"type": "custom:terrazzo-sized-card", "width": 262, "height": 156,
"cards": [card]}`, the design server's own type (`SizedCardConverter`): its card picks its layout for that
size, as in a launcher cell. A server from before it answers 404, and gets the cards as they come.

### Which cards share a screen

There are many ways to cut a view into screens, and the best one is taken, for the view as a whole. A screen
costs 1, and what makes one worse adds to it (the `_COST_…` numbers in `wall_api.py`, which are all there is
to tune): the share of it that is empty, cards without their heading, a heading's cards cut over two screens
or wrapped into another heading's column, columns of uneven height, rows that don't line up, and a small card
stretched across the screen. So a small card joins another screen where there is one with room, and the
space beside a narrow one is used.

A card that has to have a screen of its own (one with no design, one that can't be drawn with others) comes
after the screen with the card before it, so the cards around it still share theirs. Of the cards that draw
the same of one printer, a screen has one. A plain vertical stack taller than the screen is drawn in two
columns, where both then fit.

The same goes for a sections view that isn't rich, on a screen with room for one section but for two cards
side by side (528 to 671 dp): each of its cards is then as tall as it comes, with text as large as the panel
asks. On other screens the packing above stands.

### Ids

A screen's id holds all it is made from, so that a tap finds the same screen:
`v0.f533c2-w0i1k0t156i2k1c156` is view 0 on 533 dp in 2 columns, with card 0 across the top, then card 1 in
column 0 drawn as a thermostat (`t`; `u` humidifier, `g` gauge, `s` sensor, `c` as it is, `n` as tall as it
comes, `h` a heading) 156 dp high. `i3j1` is card 1 of the grid or stack that is card 3, and `l504` is 4 rows
of a list from its row 5 on. A card alone on its screen with a number behind its `n` (`n2`) is a stack in
two columns, its first 2 cards in the first. With `g` for the `f` the screen isn't rich, and its text has its full size.

A dial's − and + act at one touch, as on a dashboard.

## A person's own designs

A card set to a design of the household's own (`design_id: user:…`) is drawn with it, alone or on a
screen with others, once Home Assistant is linked to the design server account that has it
(`design_account.py`):

1. The integration sends the account's manifest entries of the designs the screen's cards name, as
   the resolve's `ownDesigns`. It reads them with the link, whose token no resolve carries.
2. The server picks the entry that draws the card, as the apps do, captures the screen with room for
   it, and puts the design's document there (`OwnDesigns`, `PlacedDesigns`): the panel gets one
   document. Its values and its buttons' slots are renumbered to the card's place on the screen.
3. ha.coo.ee has its accounts' designs. The add-on answers `409 {"missing": [sha256…]}` for those it
   lacks, and the integration sends the resolve again with their bytes (`data`, base64). It keeps
   them in memory.
4. The answer's `ownHeights` (`{design id: {width: height}}`, in dp) says how tall each is across the
   screen and in parts of it, which the config can't tell.
   The views are then packed again with it, and a design taller than the screen (or larger than
   `picture_max`) is drawn narrower, as pictures are.

A device design of the library (`design_id: pack:…`) keeps its place on a shared screen in the same way.
Every server has those, so nothing but the id is sent.

A design's own buttons ([entity actions](../design/device-packs.md#entity-actions)) reach the panel as
its one kind of action, `ha`, and `resolve_tap` runs them by the same table as the apps: one that isn't
the entity's does nothing, never the card's tap.

A card has its ordinary design when there is no link, the account lacks the design, the server is too
old to know `ownDesigns`, or the card is an entities list split over several screens. What a design
draws is still up to the panel's player: one it can't play a part of shows without that part.

## Trying it

```sh
TOKEN=…  # a long-lived access token
HA=http://homeassistant.local:8123/api/terrazzo/wall/v1
curl -sH "Authorization: Bearer $TOKEN" $HA/dashboards | jq
curl -sH "Authorization: Bearer $TOKEN" $HA/dashboards/wall-panel | jq '.views[0].sections[0].cards'
curl -sH "Authorization: Bearer $TOKEN" "$HA/values/wall-panel?wait=0" | tee first.json | jq
curl -sH "Authorization: Bearer $TOKEN" "$HA/values/wall-panel?since=$(jq -r .cursor first.json)&wait=30"
curl -sH "Authorization: Bearer $TOKEN" -X POST $HA/actions/wall-panel/v0.c1
```
