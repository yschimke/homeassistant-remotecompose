package ee.schimke.ha.designs

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.design.adapter.CardAdapter
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardDesignTemplates
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** An adapter's layers cover each other in the order it draws them, whatever kind they are. */
val AdaptedSceneOrderTest by testSuite {
  for ((what, layer) in
    listOf(
      "label" to """{"label": {"at": [5, 5], "text": "Attic"}}""",
      "marker" to """{"marker": {"at": [5, 5], "icon": "mdi:lamp"}}""",
      "line" to """{"line": {"from": [2, 5], "to": [8, 5], "color": "#0000ff"}}""",
    )) {
    test("a $what is under a polygon drawn after it") {
      assertContentEquals(draw(COVER), draw(layer, COVER))
    }

    test("a $what is over a polygon drawn before it") {
      assertFalse(draw(COVER).contentEquals(draw(COVER, layer)))
    }
  }
}

private const val COVER =
  """{"polygon": {"points": [[1, 1], [9, 1], [9, 9], [1, 9]], "fill": "#ff0000"}}"""

private fun draw(vararg layers: String): ByteArray {
  val adapter =
    CardAdapter.parse(
      parse(
        """{"v": 1, "card": "custom:order-card", "bounds": [[0, 0], [10, 10]],
          "draw": [${layers.joinToString()}]}""",
      ),
    )
  val adapted = adapter.adapt(parse("""{"type": "custom:order-card"}"""))
  val card = adapted.playbackCard()
  val design = CardDesignTemplates.playback(card, AdaptedCardDesigner.build(adapted))
  return JvmCardPreviewRenderer().render(design, card, HaSnapshot())
}

private fun parse(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject
