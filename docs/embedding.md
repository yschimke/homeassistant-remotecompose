# Home Assistant cards in your own app

`ee.schimke.ha:ha-embed` lets an app made for one purpose show the matching part of a person's
Home Assistant as live cards. A WLED app finds the WLED lights; a printer app finds the printer. It
is Compose Multiplatform, for Android, the desktop, iOS and web pages. The person doesn't need
Terrazzo, and the app doesn't need a server.

Five samples are in [`samples/`](../samples/shared/src/commonMain/kotlin/ee/schimke/ha/samples/),
one file each: WLED, Print Watch, Front Door, Now Playing and Battery Check. Each opens on a made-up
home, so you can try them without a Home Assistant.

![The five samples: WLED, Print Watch, Front Door, Now Playing and Battery Check](images/embedding-samples.png)

```bash
./gradlew :samples:shared:runSample -Psample=wled     # a window on this computer
./gradlew :samples:android:installWledDebug           # an Android app
```

## A whole app

```kotlin
val Wled = HomeApp(
  id = "wled",
  name = "WLED",
  scope = HomeScope(EntityRule(integration = "wled")),
  template = wledTemplate,
  identity = AppIdentity("https://example.com/wled/", "com.example.wled://home-assistant"),
)

@Composable
fun WledScreen() {
  val controller = rememberHomeController(Wled)
  HomeView(controller, onProblem = { /* a snackbar */ }) { home ->
    HomeCards(controller, home)
  }
}
```

`HomeView` asks for the home's address and signs in; `HomeCards` shows the cards. Both take their
colours from your `MaterialTheme`. An app with its own screens can use `HomeController`, `Home` and
`HomeCard` by themselves: `home.state` is the live state, and `home.call` runs an action.

## What stays where

| | Where it is | Who can change it |
| --- | --- | --- |
| Which entities the app may see and control (`HomeScope`) | in your code | a new version of the app |
| Which devices to look for and which cards to show (the template) | in your app | a new version, or your own `templateUrl` if you set one |
| How each kind of card looks (its design) | Terrazzo's design server, `ha.coo.ee`, with a built-in drawing for when it can't be reached | the design server, for every app at once |
| A person's own cards (optional) | their Home Assistant | the person |

The design server is asked for a kind of card, such as a tile for a light that is on. It isn't told
which app is asking, or the names of the person's entities. `designServer = null` turns it off, and
the app draws every card itself.

## The template

A template is JSON: groups of cards, repeated for each device or entity found.

```json
{
  "id": "wled",
  "schema": 1,
  "title": "WLED",
  "empty": "No WLED lights in your Home Assistant yet.",
  "groups": [
    {
      "each": "device",
      "match": { "integration": "wled", "domain": "light" },
      "entities": {
        "light": { "domain": "light" },
        "preset": { "translation_key": "preset", "optional": true }
      },
      "cards": [
        { "type": "tile", "entity": "{light}", "name": "{device}", "features": [{ "type": "light-brightness" }] },
        { "type": "tile", "entity": "{preset}", "name": "Preset" }
      ]
    }
  ]
}
```

- `each` is `device`, `entity` or `all`.
- `match` says which entities count: `integration`, `domain`, `device_class`, `translation_key` and
  so on. `*` stands for any text, and `!bambu_lab` for anything but `bambu_lab`.
- `entities` gives names to a device's entities. A device without one is left out unless that one is
  `optional`; then only the cards that name it are.
- `where` tests the state now (`{"below": 21}`), `sort` orders, and `limit` cuts the list.
  For `each: all`, they say which entities `{entities}` lists, in what order, and how many.
- `cards` are ordinary Home Assistant card configs. `{light}` is the entity, `{light.name}`,
  `{light.state}` and `{light.some_attribute}` are what it says, and `{device}` and `{area}` are
  their names. A card that names a state is left out while that is `unknown` or `unavailable`.
- `"require": "{entity.entity_picture}"` on a card leaves it out while there is no such thing.

To change the template without a new version of the app, put it on a site of yours and set
`templateUrl`. The app starts with the last one it read, checks for a newer one each hour while it is
open, and keeps what it has when the new one is broken, too large or for another app. A template can't
reach past `HomeScope`.

## Signing in

The Home Assistant app for Android gives other apps no way to use its sign-in, so each app signs in
once for itself, in the browser, with Home Assistant's own page. The library does the rest: a code
challenge (PKCE), refreshing, ending the sign-in, and coming back to an app that was closed meanwhile.
The sign-in is kept in the Android Keystore, the iOS keychain or the desktop's credential store.

On Android and iOS, Home Assistant knows an app by a web page:

1. Put a page on a site of yours, at the address you give as `clientId`. The person sees that address
   when they sign in.
2. In its `<head>`, name the address the answer goes to:
   `<link rel="redirect_uri" href="com.example.wled://home-assistant">`
3. On Android, give that address to the library's activity in your manifest. Use your application id
   as the scheme. [The samples' manifest](../samples/android/src/main/AndroidManifest.xml) shows it,
   with the permissions.

[The samples' pages](apps/) are examples. A desktop app needs no page: the answer comes to a port on
the same computer. Nor does a web page, which is its own.

Home Assistant has no narrower permission than "everything this user can do". `HomeScope` is the
library holding itself to less: an entity outside it isn't shown, and an action on it isn't sent.
Locks, alarms, doors and gates only work with `allowHighRisk`, and ask first each time.

## Pictures

Camera frames, album covers and other pictures load by themselves. The person's sign-in is sent only
to their own Home Assistant, never to another address a card names. A camera's picture is fetched
again every ten seconds while it is on screen, or every two seconds on a card with
`camera_view: live`.

## When the home has Terrazzo

Nothing changes until the person asks for it. When they choose to customise the app
(`home.customise`), their Home Assistant gets a dashboard named after the app, with the cards it shows
now. They edit that dashboard like any other, and the app follows it live. Designs they picked for
their cards are used too. Cards about entities outside the app's scope are left out. Only an
administrator can make the dashboard.

## What doesn't work yet

- History and statistics graphs are empty.
- `custom:remote-compose-card` works without its `bindings` and `actions`.
- The alarm panel's keypad isn't there.
- Choices and text fields in a card are drawn in plain black, which is hard to read on a dark card.
  Tiles that step through the options are the alternative the WLED sample uses.
- A web page needs its address in Home Assistant's `cors_allowed_origins`, and keeps the sign-in in
  storage that any script on that page can read.
- Homes on `http://` are allowed only on the person's own network, where others on it could read the
  connection.
- A packaged desktop app has to include the `jdk.httpserver` module.
