package ee.schimke.terrazzo.wear.sync

import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import ee.schimke.terrazzo.wear.widget.WearWidgetCardStore
import ee.schimke.terrazzo.wear.widget.enableDeviceAppWidgets
import ee.schimke.terrazzo.wear.widget.refreshAllCardWidgets
import ee.schimke.terrazzo.wear.widget.syncWidgetCardsFromDataLayer
import ee.schimke.terrazzo.wearsync.proto.DashboardData
import ee.schimke.terrazzo.wearsync.proto.PinnedCardSet
import ee.schimke.terrazzo.wearsync.proto.PinnedSectionSet
import ee.schimke.terrazzo.wearsync.proto.WearDeviceApps
import ee.schimke.terrazzo.wearsync.proto.WearSyncPaths
import ee.schimke.terrazzo.wearsync.proto.decodeProto
import ee.schimke.terrazzo.wearsync.proto.protoPayload
import kotlinx.coroutines.runBlocking

/**
 * Forgets what the phone deleted from the Data Layer while the watch app isn't running: on sign-out
 * the phone deletes the account's dashboards, values, pictures and pins, and a widget would
 * otherwise keep rendering them from [WearOfflineStore]. ([WearSyncRepository] does the same while
 * the app runs.)
 *
 * The manifest filter wakes this only for the rarely written items — dashboards, pins, sections,
 * settings, card designs, device apps and the phone's widget card choices — never for
 * `/wear/values` or pictures, which change on every refresh: see [forgottenOnDeletion]. A changed
 * design index redraws the widgets ([redrawsOnChange]), which read their new designs from the Data
 * Layer; so do new pins or sections, which a placed widget may show.
 *
 * Changed items are kept too ([persistChanged]), so the app opens on what the phone last sent
 * rather than on an older copy it replaces a moment later; and new pins or sections warm their
 * cards ([WearCardWarmup]), so opening the app finds their templates ready.
 */
class WearDataDeletionListenerService : WearableListenerService() {

  /** The watch's own Home Assistant token, sent while the app may not be running. */
  override fun onMessageReceived(event: MessageEvent) {
    if (event.path == WearSyncPaths.ACCESS_MESSAGE) acceptAccess(applicationContext, event.data)
  }

  override fun onDataChanged(events: DataEventBuffer) {
    val deleted =
      events.filter { it.type == DataEvent.TYPE_DELETED }.mapNotNull { it.dataItem.uri.path }
    val changedItems =
      events
        .filter { it.type == DataEvent.TYPE_CHANGED }
        .mapNotNull { event ->
          val path = event.dataItem.uri.path ?: return@mapNotNull null
          path to DataMapItem.fromDataItem(event.dataItem).dataMap.protoPayload()
        }
    val changed = changedItems.map { it.first }
    if (changedItems.isNotEmpty()) {
      val store = WearOfflineStore(applicationContext)
      runBlocking {
        val client = com.google.android.gms.wearable.Wearable.getDataClient(applicationContext)
        for ((path, payload) in changedItems) payload.read(client)?.let {
          store.persistChanged(path, it)
        }
      }
      // A device app turned on or off on the phone: its widget comes or goes at once, though the
      // watch app may not run for days.
      if (WearSyncPaths.DEVICE_APPS in changed) {
        enableDeviceAppWidgets(applicationContext, store.readDeviceApps())
      }
      // The phone chose a widget's card: take its choices and redraw.
      if (WearSyncPaths.WIDGET_CARDS in changed) {
        runBlocking {
          runCatching {
            if (syncWidgetCardsFromDataLayer(applicationContext)) {
              refreshAllCardWidgets(applicationContext)
            }
          }
        }
      }
      // Called on a background thread: capturing here costs the user nothing.
      if (warmsOnChange(changed)) {
        runBlocking { runCatching { WearCardWarmup.run(applicationContext) } }
      }
    }
    if (deleted.isEmpty()) {
      // New Wear designs or cards: the widgets read them from the Data Layer as they redraw.
      if (redrawsOnChange(changed)) {
        runBlocking { runCatching { refreshAllCardWidgets(applicationContext) } }
      }
      return
    }
    // Signed out: the watch's own Home Assistant token goes too, and the widgets' chosen cards.
    if (signsOut(deleted)) {
      WearAccessStore(applicationContext).clear()
      WearWidgetCardStore(applicationContext).clear()
    }
    val store = WearOfflineStore(applicationContext)
    for (path in forgottenOnDeletion(deleted)) {
      if (path == WearSyncPaths.PICTURE_PREFIX) store.forgetAllPictures() else store.forget(path)
    }
    if (WearSyncPaths.DEVICE_APPS in deleted || signsOut(deleted)) {
      enableDeviceAppWidgets(applicationContext, store.readDeviceApps())
    }
    // Called on a background thread: the widgets redraw from what is left before returning.
    runBlocking { runCatching { refreshAllCardWidgets(applicationContext) } }
  }
}

