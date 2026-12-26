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
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rcplayer.protocol.RcBitmapData
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcGraphicsLayerModifier
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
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
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * A person's garage door design (a photo, the door tilting over its doorway, Open and Close) on the
 * launcher, played by Android 16's own `RemoteViews` player rather than the AndroidX one, which
 * draws graphics layers the launcher's leaves out. The design was published once, while the door
 * was closed, as Card Studio does. Renders are saved to `build/garage-door-launcher/`.
 */
val GarageDoorLauncherTest by testSuite {
  robolectricTestSuite<GarageDoorLauncherTestContent>(
    "API 36",
    testConfig =
      TestConfig.robolectric {
        sdk = 36
        application = Application::class
        qualifiers = "w411dp-h891dp-xxhdpi"
      },
  )
}

internal class GarageDoorLauncherTestContent :
  RobolectricTestSuiteContent({
    test("the door is drawn where it is at every position") {
      val dir = File("build/garage-door-launcher").also { it.mkdirs() }
      val doorPixels = STOPS.map { (state, position) ->
        val drawn = drawn(state, position, WIDE_W, WIDE_H)
        val bytes = platformWidgetDocument(drawn.baked.bytes, android16Wire = true)
        assertEquals(
          0,
          RcDocumentCodec.decode(bytes, RcWireLimits()).operations.count {
            it is RcGraphicsLayerModifier
          },
          "$state $position: the launcher leaves out a component with a graphics layer",
        )
        val bitmap = draw(launch(drawn), WIDE_W, WIDE_H)
        File(dir, "$state-$position.png").outputStream().use {
          bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.countDoor()
      }
      // Closed covers the doorway; each stop on the way up shows less of the door. (At 1 % its foot
      // has only come a little nearer.)
      assertTrue(doorPixels.first() > WIDE_W * WIDE_H, "closed door: $doorPixels")
      for ((lower, higher) in doorPixels.drop(1).zipWithNext()) {
        assertTrue(higher < lower, "each stop shows less of the door: $doorPixels")
      }
    }

    test("a tilted door is drawn in perspective") {
      fun leftEdges(state: String, position: Int): List<Int> {
        val drawn = drawn(state, position, WIDE_W, WIDE_H)
        assertTrue(
          drawn.baked.bytes.size < 128 * 1024,
          "$position: ${drawn.baked.bytes.size} bytes",
        )
        val bitmap = draw(launch(drawn), WIDE_W, WIDE_H)
        return (0 until bitmap.height).mapNotNull { y ->
          (0 until bitmap.width / 2).firstOrNull { x -> isDoor(bitmap.getPixel(x, y)) }
        }
      }
      // Closed, it is square on. Tilted, its foot is nearer and wider, its side a straight slope.
      assertEquals(1, leftEdges("closed", 0).distinct().size)
      for (position in listOf(50, 90)) {
        val edges = leftEdges("opening", position)
        assertTrue(edges.first() - edges.last() > 40, "$position: $edges")
        edges.forEachIndexed { row, x ->
          val straight = edges.first() + (edges.last() - edges.first()) * row / (edges.size - 1f)
          assertTrue(abs(x - straight) <= 2f, "$position: row $row at $x, not $straight")
        }
      }
    }

    /** The placeholder pictures are flat colours; a person's photos are a few hundred kilobytes. */
    test("a design with real photos fits a widget update at every position") {
      val document = RcDocumentCodec.decode(compiled, RcWireLimits())
      val photos =
        document.copy(
          operations =
            document.operations.map { if (it is RcBitmapData) it.copy(data = photo(it)) else it },
        )
      val bytes = RcDocumentCodec.encode(photos)
      assertTrue(bytes.size in 100 * 1024..400 * 1024, "the design is ${bytes.size} bytes")
      val designs = designsGarageDoorLauncher(bytes)
      for ((state, position) in STOPS) {
        val result = render(state, position, WIDE_W, WIDE_H, designs)
        assertIs<WidgetNamedDesigns.Result.Drawn>(
          result,
          "$state $position: ${(result as? WidgetNamedDesigns.Result.Fallback)?.reason}",
        )
        assertTrue(
          result.baked.bytes.size < bytes.size + 128 * 1024,
          "$state $position: ${result.baked.bytes.size} bytes from ${bytes.size}",
        )
      }
    }

    test("only the buttons take taps wherever the door is") {
      for ((state, position) in listOf("closed" to 0, "opening" to 40, "open" to 100)) {
        val wide = tapsOn(drawn(state, position, WIDE_W, WIDE_H), WIDE_W, WIDE_H)
        // A wide cell's buttons are down its right edge, Open over Close.
        assertEquals("open_cover", wide(WIDE_W - 30f, WIDE_H * 0.25f), state)
        assertEquals("close_cover", wide(WIDE_W - 30f, WIDE_H * 0.75f), state)
        for ((x, y) in listOf(20f to 20f, WIDE_W * 0.4f to WIDE_H * 0.5f, 20f to WIDE_H - 20f)) {
          assertEquals(null, wide(x, y), "$state: a tap on the photo at $x,$y")
        }
        // A tall cell's are along its bottom, Open then Close.
        val tall = tapsOn(drawn(state, position, TALL_W, WIDE_H), TALL_W, WIDE_H)
        assertEquals("open_cover", tall(TALL_W * 0.25f, WIDE_H - 30f), state)
        assertEquals("close_cover", tall(TALL_W * 0.75f, WIDE_H - 30f), state)
        assertEquals(null, tall(TALL_W * 0.5f, 30f), "$state: a tap on the photo")
      }
    }
  })

private const val WIDE_W = 4 * LAUNCHER_CELL_WIDTH_DP

private const val PHOTO_GRAIN = 64

private const val TALL_W = 2 * LAUNCHER_CELL_WIDTH_DP

private const val WIDE_H = 2 * LAUNCHER_CELL_HEIGHT_DP

private val STOPS =
  listOf("closed" to 0, "opening" to 1, "opening" to 50, "closing" to 90, "open" to 100)

private val context
  get() = RuntimeEnvironment.getApplication()

private val entityId = "cover.garage_door_garage_door_2"

private val designId = "user:garage-door-yschimke-2"

private val card by lazy {
  CardConfig(
    "custom:remote-compose-card",
    Json.parseToJsonElement(
        """{"type":"custom:remote-compose-card","design_id":"$designId",
            |"card":{"type":"tile","entity":"$entityId","features":[{"type":"cover-open-close"}],
            |"features_position":"inline","icon":"mdi:garage","name":"Garage Door",
            |"tap_action":{"action":"more-info"}},"grid_options":{"columns":"full"}}"""
          .trimMargin(),
      )
      .jsonObject,
  )
}

private fun doorAt(state: String, position: Int) =
  HaSnapshot(
    states =
      mapOf(
        entityId to
          EntityState(
            entityId,
            state,
            JsonObject(
              mapOf(
                "friendly_name" to JsonPrimitive("Garage Door"),
                "device_class" to JsonPrimitive("garage"),
                "current_position" to JsonPrimitive(position),
                "supported_features" to JsonPrimitive(15),
              ),
            ),
          ),
      ),
  )

private val compiled by lazy {
  requireNotNull(object {}.javaClass.getResource("/designs/garage-photo-controls.rc")).readBytes()
}

private val designs by lazy { designsGarageDoorLauncher(compiled) }

private fun designsGarageDoorLauncher(compiled: ByteArray): CardDesigns {
  val key =
    CardDesignTemplates.selectedDesignKeyFor(
      remoteComposeInnerCard(card)!!,
      doorAt("closed", 0),
      ThemeStyle.entries.first(),
      false,
    )!!
  return CardDesigns(
    byDesign = DesignsById(mapOf(designId to listOf(DesignedBlob(key, null, compiled)))),
  )
}

private fun render(
  state: String,
  position: Int,
  widthDp: Int,
  heightDp: Int,
  from: CardDesigns = designs,
) =
  WidgetNamedDesigns.render(
    context = context,
    card = card,
    styleCard = card,
    snapshot = doorAt(state, position),
    widthDp = widthDp,
    heightDp = heightDp,
    dark = false,
    cardStyle = HaUberTheme.Classic,
    captureProfile = widgetsProfile,
    systemTheme = false,
    registry = defaultRegistry(),
    fetchImage = { null },
    designs = { from },
    override = null,
  )

private fun drawn(state: String, position: Int, widthDp: Int, heightDp: Int) =
  render(state, position, widthDp, heightDp).let {
    assertIs<WidgetNamedDesigns.Result.Drawn>(
      it,
      "$state $position: ${(it as? WidgetNamedDesigns.Result.Fallback)?.reason}",
    )
  }

/** A picture the size of [placeholder] with a photo's detail, so it compresses as one does. */
private fun photo(placeholder: RcBitmapData): ByteArray {
  val random = Random(placeholder.imageId)
  val pixels =
    IntArray(placeholder.width * placeholder.height) {
      fun grain() = random.nextInt(PHOTO_GRAIN)
      Color.rgb(60 + grain(), 50 + grain(), 90 + grain())
    }
  val bitmap =
    Bitmap.createBitmap(
      pixels,
      placeholder.width,
      placeholder.height,
      Bitmap.Config.ARGB_8888,
    )
  return ByteArrayOutputStream()
    .also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    .toByteArray()
}

/** What a tap at a point (in dp) on [drawn] asks Home Assistant to do, or null for nothing. */
private fun tapsOn(
  drawn: WidgetNamedDesigns.Result.Drawn,
  widthDp: Int,
  heightDp: Int,
): (Float, Float) -> String? {
  val view = launch(drawn)
  draw(view, widthDp, heightDp)
  return { x, y ->
    shadowOf(context).clearBroadcastIntents()
    view.tap(x * density, y * density)
    shadowOf(context).broadcastIntents.lastOrNull()?.let {
      (drawn.baked.actions[it.getIntExtra("id", -1)] as? HaAction.CallService)?.service
    }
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
    bitmap.eraseColor(0xFFDDE3EA.toInt())
    view.draw(Canvas(bitmap))
  }
  return bitmap
}

private fun View.tap(x: Float, y: Float) {
  val at = SystemClock.uptimeMillis()
  for ((action, time) in listOf(MotionEvent.ACTION_DOWN to at, MotionEvent.ACTION_UP to at + 50)) {
    val event = MotionEvent.obtain(at, time, action, x, y, 0)
    dispatchTouchEvent(event)
    event.recycle()
  }
  shadowOf(Looper.getMainLooper()).idle()
}

/** Pixels of the placeholder door's blue, plain or shaded. */
private fun Bitmap.countDoor(): Int {
  val pixels = IntArray(width * height)
  getPixels(pixels, 0, width, 0, 0, width, height)
  return pixels.count(::isDoor)
}

private fun isDoor(pixel: Int): Boolean =
  (pixel and 0xff) > (pixel shr 8 and 0xff) + 12 && (pixel and 0xff) < 140
