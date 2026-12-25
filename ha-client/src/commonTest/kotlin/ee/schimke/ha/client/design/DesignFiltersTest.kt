package ee.schimke.ha.client.design

import de.infix.testBalloon.framework.core.testSuite
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

val DesignFiltersTest by testSuite {
  test("the document goes to the filter for its host with the servers bearer") {
    val seen = mutableListOf<String>()
    val client =
      HttpClient(
        MockEngine { request ->
          seen += request.url.encodedPath
          seen += request.url.parameters["host"].orEmpty()
          seen += request.url.parameters["density"].orEmpty()
          seen += request.headers[HttpHeaders.Authorization].orEmpty()
          seen += request.url.parameters["locale"].orEmpty()
          seen += request.url.parameters["values"].orEmpty()
          assertContentEquals(document, request.body.toByteArray())
          respond(byteArrayOf(7, 7), HttpStatusCode.OK)
        },
      )
    val filtered =
      DesignFilters.bitmapFonts(
        "https://ha.coo.ee/designs/v1/",
        document,
        DesignFilters.WEAR_WIDGETS,
        2f,
        client,
        token = { "device" },
        locale = "de-DE",
        values = mapOf("sensor.s0.state" to listOf("on", "off")),
      )
    assertContentEquals(byteArrayOf(7, 7), filtered)
    assertEquals(
      listOf(
        "/designs/v1/filters/bitmap-fonts",
        "wear-widgets",
        "2.0",
        "Bearer device",
        "de-DE",
        """{"sensor.s0.state":["on","off"]}""",
      ),
      seen,
    )
  }

  test("a server that cant filter gives nothing so the document goes as it is") {
    val older = HttpClient(MockEngine { respond("", HttpStatusCode.NotFound) })
    assertNull(
      DesignFilters.bitmapFonts("https://old", document, DesignFilters.LAUNCHER_WIDGETS, 2f, older),
    )
  }

  test("only a document naming a card font is worth a request") {
    assertTrue(DesignFilters.namesAny(document, setOf("gspot", "digital7")))
    assertFalse(DesignFilters.namesAny("sans-serif".encodeToByteArray(), setOf("digital7")))
  }
}

private val document = "..digital7..".encodeToByteArray()
