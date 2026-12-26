# RemoteCompose launcher-widget actions

## What Android 37 supports

`RemoteViews(DrawInstructions)` installs a platform `RemoteComposePlayer`. Numeric RemoteCompose
host actions are bridged to normal `RemoteViews` click responses:

1. The document emits `HostActionMetadata(actionId, metadataTextId)` from a clickable component.
2. `RemoteComposePlayer.addIdActionListener` reports `(actionId, metadata)`.
3. `RemoteViews.SetDrawInstructionAction` finds the `SetOnClickResponse` whose view id equals
   `actionId` and sends its `PendingIntent`.

This is why `RemoteViews.setOnClickPendingIntent(actionId, pendingIntent)` works even though there is
no Android `View` resource with that id. The id addresses a RemoteCompose host action.

The Android release implementation copies `metadata` into the PendingIntent fill-in Intent under
the hard-coded key `remotecompose_metadata`. Because immutable PendingIntents ignore fill-in data,
the action token must be mutable. It remains safe enough for this experiment because its base
Intent explicitly targets the app's non-exported `WidgetActionReceiver`.

The current prototype makes metadata forwarding directly observable by:

- encoding every `HaAction` JSON payload as RemoteCompose dynamic metadata;
- assigning that payload a deterministic, non-zero numeric action id;
- collecting `actionId -> payload` during widget capture; and
- attaching one explicit mutable broadcast PendingIntent per id;
- mirroring the capture-time payload in a separate static extra as a compatibility fallback; and
- logging whether metadata was forwarded and whether it matches the static fallback.

`metadataForwarded=true` in logcat proves that the launcher supplied the dynamic metadata extra.
The receiver prefers that value and only falls back to the mirrored payload when the platform omits
it.

## Which taps run

`WidgetActionRunner` makes the write from the background, on the app's own session while it is
connected or a short-lived one minted from the stored refresh token. A pinned widget is a
deliberate control, so the dashboard's read-only default doesn't apply. What a tap does:

| Action | On a launcher widget | On a watch card (Wear app) | On a Wear widget |
| --- | --- | --- | --- |
| `Toggle`, `CallService` | Calls Home Assistant. An on/off result shows at once, is put back if the call fails, and is corrected to what Home Assistant reports (the device may have been switched elsewhere since the widget was drawn); a call that names no entity (a script, a scene) shows once a live session reports it. A high-risk one (a lock, a garage door: `HighRiskActions`) opens `WidgetConfirmActivity` instead, which runs it while the phone's controls are unlocked and asks first while they are locked, as does one with a `confirmation:` in its config, which always asks (see [wear-one-handed-gestures.md](wear-one-handed-gestures.md#high-risk-actions-and-lock-mode)). | Relayed to the phone, which calls Home Assistant on its session when its own capture of that card makes the action (below). | Opens the Wear app on the widget's card, full screen. |
| `AlarmIntent`, `AlarmPin`, `AlarmKey` | Paired per widget and entity by `WidgetAlarmPairing` into one `alarm_control_panel.alarm_<service>` call with the entered `code` (below). | Paired on the watch by `AlarmKeypadCoordinator` into one call; the phone rebuilds it from the card's own button with `WidgetAlarmPairing`. | Opens the Wear app on the widget's card, full screen. |
| `MoreInfo`, `Navigate` | Open the app on the entity's details or the dashboard path (`WidgetOpenRequests`, through an activity `PendingIntent`: a receiver can't start one from the background), as the card's own tap would. More-info on a `camera_view: live` picture takes a new frame instead ([live-cameras.md](live-cameras.md#home-screen-widgets)). | More-info opens the card full screen (`WearCardScreen`); navigate does nothing, since the watch has no dashboard navigation. | Opens the Wear app on the widget's card, full screen. |
| `Url` | Opens the URL. | Nothing: the watch has no browser. | Opens the Wear app on the widget's card, full screen. |
| `SetValue` (a slider's release) | Calls Home Assistant with the dragged value, read from the tap's metadata; the app's own payload is the slider unmoved, and only its position may differ, within its range. A high-risk one runs only while the phone's controls are unlocked. | Relayed to the phone, which accepts its own capture's slider moved within range. | The slider is read-only; a tap opens the Wear app on the card. |

A widget with a slider starts with its controls locked: a toggle sends `None` and shows a "Slide to
unlock" strip until the strip is slid. See [slider-controls.md](slider-controls.md).

Every write must be the action the app itself put on the widget's `PendingIntent`
(`trustedWidgetAction`). The one exception is a widget PIN: its digits are typed in the player
after capture, so the app's own payload is the same entity's `AlarmPin` with no digits, and only the
entity is held to it. Home Assistant checks the code; a wrong one fails the call, which is logged
without the code.

### Named designs on a launcher widget

A card with a named design (`custom:remote-compose-card` with `design_id`, or a per-card design
override) draws that design on its widget, in the sheet preview and on the home screen, as the
dashboard does (`WidgetNamedDesigns`, `LauncherCardDesigns`). The server publishes only the
mobile-app document for a user design, so the phone adapts the copy the dashboard installed:

- **Values**: the design's named slots are baked from the widget's current snapshot, so the first
  frame shows current data; each widget update re-bakes it.
- **Size**: the design is laid out at a width between the dashboard's card width and 240 dp,
  whichever draws it largest in the cell, but never narrower than its fixed-width parts need side
  by side (316 dp and 140 dp columns need 456 dp; what fills, wraps or is end-aligned needs nothing
  more), and scaled to fit the cell, never cropped or squeezed (a 456×300 dp design at 2×2 draws at
  144/456). The card's surface then fills the cell's height with the card in its middle
  (`withSurfaceFillingCell`); a design whose surface can't be stretched (drawn on a canvas, or of a
  set height) is only centred. A design that lays itself out for its cell (it reads `HaCellSize`'s
  `__cell.height_dp`, as a compiled photo with controls
  ([card-design-server.md](card-design-server.md#photo-with-controls)) and the round thermostat
  ([device-packs.md](../design/device-packs.md)) do) is instead given the cell's own size and drawn
  unscaled.
- **Layers**: the launcher's player leaves out a component with a graphics layer, and has no
  perspective transform. The design keeps the layer it should have, and `rc-player-edit`'s
  `graphicsLayersAsImages` turns each into a still image as the widget is made: the AndroidX player
  draws the layer's content off screen, through the layer's own perspective. The still doesn't
  animate; each widget update makes a new one. A layer that can't be captured (it changes as it
  plays, has a shadow or blur, or holds a button) makes the design fall back.
- **State**: a person's own design (`user:`) published while a door was closed also draws it opening
  or open: only the glyph the state gives the card may differ (`DesignKey.acceptsInAnyState`).
  `GarageDoorLauncherTest` plays one in Android 16's own `RemoteViews` player at each position.
- **Taps**: the design's `ha` and `ha.entity_action` host actions are resolved against the card's
  own entities (the design's slot ids such as `cover.s0` become the real entity) and become
  numeric widget actions. Each runs like the built-in tile's own tap: `trustedWidgetAction` checks
  it is the app's own payload, and a high-risk one (a garage door's `open_cover` /
  `close_cover`) goes through `WidgetConfirmActivity`, which asks while the phone's controls are
  locked.
- **Lock**: a design of taps alone plays with the lock `Off`, as any widget of taps does. A design
  with a drag control (a slider) is not drawn: the widget falls back to the built-in card, which
  locks itself (`cardHasDragControls`).
- **Fallback**: when the design can't be drawn — no design server, the design not installed on the
  phone yet (open the card's dashboard once to install it), a drag control, an operation the
  launcher player can't read, a design exported at fixed pixel sizes (the UI Builder's export at
  its own density, which folding a scale into the display density can't move), or a launcher
  document over 512 KB (a widget update crosses Binder; an embedded full-size photo is about
  1 MB) — the widget draws the built-in card and logs why
  (`launcher widget draws its built-in card: <design> <reason>`).

### Watch cards

A card in the Wear app plays through `CachedCardPreview`, whose taps reach `WearTapDispatcher`
(`WearRemoteCard`). The watch writes nothing itself — its direct-access token (`WearDirectAccess`)
only reads values — so a write goes to the phone, the same way the message card's inputs do:

1. The watch sends `/wear/tap/v1` (`{id, card, action}`: the card's `rawJson` exactly as the phone
   sent it, and the tap's `HaAction`) and waits for `/wear/tap-result/v1`. It sends only while
   `WearSettings.inputEditingEnabled` is on and the phone isn't in demo mode (`wearTapsEnabled`).
2. `MobileWearSyncManager.handleTapRequest` refuses a request with no session, a demo session, input
   editing off, or an id it has already handled. `wearTapCall` then refuses a `card` the phone didn't
   publish to the watch (the exact text, from its dashboards, pins and sections), and any action
   that isn't one of those the phone's own capture of that card produces on its current states
   (`captureWearCardActions`: the card in Wrap and Fixed mode, every clickable registered, as a
   launcher capture registers them).
3. An alarm panel's attempt arrives as one `alarm_control_panel.alarm_<service>` call, paired on the
   watch. The phone accepts it only when the card shows that ARM / DISARM button for that entity,
   with a code only when it shows a keypad and nothing but a numeric `code`, and rebuilds the call
   from its own button with `WidgetAlarmPairing`.

The watch feels each tap (a tick as it is sent, a key tap per keypad key, a confirm when the phone
ran it, a reject when it didn't) and shows the phone's reason under the card, as the message card
does. A tap that depends on a state the phone has since seen change (a setpoint step from a stale
value) is refused rather than guessed.

### Wear widgets

A Wear widget can't keep a session or a keypad buffer, so every tap on it opens the Wear app on the
widget's card, full screen (`WearCardScreen`), paging through its pinned section or the pinned list
(`WearWidgetTaps`). The
widget's document has each of the card's `ha` host actions rewritten into Glance Wear's own
`SendPendingIntent` action (what `pendingIntentAction` emits for a Wear widget host), naming one
activity `PendingIntent` that the widget's extras carry under `pending_intents` — the bundle
`WearWidgetCapture` fills for a captured document. The rewrite is on the widget's final bytes, so the
templates the Wear app shares keep their `ha` taps. A part of a card with no tap of its own does
nothing, nor does a widget with no card chosen. `WearWidgetTapsTest` checks the rewrite against
Glance Wear's own capture of a `pendingIntentAction` tap; it has not been tried on a watch yet.

To observe a widget tap:

```shell
adb logcat -c
adb logcat -s WidgetActionReceiver:I
```

A launcher that forwards the metadata should produce a line resembling:

```text
Received widgetId=12 actionId=123 metadataForwarded=true actionMatchesFallback=true documentEntityId=light.kitchen documentValue=On documentTime=21:44:02 receivedAt=2026-08-15T20:44:03Z
```

`metadataForwarded=false` means the action arrived successfully, but that platform build did not
add the RemoteCompose metadata to the fill-in Intent. The static fallback keeps fixed actions
functional. A dynamically accumulated `AlarmPin` has an intentionally empty fallback which the
receiver rejects, because the completed PIN exists only in interaction-time metadata.

The metadata envelope carries four fields:

- the original serialized `HaAction`;
- the action's entity id, when it has one;
- the current formatted `<entityId>.state` value resolved from the RemoteCompose document; and
- the document's `HH:mm:ss` time value.

`documentTime` is the player's last evaluation time, not a guaranteed interaction timestamp. A
time expression used only by action metadata does not make the launcher repaint every second, so
it can be older than the tap. `receivedAt` is captured independently by the receiver to the nearest
second and is the authoritative delivery timestamp. This avoids imposing a permanent one-second
repaint cadence on every installed widget.

## Staged input audit

The alarm-panel keypad is the one two-stage interaction in the current card set. ARM/DISARM emits
an `AlarmIntent`. When `code_length` is configured from 1 through 9, launcher-widget capture uses
two document-local `MutableRemoteInt`s for the PIN and digit count. A
`RemoteStateLayout(digitCount, 0..codeLength - 1)` makes the final stage identifiable. Intermediate
digits and backspace use AndroidX `ValueChangeAction`s only; the final digit uses a
`CombinedAction` to emit one dynamic `AlarmPin(entityId, pin)` host action and reset the buffer.
Formatting the integer to `code_length` digits preserves leading zeroes in the metadata payload.
The receiver decodes that payload without writing the PIN to logcat or the persistent Logs screen.

Normal in-app playback and launcher widgets without a known length continue to emit individual
`AlarmKey`s. In the app, `AlarmKeypadCoordinator` supplies the idle-timeout heuristic for that path.

A widget's taps each arrive as their own broadcast, so `WidgetAlarmPairing` keeps the pair for 30 s
per widget and entity: an action that needs no code calls at once; a code entered first calls on
the button's tap; a button tapped first calls once a code of known length completes; an unknown
length calls on the button's tap after the keys (type the code, then press ARM). A code left longer
than the window is forgotten rather than sent with a later tap.

Other interactive controls dispatch immediately: tiles and toggles, thermostat/light/humidifier
steppers, shutter controls, media controls, to-do rows, links, and picture elements. For these, the
serialized action contains the requested operation/value while `documentValue` captures the
formatted entity state the document held when its metadata was last evaluated.

## Platform references

- [RemoteViews draw-instruction action bridge](https://android.googlesource.com/platform/frameworks/base/+/master/core/java/android/widget/RemoteViews.java#5813)
- [RemoteViews PendingIntent APIs](https://android.googlesource.com/platform/frameworks/base/+/master/core/java/android/widget/RemoteViews.java#6752)
- [RemoteCompose wire format: numeric host action + metadata](https://android.googlesource.com/platform/frameworks/support/+/0ecddc8152eda57b806c09d55477d0c715d132fe/compose/remote/Documentation/RemoteComposeWireFormat.md.html)
- [Broadcast receiver background-work guidance](https://developer.android.com/develop/background-work/background-tasks/broadcasts)
