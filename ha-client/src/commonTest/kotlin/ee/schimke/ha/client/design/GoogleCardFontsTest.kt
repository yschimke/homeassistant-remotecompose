package ee.schimke.ha.client.design

import de.infix.testBalloon.framework.core.testSuite
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

val GoogleCardFontsTest by testSuite {
  test("a family is asked of the design server a weight at a time") {
    val client =
      HttpClient(
        MockEngine { request ->
          val query = request.url.parameters
          assertEquals("/designs/v1/fonts/glyphs", request.url.encodedPath)
          assertEquals("google:Source Serif 4", query["family"])
          assertEquals("font", query["format"])
          // One weight the family lacks: the others still come.
          if (query["weight"] == "300") respond("", HttpStatusCode.NotFound)
          else respond("font ${query["weight"]}", HttpStatusCode.OK)
        },
      )
    val faces = GoogleCardFonts.faces("https://ha.coo.ee/designs/v1/", client, "Source Serif 4")
    assertEquals(listOf(400, 500, 600, 700), faces.map { it.weight })
    assertEquals(setOf("Source Serif 4"), faces.map { it.family }.toSet())
    assertContentEquals("font 700".encodeToByteArray(), faces.last().bytes)
  }

  test("the characters asked for fit one request") {
    val count =
      GoogleCardFonts.CHARACTERS.split(',').sumOf { range ->
        val ends = range.split('-').map { it.removePrefix("0x").toInt(16) }
        ends.last() - ends.first() + 1
      }
    assertTrue(count <= 512, "$count characters")
  }
}
