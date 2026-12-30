package ee.schimke.terrazzo.devices

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import ee.schimke.ha.embed.AppTemplate
import ee.schimke.ha.embed.planHome
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cards.bambuEntityIds
import ee.schimke.terrazzo.core.logs.referencedEntities
import ee.schimke.terrazzo.core.widget.WidgetStore
import ee.schimke.terrazzo.di.AppGraph
import ee.schimke.terrazzo.terrazzoGraph
import ee.schimke.terrazzo.widget.TerrazzoWidgetProvider
import ee.schimke.terrazzo.widget.WidgetInstaller
import ee.schimke.terrazzo.widget.WidgetRoutineRefreshWorker
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

// The launcher's widget list has an entry for each provider, so each device app has a class of its
// own. All they draw is TerrazzoWidgetProvider's; their size, name and picture are in the manifest
// and res/xml/device_app_widget_*.xml.

class WledWidgetProvider : TerrazzoWidgetProvider()

class PrintWatchWidgetProvider : TerrazzoWidgetProvider()

class FrontDoorWidgetProvider : TerrazzoWidgetProvider()

class NowPlayingWidgetProvider : TerrazzoWidgetProvider()

class BatteryCheckWidgetProvider : TerrazzoWidgetProvider()

/**
 * The device apps' own launcher widgets. The launcher lists an app's widget once the app has its
 * icon ([DeviceApps.syncLaunchers]), and placing it asks nothing: it shows a card for a device the
 * app is for, picked from the home ([DeviceApp.widget]), until the person picks another in its
 * settings.
 */
internal object DeviceAppWidgets {

  /** The cards [app]'s widget can show in the home [snapshot] shows, its own pick first. */
  fun choices(app: DeviceApp, snapshot: HaSnapshot): List<CardConfig> =
    cards(app, app.widget, snapshot)

  /** The entities a change of which can change what [app]'s widget picks or shows. */
  fun entities(app: DeviceApp, snapshot: HaSnapshot): Set<String> =
    cards(app, app.candidates, snapshot).flatMapTo(mutableSetOf()) {
      referencedEntities(it) + bambuEntityIds(it, snapshot)
    }

  private fun cards(app: DeviceApp, template: AppTemplate, snapshot: HaSnapshot) =
    planHome(template, app.sample.app.scope.filter(snapshot))
      .groups
      .flatMap { it.items }
      .mapNotNull { it.cards.firstOrNull() }
      .distinct()

  /** The card [app]'s widget shows by itself: a word on what is missing when nothing fits. */
  fun pick(app: DeviceApp, snapshot: HaSnapshot): CardConfig =
    choices(app, snapshot).firstOrNull() ?: message(app.missing)

  /** What a person calls [card], one of [choices]. */
  fun title(card: CardConfig, snapshot: HaSnapshot): String {
    fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
    return card.raw.text("title")
      ?: card.raw.text("name")
      ?: card.raw.text("entity")?.let {
        snapshot.states[it]?.attributes?.text("friendly_name") ?: it
      }
      ?: "Printer"
  }

  fun app(id: String?): DeviceApp? = DeviceApps.all.firstOrNull { it.id == id }

  /** The app whose widget [widgetId] is; null for a card pinned from a dashboard. */
  fun appOf(context: Context, widgetId: Int): DeviceApp? {
    val provider =
      AppWidgetManager.getInstance(context).getAppWidgetInfo(widgetId)?.provider ?: return null
    return DeviceApps.all.firstOrNull { provider(context, it) == provider }
  }

  fun provider(context: Context, app: DeviceApp) = ComponentName(context, app.provider.java)

  /** Whether this phone's launcher can show the widgets at all. */
  val supported: Boolean
    get() = Build.VERSION.SDK_INT >= WidgetInstaller.MIN_HOST_API

  /** The placed widgets of every device app. */
  fun placed(context: Context): Set<Int> {
    val manager = AppWidgetManager.getInstance(context)
    return DeviceApps.all.flatMapTo(mutableSetOf()) {
      manager.getAppWidgetIds(provider(context, it)).toList()
    }
  }

  /**
   * [widgetId]'s row as it should be drawn now, given the [stored] one: a widget just placed gets
   * its row here, and one that picks its card by itself gets the one that fits the home now. Null
   * for a widget that is no device app's and has no row yet. Signed out, it says so, and is not
   * kept: [refreshUnset] draws it again.
   */
  suspend fun current(
    context: Context,
    widgetId: Int,
    stored: WidgetStore.Entry?,
    signedIn: suspend (AppGraph) -> String? = ::signedIn,
  ): WidgetStore.Entry? {
    if (stored != null && stored.deviceApp?.automatic != true) return stored
    val app = stored?.deviceApp?.let { app(it.appId) } ?: appOf(context, widgetId) ?: return stored
    val graph = context.terrazzoGraph()
    val role = stored?.deviceApp ?: WidgetStore.DeviceAppWidget(app.id)
    val server =
      signedIn(graph)
        ?: return stored
          ?: WidgetStore.Entry(
            widgetId,
            baseUrl = "",
            message("Sign in to Home Assistant in Terrazzo, and this shows your home."),
            deviceApp = role,
          )
    // Before the home was ever read there is nothing to pick from; what it had stays.
    val snapshot = graph.offlineCache.latestSnapshot(server)
    if (snapshot == null && stored?.baseUrl == server) return stored
    val card = pick(app, snapshot ?: HaSnapshot())
    if (stored?.card == card && stored.baseUrl == server) return stored
    val live = stored?.liveUpdates == true
    graph.widgetStore.put(widgetId, server, card, live, deviceApp = role)
    if (stored == null) WidgetRoutineRefreshWorker.sync(context.applicationContext)
    return graph.widgetStore.get(widgetId)
  }

