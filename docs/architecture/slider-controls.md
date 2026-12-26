# Sliders and the control lock

Cards can carry **sliders**: a drag that shows the value as it moves and sends it once, on
release. On surfaces a passing swipe brushes (a launcher widget, the watch's card list) a card with
a slider starts **locked**: its controls are drawn muted, a touch on one shows a "Slide to unlock"
strip, and sliding the strip's knob across unlocks every control on the card.

Both live inside the card's Remote Compose document, so they behave the same in every player that
draws it — the launcher's, the app's and the watch's — with no host round trip while dragging.

## What it looks like

| State | Slider | Card |
| --- | --- | --- |
| Unlocked (or never locked) | Track filled from its start to the value in the tile's accent; the value rides the fill's edge in a bubble in the card's colour. | — |
| Locked | Fill muted grey, bubble text muted. A drag doesn't move it. | Lock badge in the top corner. |
| Locked, after a touch on any control | As locked. | The "Slide to unlock" strip across the bottom: a pill with a round knob (a chevron in it) at its start; the trail behind the knob washes in the accent. |
| Unlocking | — | The knob follows the finger. Released past halfway it eases to the end; short of that it eases back. |
| Unlocked | Fill in the accent; drags. | Badge shows an open lock in the accent; the strip fades out. |
| Dragging | Fill and bubble follow the finger, the bubble shows the value it will send. | — |
| Read-only (a Wear widget; the app on desktop and the web, and an embedded home, when they run no actions) | Value shown in the usual colours; no drag. | No badge. |

The drag is **relative**: the slider moves by how far the finger moves, never to where it lands.
Touching a slider (or tapping it) changes nothing, so a brush can't jump a light to full; a
release where it rested is a tap, which no host runs.

`SliderVisualsTest` (`rc-converter`) and `WearSliderTest` (`wear`) save every state to
`build/slider-captures/` and `build/wear-sliders/`.

## Where controls lock

`HaControlLockMode`, chosen by the host per capture:

| Surface | Mode | Why |
| --- | --- | --- |
| Phone app dashboard | `Off` | The app has its own lock: the top bar's controls lock (below). |
| Desktop and web app, `ha-embed` | `Off`; `ReadOnly` where the card runs no actions | The app's own read-only setting decides, so a slider doesn't move where nothing would be sent. |
| Launcher widget | `Locked` for a card with a slider (`cardHasDragControls`), else `Off` | A slider makes the platform player claim every gesture that starts on the widget, so the card is unlocked on purpose with the same kind of gesture. A widget of taps alone keeps today's behaviour and leaves home-screen swipes to the launcher. A named design with a slider falls back to the built-in card, which locks ([launcher-widget-actions.md](launcher-widget-actions.md#named-designs-on-a-launcher-widget)). |
| Wear app, card list | `Locked` for a card with a slider, else `Off` | Scrolling a watch list brushes the cards. A tile shows its compact form over the slider; the strip covers the slider while it is shown. |
| Wear app, full-screen card | `Off` | Opened deliberately, to be used. |
| Wear widget | `ReadOnly` | Every Wear widget tap opens the app on the card ([launcher-widget-actions.md](launcher-widget-actions.md#wear-widgets)). |

On a locked card every write control is held: a toggle or service call sends `HaAction.None`
(which no host runs) and shows the strip; once unlocked it sends its action. Taps that only show
something (more-info, navigate, open the app) and an alarm panel's keypad (its code is its own
check) are never locked. The card relocks when it is drawn again (a widget's next update, the card
scrolling back into the watch list).

The lock guards against brushes; it isn't a permission. Every host still applies its own rules:
the app's controls lock, the phone's lock mode for high-risk actions, the trust checks below.

### The app's controls lock

The phone app's own lock is the top bar's lock icon (a closed lock while locked, an open one while
unlocked; Settings' "Start with controls unlocked" picks the state a launch starts in). While it is
locked the dashboard dispatcher drops every toggle, service call and slider release, and says so
where the tap was made: a reject cue and a "Controls are locked" snackbar with **Unlock**
(`LockedControls.kt`). The chats show the same lock, and
their agent obeys it ([home-chat.md](home-chat.md#the-controls-lock)). Unlock unlocks the session and runs the dropped tap, so a locked tap costs
one more tap, not a trip to the top bar and a second try. A high-risk tap
(`HighRiskActions`: a lock, an alarm, a garage door) is never run on the strength of that Unlock: the
snackbar asks for it to be tapped again.

## How it works

### The document

- **`RemoteHaSlider`** (`rc-components`) draws the track, fill and bubble in one canvas. Its value is
  a Remote Compose `TouchExpression` (relative mode) in whole **ticks** `0..maxTicks` from the
  slider's minimum; its `onTouchUp` sends `HaAction.SetValue` with the ticks the finger left it at.
- **`RemoteHaControlLockFrame`** draws the badge and the strip after the card, as overlays. The
  strip's knob is another touch expression (stopping at its ends); `unlocked` is 1 once it reaches
  the end. A locked slider multiplies its drag by `unlocked`; a locked control's payload is
  `unlocked ? action : None` (`HaAction.toRemoteAction`), combined with showing the strip.
- **Ticks, not values**: the payload carries an integer, so no decimal separator to localise, and a
  host can check it against the range it drew. The service gets `(min + ticks × step) × scale`
  (`SetValue.toCallService`): a volume shows 0–100 % and sends `volume_level` 0–1.

Two rules of the AndroidX player shape the writer code (`TouchControls.kt`), both checked by
`SliderPlaybackTest`:

1. **The touch expression and the release are on one canvas.** The player runs a component's
   touch-up actions only for the component that took the touch-down, and a touch expression only
   moves for touches inside the component it is written in. The canvas also carries a touch-down
   action, which is what makes it the component that takes the touch.
2. **The release's payload is defined in the canvas.** The payload is in the canvas's modifier,
   written before its content; text made there from a touch value defined later is formatted once
   and never again. So the touch value's and payload's ids are reserved first and their ops are
   written inside the canvas (`reservedFloat`, `defineTouch`, `defineString`).

Two more rules of the player shape the layout:

3. **No slider inside a state layout.** A touch expression in one branch of a `RemoteStateLayout`
   (a size tier) gets the release but never moves. The tile's Wear form is therefore chosen at
   capture (`ha-cards/tile-wear-cell` in `tile.uid`): a tile with a slider draws
   `ha-cards/tile-compact-slider` (the compact tile over a 36 dp slider, which fits the Wear Large
   container's ~96 dp), anything else the height tiers.
4. **A gone component still takes the touches in its bounds.** The unlock strip is collapsed to
   0 dp as well as gone while hidden, so it never holds back the controls under it.

Every platform's captures write the touch expression, desktop, web and iOS included
(`RemoteWriter.addTouchExpression` in rc-players' creation API).

### Players

- **Launcher widget**: the platform `RemoteComposePlayer`, the same code as the AndroidX View
  player the tests drive.
- **App (phone, desktop, web) and watch**: the Compose Multiplatform `RcComposePlayer`, like every other card
  (`HaRcComposePlayer`). It moves a touch expression for drags inside the component it is written
  in, and runs that component's touch-up when its own expression took the drag (rc-players 2.21.0);
  `SliderComposePlaybackTest` drives the same card as `SliderPlaybackTest` through it, with the
  fallback failing the test, and `ConvertedCardTest` drags the desktop app's tiles.
- **Scrolling**: a slider takes a drag only once it has moved past the touch slop along its axis,
  so a dashboard or the watch's list still scrolls vertically over a slider card. The launcher's
  View player claims a gesture from its first touch whenever a document has a touch expression;
  there a sideways drag would otherwise page the home screen. The in-app profile
  (`androidXExperimentalWrap`) turns that off (`FEATURE_DISALLOW_INTERCEPT_TOUCH = 0`) for the
  previews that play it in the View player.

### Hosts

| Host | A `SetValue` release |
| --- | --- |
| App (`DashboardActionDispatcher`) | Unchanged → nothing. Else the service call, unless read-only mode drops it. |
| Desktop and web app (`ConvertedCard`) | Unchanged → nothing. Else the service call, asked about first when the card has a `confirmation:`. |
| Launcher widget (`WidgetActionReceiver`) | The value travels in the tap's RemoteCompose metadata; the static payload on the `PendingIntent` is the slider resting where it was drawn, so a platform that drops the metadata sends nothing. `trustedWidgetAction` accepts only the app's own slider with a different position inside its range. A high-risk one (a garage door's position) runs only while the app's controls are unlocked: the confirmation activity's immutable `PendingIntent` can't receive the dragged value. A locked control's `None` is honoured even over a design template's resolved action. A locked card's toggles and service calls are marked (`WidgetActionRegistry.lockedEntries`): they always go to the receiver, which refuses them when the platform forwarded no metadata (the static payload would run them while locked) and holds a high-risk one to lock mode, as for a slider. |
| Wear app (`WearTapDispatcher` → phone `wearTapCall`) | Unchanged → nothing sent. The phone accepts only its own capture's slider moved within range; one drawn from a value the phone has since seen change is refused, not guessed. |

## Cards with sliders today

Tile `features:` (HA `hui-*-card-feature`), in `TileContent.sliderFeature` and `TileFeatureControls`:

| Feature | Entities | Sends |
| --- | --- | --- |
| `light-brightness` | a light with a brightness mode (not `onoff` only) | `light.turn_on` `brightness_pct` 0–100 (an off light rests at 0) |
| `cover-position` | a cover with `set_position` (feature 4) | `cover.set_cover_position` `position` 0–100 |
| `media-player-volume-slider` | a media player with `volume_set` (feature 4) | `media_player.volume_set` `volume_level` 0–1 |
| `numeric-input` (unless `style: buttons`) | `input_number`, `number` | `<domain>.set_value` `value`, in the entity's `step`s from `min`, never past `max` |
| `fan-speed` with more than 6 speeds, or `style: slider` | a fan with `set_speed` (feature 1) | `fan.set_percentage` `percentage`, in `percentage_step`s |
| `target-humidity` (unless `style: buttons`) | a humidifier, or a climate with a target humidity | `set_humidity` `humidity` |
| `light-color-temp` | a light with the `color_temp` mode | `light.turn_on` `color_temp_kelvin` |
| `cover-tilt-position`, `valve-position` | a cover or valve that takes a position | `set_cover_tilt_position`, `set_valve_position` |

A slider's resting value is baked: a tile with features re-encodes on a data change
([live-card-updates.md](live-card-updates.md), path 2), so a release that lands is drawn from Home
Assistant's new state.

## Not yet

- **Verified only in Robolectric.** Drag, release, lock and unlock are driven through the AndroidX
  View player with real `MotionEvent`s and through the Compose player with Compose test input; nothing has run on a launcher, phone or watch yet. On a
  device, check that a home screen still pages when a swipe starts beside (not on) a slider widget,
  and how a launcher treats a horizontal drag that starts on one.
- **Button-only cards don't lock.** Locking them with a slide would make the player claim their
  swipes too; a tap-based unlock (press and hold the badge) would suit them.
- **The unlock lasts until the card is redrawn.** A widget redraws when its entity changes, so on a
  live widget a successful release usually relocks it. Holding the unlock for a while needs the
  host to remember it per widget.
- **More sliders**: a climate target as a slider, and the entities card's `input_number` row.
