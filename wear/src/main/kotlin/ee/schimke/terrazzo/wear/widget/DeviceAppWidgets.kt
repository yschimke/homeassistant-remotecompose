@file:Suppress("RestrictedApi", "RestrictedApiAndroidX")

package ee.schimke.terrazzo.wear.widget

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.glance.wear.AssociateWithGlanceWearWidget
import androidx.glance.wear.GlanceWearWidget
import androidx.glance.wear.GlanceWearWidgetService
import ee.schimke.terrazzo.wear.sync.WearOfflineStore
import ee.schimke.terrazzo.wearsync.proto.WearDeviceApp
import ee.schimke.terrazzo.wearsync.proto.WearDeviceApps

/**
 * The widget of a device app, one of Terrazzo's one-page apps for one kind of device. The phone
 * picks its card and sends it ([WearDeviceApps]), so there is nothing to choose; the watch's widget
 * list offers it while the app is turned on there ([enableDeviceAppWidgets]).
 */
abstract class DeviceAppWidget(val appId: String) : CardWidget() {
  override fun chosenCard(
    app: Context,
    store: WearOfflineStore,
    instanceId: Int,
  ): WearWidgetCard? =
    store
      .readDeviceApps()
      ?.apps
      ?.firstOrNull { it.id == appId }
      ?.let { WearWidgetCard(deviceAppCardKey(it.id), it.card) }
}

/** A device app's widget: its [service], and which of the watch's two sizes it is made for. */
internal class DeviceAppWidgetSpec(
  val id: String,
  val service: Class<out GlanceWearWidgetService>,
  val large: Boolean,
)

internal val DEVICE_APP_WIDGETS: List<DeviceAppWidgetSpec> =
  listOf(
    DeviceAppWidgetSpec("wled", WledWidgetService::class.java, large = false),
    DeviceAppWidgetSpec("print-watch", PrintWatchWidgetService::class.java, large = true),
    DeviceAppWidgetSpec("front-door", FrontDoorWidgetService::class.java, large = true),
    DeviceAppWidgetSpec("now-playing", NowPlayingWidgetService::class.java, large = false),
    DeviceAppWidgetSpec("battery-check", BatteryCheckWidgetService::class.java, large = true),
  )

/** The key a device app's card goes by where a pinned card's would be: in a widget's tap. */
internal fun deviceAppCardKey(id: String): String = "device-app:$id"

/** The app whose card goes by [cardKey], if it is one of [apps]. */
internal fun deviceAppOf(cardKey: String, apps: WearDeviceApps?): WearDeviceApp? =
  apps?.apps?.firstOrNull { deviceAppCardKey(it.id) == cardKey }

/** Lists the widgets of the [apps] turned on on the phone, and takes the others off the list. */
internal fun enableDeviceAppWidgets(context: Context, apps: WearDeviceApps?) {
  val on = apps?.apps.orEmpty().map { it.id }
  for (widget in DEVICE_APP_WIDGETS) enableWidgetProvider(context, widget.service, widget.id in on)
}

/** Offers a widget provider to the watch's widget list, or takes it off. */
internal fun enableWidgetProvider(context: Context, service: Class<*>, on: Boolean) {
  val pm = context.packageManager
  val name = ComponentName(context, service)
  val target =
    if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
  val current = runCatching { pm.getComponentEnabledSetting(name) }.getOrNull()
  if (current == target) return
  runCatching { pm.setComponentEnabledSetting(name, target, PackageManager.DONT_KILL_APP) }
    .onFailure { Log.w("WearWidgets", "setComponentEnabledSetting failed for $service", it) }
}

internal fun deviceAppWidgets(): List<DeviceAppWidget> =
  listOf(
    WledWidget(),
    PrintWatchWidget(),
    FrontDoorWidget(),
    NowPlayingWidget(),
    BatteryCheckWidget(),
  )

class WledWidget : DeviceAppWidget("wled")

@AssociateWithGlanceWearWidget(WledWidget::class)
class WledWidgetService : GlanceWearWidgetService() {
  override val widget: GlanceWearWidget = WledWidget()
}

class PrintWatchWidget : DeviceAppWidget("print-watch")

@AssociateWithGlanceWearWidget(PrintWatchWidget::class)
class PrintWatchWidgetService : GlanceWearWidgetService() {
  override val widget: GlanceWearWidget = PrintWatchWidget()
}

class FrontDoorWidget : DeviceAppWidget("front-door")

@AssociateWithGlanceWearWidget(FrontDoorWidget::class)
class FrontDoorWidgetService : GlanceWearWidgetService() {
  override val widget: GlanceWearWidget = FrontDoorWidget()
}

class NowPlayingWidget : DeviceAppWidget("now-playing")

@AssociateWithGlanceWearWidget(NowPlayingWidget::class)
class NowPlayingWidgetService : GlanceWearWidgetService() {
  override val widget: GlanceWearWidget = NowPlayingWidget()
}

class BatteryCheckWidget : DeviceAppWidget("battery-check")

@AssociateWithGlanceWearWidget(BatteryCheckWidget::class)
class BatteryCheckWidgetService : GlanceWearWidgetService() {
  override val widget: GlanceWearWidget = BatteryCheckWidget()
}
