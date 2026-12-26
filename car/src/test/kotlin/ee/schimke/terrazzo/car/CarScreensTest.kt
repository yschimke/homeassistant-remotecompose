package ee.schimke.terrazzo.car

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.car.app.CarContext
import androidx.car.app.HandshakeInfo
import androidx.car.app.OnDoneCallback
import androidx.car.app.Screen
import androidx.car.app.ScreenManager
import androidx.car.app.model.Action
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridSection
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.Header
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.OnClickDelegate
import androidx.car.app.model.Row
import androidx.car.app.model.SectionedItemTemplate
import androidx.car.app.model.Template
import androidx.car.app.serialization.Bundleable
import androidx.car.app.serialization.ListDelegate
import androidx.car.app.testing.TestCarContext
import androidx.lifecycle.Lifecycle
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.createGraphFactory
import ee.schimke.terrazzo.core.auth.TokenVault
import ee.schimke.terrazzo.core.cache.OfflineCache
import ee.schimke.terrazzo.core.di.AppScope
import ee.schimke.terrazzo.core.prefs.PreferencesStore
import ee.schimke.terrazzo.core.session.DemoData
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@DependencyGraph(scope = AppScope::class)
interface TestCarGraph {
  val carHome: CarHome
  val preferences: PreferencesStore
  val tokenVault: TokenVault
  val offlineCache: OfflineCache

  @DependencyGraph.Factory
  fun interface Factory {
    fun create(@Provides context: Context): TestCarGraph
  }
}

class TestCarApplication : Application(), CarApp {
  val graph by lazy { createGraphFactory<TestCarGraph.Factory>().create(this) }
  override val carHome
    get() = graph.carHome

  var agentStatus: Flow<CarAgentStatus> = flowOf(CarAgentStatus.Ready)
  val asked = mutableListOf<String>()
  var answer = CompletableDeferred("All closed")
  override val carAgent =
    object : CarAgent {
      override val status
        get() = agentStatus

      override suspend fun ask(question: String): String {
        asked += question
        return answer.await()
      }
    }

  val said = mutableListOf<String>()
  var heard: CompletableDeferred<String?>? = null

  override fun carVoice(carContext: CarContext) =
    object : CarVoice {
      override val canListen = heard != null
      override val allowed = true

      override suspend fun listen(): String? = heard?.await()

      override suspend fun speak(text: String) {
        said += text
      }

      override fun close() = Unit
    }

  override fun signedOut(screen: Screen): Template =
    MessageTemplate.Builder("Sign in")
      .setHeader(Header.Builder().setStartHeaderAction(Action.APP_ICON).build())
      .build()
}

/** The car's screens, on demo mode's made-up home. */
val CarScreensTest by testSuite {
  robolectricTestSuite<CarScreensTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        application = TestCarApplication::class
      },
  )
}

internal class CarScreensTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object {
          val app = RuntimeEnvironment.getApplication() as TestCarApplication

          val car = TestCarContext.createCarContext(app).apply { updateApi(8) }

          val screens
            get() = car.getCarService(ScreenManager::class.java)

          fun demo() {
            DemoData.actionRouter.reset()
            // A screen can only be left while the app is running.
            car.lifecycleOwner.registry.currentState = Lifecycle.State.RESUMED
            runBlocking {
              app.graph.preferences.setDemoMode(true)
              // Another test may have opened another dashboard.
              app.graph.preferences.clearLastViewedDashboard()
            }
          }

          fun leave() = app.carHome.detach()

          fun dashboard(): DashboardScreen {
            val screen = DashboardScreen(car)
            screens.push(screen)
            app.carHome.attach()
            until { app.carHome.state.value.groups != null }
            return screen
          }

