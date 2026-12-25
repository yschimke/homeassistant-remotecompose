package ee.schimke.ha.client.design

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlin.test.*
import kotlinx.serialization.json.buildJsonObject

/** A design server's refusal names the server that answered, so the person knows which one. */
val CardStudioServerNameTest by testSuite {
  test("a removed add ons not found names its home assistant") {
    val client =
      CardStudioClient.throughHomeAssistant("http://homeassistant.local:8123/", { "t" }, notFound)
    val error = assertFailsWith<CardStudioException> { client.seed(card, HaSnapshot()) }
    assertEquals(404, error.status)
    assertTrue(isServerNotFound(error))
    assertEquals(
      "Card Studio isn't available at homeassistant.local:8123 (Card Designs add-on). " +
        "Update it or choose another design server.",
      error.message,
    )
    assertFailsWith<CardStudioException> { client.upstreamServer() }
      .also { assertTrue("homeassistant.local:8123" in it.message!!, it.message) }
  }

  test("a hosted servers refusals name its host without its default port") {
    val client = CardStudioClient("https://ha.coo.ee/designs/v1", notFound)
    val studio = assertFailsWith<CardStudioException> { client.seed(card, HaSnapshot()) }
    assertTrue("Card Studio isn't available at ha.coo.ee." in studio.message!!, studio.message)
    val publish = assertFailsWith<CardPublishException> { client.studioDesigns("t") }
    assertTrue(isServerNotFound(publish))
    assertTrue("Publishing isn't available at ha.coo.ee." in publish.message!!, publish.message)
    assertFalse("private server detail" in publish.message!!)
  }

  test("other failures name the server and others are not not found") {
    val engine = MockEngine { respond("", HttpStatusCode.InternalServerError) }
    val error =
      assertFailsWith<CardStudioException> {
        CardStudioClient("https://designs.example:8443", engine).seed(card, HaSnapshot())
      }
    assertTrue("(500) at designs.example:8443." in error.message!!, error.message)
    assertFalse(isServerNotFound(error))
  }

  test("labels are hosts with a port only when it isnt the schemes") {
    assertEquals("ha.coo.ee", serverLabel("https://ha.coo.ee"))
    assertEquals("home.example", serverLabel("http://home.example/api/terrazzo/designs"))
    assertEquals("home.example:8123", serverLabel("http://home.example:8123/api/terrazzo/designs"))
  }
}

private val card = CardConfig("tile", buildJsonObject {})

private val notFound = MockEngine { respond("private server detail", HttpStatusCode.NotFound) }
