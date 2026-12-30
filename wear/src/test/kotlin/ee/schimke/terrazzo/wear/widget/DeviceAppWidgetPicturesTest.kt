@file:Suppress("RestrictedApi", "RestrictedApiAndroidX")

package ee.schimke.terrazzo.wear.widget

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.glance.wear.core.ContainerInfo
import androidx.glance.wear.core.WearWidgetParams
import androidx.glance.wear.core.WidgetInstanceId
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.rc.HaRcComposePlayer
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.samples.BatteryCheck
import ee.schimke.ha.samples.FrontDoor
import ee.schimke.ha.samples.NowPlaying
import ee.schimke.ha.samples.PrintWatch
import ee.schimke.ha.samples.Wled
import ee.schimke.terrazzo.wear.ui.terrazzoWearColorScheme
import java.io.File
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.robolectric.RuntimeEnvironment

/**
 * Draws each device app's widget as the watch does, from its app's made-up home, into
 * `build/device-app-widgets/`. The `-picker` ones are the pictures the watch's widget list shows
 * (`res/drawable-nodpi/device_app_widget_*.png`); the `-round` ones are Samsung's container.
 */
val DeviceAppWidgetPicturesTest by testSuite {
  robolectricTestSuite<DeviceAppWidgetPicturesTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        qualifiers = "w228dp-h228dp-round-420dpi"
      },
  )
}

internal class DeviceAppWidgetPicturesTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())

        fun draw(app: String, host: String): Bitmap {
          val (sample, json) = Pictured.apps.getValue(app)
          val home = sample.preview().state.value.snapshot
          val params =
            Pictured.params(large = DEVICE_APP_WIDGETS.first { it.id == app }.large, host)
          val style = ThemeStyle.TerrazzoHome
          val scheme = terrazzoWearColorScheme(style)
          val document = runBlocking {
            slotWidgetData(
                defaultRegistry(),
                wearWidgetColors(scheme),
                style,
                cardFromJson(json),
                home,
                fetchImage = { url ->
                  File("../samples/shared/pictures", url.substringAfterLast('/'))
                    .takeIf(File::isFile)
                    ?.readBytes()
                },
              )
              .captureRawContent(RuntimeEnvironment.getApplication(), params, true)
              .rcDocument
          }
          val frame =
            Modifier.size(
              (params.widthDp + 2 * params.horizontalPaddingDp).dp,
              (params.heightDp + 2 * params.verticalPaddingDp).dp,
            )
          compose.setContent {
            Box(frame.testTag("widget")) {
              HaRcComposePlayer(
                documentBytes = document,
                modifier = frame,
                onIncomplete = { error("$app must play: $it") },
              )
            }
          }
          compose.waitForIdle()
          return compose.onNodeWithTag("widget").captureToImage().asAndroidBitmap()
        }
      }
    } asContextForEach
      {
        for (app in Pictured.apps.keys) {
          for (host in listOf("picker", "round")) {
            test("$app draws in the $host container") {
              val drawn = draw(app, host)
              val file = File("build/device-app-widgets/$app-$host.png")
              file.parentFile.mkdirs()
              file.outputStream().use {
                Pictured.cut(drawn, host).compress(Bitmap.CompressFormat.PNG, 100, it)
              }
              val pixels = IntArray(drawn.width * drawn.height)
              drawn.getPixels(pixels, 0, drawn.width, 0, 0, drawn.width, drawn.height)
              assertTrue(pixels.toSet().size > 20, "drew nothing")
            }
          }
        }
      }
  })

/** In an object, as Robolectric's sandbox can't read this file's own values. */
private object Pictured {
  /** Each app's made-up home, and the card the phone picks from it. */
  val apps =
    mapOf(
      "wled" to
        (Wled to
          """{"type":"tile","entity":"light.bookshelf","name":"Bookshelf","icon":"mdi:led-strip-variant"}"""),
      "print-watch" to
        (PrintWatch to """{"type":"custom:ha-bambulab-print_status-card","printer":"device-1"}"""),
      "front-door" to
        (FrontDoor to """{"type":"picture-entity","entity":"camera.porch","show_state":false}"""),
      "now-playing" to
        (NowPlaying to """{"type":"media-control","entity":"media_player.living_room"}"""),
      "battery-check" to
        (BatteryCheck to
          """{"type":"entities","title":"Emptiest batteries","entities":["sensor.hall_motion_battery","sensor.bathroom_window_battery","sensor.back_door_battery","sensor.bedroom_remote_battery"]}"""),
    )

  fun params(large: Boolean, host: String): WearWidgetParams {
    val type = if (large) ContainerInfo.CONTAINER_TYPE_LARGE else ContainerInfo.CONTAINER_TYPE_SMALL
    val id = WidgetInstanceId("widgets", 1)
    return when {
      host == "picker" -> WearWidgetParams(id, type, 200f, if (large) 108f else 60f, 8f, 8f, 26f)
      large -> WearWidgetParams(id, type, 160f, 136f, 35f, 16f, 999f)
      else -> WearWidgetParams(id, type, 200f, 60f, 15f, 8f, 999f)
    }
  }

  /** [drawn] with nothing outside its container's corners. */
  fun cut(drawn: Bitmap, host: String): Bitmap {
    val out = Bitmap.createBitmap(drawn.width, drawn.height, Bitmap.Config.ARGB_8888)
    val software = drawn.copy(Bitmap.Config.ARGB_8888, false)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.shader = BitmapShader(software, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    val radius = if (host == "picker") 26f * 420 / 160 else drawn.height / 2f
    Canvas(out)
      .drawRoundRect(0f, 0f, out.width.toFloat(), out.height.toFloat(), radius, radius, paint)
    return out
  }
}
