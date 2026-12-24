# Terrazzo in the car

Terrazzo's car screens are for a glance and a tap: the home's dashboards, one-touch controls, and
asking the home something by voice. Editing dashboards, choosing designs and setting an assistant up
stay on the phone.

| Where | What runs | Module |
| --- | --- | --- |
| **Android Auto** | The phone's app, shown on the car's display. It uses the phone's sign-in. | `:app` |
| **Android Automotive** | An app installed in the car, with a sign-in of its own. | `:automotive` |

Both show the same screens, from `:car`, through one `TerrazzoCarAppService`. What differs is behind
the `CarApp` interface their `Application` implements: how to sign in, and which connection the
assistant is asked over.

## What Google's rules decide

A car app doesn't draw: it hands templates to the car, which draws them. Terrazzo is in the *IoT*
category, whose [quality rules](https://developer.android.com/docs/quality-guidelines/car-app-quality)
shape it:

- **No pictures but icons** (IU-1). A dashboard's Remote Compose cards can't be shown as they look, so
  the car shows what they are about: each entity's icon, name and state.
- **One-touch controls only** (IT-1): on and off, open and close, run a scene. No brightness and no
  temperature, so a thermostat can only be turned on or off.
- **No setup while driving.** On Android Auto a signed-out app points to the phone; on Android
  Automotive signing in works only while parked.
- **Five steps at most**, then back. Changing a tile's state isn't a step; a new title or list is.

The rules don't mention a conversational assistant in this category, either way.

## The dashboard

`carGroups` (`CarTiles.kt`) reads the Lovelace config and the states into groups of tiles. Every
entity a visible card shows is one tile, where it first appears, under its heading. Names, icons,
`conditional` cards and `visibility:` hold. Charts, maps, cameras and text have nothing to show.

`DashboardScreen` draws a group's controls as a grid of buttons and its readings as rows below, so
what can be tapped looks it. How many tiles fit is the car's to say (up to 24 a page:
Android Automotive allows a hundred, a long scroll); the rest is behind **More**, for two further
pages. A car whose templates have no sections yet (car API 7) gets one grid.

`CarHome` holds the connection, one for the process and open only while a car shows the app. It opens
the dashboard last viewed, among those picked on the phone, and offline shows what was last known,
with when that was. Updates reach the car at most once a second.

## Controls

`carControl` (`CarControls.kt`) gives an entity at most one tap, for the state it is in.

- It calls the service it names, `close_cover` and never `toggle`: the state shown may be old, and a
  second tap must not send a door the other way.
- Locks, garage doors, gates and doors (`HighRiskActions`), thermostats, and cards with a
  `confirmation:` ask first. So do buttons and scripts, whose effect can't be known from here: one
  may well move the garage door. Scenes, lights and switches go on the tap.
- The app's controls lock holds here too. While it is on, every control asks, and the one question
  also unlocks.
- Alarm panels, locks that want a code, and media players are only shown.

## Asking the home

The microphone button opens **Ask your home**, which listens at once and offers three questions to
tap. The reply is read out and shown.

- On Android Auto it is the phone's one [home chat](home-chat.md), so the conversation is there
  afterwards. On Android Automotive it is a conversation of the drive.
- It listens with the car's microphone (`CarAudioRecord`) and the device's recognizer, which can
  take that sound since Android 13. Before that, and where there is no recognizer, only the prepared
  questions are offered.
- With controls locked, the assistant can look but not change anything, as in the phone's chat. An
  integration from before the home chat ignores the lock, so the car says to update it instead of
  asking.

## Signing in on Android Automotive

A car has no browser to sign in with, so `SignInScreen` asks for the address, username and password
in the car's own fields and signs in as Home Assistant's frontend does. Accounts with two-factor
sign-in can't be used there yet. An address on the home's own network needs Android's local network
permission (Android 16 on), asked for right after the address. **Try the demo** needs no account.

## Trying it

```
./gradlew :app:assembleDebug :automotive:assembleDebug
android-simulator start --form-factor car app/build/outputs/apk/debug/app-debug.apk
android-simulator start --form-factor car automotive/build/outputs/apk/debug/automotive-debug.apk
```

This needs an android-simulator after 1.28.0: that one shows a dashboard's headings with nothing
under them ([its fix](https://github.com/yschimke/android-simulator/pull/791)). The simulator has no
car microphone and doesn't hold an app to the five steps. For those, use Google's Desktop Head Unit
or an Automotive emulator.

![A dashboard in the car](images/car/dashboard.png)

It has run on an Android Automotive 16 emulator (Car API 8, templates host 1.007), parked and in demo
mode. Driving, speaking and Android Auto on a real head unit haven't been tried.

| What | Test |
| --- | --- |
| A dashboard's tiles, and what a tap does | `CarTilesTest` |
| The screens, on demo mode's home | `CarScreensTest` |
| Addresses as people type them | `HomeAddressTest` (`:automotive`) |

## Publishing

- **Android Auto** ships inside the phone app. The first Play release with it gets Google's review
  for cars, and Android Auto has to be added as a form factor in the Play Console.
- **Android Automotive** isn't published. It needs its own Play track, a signed release build and
  screenshots.
