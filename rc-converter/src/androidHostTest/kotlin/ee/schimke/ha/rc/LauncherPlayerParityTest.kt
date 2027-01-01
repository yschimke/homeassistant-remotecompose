@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.disable
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper

/**
 * Every built-in card as a home-screen widget, played by the launcher's own player: `RemoteViews`
 * from Android 16 and 17, in a window. The AndroidX player our other tests draw with is newer and
 * hides what a launcher can't do.
 *
 * For each card and size: the widget draws what the AndroidX player draws from the same document,
 * and a tap anywhere runs at most one action. Then, for a few cards, a device's change updates the
 * widget in place to what a new widget would show, and a picture is drawn.
 *
 * Each pair is written to `build/launcher-parity/<api>/<card>-<cell>.png`, the AndroidX player's on
 * the left.
 */
val LauncherPlayerParityTest by testSuite {
  for (api in 36..37) {
    robolectricTestSuite<LauncherPlayerParityTestContent>(
      "API $api",
      testConfig =
        TestConfig.robolectric {
          sdk = api
          qualifiers = "w411dp-h891dp-xhdpi"
        },
    )
  }
}

internal class LauncherPlayerParityTestContent :
  RobolectricTestSuiteContent({
    for (name in launcherSweepCards.keys) for ((columns, rows) in Cases.CELLS) {
      val waits = (name to "${columns}x$rows") in Cases.WAITING
      test(
        "$name at ${columns}x$rows",
        testConfig = if (waits) TestConfig.disable() else TestConfig,
      ) {
        val widget = widget(launcherSweepCards.getValue(name), columns, rows)
        val view = widget.launch()
        val launcher = view.picture(widget)
        val expected = widget.expected()
        keep(expected, launcher, "$name-${columns}x$rows")
        // A conditional card whose condition isn't met is empty.
        if (name != "conditional") assertTrue(launcher.colours() > 1, "nothing is drawn")
        val differs = share(expected, launcher)
        assertTrue(differs <= mostThatDiffers, "$differs % of the widget differs")
        for ((x, y) in TAPS) {
          val taps = view.tap(widget.width * x, widget.height * y)
          // One tap may run one action from two controls whose touch targets overlap.
          val actions = taps.map { widget.actions[it] }.distinct()
          assertTrue(actions.size <= 1, "a tap at $x, $y runs $actions")
        }
      }
    }

    for ((name, change) in Cases.CHANGES) {
      test("$name follows its device to ${change.state} in place") {
        val card = launcherSweepCards.getValue(name)
        val before = widget(card, 2, 1)
        val after = widget(card, 2, 1, launcherSweepSnapshot.changed(change))
        val freshView = after.launch()
        val fresh = freshView.picture(after)
        val view = before.launch()
        val first = view.picture(before)
        after.views().reapply(view.context, view.getChildAt(0))
        shadowOf(Looper.getMainLooper()).runSome()
        // No blank or half-updated frame: the first one drawn after the update is the new state.
        val updated = view.picture(after, frames = 1)
        val expected = after.expected()
        keep(expected, updated, "$name-${change.state}")
        assertTrue(!first.sameAs(updated), "the change shows")
        assertEquals(0f, share(fresh, updated), "% that differs from a new widget")
        val differs = share(expected, updated)
        assertTrue(differs <= mostThatDiffers, "$differs % of the widget differs")
        for ((x, y) in TAPS.map { (x, y) -> x * after.width to y * after.height }) {
          assertEquals(freshView.tap(x, y), view.tap(x, y), "a tap at $x, $y after the change")
        }
      }
    }

    test("a picture is drawn") {
      val picture =
        ByteArrayOutputStream().use { out ->
          Bitmap.createBitmap(320, 200, Bitmap.Config.ARGB_8888)
            .apply { eraseColor(Color.MAGENTA) }
            .compress(Bitmap.CompressFormat.PNG, 100, out)
          out.toByteArray()
        }
      val widget = widget(launcherSweepCards.getValue("picture-entity"), 4, 2) { picture }
      val image = widget.launch().picture(widget)
      keep(image, image, "picture-loaded")
      val drawn = image.pixels().count { it == Color.MAGENTA }
      assertTrue(drawn > image.width * image.height / 2, "$drawn pixels of the picture")
    }
  })

private class Change(
  val entity: String,
  val state: String,
  vararg val attributes: Pair<String, String>,
)

/**
 * What the tests are made from. An object, as reading this file's own values would set it up again.
 */
private object Cases {
  /** Sizes from the smallest to one with room, as columns to rows. */
  val CELLS = listOf(1 to 1, 2 to 1, 2 to 2, 4 to 2)

  /**
   * Widgets that rc-players 5.0.0 can't prepare yet (rc-players PR 1482, in the release after it):
   * on Android 16 a logbook with a date in it, and everywhere elements placed by a share of a
   * picture's height. Remove this with that release.
   */
  val WAITING =
    setOf("logbook" to "4x2") +
      CELLS.map { (columns, rows) -> "picture-elements" to "${columns}x$rows" }

