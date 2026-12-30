package ee.schimke.terrazzo.core.widget

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import ee.schimke.ha.model.CardConfig
import ee.schimke.terrazzo.core.di.AppScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * Persisted per-widget configuration.
 *
 * Each installed widget keeps enough data to re-render its `.rc`:
 * - `baseUrl`: which HA instance to pull state from,
 * - `cardType` + `cardJson`: the Lovelace card config,
 * - `live`: whether it keeps up with Home Assistant while the app is closed (live updates, off
 *   until the user turns it on; `docs/architecture/live-widget-updates.md`),
 * - `origin*`: the dashboard the widget was made on and the card pressed there ([Origin]), so a tap
 *   on the widget can open the app on that card. Widgets installed before it was kept have none.
 *
 * - `deviceApp`: for a widget of a device app's own provider, which app and whether it picks its
 *   card by itself ([DeviceAppWidget]).
 *
 * Cards pinned from a dashboard are capped at 5 (product requirement). The cap is enforced on
 * write; the widget provider itself doesn't care. A device app's widgets come from the launcher's
 * own widget list, and don't count.
 */
@SingleIn(AppScope::class)
@Inject
class WidgetStore(private val context: Context) {

  data class Entry(
    val widgetId: Int,
    val baseUrl: String,
    val card: CardConfig,
    val liveUpdates: Boolean = false,
    val origin: Origin? = null,
    val designProblem: DesignProblem? = null,
    val deviceApp: DeviceAppWidget? = null,
  )

  /**
   * A widget of the device app [appId]'s own provider. While [automatic], the app picks its card
   * from the home as it is now, and [Entry.card] is the last one it picked; otherwise the person
   * chose that card.
   */
  data class DeviceAppWidget(val appId: String, val automatic: Boolean = true)

  /**
   * Why a widget whose card names a design was last drawn as its plain, built-in card instead.
   * [detail] is the reason in full, as the logs view has it.
   */
  data class DesignProblem(val kind: Kind, val detail: String) {
    enum class Kind {
      /** Card designs are off: there is no design server to take one from. */
      DesignsOff,
      /** The design isn't in the phone's cache. */
      Missing,
      /** The design is here, but not for this card, its colours or its card style. */
      NoMatch,
      /** The launcher can't draw the design. */
      NotDrawable,
    }
  }

  /**
   * Where a widget came from: the dashboard ([dashboardUrlPath], null for Home Assistant's default
   * one) and the card long-pressed on it. That card is the dashboard's own, so the app can find it
   * again; the widget's [Entry.card] may be a part of it, or renamed.
   */
  data class Origin(val dashboardUrlPath: String?, val card: CardConfig)

  val installed: Flow<List<Entry>>
    get() = context.store.data.map { prefs -> prefs.allEntries() }

  /** The widgets that count towards [MAX_WIDGETS]. */
  suspend fun count(): Int = installed.first().pinned().size

  suspend fun isFull(): Boolean = count() >= MAX_WIDGETS

  suspend fun put(
    widgetId: Int,
    baseUrl: String,
    card: CardConfig,
    liveUpdates: Boolean = false,
    origin: Origin? = null,
    deviceApp: DeviceAppWidget? = null,
  ) {
    context.store.edit { prefs ->
      prefs.putEntry(
        Entry(widgetId, baseUrl, card, liveUpdates, origin, deviceApp = deviceApp),
      )
    }
  }

  suspend fun get(widgetId: Int): Entry? = context.store.data.first().readEntry(widgetId)

  /**
   * Records how [widgetId]'s design was last drawn: [problem], or null once it draws. Writes only a
   * change, since a widget is redrawn often, and nothing for a widget that has no row.
   */
  suspend fun setDesignProblem(widgetId: Int, problem: DesignProblem?) {
    val entry = get(widgetId) ?: return
    if (entry.designProblem == problem) return
    context.store.edit { prefs ->
      if (prefs.readEntry(widgetId) != null) prefs.putDesignProblem(widgetId, problem)
    }
  }

  suspend fun remove(widgetId: Int) {
    context.store.edit { prefs -> prefs.removeEntry(widgetId) }
  }

  /**
   * Drops every persisted entry whose widget id is not in [liveIds], returning the number of
   * orphaned rows pruned.
   *
   * [liveIds] is the authoritative set the launcher reports via
   * `AppWidgetManager.getAppWidgetIds()`. Removing a widget from the home screen normally routes
   * through `AppWidgetProvider.onDeleted`, but that callback is easy to miss — the app may not be
   * alive when the user drags the widget off, the launcher's data can be cleared, or a pin offered
   * for a temporary install is dropped. Without this reconcile the rows leak and [count] keeps
   * charging for widgets that no longer exist, eventually wedging the cap at "0 of 5 slots free".
   * Treat the launcher as the source of truth and prune to it.
   */
  suspend fun retainOnly(liveIds: Set<Int>): Int {
    var pruned = 0
    context.store.edit { prefs ->
      val storedIds = prefs.asMap().keys.mapNotNull { widgetIdFromKey(it.name) }.distinct()
      for (id in storedIds) {
        if (id !in liveIds) {
          prefs.removeEntry(id)
          pruned++
        }
      }
    }
    return pruned
  }

  /**
   * Moves each row from `oldIds[i]` to `newIds[i]`: a backup restored onto a new device or launcher
   * gives the same widgets new ids (`AppWidgetProvider.onRestored`), and without this every
   * restored widget would render blank while its old row leaked.
   */
  suspend fun remap(oldIds: IntArray, newIds: IntArray) {
    context.store.edit { prefs ->
      val moved =
        oldIds.zip(newIds).mapNotNull { (old, new) -> prefs.readEntry(old)?.let { new to it } }
      for (old in oldIds) prefs.removeEntry(old)
      for ((new, entry) in moved) prefs.putEntry(entry.copy(widgetId = new))
    }
  }

  private fun Preferences.allEntries(): List<Entry> =
    asMap()
      .keys
      .mapNotNull { k -> widgetIdFromKey(k.name) }
      .distinct()
      .mapNotNull { id -> readEntry(id) }

  private fun Preferences.readEntry(widgetId: Int): Entry? {
    val baseUrl = this[baseUrlKey(widgetId)] ?: return null
    val cardType = this[cardTypeKey(widgetId)] ?: return null
    val cardJson = this[cardJsonKey(widgetId)] ?: return null
    return Entry(
      widgetId = widgetId,
      baseUrl = baseUrl,
      card = cardOf(cardType, cardJson),
      liveUpdates = this[liveKey(widgetId)] == true,
      origin = readOrigin(widgetId),
      designProblem = readDesignProblem(widgetId),
      deviceApp =
        this[deviceAppKey(widgetId)]?.let {
          DeviceAppWidget(it, automatic = this[deviceAppChosenKey(widgetId)] != true)
        },
    )
  }

  private fun Preferences.readDesignProblem(widgetId: Int): DesignProblem? {
    val name = this[designProblemKey(widgetId)] ?: return null
    // A kind another version of the app wrote is read as none; the next redraw writes this one's.
    val kind = DesignProblem.Kind.entries.firstOrNull { it.name == name } ?: return null
    return DesignProblem(kind, this[designProblemDetailKey(widgetId)].orEmpty())
  }

  private fun MutablePreferences.putDesignProblem(widgetId: Int, problem: DesignProblem?) {
    if (problem == null) {
      remove(designProblemKey(widgetId))
      remove(designProblemDetailKey(widgetId))
    } else {
      this[designProblemKey(widgetId)] = problem.kind.name
      this[designProblemDetailKey(widgetId)] = problem.detail
    }
  }

  private fun Preferences.readOrigin(widgetId: Int): Origin? {
    val cardType = this[originCardTypeKey(widgetId)] ?: return null
    val cardJson = this[originCardJsonKey(widgetId)] ?: return null
    return runCatching { Origin(this[originDashboardKey(widgetId)], cardOf(cardType, cardJson)) }
      .getOrNull()
  }

