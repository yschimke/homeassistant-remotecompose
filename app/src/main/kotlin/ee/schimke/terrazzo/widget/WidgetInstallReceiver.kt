package ee.schimke.terrazzo.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.android.BroadcastReceiverKey
import ee.schimke.ha.model.CardConfig
import ee.schimke.terrazzo.core.di.AppScope
import ee.schimke.terrazzo.core.widget.WidgetStore
import ee.schimke.terrazzo.terrazzoGraph
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * Fired by Android after the user confirms a `requestPinAppWidget` dialog. Android fills in
 * `EXTRA_APPWIDGET_ID`; we persist the mapping from that id → HA card config into [WidgetStore],
 * then nudge the provider to publish the first frame.
 */
@ContributesIntoMap(
  AppScope::class,
  binding<BroadcastReceiver>(),
)
@BroadcastReceiverKey
// The no-arg constructor is for when there is no graph to inject from: a process started with a
// plain
// Application (a backup or restore, or a Robolectric test).
class WidgetInstallReceiver() : BroadcastReceiver() {
  private var injectedStore: WidgetStore? = null

  @Inject
  constructor(store: WidgetStore) : this() {
    this.injectedStore = store
  }

  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != ACTION_PIN_CONFIRMED) return

    val widgetId =
      intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
    if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
      Log.w(TAG, "pin callback fired without an appWidgetId")
      return
    }

    val baseUrl = intent.getStringExtra(EXTRA_BASE_URL).orEmpty()
    val cardType = intent.getStringExtra(EXTRA_CARD_TYPE) ?: return
    val cardJson = intent.getStringExtra(EXTRA_CARD_JSON) ?: return
    val card = CardConfig(type = cardType, raw = json.parseToJsonElement(cardJson) as JsonObject)
    val store = injectedStore ?: context.terrazzoGraph().widgetStore
    runBlocking {
      // Reconcile against the launcher first so rows left behind by
      // widgets the user already removed don't count toward the cap
      // and reject this fresh install.
      WidgetSync.reconcile(context)
      if (store.isFull()) {
        // Hit the cap between when the user tapped "Add" and
        // when the launcher confirmed. Drop the oldest install
        // rather than refusing silently.
        // TODO: ask the user which install to replace.
        Log.w(TAG, "widget cap hit; keeping existing installs and skipping new id=$widgetId")
        return@runBlocking
      }
      store.put(widgetId, baseUrl, card, origin = originOf(intent))
      WidgetRoutineRefreshWorker.sync(context)
    }

    // Kick the provider so the first frame ships now instead of
    // waiting for the next framework poll.
    val kick =
      Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE).apply {
        component = android.content.ComponentName(context, TerrazzoWidgetProvider::class.java)
        putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(widgetId))
      }
    context.sendBroadcast(kick)
  }

  companion object {
    const val ACTION_PIN_CONFIRMED = "ee.schimke.terrazzo.WIDGET_PIN_CONFIRMED"
    const val EXTRA_BASE_URL = "terrazzo.baseUrl"
    const val EXTRA_CARD_TYPE = "terrazzo.cardType"
    const val EXTRA_CARD_JSON = "terrazzo.cardJson"
    private const val EXTRA_ORIGIN_DASHBOARD = "terrazzo.originDashboard"
    private const val EXTRA_ORIGIN_CARD_TYPE = "terrazzo.originCardType"
    private const val EXTRA_ORIGIN_CARD_JSON = "terrazzo.originCardJson"

    /** Adds the dashboard and card the widget is made from ([WidgetStore.Origin]) to [intent]. */
    fun putOrigin(intent: Intent, origin: WidgetStore.Origin) {
      // The default dashboard has no url path: no extra.
      origin.dashboardUrlPath?.let { intent.putExtra(EXTRA_ORIGIN_DASHBOARD, it) }
      intent.putExtra(EXTRA_ORIGIN_CARD_TYPE, origin.card.type)
      intent.putExtra(
        EXTRA_ORIGIN_CARD_JSON,
        json.encodeToString(JsonObject.serializer(), origin.card.raw),
      )
    }

    private fun originOf(intent: Intent): WidgetStore.Origin? {
      val type = intent.getStringExtra(EXTRA_ORIGIN_CARD_TYPE) ?: return null
      val cardJson = intent.getStringExtra(EXTRA_ORIGIN_CARD_JSON) ?: return null
      return runCatching {
        WidgetStore.Origin(
          dashboardUrlPath = intent.getStringExtra(EXTRA_ORIGIN_DASHBOARD),
          card = CardConfig(type = type, raw = json.parseToJsonElement(cardJson) as JsonObject),
        )
      }
        .getOrNull()
    }

    private const val TAG = "WidgetInstallReceiver"
    private val json = Json { ignoreUnknownKeys = true }
  }
}
