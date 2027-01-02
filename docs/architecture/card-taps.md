# What a tap on a card does

Every card that shows an entity answers a tap. In order:

1. A control in the card's drawing (a button, a slider, a row of an entities card) takes its own tap.
2. Anywhere else, the card's `tap_action` runs. `action: none` makes those taps do nothing.
3. With no `tap_action`, the card opens its details: what it shows, over time.

The first is the document's. The other two are the host's, in one place for every card, so a new
converter needs no tap of its own: `cardTap` (`rc-converter`, `CardTap.kt`) says what a card's tap
does, and `rememberCardTap` (`app-ui`) hears it on the phone, on the desktop and in Terrazzo's web
app. `CardTapTest` goes through every registered converter, so a card type that no tap opens fails
there.

## Details

`cardDetails` collects every entity the card draws: `entity`, `entities`, badges, picture elements,
what a Markdown template reads, a printer's sensors, and the cards in a stack. A conditional card
counts only while it shows.

- **One entity** opens its own details, as `more-info` does.
- **Several** open together (`CardHistory`). Series measured in the same unit share a chart, and
  those that are a state (a boiler's mode, a switch) are bars below. All of them run over the same
  stretch of time, starting with the card's own `hours_to_show`. A thermostat adds its measured
  temperature as a line, its target as a dashed one, and what it was doing as a bar. Each series is
  listed below with its value now, and opens its own details.

The phone's History screen, from a long press, shows the same charts.

![A heating card's history, before and after, and what a tap opens](images/card-history-series.png)

## Home Assistant's own web dashboards

Home Assistant draws its own cards there, and their taps are its own. A Terrazzo card
(`custom:remote-compose-card`) follows the three steps above, with Home Assistant's pages for the
details: its more-info dialog for one entity, and its history page with all of them for several.
A press between the rows or the cards of a list, a grid or a stack does nothing there, since leaving
the dashboard is too much for a press that missed.

## Limits

- The details go back at most 7 days, whatever `hours_to_show` says.
- A stack is one card on the phone: a tap between its cards opens all of them together.
- An area card needs `entities`, a `tap_action` or a `navigation_path`; it doesn't look up what is in
  the area.
- A clock, a web page card and a heading without badges have no entity, so a tap does nothing.
- On the watch, TV, car and wall panel only what a card draws to press is heard.
- A launcher widget opens the app.