  private fun MutablePreferences.putEntry(entry: Entry) {
    val id = entry.widgetId
    this[baseUrlKey(id)] = entry.baseUrl
    this[cardTypeKey(id)] = entry.card.type
    this[cardJsonKey(id)] = json.encodeToString(JsonObject.serializer(), entry.card.raw)
    // Off is the default, so it is stored only when on.
    if (entry.liveUpdates) this[liveKey(id)] = true else remove(liveKey(id))
    putDesignProblem(id, entry.designProblem)
    putDeviceApp(id, entry.deviceApp)
    val origin = entry.origin
    if (origin == null) {
      removeOrigin(id)
    } else {
      // The default dashboard has no url path: no key.
      origin.dashboardUrlPath?.let { this[originDashboardKey(id)] = it }
        ?: remove(originDashboardKey(id))
      this[originCardTypeKey(id)] = origin.card.type
      this[originCardJsonKey(id)] = json.encodeToString(JsonObject.serializer(), origin.card.raw)
    }
  }

  private fun MutablePreferences.removeEntry(widgetId: Int) {
    remove(baseUrlKey(widgetId))
    remove(cardTypeKey(widgetId))
    remove(cardJsonKey(widgetId))
    remove(liveKey(widgetId))
    putDesignProblem(widgetId, null)
    putDeviceApp(widgetId, null)
    removeOrigin(widgetId)
  }

  private fun MutablePreferences.putDeviceApp(widgetId: Int, deviceApp: DeviceAppWidget?) {
    if (deviceApp == null) remove(deviceAppKey(widgetId))
    else this[deviceAppKey(widgetId)] = deviceApp.appId
    if (deviceApp?.automatic == false) this[deviceAppChosenKey(widgetId)] = true
    else remove(deviceAppChosenKey(widgetId))
  }

  private fun MutablePreferences.removeOrigin(widgetId: Int) {
    remove(originDashboardKey(widgetId))
    remove(originCardTypeKey(widgetId))
    remove(originCardJsonKey(widgetId))
  }

  companion object {
    const val MAX_WIDGETS = 5

    /** Those of [this] that are cards pinned from a dashboard: what [MAX_WIDGETS] limits. */
    fun List<Entry>.pinned(): List<Entry> = filter { it.deviceApp == null }

    private val Context.store by preferencesDataStore(name = "terrazzo_widgets")
    private val json = Json { ignoreUnknownKeys = true }

    private fun baseUrlKey(id: Int) = stringPreferencesKey("widget.$id.baseUrl")

    private fun cardTypeKey(id: Int) = stringPreferencesKey("widget.$id.cardType")

    private fun cardJsonKey(id: Int) = stringPreferencesKey("widget.$id.cardJson")

    private fun liveKey(id: Int) = booleanPreferencesKey("widget.$id.live")

    private fun originDashboardKey(id: Int) = stringPreferencesKey("widget.$id.originDashboard")

    private fun originCardTypeKey(id: Int) = stringPreferencesKey("widget.$id.originCardType")

    private fun originCardJsonKey(id: Int) = stringPreferencesKey("widget.$id.originCardJson")

    private fun designProblemKey(id: Int) = stringPreferencesKey("widget.$id.designProblem")

    private fun designProblemDetailKey(id: Int) =
      stringPreferencesKey("widget.$id.designProblemDetail")

    private fun deviceAppKey(id: Int) = stringPreferencesKey("widget.$id.deviceApp")

    private fun deviceAppChosenKey(id: Int) = booleanPreferencesKey("widget.$id.deviceAppChosen")

    private fun cardOf(type: String, cardJson: String) =
      CardConfig(type = type, raw = json.parseToJsonElement(cardJson) as JsonObject)

    private val keyPattern = Regex("""widget\.(\d+)\.""")

    private fun widgetIdFromKey(name: String): Int? =
      keyPattern.find(name)?.groupValues?.getOrNull(1)?.toIntOrNull()
  }
}
