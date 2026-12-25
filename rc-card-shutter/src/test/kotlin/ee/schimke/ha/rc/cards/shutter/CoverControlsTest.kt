package ee.schimke.ha.rc.cards.shutter

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cards.shutter.CoverButtonState.Disabled
import ee.schimke.ha.rc.cards.shutter.CoverButtonState.Enabled
import ee.schimke.ha.rc.cards.shutter.CoverButtonState.Hidden
import ee.schimke.ha.rc.components.HaAction
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

val CoverControlsTest by testSuite {
  test("closed door can only open") {
    assertEquals(controls(Enabled, Disabled, Disabled), coverControls(cover("closed", 0)))
    assertEquals(controls(Enabled, Disabled, Disabled), coverControls(cover("closed")))
  }

  test("open door can only close") {
    assertEquals(controls(Disabled, Disabled, Enabled), coverControls(cover("open", 100)))
    assertEquals(controls(Disabled, Disabled, Enabled), coverControls(cover("open")))
  }

  test("opening door can stop or close") {
    assertEquals(controls(Disabled, Enabled, Enabled), coverControls(cover("opening", 40)))
  }

  test("closing door can stop or open") {
    assertEquals(controls(Enabled, Enabled, Disabled), coverControls(cover("closing", 40)))
  }

  test("partly open door can open or close") {
    assertEquals(controls(Enabled, Disabled, Enabled), coverControls(cover("open", 45)))
  }

  test("position wins over state for fully open and closed") {
    // HA's isFullyOpen / isFullyClosed read current_position first.
    assertEquals(controls(Enabled, Disabled, Enabled), coverControls(cover("closed", 30)))
  }

  test("unsupported buttons are hidden") {
    val openCloseOnly = cover("closed", features = CoverFeature.OPEN or CoverFeature.CLOSE)
    assertEquals(controls(Enabled, Hidden, Disabled), coverControls(openCloseOnly))
    val openOnly = cover("closed", features = CoverFeature.OPEN)
    assertEquals(controls(Enabled, Hidden, Hidden), coverControls(openOnly))
    assertEquals(controls(Hidden, Hidden, Hidden), coverControls(cover("closed", features = 0)))
  }

  test("missing supported features assumes open close stop") {
    assertEquals(
      controls(Enabled, Disabled, Disabled),
      coverControls(cover("closed", 0, features = null)),
    )
  }

  test("unavailable or missing cover disables everything") {
    assertEquals(controls(Disabled, Disabled, Disabled), coverControls(cover("unavailable")))
    assertEquals(controls(Disabled, Disabled, Disabled), coverControls(null))
  }

  test("assumed state keeps every supported button enabled") {
    val assumed = cover("closed", 0, extra = mapOf("assumed_state" to JsonPrimitive(true)))
    assertEquals(controls(Enabled, Enabled, Enabled), coverControls(assumed))
  }

  test("hide states from the enhanced shutter config hide buttons") {
    // The demo Security dashboard's garage door config.
    val hide =
      CoverHideStates.fromEntry(
        Json.parseToJsonElement(
            """{"entity":"cover.garage",
              "button_up_hide_states":["open","opening","closing"],
              "button_stop_hide_states":["open","closed","partial_open"],
              "button_down_hide_states":["closed","opening","closing"]}""",
          )
          .jsonObject,
      )
    assertEquals(controls(Enabled, Hidden, Hidden), coverControls(cover("closed", 0), hide))
    assertEquals(controls(Hidden, Hidden, Enabled), coverControls(cover("open", 100), hide))
    assertEquals(controls(Hidden, Enabled, Hidden), coverControls(cover("opening", 30), hide))
    assertEquals(controls(Enabled, Hidden, Enabled), coverControls(cover("open", 45), hide))
    // Hidden by config, but an unavailable cover still greys what remains.
    assertEquals(controls(Disabled, Disabled, Disabled), coverControls(cover("unavailable"), hide))
  }

  test("partial open is the hide state of a partly open cover") {
    assertEquals("partial_open", coverHideState(cover("open", 45)))
    assertEquals("open", coverHideState(cover("open", 100)))
    assertEquals("closed", coverHideState(cover("closed", 0)))
  }

  test("state label says the position only when it adds something") {
    assertEquals("Closed", coverStateLabel(cover("closed", 0)))
    assertEquals("Open", coverStateLabel(cover("open", 100)))
    assertEquals("Open · 45%", coverStateLabel(cover("open", 45)))
    assertEquals("Opening · 30%", coverStateLabel(cover("opening", 30)))
    assertEquals("Closing", coverStateLabel(cover("closing")))
    assertEquals("Closed", coverStateLabel(cover("closed")))
    assertEquals("Unavailable", coverStateLabel(cover("unavailable", 0)))
    assertEquals("Unknown", coverStateLabel(cover("unknown")))
    assertEquals("Unavailable", coverStateLabel(null))
  }

  test("closed fraction follows position then state") {
    assertEquals(1f, coverClosedFraction(cover("closed", 0), unknownFraction = 0.5f))
    assertEquals(0f, coverClosedFraction(cover("open", 100), unknownFraction = 0.5f))
    assertEquals(0.75f, coverClosedFraction(cover("opening", 25), unknownFraction = 0.5f))
    assertEquals(0.5f, coverClosedFraction(cover("closing"), unknownFraction = 1f))
    assertEquals(1f, coverClosedFraction(cover("unavailable"), unknownFraction = 1f))
  }

  test("garage and gate draw as a door") {
    assertTrue(isGarageLike(cover("closed")))
    assertFalse(
      isGarageLike(
        EntityState(
          "cover.bedroom",
          "closed",
          JsonObject(mapOf("device_class" to JsonPrimitive("shutter"))),
        ),
      ),
    )
    assertFalse(isGarageLike(EntityState("cover.bedroom", "closed")))
  }

  test("both converters render from card designs whatever the door does") {
    val enhanced =
      CardConfig(
        "custom:enhanced-shutter-card",
        Json.parseToJsonElement(
            """{"type":"custom:enhanced-shutter-card","entities":[{"entity":"cover.garage"}]}""",
          )
          .jsonObject,
      )
    val garage =
      CardConfig(
        "custom:garage-shutter-card",
        Json.parseToJsonElement("""{"type":"custom:garage-shutter-card","entity":"cover.garage"}""")
          .jsonObject,
      )
    val closed = HaSnapshot(states = mapOf("cover.garage" to cover("closed", 0)))
    val opening = HaSnapshot(states = mapOf("cover.garage" to cover("opening", 10)))
    for ((converter, card) in
      listOf(EnhancedShutterCardConverter() to enhanced, GarageShutterCardConverter() to garage)) {
      assertNull(converter.dataSignature(card, closed), "${card.type} never re-encodes")
      val shape = assertNotNull(converter.designProperties(card, closed), card.type).shape
      assertEquals(shape, converter.designProperties(card, opening)?.shape, "one design per door")
      assertNotNull(
        converter.designTemplate(assertNotNull(converter.designProperties(card, closed))),
      )

      // The template's position and features come from its recipe, keyed by slot.
      val bindings = assertNotNull(converter.designBindings(card, opening))
      assertEquals(10f, bindings.floats["cover.s0.current_position"])

      // A template's tap runs the real cover's service, and only while that button works.
      val close = HaAction.CallService("cover", "close_cover", "cover.s0")
      val open = HaAction.CallService("cover", "open_cover", "cover.s0")
      assertEquals(HaAction.None, converter.designAction(card, closed, 0, close))
      assertEquals(
        HaAction.CallService("cover", "open_cover", "cover.garage"),
        converter.designAction(card, closed, 0, open),
      )
      assertEquals(HaAction.None, converter.designAction(card, opening, 0, HaAction.None))
    }
  }
}

private fun cover(
  state: String,
  position: Int? = null,
  features: Int? =
    CoverFeature.OPEN or CoverFeature.CLOSE or CoverFeature.SET_POSITION or CoverFeature.STOP,
  extra: Map<String, JsonPrimitive> = emptyMap(),
) =
  EntityState(
    entityId = "cover.garage",
    state = state,
    attributes =
      JsonObject(
        buildMap {
          put("device_class", JsonPrimitive("garage"))
          if (position != null) put("current_position", JsonPrimitive(position))
          if (features != null) put("supported_features", JsonPrimitive(features))
          putAll(extra)
        },
      ),
  )

private fun controls(open: CoverButtonState, stop: CoverButtonState, close: CoverButtonState) =
  CoverControls(open = open, stop = stop, close = close)