  /** The home Terrazzo is signed in to. */
  suspend fun signedIn(graph: AppGraph): String? =
    graph.offlineCache.lastInstance()?.takeIf { graph.tokenVault.get(it) != null }

  /** Draws the device apps' widgets that were placed while nobody was signed in. */
  suspend fun refreshUnset(context: Context) {
    val kept =
      context.terrazzoGraph().widgetStore.installed.first().mapTo(mutableSetOf()) { it.widgetId }
    val manager = AppWidgetManager.getInstance(context)
    for (app in DeviceApps.all) {
      val provider = provider(context, app)
      val ids = manager.getAppWidgetIds(provider).filter { it !in kept }.toIntArray()
      if (ids.isEmpty()) continue
      context.sendBroadcast(
        Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
          .setComponent(provider)
          .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids),
      )
    }
  }

  private fun message(text: String) = buildJsonObject {
    put("type", "markdown")
    put("content", text)
  }
    .let { CardConfig("markdown", it) }
}

/**
 * The entities whose changes redraw this widget: those its card names, a printer card's sensors (it
 * names only the printer), and, while a device app picks its card, those it picks among, so the
 * widget follows the music to another room.
 */
internal fun WidgetStore.Entry.entities(snapshot: HaSnapshot?): Set<String> {
  val named = referencedEntities(card)
  if (snapshot == null) return named
  val app = deviceApp?.takeIf { it.automatic }?.let { DeviceAppWidgets.app(it.appId) }
  val others = app?.let { DeviceAppWidgets.entities(it, snapshot) }.orEmpty()
  return named + bambuEntityIds(card, snapshot) + others
}

// The widgets' templates, in the format of the apps' own screens (docs/embedding.md): of each thing
// found, the first card.

/**
 * A strip a tap switches. No brightness slider: a launcher locks a card that has one, and then
 * switching the strip would take a slide to unlock first.
 */
internal const val WLED_WIDGET =
  """{ "id": "wled", "groups": [
    {
      "each": "device",
      "match": { "integration": "wled", "domain": "light" },
      "sort": { "by": "name" },
      "entities": { "light": { "domain": "light" } },
      "cards": [
        {
          "type": "tile",
          "entity": "{light}",
          "name": "{device}",
          "icon": "mdi:led-strip-variant",
          "tap_action": { "action": "toggle" }
        }
      ]
    }
  ] }"""

internal const val PRINT_WATCH_WIDGET =
  """{ "id": "print-watch", "groups": [
    {
      "each": "device",
      "match": { "integration": "bambu_lab", "translation_key": "print_progress" },
      "cards": [{ "type": "custom:ha-bambulab-print_status-card", "printer": "{device.id}" }]
    }
  ] }"""

/** The camera named for a door, else any camera, else the lock. */
internal const val FRONT_DOOR_WIDGET =
  """{ "id": "front-door", "groups": [
    {
      "each": "entity",
      "match": { "domain": "camera", "integration": "!bambu_lab", "entity_id": "*door*" },
      "where": [{ "not": ["unavailable"] }],
      "sort": { "by": "name" },
      "cards": [{ "type": "picture-entity", "entity": "{entity}", "show_state": false }]
    },
    {
      "each": "entity",
      "match": { "domain": "camera", "integration": "!bambu_lab" },
      "where": [{ "not": ["unavailable"] }],
      "sort": { "by": "name" },
      "cards": [{ "type": "picture-entity", "entity": "{entity}", "show_state": false }]
    },
    {
      "each": "entity",
      "match": { "domain": "lock" },
      "sort": { "by": "name" },
      "cards": [{ "type": "tile", "entity": "{entity}", "tap_action": { "action": "more-info" } }]
    }
  ] }"""

/** What is playing, else what was paused, else any player. */
internal const val NOW_PLAYING_WIDGET =
  """{ "id": "now-playing", "groups": [
    {
      "each": "entity",
      "match": { "domain": "media_player" },
      "where": [{ "state": ["playing", "buffering"] }],
      "sort": { "by": "changed", "descending": true },
      "cards": [{ "type": "media-control", "entity": "{entity}" }]
    },
    {
      "each": "entity",
      "match": { "domain": "media_player" },
      "where": [{ "state": ["paused"] }],
      "sort": { "by": "changed", "descending": true },
      "cards": [{ "type": "media-control", "entity": "{entity}" }]
    },
    {
      "each": "entity",
      "match": { "domain": "media_player" },
      "where": [{ "not": ["unavailable"] }],
      "sort": { "by": "name" },
      "cards": [{ "type": "media-control", "entity": "{entity}" }]
    }
  ] }"""

internal const val BATTERY_CHECK_WIDGET =
  """{ "id": "battery-check", "groups": [
    {
      "each": "all",
      "match": { "domain": "sensor", "device_class": "battery" },
      "where": [{ "above": -1 }],
      "sort": { "by": "state" },
      "limit": 4,
      "cards": [{ "type": "entities", "title": "Emptiest batteries", "entities": "{entities}" }]
    }
  ] }"""