/**
 * What the watch forgets when the phone deletes the items at [deleted] paths: those, and — when one
 * is an account-wide item (pins, sections), which the phone deletes only on sign-out — the entity
 * values, every picture ([WearSyncPaths.PICTURE_PREFIX] standing for all of them) and the pinned
 * cards' Wear designs too, whose own deletions don't wake the listener service.
 */
internal fun forgottenOnDeletion(deleted: Collection<String>): List<String> {
  val signedOut = signsOut(deleted)
  val extra =
    if (signedOut) {
      listOf(
        WearSyncPaths.VALUES,
        WearSyncPaths.PICTURE_PREFIX,
        WearSyncPaths.SLOT_DESIGNS,
        WearSyncPaths.DEVICE_APPS,
      )
    } else emptyList()
  return (deleted + extra).distinct()
}

/**
 * Keeps the item the phone changed at [path] when it is one the app opens on and this service is
 * woken for: settings, designs, pins, sections, device apps and dashboards. An older phone's
 * `/wear/slots` is ignored. [WearSyncRepository] does the same while the app runs.
 *
 * Only a newer copy than the one kept replaces it ([newerThan]): each node that ever wrote a path
 * (a replaced phone, say) keeps its own item, and their events can arrive in any order.
 */
internal fun WearOfflineStore.persistChanged(path: String, bytes: ByteArray) {
  when {
    path == WearSyncPaths.SETTINGS ->
      newerThan(
          decodeProto<ee.schimke.terrazzo.wearsync.proto.WearSettings>(bytes),
          readSettings(),
          ee.schimke.terrazzo.wearsync.proto.WearSettings::updatedAtMs,
        )
        ?.let(::writeSettings)
    path == WearSyncPaths.SLOT_DESIGNS ->
      newerThan(
          decodeProto<ee.schimke.terrazzo.wearsync.proto.WearSlotDesigns>(bytes),
          readSlotDesigns(),
          ee.schimke.terrazzo.wearsync.proto.WearSlotDesigns::updatedAtMs,
        )
        ?.let(::writeSlotDesigns)
    path.startsWith(WearSyncPaths.DESIGN_PREFIX) ->
      decodeProto<ee.schimke.terrazzo.wearsync.proto.WearDesignBlob>(bytes)?.let(::writeDesign)
    path == WearSyncPaths.PINNED ->
      newerThan(decodeProto<PinnedCardSet>(bytes), readPinned(), PinnedCardSet::updatedAtMs)
        ?.let(::writePinned)
    path == WearSyncPaths.SECTIONS ->
      newerThan(
          decodeProto<PinnedSectionSet>(bytes),
          readSections(),
          PinnedSectionSet::updatedAtMs,
        )
        ?.let(::writeSections)
    path == WearSyncPaths.DEVICE_APPS ->
      newerThan(decodeProto<WearDeviceApps>(bytes), readDeviceApps(), WearDeviceApps::updatedAtMs)
        ?.let(::writeDeviceApps)
    path.startsWith(WearSyncPaths.DASHBOARD_PREFIX) ->
      decodeProto<DashboardData>(bytes)?.let { changed ->
        val kept = readAllDashboards().firstOrNull { it.urlPath == changed.urlPath }
        newerThan(changed, kept, DashboardData::updatedAtMs)?.let(::writeDashboard)
      }
  }
}

/** Whether the items changed at [changed] paths change the cards the app opens on. */
internal fun warmsOnChange(changed: Collection<String>): Boolean =
  WearSyncPaths.PINNED in changed || WearSyncPaths.SECTIONS in changed

/**
 * Whether the items changed at [changed] paths need the placed widgets redrawn: a design index, or
 * the pins or sections, whose cards a widget shows.
 */
internal fun redrawsOnChange(changed: Collection<String>): Boolean =
  WearSyncPaths.SETTINGS in changed ||
    changed.any { it.startsWith(WearSyncPaths.DESIGN_PREFIX) } ||
    WearSyncPaths.SLOT_DESIGNS in changed ||
    WearSyncPaths.PINNED in changed ||
    WearSyncPaths.SECTIONS in changed ||
    WearSyncPaths.DEVICE_APPS in changed

/**
 * Whether the phone deleting the items at [deleted] paths means it signed out: it deletes the
 * account-wide items (pins, sections, widget card choices, device apps) only then. (It deletes an
 * older build's `/wear/slots` then too, but never alone.)
 */
internal fun signsOut(deleted: Collection<String>): Boolean = deleted.any { it in SIGN_OUT_MARKERS }

private val SIGN_OUT_MARKERS =
  setOf(
    WearSyncPaths.PINNED,
    WearSyncPaths.SECTIONS,
    WearSyncPaths.WIDGET_CARDS,
    WearSyncPaths.DEVICE_APPS,
  )
