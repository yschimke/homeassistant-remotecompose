@file:Suppress("RestrictedApi")

package ee.schimke.terrazzo.widget

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.LauncherDesigns
import ee.schimke.ha.rc.captureLauncherWidgetDocument
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.platformWidgetDocument
import ee.schimke.ha.rc.widgetsProfile
import java.io.File
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment

/**
 * The app's own cards as launcher widgets, played by Android 16's own `RemoteViews` player. It
 * draws a warning sign in place of a document it can't play, and says nothing. Renders are saved to
 * `build/android16-launcher/`.
 */
val CardsOnAndroid16LauncherTest by testSuite {
  robolectricTestSuite<CardsOnAndroid16LauncherTestContent>(
    "API 36",
    testConfig =
      TestConfig.robolectric {
        sdk = 36
        application = Application::class
        qualifiers = "w411dp-h891dp-xxhdpi"
      },
  )
}

internal class CardsOnAndroid16LauncherTestContent :
  RobolectricTestSuiteContent({
    test("a card is drawn rather than a warning sign") {
      val dir = File("build/android16-launcher").also { it.mkdirs() }
      val failed = mutableListOf<String>()
      for (card in cards) {
        for ((widthDp, heightDp) in listOf(85 to 85, 180 to 85, 344 to 180)) {
          val captured =
            captureLauncherWidgetDocument(
                context,
                card,
                snapshot,
                defaultRegistry(),
                widthDp * DENSITY,
                heightDp * DENSITY,
                DENSITY * 160,
                widgetsProfile,
                dark = false,
                fetchImage = { null },
              )
              .bytes
          val designed =
            LauncherDesigns.render(
                context,
                card,
                snapshot,
                widthDp,
                heightDp,
                DENSITY * 160,
                dark = false,
                systemTheme = false,
                registry = defaultRegistry(),
              )
              ?.bytes
          for ((kind, bytes) in listOf("captured" to captured, "designed" to designed)) {
            if (bytes == null) continue
            val name = "${card.type.substringAfter(':')}-$kind-${widthDp}x$heightDp"
            val view = launch(bytes)
            val bitmap = draw(view, widthDp * DENSITY, heightDp * DENSITY)
            File(dir, "$name.png").outputStream().use {
              bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            if (gaveUp(view)) failed += name
          }
        }
      }
      assertTrue(failed.isEmpty(), "Android 16's player draws a warning sign for $failed")
    }
  })

private const val DENSITY = 3

private val context
  get() = RuntimeEnvironment.getApplication()

private val door = "cover.garage_door"

private val cards by lazy {
  listOf(
      """{"type":"custom:enhanced-shutter-card","name":"Garage",
          |"entities":[{"entity":"$door","name":"Garage Door"}]}""",
      """{"type":"tile","entity":"$door","icon":"mdi:garage"}""",
      """{"type":"button","entity":"$door","name":"Door"}""",
      """{"type":"entities","entities":["$door"]}""",
    )
    .map { Json.parseToJsonElement(it.trimMargin()).jsonObject }
    .map { CardConfig(it.getValue("type").jsonPrimitive.content, it) }
}

private val snapshot by lazy {
  HaSnapshot(
    states =
      mapOf(
        door to
          EntityState(
            door,
            "closed",
            JsonObject(
              mapOf(
                "friendly_name" to JsonPrimitive("Garage Door"),
                "device_class" to JsonPrimitive("garage"),
                "current_position" to JsonPrimitive(0),
                "supported_features" to JsonPrimitive(15),
              ),
            ),
          ),
      ),
  )
}

private fun launch(bytes: ByteArray): View {
  val document = platformWidgetDocument(bytes, android16Wire = true)
  val views = RemoteViews(RemoteViews.DrawInstructions.Builder(listOf(document)).build())
  // In a window, as on a launcher: the player learns the density when it is attached.
  val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
  return FrameLayout(activity).also {
    it.addView(views.apply(activity, it))
    activity.setContentView(it)
  }
}

private fun draw(view: View, width: Int, height: Int): Bitmap {
  val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
  // The player measures its text on the first pass and lays it out on the second.
  repeat(2) {
    view.measure(
      View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
      View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
    )
    view.layout(0, 0, width, height)
    bitmap.eraseColor(0)
    view.draw(Canvas(bitmap))
  }
  return bitmap
}

/** Whether the platform player under [view] has given up on its document. */
private fun gaveUp(view: View): Boolean {
  var player = view
  while (player is ViewGroup && player.childCount > 0) player = player.getChildAt(0)
  return player.javaClass.getDeclaredField("mDisable").apply { isAccessible = true }.get(player)
    as Boolean
}
