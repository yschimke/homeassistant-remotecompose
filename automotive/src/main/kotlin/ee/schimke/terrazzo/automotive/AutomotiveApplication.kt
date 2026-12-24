package ee.schimke.terrazzo.automotive

import android.app.Application
import android.content.Context
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.Header
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.ParkedOnlyOnClickListener
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.lifecycle.lifecycleScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.createGraphFactory
import ee.schimke.terrazzo.car.CarAgent
import ee.schimke.terrazzo.car.CarApp
import ee.schimke.terrazzo.car.CarHome
import ee.schimke.terrazzo.car.CarIcons
import ee.schimke.terrazzo.car.HomeCarAgent
import ee.schimke.terrazzo.car.startOver
import ee.schimke.terrazzo.core.di.AppScope
import ee.schimke.terrazzo.core.prefs.PreferencesStore
import kotlinx.coroutines.launch

/** What the car's own app needs of Terrazzo: the home, and signing in to it. */
@DependencyGraph(scope = AppScope::class)
interface AutomotiveGraph {
  val carHome: CarHome
  val carSignIn: CarSignIn
  val preferences: PreferencesStore

  @DependencyGraph.Factory
  fun interface Factory {
    fun create(@Provides context: Context): AutomotiveGraph
  }
}

/** Terrazzo in a car that runs Android Automotive. */
class AutomotiveApplication : Application(), CarApp {
  val graph: AutomotiveGraph by lazy {
    createGraphFactory<AutomotiveGraph.Factory>().create(applicationContext)
  }

  override val carHome: CarHome
    get() = graph.carHome

  override val carAgent: CarAgent by lazy { HomeCarAgent(graph.carHome) }

  override fun signedOut(screen: Screen): Template =
    MessageTemplate.Builder(
        "See your Home Assistant dashboards and ask your home, right here. Sign in with the " +
          "address you use away from home.",
      )
      .setHeader(
        Header.Builder().setStartHeaderAction(Action.APP_ICON).setTitle("Terrazzo").build(),
      )
      .addAction(
        Action.Builder()
          .setTitle("Sign in")
          .setFlags(Action.FLAG_PRIMARY)
          .setBackgroundColor(CarColor.PRIMARY)
          .setOnClickListener(
            ParkedOnlyOnClickListener.create {
              screen.screenManager.push(SignInScreen(screen.carContext, graph.carSignIn))
            },
          )
          .build(),
      )
      .addAction(
        Action.Builder()
          .setTitle("Try the demo")
          .setOnClickListener {
            screen.lifecycleScope.launch { graph.preferences.setDemoMode(true) }
          }
          .build(),
      )
      .build()

  override fun accountRows(screen: Screen): List<Row> {
    val demo = carHome.state.value.demo
    return listOf(
      Row.Builder()
        .setTitle(if (demo) "Leave the demo" else "Sign out")
        .setImage(CarIcons.icon("logout"), Row.IMAGE_TYPE_ICON)
        .setOnClickListener(
          ParkedOnlyOnClickListener.create {
            screen.lifecycleScope.launch {
              graph.carSignIn.signOut()
              CarToast.makeText(
                  screen.carContext,
                  if (demo) "Left the demo" else "Signed out",
                  CarToast.LENGTH_SHORT,
                )
                .show()
              screen.screenManager.startOver(screen.carContext)
            }
          },
        )
        .build(),
    )
  }
}
