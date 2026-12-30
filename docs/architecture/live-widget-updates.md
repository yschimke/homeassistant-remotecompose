# Live widget updates

The launcher widgets and the Wear widgets draw Home Assistant states the phone app keeps on disk.
While the app holds a session that is enough; once it doesn't, the Terrazzo integration wakes it
when an entity a widget shows visibly changes, with the same content-free FCM wake as
[notifications](notifications.md).

The phone inspects the named values declared by the selected Wear templates and sends their shared
Home Assistant sources and required attributes alongside the cards' own entities. The watch reads
the same dependencies from its stored templates when it fetches values directly. Missing sources
use the shared defaults. Attribute changes do not independently trigger a widget wake, so the normal
refresh rules below still apply.

## Every widget: while the app runs, and routinely

Every widget, live updates on or off, keeps up in two ways that need no wake:

- **While the app runs.** Its session follows every launcher widget's entities and redraws them as
  they change (`LiveWidgetUpdates.follow`), whether or not the app is on screen.
- **Routinely.** `WidgetRoutineRefreshWorker`, a WorkManager periodic job every 30 minutes with a
  network, reads each Home Assistant with widgets on it once, redraws them and sends the watch its
  values. It is scheduled while there is a launcher widget, or a watch with Terrazzo widgets placed,
  and cancels itself once there is none.

## When a widget can't draw its design

A widget whose card names a design (`design_id:`) draws its plain, built-in card when it can't draw
that design. `WidgetNamedDesigns` says why, and `WidgetStore` keeps it with the widget until the
design draws again. The person is told in the dashboard's menu (a dot, and a line under "Manage
widgets"), on the widget's row there, and in its editor and the install sheet, which also say what to
do. A device that is unavailable isn't a problem with the design, so nothing is said then.

A design missing from the phone is fetched again by the routine refresh, at most every six hours,
and by "Try again" in the editor and the install sheet.

## Opting in, per widget

Live updates are a setting of each widget, off by default: an off widget keeps up only in the ways
above. The launcher widget's editor (long-press it, or tap it on the app's Widgets screen)
has a **Live updates** switch, and each watch widget's row on the Widgets screen has one too.
With every switch off the integration is told no entities, and nothing wakes the app.

## What wakes the app

The app tells the integration which entities its live widgets read: every entity in the card of a
launcher widget with live updates on, on that Home Assistant, plus every entity in the card of a
watch widget with live updates on (`terrazzo/push/watch`). The watch widgets' entities are kept on
the phone, so a process started for a wake reports the same set. The integration follows only those (`state_wakes.py`) and judges each
change by what a person would notice:

| Change | Example | Wake |
| --- | --- | --- |
| A movement starts or ends | `closed` → `opening`, `opening` → `open` | Urgent: high priority, 10 s apart at most |
| The state flips | `off` → `on`, `home` → `not_home`, → `unavailable` | Routine: normal priority, 5 min apart at most |
| A number ticks | a power sensor `120.5` → `121` | None |
| Attributes only | a light's brightness | None |

A routine wake goes at normal priority, so FCM may hold it while the phone dozes. Changes inside
the interval fold into one wake at its end. A device gets 400 state wakes a day, below the relay's
500, which notifications share. A number ticking, or an attribute, is drawn the next time the app
wakes or connects for any reason.

Moving states, per domain: `cover` and `valve` `opening`/`closing`; `lock`
`locking`/`unlocking`/`opening`; `alarm_control_panel` `arming`/`disarming`/`pending`.

The wake is `{type: "state", webhook_id}`. It names no entity and carries no state; the app reads
those over its own authenticated websocket, as it does for notifications.

## Staying awake while something moves

`WidgetStateWorker` is an expedited network-constrained job that keeps a background session open
until a temporary state settles. It starts from four places:

- **A state wake** (`WidgetStateWorker.enqueue`), replacing any ending window for that server;
- **A widget tap** (`WidgetActionRunner`), after a call from a widget whose app isn't connected, even
  when **Live updates** is off. An on/off tap follows too: what it shows at once is a guess, wrong
  if the device was switched elsewhere since the widget was drawn;
- **Backgrounding the app** (`LiveWidgetUpdates.parkAndHandOff`), when `MainActivity` leaves
  `RESUMED` while any shown widget entity is moving;
- **A widget render or routine refresh** (`TerrazzoWidgetProvider`, `WidgetRoutineRefreshWorker`),
  when the snapshot drawn shows a moving entity and no foreground session is connected.

It connects with a live uncached session (`HaSessionFactory.createLive`) and follows every shown
widget entity (`LiveWidgetUpdates.follow`), redrawing the widgets that read a changed entity and
sending the watch its values:

- at once for a visible edge (one redraw a second at most), which includes each position a cover or
  valve reports while it is `opening` or `closing`;
- once a minute at most for a number or an attribute.

If the socket drops mid-window — for example, driving off home Wi-Fi onto cellular while a garage
door is still `closing` — `follow` reconnects (immediately when `LanConnectionPolicy` sees the new
network, otherwise with backoff) and re-takes the lease. The window stays open until at least one
snapshot has arrived, no followed entity is moving, and 20 s have passed since the last visible
change, up to 2 minutes. A garage door that takes 15 s to close draws `closing` and `closed` in one
window instead of freezing on `closing`.

If connecting fails, no snapshot arrives, or an entity is still moving at the 2-minute cap,
WorkManager retries up to 4 times. After exhausting those attempts on a stuck entity, passive
renders hold off for 15 minutes so a broken sensor cannot loop forever; a fresh widget tap,
foreground handoff or push wake clears that cooldown at once.

## The lease

While the app follows the states itself, from that window or from its own session while it is open,
it holds a 90 s lease on the integration (`terrazzo/push/watch` with `lease_seconds`), renewed every
45 s, and the integration sends no state wakes. Leaving the window — or parking the foreground
session in `LiveWidgetUpdates.parkAndHandOff` before disconnecting the socket — sends
`lease_seconds = 0` so the next change wakes the app at once.

A change during a lease that is then not renewed (the process was frozen or killed) is woken for
when the lease runs out.

## Limits

- Without the integration, or with one older than state wakes, widgets keep up only while the app
  holds a session; `terrazzo/push/watch` answers `unknown_command` and the app carries on.
- Without Firebase (no `google-services.json`) there are no wakes at all.
- A process woken cold doesn't know the watch's cards until its session publishes them; it uses the
  entities in the last `/wear/values` item it wrote.
- A device watches up to 500 entities.
