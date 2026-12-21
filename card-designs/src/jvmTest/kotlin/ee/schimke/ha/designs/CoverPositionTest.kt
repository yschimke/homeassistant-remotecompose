package ee.schimke.ha.designs

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import ee.schimke.composeai.rcplayer.compose.RcComposePlayer
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcNamedVariable
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.composeai.rcplayer.runtime.RcNamedValue
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignSurface
import ee.schimke.ha.model.HaLiveBindings
import ee.schimke.ha.rc.CardDesignTemplates
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface

/**
 * A door that tilts by its cover's `is_on` (`select(cover.s0.is_on, 86, 0)`, as a person's garage
 * design draws it) follows the cover's `current_position` instead: half open is half way up, from
 * the first frame, easing from one reported position to the next, and only a cover that reports no
 * position falls back to open or closed.
 */
class CoverPositionTest {
  private val compiler = UiBuilderDesignCompiler()

  private val key =
    DesignKey(
      cardType = "tile",
      surface = DesignSurface.MobileApp,
      rcApiLevel = CardDesignTemplates.MOBILE_APP_API_LEVEL,
      shape = "device_class=garage;domain=cover;state_icon=garage",
      theme = "baked:Material3:light",
    )

  private fun picture(color: Int): ByteArray {
    val surface = Surface.makeRasterN32Premul(64, 48)
    surface.canvas.clear(color)
    return requireNotNull(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)).bytes
  }

  private val assets =
    mapOf("garage-open" to picture(Color.GREEN), "garage-door" to picture(Color.RED))

  /** The garage with its door tilted about its top by [rotationX], a JSON number value. */
  private fun door(rotationX: String): JsonObject =
    Json.parseToJsonElement(
        """
        {"catalogPin": {"systemId": "ha-cards"},
         "stateVariables": {"cover.s0.is_on": {"type": "value", "valueType": "bool",
           "initialValue": false}},
         "roots": ["stage"],
         "nodes": {
           "stage": {"id": "stage", "componentId": "layout/box",
             "modifiers": [{"type": "size", "widthDp": 360, "heightDp": 300}],
             "slots": {"children": ["inside", "door-well"]}},
           "inside": {"id": "inside", "componentId": "asset/image",
             "properties": {"assetKey": {"type": "string", "value": "garage-open"},
               "contentScale": {"type": "string", "value": "fillBounds"}},
             "modifiers": [{"type": "fillMaxSize"}]},
           "door-well": {"id": "door-well", "componentId": "layout/box",
             "properties": {"contentAlignment": {"type": "string", "value": "topCenter"}},
             "modifiers": [{"type": "offset", "xDp": 40, "yDp": 80},
               {"type": "size", "widthDp": 280, "heightDp": 200}],
             "slots": {"children": ["door"]}},
           "door": {"id": "door", "componentId": "asset/image",
             "properties": {"assetKey": {"type": "string", "value": "garage-door"},
               "contentScale": {"type": "string", "value": "fillBounds"}},
             "modifiers": [{"type": "fillMaxSize"},
               {"type": "remoteCall", "name": "graphicsLayer", "args": {
                 "rotationX": $rotationX,
                 "transformOriginY": {"type": "float", "value": 0},
                 "cameraDistance": {"type": "float", "value": 32}}}]}
         }}
        """,
      )
      .jsonObject

  private val byState =
    compiler.compile(
      door(
        """{"type": "expr", "op": "select", "args": [
             {"type": "state", "variable": "cover.s0.is_on"},
             {"type": "float", "value": 86}, {"type": "float", "value": 0}]}""",
      ),
      assets,
      key,
    )

  /** The door drawn at a fixed [degrees]: what each position must look like. */
  private fun at(degrees: Float): Int =
    redPixels(play(compiler.compile(door("""{"type": "float", "value": $degrees}"""), assets, key)))

  private fun values(position: Float?, isOn: Boolean) =
    mutableStateMapOf<String, RcNamedValue>(
      "cover.s0.is_on" to RcNamedValue.Integer(if (isOn) 1 else 0),
      POSITION to RcNamedValue.FloatValue(position ?: HaLiveBindings.ABSENT),
    )

  /** [bytes] with [values] seeded, drawn at [atNanos] after its first frame. */
  private fun play(
    bytes: ByteArray,
    values: MutableMap<String, RcNamedValue> = values(null, false),
    atNanos: Long = 0L,
    change: (() -> Unit)? = null,
    afterChangeNanos: Long = 0L,
  ): Bitmap {
    val image =
      ImageComposeScene(360, 300, Density(1f)) {
          Box(Modifier.width(360.dp)) {
            RcComposePlayer(
              bytes,
              namedValues =
                values as? androidx.compose.runtime.snapshots.SnapshotStateMap
                  ?: mutableStateMapOf<String, RcNamedValue>().apply { putAll(values) },
            )
          }
        }
        .use { scene ->
          var image = scene.render(0L)
          image = scene.render(atNanos)
          if (change != null) {
            Snapshot.withMutableSnapshot { change() }
            // Frame by frame, as a display draws it: the player starts a tween on the frame that
            // sees the change.
            var t = atNanos
            do {
              t = minOf(t + FRAME_NANOS, atNanos + afterChangeNanos)
              image = scene.render(t)
            } while (t < atNanos + afterChangeNanos)
          }
          image
        }
    return Bitmap.makeFromImage(image)
  }

  private fun redPixels(bitmap: Bitmap): Int {
    var count = 0
    for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
      val pixel = bitmap.getColor(x, y)
      if (Color.getR(pixel) > 200 && Color.getG(pixel) < 60) count++
    }
    return count
  }

  private fun assertNear(expected: Int, actual: Int, message: String) {
    assertTrue(abs(expected - actual) <= expected / 50 + 40, "$message: $actual vs $expected")
  }

  @Test
  fun itReadsTheCoversPositionByName() {
    val names =
      RcDocumentCodec.decode(byState, RcWireLimits())
        .operations
        .filterIsInstance<RcNamedVariable>()
        .map { it.name }
    assertTrue("USER:$POSITION" in names, "named values: $names")
    assertTrue("USER:cover.s0.is_on" in names, "named values: $names")
  }

  @Test
  fun theFirstFrameShowsTheReportedPosition() {
    for (position in listOf(0f, 51f, 100f)) {
      // The first frame, not a frame after a sweep: the player starts at the seeded value.
      val drawn = redPixels(play(byState, values(position, isOn = position > 0f)))
      assertNear(at(86f * position / 100f), drawn, "at $position%")
    }
    // Half open is neither of the ends.
    val half = redPixels(play(byState, values(51f, isOn = true)))
    assertTrue(half < at(0f) - 1000 && half > at(86f) + 1000, "51%: $half")
  }

  @Test
  fun aNewPositionEasesInRatherThanJumping() {
    val values = values(51f, isOn = true)
    val from = at(86f * 0.51f)
    val to = at(86f * 0.80f)
    val moving =
      redPixels(
        play(
          byState,
          values,
          change = { values[POSITION] = RcNamedValue.FloatValue(80f) },
          afterChangeNanos = 120_000_000L,
        ),
      )
    assertTrue(moving in (to + 200) until (from - 200), "moving: $moving, from $from to $to")
    val settled =
      redPixels(
        play(
          byState,
          values(51f, isOn = true),
          change = {},
          afterChangeNanos = 0L,
        ),
      )
    assertNear(from, settled, "unchanged")
    val arrived = run {
      val v = values(51f, isOn = true)
      redPixels(
        play(
          byState,
          v,
          change = { v[POSITION] = RcNamedValue.FloatValue(80f) },
          afterChangeNanos = 5_000_000_000L,
        ),
      )
    }
    assertNear(to, arrived, "arrived")
  }

  @Test
  fun whileMovingItHoldsTheLastReportedPosition() {
    // `opening` turns `is_on` on; the door stays where the cover last said it was.
    val opening = redPixels(play(byState, values(30f, isOn = true)))
    assertNear(at(86f * 0.30f), opening, "opening at 30%")
  }

  @Test
  fun aCoverWithNoPositionFallsBackToOpenOrClosed() {
    assertNear(at(0f), redPixels(play(byState, values(null, isOn = false))), "closed")
    assertNear(at(86f), redPixels(play(byState, values(null, isOn = true))), "open")
  }

  @Test
  fun aKeyWhoseRecipeDoesNotPushPositionFallsBackToIsOn() {
    val noPositionKey =
      DesignKey(
        cardType = "button",
        surface = DesignSurface.MobileApp,
        rcApiLevel = CardDesignTemplates.MOBILE_APP_API_LEVEL,
        shape = "domain=cover",
        theme = "baked:Material3:light",
      )
    val compiled =
      compiler.compile(
        door(
          """{"type": "expr", "op": "select", "args": [
               {"type": "state", "variable": "cover.s0.is_on"},
               {"type": "float", "value": 86}, {"type": "float", "value": 0}]}""",
        ),
        assets,
        noPositionKey,
      )
    val names =
      RcDocumentCodec.decode(compiled, RcWireLimits())
        .operations
        .filterIsInstance<RcNamedVariable>()
        .map { it.name }
    assertTrue("USER:$POSITION" !in names, "should not declare position: $names")
    assertTrue("USER:cover.s0.is_on" in names, "should bind is_on: $names")
    assertNear(at(0f), redPixels(play(compiled, values(51f, isOn = false))), "closed")
    assertNear(at(86f), redPixels(play(compiled, values(51f, isOn = true))), "open")
  }

  private companion object {
    const val FRAME_NANOS = 16_000_000L
    const val POSITION = "cover.s0.${HaLiveBindings.CURRENT_POSITION}"
  }
}
