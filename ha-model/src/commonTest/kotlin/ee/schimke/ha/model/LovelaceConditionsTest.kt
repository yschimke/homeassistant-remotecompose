package ee.schimke.ha.model

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** `visibility:` and `conditions:` checked as Home Assistant checks them. */
val LovelaceConditionsTest by testSuite {
  test("every condition must hold") {
    val open = """{"condition":"state","entity":"binary_sensor.door","state":"on"}"""
    val mine = """{"condition":"user","users":["me"]}"""
    val theirs = """{"condition":"user","users":["someone"]}"""
    assertTrue(shows("[]"))
    assertTrue(shows("[$open,$mine]"))
    assertFalse(shows("[$open,$theirs]"))
    assertTrue(shows("""[{"condition":"or","conditions":[$theirs,$open]}]"""))
    assertFalse(shows("""[{"condition":"not","conditions":[$mine]}]"""))
  }

  test("screen conditions read the ranges the editor writes") {
    val mobile = screen("(max-width: 767px)")
    val tabletOrWide = screen("(min-width: 768px) and (max-width: 1023px), (min-width: 1280px)")
    assertTrue(shows(mobile))
    assertFalse(shows(mobile, desktop))
    assertFalse(shows(tabletOrWide))
    assertTrue(shows(tabletOrWide, desktop))
    assertTrue(shows(tabletOrWide, phone.copy(windowWidthDp = 800f)))
    assertFalse(shows(tabletOrWide, phone.copy(windowWidthDp = 1100f)))
  }

  test("what cannot be checked shows the card") {
    assertTrue(shows(screen("(orientation: portrait)")))
    assertTrue(shows(screen("(min-width: 768px)"), phone.copy(windowWidthDp = null)))
    assertTrue(shows("""[{"condition":"user","users":["someone"]}]""", phone.copy(userId = null)))
    assertTrue(shows("""[{"condition":"time","after":"10:00"}]"""))
    assertTrue(visibilityShows(null, phone))
    // One that surely fails still hides it.
    assertFalse(
      shows(
        """[{"condition":"time","after":"10:00"},
          {"condition":"state","entity":"binary_sensor.door","state":"off"}]""",
      ),
    )
  }

  test("a missing entity is unavailable for visibility") {
    assertFalse(shows("""[{"condition":"state","entity":"light.gone","state":"on"}]"""))
    assertTrue(shows("""[{"condition":"state","entity":"light.gone","state_not":"on"}]"""))
    // A conditional card keeps hiding on one.
    assertEquals(
      false,
      lovelaceConditions(
        Json.parseToJsonElement("""[{"entity":"light.gone","state_not":"on"}]"""),
        phone,
      ),
    )
  }

  test("a state may be compared with another entity") {
    val snapshot =
      HaSnapshot(
        states =
          listOf(EntityState("sensor.mode", "eco"), EntityState("input_select.wanted", "eco"))
            .associateBy { it.entityId },
      )
    assertTrue(
      shows(
        """[{"condition":"state","entity":"sensor.mode","state":"input_select.wanted"}]""",
        snapshot,
      ),
    )
  }

  test("a wrapped card keeps its visibility") {
    val hidden = """"visibility":[{"condition":"user","users":["someone"]}]"""
    fun visible(outer: String, inner: String) =
      cardVisible(
        CardConfig(
          REMOTE_COMPOSE_CARD_TYPE,
          Json.parseToJsonElement(
            """{"type":"$REMOTE_COMPOSE_CARD_TYPE"$outer,"card":{"type":"tile"$inner}}""",
          ) as JsonObject,
        ),
        phone.copy(userId = "me"),
      )
    assertTrue(visible("", ""))
    assertFalse(visible(",$hidden", ""))
    assertFalse(visible("", ",$hidden"))
  }

  test("only user conditions exclude a user") {
    fun excludes(visibility: String, user: String? = "me") =
      visibilityExcludesUser(Json.parseToJsonElement(visibility), user)
    val theirs = """{"condition":"user","users":["someone"]}"""
    val closed = """{"condition":"state","entity":"binary_sensor.door","state":"off"}"""
    assertTrue(excludes("[$theirs,$closed]"))
    assertFalse(excludes("[$closed]"))
    assertFalse(excludes("""[{"condition":"or","conditions":[$theirs,$closed]}]"""))
    assertTrue(excludes("""[{"condition":"or","conditions":[$theirs]}]"""))
    assertFalse(excludes("[$theirs]", user = null))
    assertFalse(visibilityExcludesUser(null, "me"))
  }

  test("unknown width or query is no answer") {
    assertNull(mediaQueryMatches("(min-width: 768px)", null))
    assertNull(mediaQueryMatches("print", 800f))
    assertEquals(true, mediaQueryMatches("screen and (min-width: 768px)", 800f))
  }
}

private val phone =
  HaSnapshot(
    states = mapOf("binary_sensor.door" to EntityState("binary_sensor.door", "on")),
    userId = "me",
    windowWidthDp = 411f,
  )

private val desktop = phone.copy(windowWidthDp = 1400f)

private fun shows(visibility: String, snapshot: HaSnapshot = phone) =
  visibilityShows(Json.parseToJsonElement(visibility), snapshot)

private fun screen(query: String) = """[{"condition":"screen","media_query":"$query"}]"""
