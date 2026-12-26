@file:Suppress("RestrictedApi")

package ee.schimke.terrazzo.widget

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.compose.remote.player.core.RemoteDocument
import androidx.compose.remote.player.view.RemoteComposePlayer
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.client.design.DesignedBlob
import ee.schimke.ha.client.design.DesignsById
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.remoteComposeInnerCard
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.platformWidgetDocument
import ee.schimke.ha.rc.widgetsProfile
import ee.schimke.terrazzo.dashboard.CardDesigns
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * The round thermostat pack design on the launcher, from one cell to a full-width block: it lays
 * itself out for each. The dial and the taps are checked in Android 16's own `RemoteViews` player.
 * The card's surface is checked in the AndroidX player: Robolectric's Android 16 player draws no
 * background whose colour is read from an id. Renders are saved to
 * `build/round-thermostat-launcher/`.
 */
val RoundThermostatLauncherTest by testSuite {
  robolectricTestSuite<RoundThermostatLauncherTestContent>(
    "API 36",
    testConfig =
      TestConfig.robolectric {
        sdk = 36
        application = Application::class
        qualifiers = "w411dp-h891dp-xhdpi"
      },
  )
}

internal class RoundThermostatLauncherTestContent :
  RobolectricTestSuiteContent({
    test("the dial is as large as its cell has room for") {
      val dir = File("build/round-thermostat-launcher").also { it.mkdirs() }
      for (cell in CELLS) {
        val drawn = drawn(cell.width, cell.height)
        assertEquals(1f, drawn.baked.scale, "$cell is laid out for its cell, not shrunk into it")
        val bitmap = draw(launch(drawn), cell.width, cell.height)
        bitmap.save(File(dir, "${cell.width}x${cell.height}.png"))
        val face = bitmap.face()
        val dp = (face.last - face.first + 1) / density
        assertTrue(dp >= cell.faceDp, "$cell: the dial's face is $dp dp wide, not ${cell.faceDp}")
        assertTrue(face.first > 0 && face.last < bitmap.width - 1, "$cell: the dial isn't cut off")
      }
    }

    test("a cell with room for them has both keys and one without has none") {
      for (cell in CELLS) {
        val drawn = drawn(cell.width, cell.height)
        val view = launch(drawn)
        draw(view, cell.width, cell.height)
        val services = HashSet<String>()
        for (y in 6 until cell.height step 12) for (x in 6 until cell.width step 12) {
          tap(view, drawn, x * density, y * density)?.let { services += it }
        }
        assertEquals(if (cell.keys) 2 else 0, services.size, "$cell: taps do $services")
      }
    }

    test("the card covers its cell and one taller than the launcher said") {
      for (cell in CELLS) for (taller in listOf(0, 60)) {
        val player =
          RemoteComposePlayer(context).apply {
            setDocument(RemoteDocument(drawn(cell.width, cell.height).baked.bytes))
          }
        val bitmap = draw(player, cell.width, cell.height + taller)
        for (y in listOf(1, bitmap.height / 2, bitmap.height - 2)) {
          // Along the edges, clear of the rounded corners.
          val x = if (y == bitmap.height / 2) 1 else bitmap.width / 2
          assertTrue(bitmap.getPixel(x, y) != WALLPAPER, "$cell + $taller: bare at $x,$y")
        }
      }
    }

    test("a thermostat with no set point or no readings still draws its design") {
      val states =
        mapOf(
          "off" to
            """{"friendly_name":"Upstairs","current_temperature":20.8,"hvac_action":"off"}""",
          "heat" to """{"friendly_name":"Upstairs"}""",
        )
      for ((state, attributes) in states) for (cell in CELLS) {
        val entity = EntityState(entityId, state, Json.parseToJsonElement(attributes).jsonObject)
        val drawn = drawn(cell.width, cell.height, HaSnapshot(states = mapOf(entityId to entity)))
        val bitmap = draw(launch(drawn), cell.width, cell.height)
        // At rest the face is black.
        assertTrue(
          (0 until bitmap.width).any { bitmap.getPixel(it, bitmap.height / 2).isNearBlack() },
          "$state $cell: no dial",
        )
      }
    }
  })

/** A cell in dp, the least its dial's face measures, and whether it has room for − and +. */
private data class Cell(val width: Int, val height: Int, val faceDp: Int, val keys: Boolean)

private val WALLPAPER = 0xFF5E8069.toInt()

private val CELLS by lazy {
  listOf(
    Cell(85, 95, faceDp = 62, keys = false),
    Cell(178, 95, faceDp = 70, keys = false),
    Cell(270, 95, faceDp = 70, keys = true),
    Cell(360, 95, faceDp = 70, keys = true),
    Cell(85, 202, faceDp = 62, keys = false),
    Cell(178, 202, faceDp = 100, keys = true),
    Cell(360, 202, faceDp = 150, keys = true),
    Cell(178, 310, faceDp = 130, keys = true),
    Cell(360, 310, faceDp = 170, keys = true),
  )
}

private val context
  get() = RuntimeEnvironment.getApplication()

private val entityId = "climate.upstairs"

private val designId = "pack:thermostat-controls-round"

private val card by lazy {
  CardConfig(
    "custom:remote-compose-card",
    Json.parseToJsonElement(
        """{"type":"custom:remote-compose-card","design_id":"$designId",
            |"card":{"type":"thermostat","entity":"$entityId"}}"""
          .trimMargin(),
      )
      .jsonObject,
  )
}

private val snapshot by lazy {
  HaSnapshot(
    states =
      mapOf(
        entityId to
          EntityState(
            entityId,
            "heat",
            Json.parseToJsonElement(
                """
                |{"friendly_name":"Upstairs","temperature":21.1,"current_temperature":20.8,
                |"current_humidity":49,"hvac_action":"heating","min_temp":9,"max_temp":32}
                """
                  .trimMargin(),
              )
              .jsonObject,
          ),
      ),
  )
}

private val designs by lazy {
  val key =
    CardDesignTemplates.selectedDesignKeyFor(
        remoteComposeInnerCard(card)!!,
        snapshot,
        ThemeStyle.entries.first(),
        false,
      )!!
      // As the library publishes a pack's design: for the entity in any state.
      .copy(shape = "has_target=*")
  val bytes =
    requireNotNull(object {}.javaClass.getResource("/designs/thermostat-controls-round.rc"))
      .readBytes()
  CardDesigns(byDesign = DesignsById(mapOf(designId to listOf(DesignedBlob(key, null, bytes)))))
}

private fun drawn(
  widthDp: Int,
  heightDp: Int,
  values: HaSnapshot = snapshot,
): WidgetNamedDesigns.Result.Drawn {
  val result =
    WidgetNamedDesigns.render(
      context = context,
      card = card,
      styleCard = card,
      snapshot = values,
      widthDp = widthDp,
      heightDp = heightDp,
      dark = false,
      cardStyle = HaUberTheme.Classic,
      captureProfile = widgetsProfile,
      systemTheme = false,
      registry = defaultRegistry(),
      fetchImage = { null },
      designs = { designs },
      override = null,
    )
  return assertIs<WidgetNamedDesigns.Result.Drawn>(
    result,
    "${widthDp}x$heightDp: ${(result as? WidgetNamedDesigns.Result.Fallback)?.reason}",
  )
}

private fun Int.isNearBlack() =
  Color.red(this) < 40 && Color.green(this) < 40 && Color.blue(this) < 40

/** What a tap on [view] asks Home Assistant to do, or null for nothing. */
private fun tap(
  view: View,
  drawn: WidgetNamedDesigns.Result.Drawn,
  x: Float,
  y: Float,
): String? {
  shadowOf(context).clearBroadcastIntents()
  val at = SystemClock.uptimeMillis()
  for ((action, time) in listOf(MotionEvent.ACTION_DOWN to at, MotionEvent.ACTION_UP to at + 50)) {
    val event = MotionEvent.obtain(at, time, action, x, y, 0)
    view.dispatchTouchEvent(event)
    event.recycle()
  }
  shadowOf(Looper.getMainLooper()).idle()
  return shadowOf(context).broadcastIntents.lastOrNull()?.let {
    (drawn.baked.actions[it.getIntExtra("id", -1)] as? HaAction.CallService)?.toString()
  }
}

private val density
  get() = context.resources.displayMetrics.density

/** The widget as a launcher shows it: each action id a broadcast that names it. */
private fun launch(drawn: WidgetNamedDesigns.Result.Drawn): View {
  val bytes = platformWidgetDocument(drawn.baked.bytes, android16Wire = true)
  val views = RemoteViews(RemoteViews.DrawInstructions.Builder(listOf(bytes)).build())
  for (id in drawn.baked.actions.keys) {
    val intent = Intent("tap.$id").setPackage(context.packageName).putExtra("id", id)
    views.setOnClickPendingIntent(
      id,
      PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_MUTABLE),
    )
  }
  return FrameLayout(context).also { it.addView(views.apply(context, it)) }
}

private fun draw(view: View, widthDp: Int, heightDp: Int): Bitmap {
  val w = (widthDp * density).toInt()
  val h = (heightDp * density).toInt()
  val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
  repeat(2) {
    view.measure(
      View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
      View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
    )
    view.layout(0, 0, w, h)
    bitmap.eraseColor(WALLPAPER)
    view.draw(Canvas(bitmap))
  }
  return bitmap
}

private fun Bitmap.save(file: File) =
  file.outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }

/** The columns the dial's face, orange while heating, reaches across. */
private fun Bitmap.face(): IntRange {
  val columns =
    (0 until width).filter { x ->
      (0 until height step 2).any { y ->
        val p = getPixel(x, y)
        Color.red(p) > 200 && Color.green(p) in 70..130 && Color.blue(p) < 70
      }
    }
  return columns.first()..columns.last()
}