  val CHANGES =
    listOf(
      "light" to Change("light.kitchen", "on", "brightness" to "40"),
      "light" to Change("light.kitchen", "off"),
      "tile" to Change("light.kitchen", "off"),
      "tile" to Change("light.kitchen", "unavailable"),
      "button" to Change("light.kitchen", "off"),
      "entities" to Change("light.kitchen", "off"),
      "tile-cover" to Change("cover.garage_door", "opening", "current_position" to "40"),
      "tile-cover" to Change("cover.garage_door", "open", "current_position" to "100"),
      "entities-closed" to Change("cover.garage_door", "open", "current_position" to "100"),
      "enhanced-shutter" to Change("cover.garage_door", "open", "current_position" to "100"),
      "glance" to Change("light.kitchen", "off"),
      "thermostat" to Change("climate.living_room", "heat", "current_temperature" to "17"),
      "thermostat" to Change("climate.living_room", "off", "hvac_action" to "off"),
      "alarm-panel" to Change("alarm_control_panel.house", "armed_away"),
      "alarm-panel" to Change("alarm_control_panel.house", "armed_home"),
      "alarm-panel" to Change("alarm_control_panel.house", "triggered"),
      "media-control" to Change("media_player.speaker", "paused"),
      "weather-forecast" to Change("weather.home", "rainy"),
    )
}

/** Points across a widget, as shares of its width and height: its corners, edges and controls. */
private val TAPS =
  listOf(0.1f, 0.3f, 0.5f, 0.7f, 0.9f).flatMap { x ->
    listOf(0.15f, 0.4f, 0.6f, 0.85f).map { y -> x to y }
  }

/**
 * The most, in percent of the widget, that may look different between the two players: text one of
 * them wraps or cuts another way, a thin ring, and on Android 17's document the alarm's old state,
 * which the AndroidX player leaves under the new one. The faults this found are above it: a grid
 * card that is only the launcher's warning sign, an icon that isn't drawn.
 */
private val mostThatDiffers
  get() = if (android16) 1.7f else 2f

private const val DENSITY = 2

private const val MAIN_THREAD_TASKS = 50

private val app: Application
  get() = RuntimeEnvironment.getApplication()

private val android16
  get() = Build.VERSION.SDK_INT < 37

private class Widget(
  val bytes: ByteArray,
  val actions: Map<Int, Any>,
  val width: Int,
  val height: Int,
)

/** [card] as the widget provider writes it: its launcher design, else a direct capture. */
private fun widget(
  card: CardConfig,
  columns: Int,
  rows: Int,
  snapshot: HaSnapshot = launcherSweepSnapshot,
  fetchImage: (String) -> ByteArray? = { null },
): Widget {
  val (widthDp, heightDp) = launcherCell(columns, rows)
  val registry = CardDesignTemplates.defaultTemplateRegistry
  val width = widthDp * DENSITY
  val height = heightDp * DENSITY
  val design =
    LauncherDesigns.render(
      app,
      card,
      snapshot,
      widthDp,
      heightDp,
      densityDpi = 160 * DENSITY,
      dark = false,
      systemTheme = !android16,
      registry = registry,
      fetchImage = fetchImage,
    )
  if (design != null) return Widget(design.bytes, design.actions, width, height)
  val captured =
    captureLauncherWidgetDocument(
      app,
      card,
      snapshot,
      registry,
      width,
      height,
      densityDpi = 160 * DENSITY,
      captureProfile = if (android16) widgetsProfile else systemThemedWidgetsProfile,
      dark = false,
      fetchImage = fetchImage,
    )
  return Widget(captured.bytes, captured.actions, width, height)
}

private fun HaSnapshot.changed(change: Change): HaSnapshot {
  val entity = states.getValue(change.entity)
  val attributes = change.attributes.associate { (key, value) -> key to JsonPrimitive(value) }
  val changed =
    entity.copy(state = change.state, attributes = JsonObject(entity.attributes + attributes))
  return copy(states = states + (change.entity to changed))
}

/** The widget's views, with each of its actions a broadcast that names it. */
private fun Widget.views(): RemoteViews {
  val document = platformWidgetDocument(bytes, android16Wire = android16)
  val views = RemoteViews(RemoteViews.DrawInstructions.Builder(listOf(document)).build())
  for (id in actions.keys) {
    val intent = Intent("tap.$id").setPackage(app.packageName).putExtra("id", id)
    views.setOnClickPendingIntent(
      id,
      PendingIntent.getBroadcast(app, id, intent, PendingIntent.FLAG_MUTABLE),
    )
  }
  return views
}

/**
 * The widget in a window, as a launcher shows it: the platform's player learns the density when it
 * is attached, and until then what is measured in dp (a border, an offset) isn't a number.
 */
