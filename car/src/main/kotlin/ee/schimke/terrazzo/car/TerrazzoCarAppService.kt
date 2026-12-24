package ee.schimke.terrazzo.car

import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SessionInfo
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/**
 * What an app gives the car's screens. Its [android.app.Application] implements this: the phone
 * app, which Android Auto shows on the car's display, and the app installed in a car that runs
 * Android Automotive.
 */
interface CarApp {
  val carHome: CarHome

  val carAgent: CarAgent

  fun carVoice(carContext: CarContext): CarVoice = CarContextVoice(carContext)

  /** What [screen] shows while nobody is signed in: how to, which differs by where the app runs. */
  fun signedOut(screen: Screen): Template

  /**
   * What the list of dashboards ends with, such as signing out where there is no phone to do it.
   */
  fun accountRows(screen: Screen): List<Row> = emptyList()
}

internal val CarContext.carApp: CarApp
  get() = applicationContext as CarApp

/** Terrazzo in a car: the entry both Android Auto and Android Automotive start. */
class TerrazzoCarAppService : CarAppService() {
  override fun createHostValidator(): HostValidator =
    if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
      HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
    else
      HostValidator.Builder(applicationContext)
        .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
        .build()

  override fun onCreateSession(sessionInfo: SessionInfo): Session = TerrazzoCarSession()
}

class TerrazzoCarSession : Session() {
  override fun onCreateScreen(intent: Intent): Screen {
    val home = carContext.carApp.carHome
    lifecycle.addObserver(
      object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) = home.attach()

        override fun onStop(owner: LifecycleOwner) = home.detach()
      },
    )
    return DashboardScreen(carContext)
  }
}
