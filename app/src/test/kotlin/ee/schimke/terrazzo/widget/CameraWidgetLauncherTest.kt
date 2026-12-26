@file:Suppress("RestrictedApi")

package ee.schimke.terrazzo.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * A WebRTC camera's widget as Android 16's own `RemoteViews` player draws it: the frame sampled
 * from its video, never the placeholder its still is. Saved to `build/android16-launcher/`.
 */
val CameraWidgetLauncherTest by testSuite {
  robolectricTestSuite<CameraWidgetLauncherTestContent>(
    "API 36",
    testConfig =
      TestConfig.robolectric {
        sdk = 36
        application = TestApp::class
        qualifiers = "w411dp-h891dp-xxhdpi"
      },
  )
}

internal class CameraWidgetLauncherTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object {
        val app = RuntimeEnvironment.getApplication() as TestApp

        val context: Context = app
      }
    } asContextForEach
      {
        test("the widget draws the sampled frame") {
          val sky = Color.rgb(40, 120, 200)
          val frame =
            Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888).apply { eraseColor(sky) }
          app.graph.haImageStack.cameraFrames.put(
            HOME,
            "camera.door",
            frame,
            System.currentTimeMillis(),
          )

          val views =
            assertNotNull(
              TerrazzoWidgetProvider()
                .renderPreview(context, HOME, card, snapshot, WidgetSizeDp(344, 194)),
            )
          val view = FrameLayout(context).also { it.addView(views.apply(context, it)) }
          val bitmap = draw(view, 344 * 3, 194 * 3)
          val dir = File("build/android16-launcher").also { it.mkdirs() }
          File(dir, "live-camera.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
          }

          val pixel = bitmap.getPixel(bitmap.width / 2, bitmap.height / 3)
          for (channel in listOf<(Int) -> Int>(Color::red, Color::green, Color::blue)) {
            assertEquals(
              channel(sky).toFloat(),
              channel(pixel).toFloat(),
              6f,
              Integer.toHexString(pixel),
            )
          }
        }

        test("a tap on the picture takes a new frame") {
          // The receiver queues its job there; it isn't run.
          WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor {}.build(),
          )
          val views =
            assertNotNull(
              TerrazzoWidgetProvider()
                .renderPreview(
                  context,
                  HOME,
                  card,
                  snapshot,
                  WidgetSizeDp(344, 194),
                  widgetId = 42,
                ),
            )
          val view = FrameLayout(context).also { it.addView(views.apply(context, it)) }
          draw(view, 344 * 3, 194 * 3)
          shadowOf(app).clearBroadcastIntents()

          val at = SystemClock.uptimeMillis()
          for ((action, time) in
            listOf(MotionEvent.ACTION_DOWN to at, MotionEvent.ACTION_UP to at + 50)) {
            val event = MotionEvent.obtain(at, time, action, 344 * 1.5f, 194f, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
          }
          shadowOf(Looper.getMainLooper()).idle()

          val tap = shadowOf(app).broadcastIntents.single()
          assertEquals(WidgetActionReceiver.ACTION_REFRESH_CAMERA, tap.action)
          assertEquals(42, tap.getIntExtra(WidgetActionReceiver.EXTRA_WIDGET_ID, -1))
        }

        test("only the pictures own tap refreshes") {
          fun raw(json: String) = Json.parseToJsonElement(json).jsonObject
          val tile = raw("""{"type":"tile","entity":"sensor.door"}""")
          val browse =
            raw(
              """
              |{"type":"picture-entity","entity":"camera.door","camera_view":"live",
              |"tap_action":{"action":"navigate","navigation_path":"/security"}}
              """
                .trimMargin(),
            )
          val stack =
            CardConfig(
              "vertical-stack",
              JsonObject(
                mapOf(
                  "type" to JsonPrimitive("vertical-stack"),
                  "cards" to JsonArray(listOf(card.raw, tile, browse)),
                ),
              ),
            )
          val (picture, tileAfter, browseAfter) =
            WidgetCameraFrames.asWidget(context, stack, snapshot, emptyMap())
              .raw
              .getValue("cards")
              .jsonArray
              .map { it.jsonObject }
          assertEquals(
            raw("""{"action":"more-info","entity":"terrazzo.refresh_camera"}"""),
            picture["tap_action"],
          )
          assertEquals(tile, tileAfter)
          assertEquals(browse, browseAfter)
        }
      }
  })

private const val HOME = "http://home.test"

private val card by lazy {
  CardConfig(
    "picture-entity",
    Json.parseToJsonElement(
        """
        |{"type":"picture-entity","entity":"sensor.door","camera_image":"camera.door",
        |"camera_view":"live","name":"Back door"}
        """
          .trimMargin(),
      )
      .jsonObject,
  )
}

private val snapshot by lazy {
  HaSnapshot(
    states =
      mapOf(
        "sensor.door" to EntityState("sensor.door", "Person · 1 min ago", JsonObject(emptyMap())),
        "camera.door" to
          EntityState(
            "camera.door",
            "streaming",
            JsonObject(
              mapOf(
                "entity_picture" to JsonPrimitive("/api/camera_proxy/camera.door?token=t"),
              ),
            ),
          ),
      ),
  )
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
