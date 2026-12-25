package ee.schimke.terrazzo.dashboard

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** An agent's draft comes into the editor only when it was made from what the editor saves over. */
val AdjustDraftTest by testSuite {
  test("same baseline is adjustable") { assertTrue(canAdjust(config("Home"), config("Home"))) }

  test("changed dashboard is refused") {
    assertFalse(canAdjust(config("Home"), config("Home, renamed")))
  }

  test("unknown baseline is refused") { assertFalse(canAdjust(null, config("Home"))) }
}

private fun config(title: String) =
  Json.parseToJsonElement("""{"views":[{"title":"$title"}]}""") as JsonObject
