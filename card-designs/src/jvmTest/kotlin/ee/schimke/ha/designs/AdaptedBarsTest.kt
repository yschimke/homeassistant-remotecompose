package ee.schimke.ha.designs

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.design.adapter.CardAdapter
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardDesignTemplates
import java.io.File
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Color
import org.jetbrains.skia.Image

/**
 * A list with bars, as an adapter draws one: the bars and their colours follow readings that the
 * design itself never holds. `ADAPTED_BARS_RENDERS=<dir>` also writes its picture.
 */
val AdaptedBarsTest by testSuite {
  for ((reading, share) in listOf("80" to 0.8, "25" to 0.25, "140" to 1.0, "-3" to 0.0)) test(
    "a bar of $reading out of 100 is filled by $share",
  ) {
    val image = render("80", reading)
    val blue = pixels(image) { Color.getB(it) > 200 && Color.getR(it) < 60 }
    val full = pixels(render("80", "100")) { Color.getB(it) > 200 && Color.getR(it) < 60 }
    assertTrue(abs(blue.toDouble() / full - share) < 0.02, "$blue of $full")
  }

  test("a colour changes when the reading passes its limit") {
    assertEquals(0, reds(render("21", "50")))
    assertTrue(reds(render("19", "50")) > 0)
  }

  test("without a reading a bar is empty and its colour is the usual one") {
    val image = render("unavailable", "unknown")
    assertEquals(0, reds(image))
    assertEquals(0, pixels(image) { Color.getB(it) > 200 && Color.getR(it) < 60 })
  }

  test("picture") {
    val out = System.getenv("ADAPTED_BARS_RENDERS")?.let(::File) ?: return@test
    out.mkdirs()
    File(out, "bars.png").writeBytes(render("12", "64"))
  }
}

private val adapted =
  CardAdapter.parse(
      parse(
        """{"v": 1, "card": "custom:bars", "title": "Batteries",
          "bounds": [[0, 0], [100, 24]],
          "draw": [
            {"each": [0, 1], "as": "n",
             "let": {"id": {"at": [{"get": "card.entities"}, {"get": "n"}]},
                     "y": {"add": [4, {"mul": [{"get": "n"}, 12]}]}},
             "label": {"at": [0, {"get": "y"}], "align": "start", "size": "large",
                       "text": {"at": [["Remote", "Door sensor"], {"get": "n"}]}}},
            {"each": [0, 1], "as": "n",
             "let": {"id": {"at": [{"get": "card.entities"}, {"get": "n"}]},
                     "y": {"add": [4, {"mul": [{"get": "n"}, 12]}]}},
             "label": {"at": [100, {"get": "y"}], "align": "end", "size": "large",
                       "values": [{"get": "id"}]}},
            {"bar": {"from": [0, 9], "to": [100, 9], "width": 1.5, "entity": "sensor.a",
                     "color": ["below", "sensor.a", 20, "#ff0000", "#00ff00"],
                     "track": ["line", 0.6]}},
            {"bar": {"from": [0, 21], "to": [100, 21], "width": 1.5, "entity": "sensor.b",
                     "color": "#0000ff", "track": ["line", 0.6]}}
          ]}""",
      ),
    )
    .adapt(parse("""{"type": "custom:bars", "entities": ["sensor.a", "sensor.b"]}"""))

private val design = AdaptedCardDesigner.build(adapted)

private fun render(a: String, b: String): ByteArray {
  val card = adapted.playbackCard()
  val snapshot =
    HaSnapshot(
      states =
        mapOf("sensor.a" to a, "sensor.b" to b).mapValues { (id, state) ->
          EntityState(id, state, parse("""{"unit_of_measurement": "%"}"""))
        },
    )
  return JvmCardPreviewRenderer().render(CardDesignTemplates.playback(card, design), card, snapshot)
}

private fun reds(image: ByteArray) =
  pixels(image) { Color.getR(it) > 200 && Color.getG(it) < 60 && Color.getB(it) < 60 }

private fun pixels(image: ByteArray, matches: (Int) -> Boolean): Int {
  val bitmap = Bitmap.makeFromImage(Image.makeFromEncoded(image))
  return (0 until bitmap.height).sumOf { y ->
    (0 until bitmap.width).count { x -> matches(bitmap.getColor(x, y)) }
  }
}

private fun parse(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject
