# Recording a session and replaying it

A problem that only shows with a real home, such as a garage door drawn a second behind the real
one, is hard to test from a description. A session capture records what the phone app was given and
what it did, and a replay plays that back on a development machine, as it was or with parts of it
changed. A replay has no phone, no Home Assistant and no network, so it can't move a real door.

```sh
scripts/session-capture.py start --label garage
scripts/session-capture.py note "the door is half open now"
scripts/session-capture.py stop -o garage.hacapture.zip

scripts/session-capture.py timing garage.hacapture.zip     # how far behind the screen was
scripts/session-capture.py replay garage.hacapture.zip     # frames, contact sheets, what taps do
```

`scripts/session-capture.py --help` lists every command.

## Starting one

- **An agent, over adb.** `start`, `note`, `stop`, `status` and `pull` call
  `content://ee.schimke.harc.capture`, on release builds too. It needs `android.permission.DUMP`,
  which the adb shell holds and an app can't be given by its user, so an agent can record exactly
  when its harness lets it run adb on that phone. It can record and read captures, and nothing else:
  no tap or service call can be made through it. It works the same on a phone and in
  [`android-simulator --adb`](simulator.md).
- **A person, on the phone.** Settings → Developer → Record a session, then Share.

While one runs, a notification and a mark over the app say so, and either stops it. It ends by
itself after 15 minutes or 64 MB. The phone keeps the last five.

An agent acts on a capture it starts by asking the person to use the app, or by using a demo or
simulated home. Recording a real one is no leave to press its buttons.

## What is in it

A zip of plain files: `manifest.json`, `events.jsonl` with one event a line, and what the events
name under `files/`. `t` is milliseconds from the start. `CaptureFormat.kt` describes every field.

| `type` | What happened |
| --- | --- |
| `state` | An entity a recorded card uses changed. `via` is `socket` when Home Assistant pushed it, `screen` when it was first seen as a card drew it. `updatedAtMs` is Home Assistant's time for it. |
| `card` | A dashboard card or launcher widget (`slot`) got a document to play: the document, the designs it came from, its config, size, density and theme, and a widget's action ids. |
| `data` | What a card (`slot`) draws besides states: its entities' history, statistics and forecasts, and the temperature unit. |
| `shown` | A card's composition got these states; its player draws them next frame. |
| `touch` | A finger on a dashboard card, in dp from its top left. |
| `action` | What a tap asked for, and whether it was `sent`, dropped as `locked`, `asked` about first, or only `shown`. |
| `call`, `result` | The service call sent, and Home Assistant's answer. |
| `dashboard`, `image`, `connection`, `note` | A dashboard's config, a picture a card loaded, the connection's status, and a mark someone made. |

Launchers don't tell a widget's app where it was touched, so a widget has actions but no touches.

**Private things.** Access tokens, signed picture addresses, codes, passwords, the home's address and
locations are left out. The sun, which a design may shade by, is kept to a whole degree and a quarter
of an hour: enough to tell the region the home is in, not the place. Touches on a card with a lock or an alarm panel aren't recorded. What
remains is still someone's home: names, states, and camera pictures unless started with
`--no-images`, which also blanks every picture inside a document, artwork and all. Captures stay out of backups and leave the phone only when shared or pulled. Don't
commit one, or attach it to a public issue.

## Replaying

`replay` draws each card in two rows:

- **recorded**: the documents in the capture, as they are in it. It answers "what did the phone
  show?", and shows an edited document.
- **rebuilt**: documents made again from the capture's states and designs by this checkout. It
  answers "does my change fix it?".

Dashboard cards play in the app's Compose player, and widgets in the platform's own
`RemoteViews` player, the one a launcher uses, on the Android version the session came from (16
or 17).

![A garage door widget recorded shut, then edited to open](evidence/session-capture-widget.png)

The output directory has every frame, a contact sheet for each card, `report.md` and `report.json`.
A frame is drawn 0.7 s after each event, or just before the next one; `--every 0.1` draws at a steady
rate instead, for animation. The report also says when the launcher's player gave up on a document,
and why: a launcher shows only a warning sign. For each touch it has the action recorded and the one
it gives now.

The report's times are the capture's own. The lag of the original session is in `timing`, not in a
replay.

## Changing it

```sh
scripts/session-capture.py unpack garage.hacapture.zip garage
scripts/session-capture.py show garage                                    # slots and times
scripts/session-capture.py set-state garage cover.garage opening --attr current_position=40 --at 2.5
scripts/session-capture.py tap garage widget-7 300 40 --at 3              # what is at this place?
scripts/session-capture.py set-design garage widget-7 new-door.rc         # rebuilt row
scripts/session-capture.py set-document garage widget-7 new-door.rc       # recorded row
scripts/session-capture.py replay garage
```

`drop` and `retime` take events out and move them. Any file can also be edited by hand; events may be
in any order.

A widget has a new document for each state, so an event changed for one shows in the rebuilt row
only. To keep a problem fixed, make the edited session a test: `SessionReplayTest` builds a garage
door's and checks its frames and taps.

## Limits

- The phone app and its launcher widgets are recorded. The watch, TV, desktop and web apps aren't.
- A card is replayed by itself, not the screen around it: scrolling, sheets and navigation are
  listed but not drawn.
- A dashboard card drawn by a design it doesn't name (the design library's) replays its recorded
  document in both rows.
- The replay player is this checkout's, and fonts are Robolectric's, so a frame can differ from the
  phone by its text.