private fun Widget.launch(): FrameLayout {
  // Android 17's player takes the time from Android's clock, which Robolectric starts at 1970.
  SystemClock.setCurrentTimeMillis(Instant.now().toEpochMilli())
  val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
  val frame = FrameLayout(activity)
  frame.addView(views().apply(activity, frame))
  activity.setContentView(frame, FrameLayout.LayoutParams(width, height))
  shadowOf(Looper.getMainLooper()).runSome()
  return frame
}

/** How the widget should look: as the AndroidX player draws it, with a change of state faded in. */
private fun Widget.expected(): Bitmap {
  val player = playedAt(app, bytes, width, height)
  player.picture(this)
  SystemClock.sleep(1000)
  return player.picture(this)
}

/** A few of the main thread's tasks: a player that animates always has another. */
private fun ShadowLooper.runSome() = repeat(MAIN_THREAD_TASKS) { runOneTask() }

/** This view drawn on white, which is what is behind the corners of a card. */
private fun View.picture(widget: Widget, frames: Int = 3): Bitmap {
  fun exactly(px: Int) = View.MeasureSpec.makeMeasureSpec(px, View.MeasureSpec.EXACTLY)
  val image = Bitmap.createBitmap(widget.width, widget.height, Bitmap.Config.ARGB_8888)
  measure(exactly(widget.width), exactly(widget.height))
  layout(0, 0, widget.width, widget.height)
  repeat(frames) {
    image.eraseColor(Color.WHITE)
    draw(Canvas(image))
  }
  return image
}

/** The actions a tap at [x], [y] runs. */
private fun View.tap(x: Float, y: Float): List<Int> {
  val sent = shadowOf(app)
  sent.clearBroadcastIntents()
  // Apart from the tap before it, or the player reads a double tap.
  SystemClock.sleep(1000)
  val at = SystemClock.uptimeMillis()
  for ((action, time) in listOf(MotionEvent.ACTION_DOWN to at, MotionEvent.ACTION_UP to at + 50)) {
    val event = MotionEvent.obtain(at, time, action, x, y, 0)
    dispatchTouchEvent(event)
    event.recycle()
  }
  shadowOf(Looper.getMainLooper()).runSome()
  return sent.broadcastIntents.map { it.getIntExtra("id", -1) }
}

private fun Bitmap.pixels() =
  IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }

private fun Bitmap.colours() = pixels().distinct().size

/**
 * The share of the widget, in percent, that looks different in [one] and [other]. Each is compared
 * as averages of small squares, so a softened edge doesn't count, and a square matches one [NEARBY]
 * squares away: the players share out spare space a few pixels apart. The rounded corners are left
 * out, which only one of them draws.
 */
private fun share(one: Bitmap, other: Bitmap): Float =
  maxOf(one.averages().missingFrom(other.averages()), other.averages().missingFrom(one.averages()))

/** The share of these squares with nothing like them near the same place in [other]. */
private fun Squares.missingFrom(other: Squares): Float {
  val corner = CORNER_DP * DENSITY / SQUARE
  var missing = 0
  for (y in corner until rows - corner) for (x in corner until columns - corner) {
    val found =
      (-NEARBY..NEARBY).any { dy ->
        (-NEARBY..NEARBY).any { dx ->
          (0..2).all { abs(this[x, y, it] - other[x + dx, y + dy, it]) <= CLEARLY }
        }
      }
    if (!found) missing++
  }
  return missing * 100f / (rows * columns)
}

private const val SQUARE = 4

private const val NEARBY = 2

private const val CORNER_DP = 10

private const val CLEARLY = 40

/** A picture as the average red, green and blue of its squares. */
private class Squares(val columns: Int, val rows: Int, private val averages: IntArray) {
  operator fun get(x: Int, y: Int, channel: Int) = averages[(y * columns + x) * 3 + channel]
}

private fun Bitmap.averages(): Squares {
  val pixels = pixels()
  val columns = width / SQUARE
  val rows = height / SQUARE
  val averages =
    IntArray(columns * rows * 3) { index ->
      val shift = 16 - index % 3 * 8
      val x = index / 3 % columns * SQUARE
      val y = index / 3 / columns * SQUARE
      var sum = 0
      for (dy in 0 until SQUARE) for (dx in 0 until SQUARE) {
        sum += pixels[(y + dy) * width + x + dx] shr shift and 0xFF
      }
      sum / (SQUARE * SQUARE)
    }
  return Squares(columns, rows, averages)
}

/** [left] and [right] beside each other, for a person to look at. */
private fun keep(left: Bitmap, right: Bitmap, name: String) {
  val both = Bitmap.createBitmap(left.width * 2 + 8, left.height, Bitmap.Config.ARGB_8888)
  Canvas(both).apply {
    drawColor(Color.GRAY)
    drawBitmap(left, 0f, 0f, null)
    drawBitmap(right, left.width + 8f, 0f, null)
  }
  val file = File("build/launcher-parity/${Build.VERSION.SDK_INT}/$name.png")
  file.parentFile?.mkdirs()
  file.outputStream().use { both.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