          fun garage() =
            app.carHome.state.value.groups!!
              .flatMap { it.tiles }
              .first { it.entityId.startsWith("cover.") }
        }
        .apply { demo() }
    } closeWith
      {
        leave()
      } asContextForEach
      {
        test("signed out it says how to sign in") {
          runBlocking { app.graph.preferences.setDemoMode(false) }
          val screen = DashboardScreen(car)
          screens.push(screen)
          app.carHome.attach()
          until { app.carHome.state.value.stage == CarHomeState.Stage.SignedOut }
          assertEquals(
            "Sign in",
            assertIs<MessageTemplate>(screen.onGetTemplate()).message.toString(),
          )
        }

        /**
         * On the phone, between two looks: the car must not go on with the last account's
         * connection.
         */
        test("another account at the same address is another sign in") {
          InMemoryAndroidKeyStore.install()
          val address = "http://127.0.0.1:1"
          val home = app.carHome
          runBlocking {
            app.graph.preferences.setDemoMode(false)
            app.graph.offlineCache.setLastInstance(address)
            app.graph.tokenVault.put(address, "first")
          }
          home.attach()
          until { home.session.value != null }
          val first = home.session.value
          val signIns = home.signIns
          shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(11))
          assertEquals(first, home.session.value)

          // Not blocking this thread, which the car's own look at the sign-in needs too.
          CoroutineScope(Dispatchers.IO).launch { app.graph.tokenVault.put(address, "second") }
          until { home.session.value.let { it != null && it !== first } }
          assertEquals(signIns + 1, home.signIns)
        }

        test("the dashboard has buttons and readings") {
          val screen = dashboard()
          assertEquals(
            "Security",
            assertIs<SectionedItemTemplate>(screen.onGetTemplate()).header!!.title.toString(),
          )
          assertTrue(screen.buttons().any { it.title.toString() == garage().name })
        }

        test("a car without sections gets one grid") {
          car.updateApi(7)
          assertIs<GridTemplate>(dashboard().onGetTemplate())
        }

        /**
         * The demo is always connected, but a car that has gone away is not: what it kept says so.
         */
        test("a car without sections says too when it is not connected") {
          car.updateApi(7)
          val screen = dashboard()
          fun titles() =
            assertIs<GridTemplate>(screen.onGetTemplate()).singleList!!.items.map {
              (it as GridItem).title.toString()
            }
          assertTrue("Not connected" !in titles())
          app.carHome.detach()
          shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31))
          assertEquals("Not connected", titles().first())
          assertEquals(6, titles().size)
          app.carHome.attach()
        }

        test("the garage door opens after the question") {
          val screen = dashboard()
          assertEquals("Closed", garage().value)
          screen.buttons().first { it.title.toString() == garage().name }.onClickDelegate.click()
          val confirm = assertIs<ConfirmScreen>(screens.top)
          val question = assertIs<MessageTemplate>(confirm.onGetTemplate())
          // Nothing has moved, and the app's lock is told about in the same question.
          assertEquals("Closed", garage().value)
          assertTrue("also unlocks" in question.message.toString())
          question.actions.first().onClickDelegate.click()
          until { garage().value != "Closed" }
          assertEquals(screen, screens.top)
          assertEquals("Opening", garage().value)
        }

        /** The phone may sign in elsewhere meanwhile, to a home whose door has the same name. */
        test("a question about one home opens nothing in another") {
          val screen = dashboard()
          screen.buttons().first { it.title.toString() == garage().name }.onClickDelegate.click()
          val question = assertIs<MessageTemplate>(screens.top.onGetTemplate())
          app.carHome.signInChanged()
          until { app.carHome.state.value.groups != null }
          question.actions.first().onClickDelegate.click()
          shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
          assertEquals("Closed", garage().value)
          assertEquals(screen, screens.top)
        }

        test("another dashboard opens and is remembered") {
          dashboard()
          val list = DashboardsScreen(car)
          screens.push(list)
          val rows =
            assertIs<ListTemplate>(list.onGetTemplate()).singleList!!.items.map { it as Row }
          rows.first { it.title.toString() == "Climate" }.onClickDelegate.click()
          until { app.carHome.state.value.run { dashboard?.title == "Climate" && groups != null } }
          until { runBlocking { app.graph.preferences.lastViewedDashboardNow() } == "climate" }
        }

        /** The demo home has seven dashboards, and a car lists six rows. */
        test("dashboards past the cars limit are on the next page") {
          dashboard()
          fun rows(screen: Screen) =
            assertIs<ListTemplate>(screen.onGetTemplate()).singleList!!.items.map { it as Row }
          val first = DashboardsScreen(car)
          screens.push(first)
          assertEquals(6, rows(first).size)
          rows(first)
            .last()
            .also { assertEquals("More", it.title.toString()) }
            .onClickDelegate
            .click()
          val next = assertIs<DashboardsScreen>(screens.top)
          val titles = (rows(first).dropLast(1) + rows(next)).map { it.title.toString() }
          assertEquals(app.carHome.state.value.dashboards.map { it.title }, titles)
        }

        test("a spoken question is asked and its answer read out") {
          app.heard = CompletableDeferred()
          app.answer = CompletableDeferred()
          dashboard()
          screens.push(AskScreen(car))
          until { screens.top is ReplyScreen }
          val reply = screens.top as ReplyScreen
          assertTrue(assertIs<MessageTemplate>(reply.onGetTemplate()).isLoading)
          app.heard!!.complete("is the garage closed")
          until { app.asked.isNotEmpty() }
          app.answer.complete("Yes, it is.")
          until { app.said.isNotEmpty() }
          assertEquals(listOf("is the garage closed"), app.asked)
          val shown = assertIs<MessageTemplate>(reply.onGetTemplate())
          assertEquals("Yes, it is.", shown.message.toString())
          assertEquals("Ask again", shown.actions.single().title.toString())
        }

        test("turning to the map stops listening") {
          app.heard = CompletableDeferred()
          dashboard()
          val ask = AskScreen(car)
          screens.push(ask)
          until { screens.top is ReplyScreen }
          car.lifecycleOwner.registry.currentState = Lifecycle.State.CREATED
          until { screens.top == ask }
          app.heard!!.complete("is the garage closed")
          until { true }
          assertEquals(emptyList(), app.asked)
        }

        test("an answer that comes over the map is shown but not read out") {
          app.heard = CompletableDeferred("is the garage closed" as String?)
          app.answer = CompletableDeferred()
          dashboard()
          screens.push(AskScreen(car))
          until { app.asked.isNotEmpty() }
          val reply = assertIs<ReplyScreen>(screens.top)
          car.lifecycleOwner.registry.currentState = Lifecycle.State.CREATED
          app.answer.complete("Yes, it is.")
          until { !assertIs<MessageTemplate>(reply.onGetTemplate()).isLoading }
          assertEquals(
            "Yes, it is.",
            assertIs<MessageTemplate>(reply.onGetTemplate()).message.toString(),
          )
          assertEquals(emptyList(), app.said)
        }

        test("silence goes back to the questions") {
          app.heard = CompletableDeferred(null as String?)
          dashboard()
          val ask = AskScreen(car)
          screens.push(ask)
          until {
            ask.onGetTemplate().let { it is ListTemplate && !it.isLoading } && screens.top == ask
          }
          assertEquals(emptyList(), app.asked)
          val rows = assertIs<ListTemplate>(ask.onGetTemplate()).singleList!!.items
          assertEquals(1 + CAR_QUESTIONS.size, rows.size)
        }

        test("without an assistant it says why") {
          app.agentStatus = flowOf(CarAgentStatus.Unavailable.Demo)
          dashboard()
          val ask = AskScreen(car)
          screens.push(ask)
          until { ask.onGetTemplate() is MessageTemplate }
          assertNull((screens.top as? ReplyScreen))
        }
      }
  })

private fun TestCarContext.updateApi(level: Int) = updateHandshakeInfo(HandshakeInfo("host", level))

/** Runs what is posted until [ready], which other threads' work may take a moment to be. */
private fun until(ready: () -> Boolean) {
  repeat(400) {
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
    if (ready()) return
    Thread.sleep(20)
  }
  assertTrue(
    ready(),
    "still waiting: ${(RuntimeEnvironment.getApplication() as TestCarApplication).carHome.state.value}",
  )
}

private fun OnClickDelegate?.click() = this!!.sendClick(object : OnDoneCallback {})

private fun DashboardScreen.buttons(): List<GridItem> =
  assertIs<SectionedItemTemplate>(onGetTemplate())
    .sections
    .filterIsInstance<GridSection>()
    .flatMap { section -> section.itemsDelegate.items() }

@Suppress("UNCHECKED_CAST")
private fun <T> ListDelegate<T>.items(): List<T> {
  var found = emptyList<T>()
  requestItemRange(
    0,
    size - 1,
    object : OnDoneCallback {
      override fun onSuccess(response: Bundleable?) {
        found = response!!.get() as List<T>
      }
    },
  )
  shadowOf(Looper.getMainLooper()).idle()
  return found
}
