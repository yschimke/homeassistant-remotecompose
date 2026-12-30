package ee.schimke.terrazzo.devices

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import ee.schimke.ha.embed.AppTemplate
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.samples.BatteryCheck
import ee.schimke.ha.samples.FrontDoor
import ee.schimke.ha.samples.NowPlaying
import ee.schimke.ha.samples.PrintWatch
import ee.schimke.ha.samples.Sample
import ee.schimke.ha.samples.Wled
import ee.schimke.terrazzo.R
import ee.schimke.terrazzo.core.prefs.DeviceAppOffers
import ee.schimke.terrazzo.core.prefs.PreferencesStore
import ee.schimke.terrazzo.widget.TerrazzoWidgetProvider
import kotlin.reflect.KClass
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.flow.first

/**
 * One page of the home for one kind of device, inside Terrazzo: the embedding sample [sample] on
 * the sign-in Terrazzo already has. Anything more than its page (an entity's details, history,
 * settings) opens Terrazzo.
 */
internal class DeviceApp(
  val sample: Sample,
  val summary: String,
  val icon: Int,
  val activity: KClass<out Activity>,
  /** The manifest's `.devices.launcher.<alias>`. */
  val alias: String,
  /** Its launcher widget, listed while its icon is ([DeviceAppWidgets]). */
  val provider: KClass<out TerrazzoWidgetProvider>,
  widget: String,
) {
  val id: String = sample.app.id
  val name: String = sample.app.name

  /** What its widget looks for in the home, best first, as [Sample.app]'s template does. */
  val widget: AppTemplate by lazy { AppTemplate.parse(widget, id) }

  /** [widget], finding everything it picks from: what is off or past its limit now may be next. */
  val candidates: AppTemplate by lazy {
    this.widget.let { all ->
      all.copy(groups = all.groups.map { it.copy(where = emptyList(), limit = null) })
    }
  }

  /** What it says in a home with nothing for it. */
  val missing: String by lazy { AppTemplate.parse(sample.app.template, id).empty.orEmpty() }

  /** Whether it is for [entityId], as [snapshot] has it. */
  fun isFor(entityId: String, snapshot: HaSnapshot): Boolean =
    snapshot.states[entityId]?.let { sample.app.scope.includes(it, snapshot.devices[entityId]) } ==
      true
}

/**
 * The device apps, and their launcher icons and widgets. Each icon is an `<activity-alias>` and
 * each widget a `<receiver>` the manifest leaves off; the person's choice is kept in
 * [PreferencesStore.deviceAppLaunchers].
 */
internal object DeviceApps {
  /** In the order they are offered when an entity suits more than one. */
  val all: List<DeviceApp> =
    listOf(
      DeviceApp(
        Wled,
        "Your WLED light strips.",
        R.drawable.ic_launcher_app_wled_foreground,
        WledActivity::class,
        "Wled",
        WledWidgetProvider::class,
        WLED_WIDGET,
      ),
      DeviceApp(
        PrintWatch,
        "How your Bambu Lab print is going.",
        R.drawable.ic_launcher_app_print_watch_foreground,
        PrintWatchActivity::class,
        "PrintWatch",
        PrintWatchWidgetProvider::class,
        PRINT_WATCH_WIDGET,
      ),
      DeviceApp(
        FrontDoor,
        "Your cameras, doors and locks.",
        R.drawable.ic_launcher_app_front_door_foreground,
        FrontDoorActivity::class,
        "FrontDoor",
        FrontDoorWidgetProvider::class,
        FRONT_DOOR_WIDGET,
      ),
      DeviceApp(
        NowPlaying,
        "What is playing in every room.",
        R.drawable.ic_launcher_app_now_playing_foreground,
        NowPlayingActivity::class,
        "NowPlaying",
        NowPlayingWidgetProvider::class,
        NOW_PLAYING_WIDGET,
      ),
      DeviceApp(
        BatteryCheck,
        "Every battery in the home, emptiest first.",
        R.drawable.ic_launcher_app_battery_check_foreground,
        BatteryCheckActivity::class,
        "BatteryCheck",
        BatteryCheckWidgetProvider::class,
        BATTERY_CHECK_WIDGET,
      ),
    )

  fun open(context: Context, app: DeviceApp) =
    context.startActivity(
      Intent(context, app.activity.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

  /** Puts [app]'s icon and widget in the launcher, or takes them out. */
  suspend fun setLauncher(
    context: Context,
    preferences: PreferencesStore,
    app: DeviceApp,
    on: Boolean,
  ) {
    preferences.setDeviceAppLauncher(app.id, on)
    syncLaunchers(context, preferences)
  }

  /**
   * Makes the launcher match what the person chose. A widget is only ever turned off with its icon:
   * the launcher removes the ones placed.
   */
  suspend fun syncLaunchers(context: Context, preferences: PreferencesStore) {
    val chosen = preferences.deviceAppLaunchers.first()
    all.forEach { app ->
      setEnabled(context, launcher(context, app), app.id in chosen)
      setEnabled(
        context,
        DeviceAppWidgets.provider(context, app),
        app.id in chosen && DeviceAppWidgets.supported,
      )
    }
  }

  private fun setEnabled(context: Context, component: ComponentName, on: Boolean) {
    val wanted =
      if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
      else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
    if (context.packageManager.getComponentEnabledSetting(component) != wanted) {
      context.packageManager.setComponentEnabledSetting(
        component,
        wanted,
        PackageManager.DONT_KILL_APP,
      )
    }
  }

  fun launcher(context: Context, app: DeviceApp) =
    ComponentName(context.packageName, "ee.schimke.terrazzo.devices.launcher.${app.alias}")

  /**
   * The app to offer someone who just looked at or used [entityId]: one for it that has no icon and
   * wasn't offered before, and no more than one a day.
   */
  fun toOffer(
    entityId: String,
    snapshot: HaSnapshot,
    launchers: Set<String>,
    offers: DeviceAppOffers,
    nowMs: Long,
  ): DeviceApp? {
    if (nowMs - offers.lastAtMs < OFFER_EVERY.inWholeMilliseconds) return null
    return all.firstOrNull {
      it.id !in launchers && it.id !in offers.offered && it.isFor(entityId, snapshot)
    }
  }

  private val OFFER_EVERY = 1.days
}
