package ee.schimke.terrazzo.widget

import android.content.Intent
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.WidgetOpenApp
import ee.schimke.terrazzo.core.widget.WidgetStore
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * A widget's taps open the app on their target, once: its more-info and navigate targets, and the
 * card it was made from on its dashboard.
 */
val WidgetOpenRequestsTest by testSuite {
  robolectricTestSuite<WidgetOpenRequestsTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class WidgetOpenRequestsTestContent :
  RobolectricTestSuiteContent({
    test("widget taps target main activity not a launcher alias") {
      // A widget's PendingIntent outlives a launcher-icon switch, which disables the alias the
      // package's launch intent would have named.
      val intent = WidgetOpenRequests.launchIntent(context, HaAction.MoreInfo("light.kitchen"))
      assertEquals("ee.schimke.terrazzo.MainActivity", intent?.component?.className)
    }

    test("a more info tap opens the entity") {
      val intent = launchIntentFor(HaAction.MoreInfo("light.kitchen"))
      assertEquals(
        WidgetOpenRequests.Target.MoreInfo("light.kitchen"),
        WidgetOpenRequests.targetOf(intent),
      )
    }

    test("a navigate tap opens the dashboard path") {
      val intent = launchIntentFor(HaAction.Navigate("/lovelace/kitchen"))
      assertEquals(
        WidgetOpenRequests.Target.Navigate("/lovelace/kitchen"),
        WidgetOpenRequests.targetOf(intent),
      )
    }

    test("an other tap or an outside path opens nothing") {
      assertNull(WidgetOpenRequests.launchIntent(context, HaAction.Toggle("light.kitchen")))
      assertNull(
        WidgetOpenRequests.targetOf(
          Intent().putExtra(WidgetOpenRequests.EXTRA_NAVIGATE, "https://example.com"),
        ),
      )
      assertNull(WidgetOpenRequests.targetOf(null))
    }

    test("a target is opened once and a newer tap wins") {
      val first = WidgetOpenRequests.Target.MoreInfo("light.kitchen")
      val second = WidgetOpenRequests.Target.MoreInfo("light.office")
      WidgetOpenRequests.offer(
        Intent().putExtra(WidgetOpenRequests.EXTRA_MORE_INFO, "light.kitchen"),
      )
      assertEquals(first, WidgetOpenRequests.requests.value)
      WidgetOpenRequests.offer(
        Intent().putExtra(WidgetOpenRequests.EXTRA_MORE_INFO, "light.office"),
      )
      // The first, opened late, doesn't clear the newer tap.
      WidgetOpenRequests.consume(first)
      assertEquals(second, WidgetOpenRequests.requests.value)
      WidgetOpenRequests.consume(second)
      assertNull(WidgetOpenRequests.requests.value)
    }

    test("a tap on the widget shows its card") {
      val intent = WidgetOpenRequests.launchIntent(context, WidgetOpenApp, widgetId = 7)
      assertEquals(
        WidgetOpenRequests.Target.ShowCard(cardRef),
        WidgetOpenRequests.targetOf(intent, entries),
      )
    }

    test("a more info tap opens the entity over the widgets card") {
      val intent =
        WidgetOpenRequests.launchIntent(context, HaAction.MoreInfo("light.kitchen"), widgetId = 7)
      assertEquals(
        WidgetOpenRequests.Target.MoreInfo("light.kitchen", cardRef),
        WidgetOpenRequests.targetOf(intent, entries),
      )
    }

    test("a widget with no origin opens the app as before") {
      val noOrigin: (Int) -> WidgetStore.Entry? = { entry.copy(origin = null) }
      assertNull(
        WidgetOpenRequests.targetOf(
          WidgetOpenRequests.launchIntent(context, WidgetOpenApp, widgetId = 7),
          noOrigin,
        ),
      )
      assertEquals(
        WidgetOpenRequests.Target.MoreInfo("light.kitchen"),
        WidgetOpenRequests.targetOf(
          WidgetOpenRequests.launchIntent(
            context,
            HaAction.MoreInfo("light.kitchen"),
            widgetId = 7,
          ),
          noOrigin,
        ),
      )
    }

    test("a card the app cant show is dropped leaving the rest") {
      val moreInfo = WidgetOpenRequests.Target.MoreInfo("light.kitchen", cardRef)
      WidgetOpenRequests.offer(
        WidgetOpenRequests.launchIntent(context, HaAction.MoreInfo("light.kitchen"), widgetId = 7),
        entries,
      )
      assertEquals(moreInfo, WidgetOpenRequests.requests.value)
      WidgetOpenRequests.dropCard(moreInfo)
      assertEquals(
        WidgetOpenRequests.Target.MoreInfo("light.kitchen"),
        WidgetOpenRequests.requests.value,
      )
      WidgetOpenRequests.consume(WidgetOpenRequests.requests.value!!)

      val showCard = WidgetOpenRequests.Target.ShowCard(cardRef)
      WidgetOpenRequests.offer(WidgetOpenRequests.launchIntent(context, WidgetOpenApp, 7), entries)
      WidgetOpenRequests.dropCard(showCard)
      assertNull(WidgetOpenRequests.requests.value)
    }
  })

private val context
  get() = RuntimeEnvironment.getApplication()

private fun launchIntentFor(action: HaAction): Intent? {
  // Robolectric's package manager knows no launcher activity unless one is registered.
  shadowOf(context.packageManager)
    .addIntentFilterForActivity(
      android.content.ComponentName(context, "ee.schimke.terrazzo.MainActivity"),
      android.content.IntentFilter(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_LAUNCHER)
      },
    )
  return WidgetOpenRequests.launchIntent(context, action)
}

private val tile by lazy {
  CardConfig("tile", JsonObject(mapOf("entity" to JsonPrimitive("light.kitchen"))))
}

private val entry by lazy {
  WidgetStore.Entry(
    widgetId = 7,
    baseUrl = "https://ha.example",
    card = tile,
    origin = WidgetStore.Origin("kitchen", tile),
  )
}

private val cardRef by lazy { WidgetOpenRequests.CardRef("https://ha.example", "kitchen", tile) }

private val entries: (Int) -> WidgetStore.Entry? = { id -> entry.takeIf { id == it.widgetId } }
