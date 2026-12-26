package ee.schimke.ha.designserver

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.client.design.DesignPublisher
import ee.schimke.ha.design.Sha256
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import java.io.File
import java.nio.file.Files
import kotlin.io.encoding.Base64
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Building a custom card's design in the home's own design server. */
val CustomCardsTest by testSuite {
  test("it says which cards it draws and what to read for each") {
    onHomesServer { client ->
      val answer = client.get("/api/custom-cards/adapters") { header(USER, "yuri") }
      val adapters = Json.decodeFromString(CustomCardAdapters.serializer(), answer.bodyAsText())
      val plan = adapters.adapters.single { it.cardType == "custom:houseplan-space-card" }
      assertEquals("houseplan", plan.integration)
      assertEquals(
        """{"plan":{"type":"houseplan/config/get"},"placed":{"type":"houseplan/layout/get"}}""",
        Json.encodeToString(plan.reads),
      )
    }
  }

  test("a card and its homes data become a design with no entity in it") {
    onHomesServer { client ->
      val answer =
        client.post("/api/custom-cards/build") {
          header(USER, "yuri")
          setBody(PLAN)
        }
      val built = Json.decodeFromString(CustomCardDesign.serializer(), answer.bodyAsText())
      val bytes = Base64.decode(built.design)
      assertEquals(Sha256.hex(bytes), built.sha256)
      assertTrue(RcDocumentCodec.decode(bytes, RcWireLimits()).operations.isNotEmpty())
      assertTrue("light.sofa" !in bytes.decodeToString())
      assertTrue("light.sofa" in built.playback.toString())
    }
  }

  test("a home's own adapter draws a card this server has none for") {
    onHomesServer { client ->
      val answer =
        client.post("/api/custom-cards/build") {
          header(USER, "yuri")
          setBody(own(OWN))
        }
      val built = Json.decodeFromString(CustomCardDesign.serializer(), answer.bodyAsText())
      assertEquals(Sha256.hex(OWN.encodeToByteArray()), built.adapter)
      assertTrue("light.hall" in built.playback.toString())
    }
  }

  test("checking an adapter counts what it draws and says nothing of the home") {
    onHomesServer { client ->
      val answer =
        client.post("/api/custom-cards/check") {
          header(USER, "yuri")
          setBody(own(OWN))
        }
      val text = answer.bodyAsText()
      val checked = Json.decodeFromString(CustomCardCheck.serializer(), text)
      assertEquals(
        listOf(
          CustomCardCheck.Layer("draw[0].marker", items = 2, drawn = 1, outside = 0, live = 1),
        ),
        checked.layers,
      )
      assertEquals(mapOf("light" to 1), checked.entities)
      assertTrue("hall" !in text.lowercase(), text)
    }
  }

  for ((what, adapter, problem) in
    listOf(
      Triple("isn't JSON", "{", "the adapter isn't a JSON object"),
      Triple("draws another card", OWN.replace("custom:rows", "custom:cols"), "card isn't"),
      Triple("has an unknown field", OWN.replace("\"at\"", "\"url\""), "draw[0].marker.url"),
    )) {
    test("an adapter that $what is told so") {
      onHomesServer { client ->
        val answer =
          client.post("/api/custom-cards/check") {
            header(USER, "yuri")
            setBody(own(adapter))
          }
        val checked = Json.decodeFromString(CustomCardCheck.serializer(), answer.bodyAsText())
        assertTrue(checked.problem.orEmpty().startsWith(problem), checked.problem)
      }
    }
  }

  for ((what, body, status) in
    listOf(
      Triple("a card with no adapter", """{"card": {"type": "custom:other"}}""", 404),
      Triple("something else", "[]", 400),
      Triple("a plan that isnt there", """{"card": {"type": "$TYPE"}}""", 422),
    )) {
    test("$what is refused") {
      onHomesServer { client ->
        val answer =
          client.post("/api/custom-cards/build") {
            header(USER, "yuri")
            setBody(body)
          }
        assertEquals(status, answer.status.value, answer.bodyAsText())
      }
    }
  }

  test("nobody signed in gets nothing") {
    onHomesServer { client ->
      assertEquals(Unauthorized, client.get("/api/custom-cards/adapters").status)
      val answer = client.post("/api/custom-cards/build") { setBody(PLAN) }
      assertEquals(Unauthorized, answer.status)
    }
  }

  test("the shared server has no such route") {
    testApplication {
      application { designServer(LibraryHolder(emptyLibrary())) }
      val answer = client.post("/api/custom-cards/build") { setBody(PLAN) }
      assertEquals(HttpStatusCode.NotFound, answer.status)
    }
  }
}

private const val USER = "X-Remote-User-Name"
private const val TYPE = "custom:houseplan-space-card"
private val Unauthorized = HttpStatusCode.Unauthorized

/** An adapter no server ships: a dot for each row that has a place. */
private const val OWN =
  """{"v": 1, "card": "custom:rows", "bounds": [[0, 0], [10, 5]], "draw": [
    {"each": {"get": "card.rows"}, "as": "row",
     "marker": {"at": {"get": "row.at"}, "entity": {"get": "row.entity"}}}]}"""

private fun own(adapter: String): String = buildJsonObject {
  put("adapter", adapter)
  put(
    "card",
    Json.parseToJsonElement(
      """{"type": "custom:rows", "rows": [
            {"at": [1, 1], "entity": "light.hall"}, {"entity": "light.attic"}]}""",
    ),
  )
}
  .toString()

/** One room with a lamp in it, as House Plan answers it. */
private val PLAN =
  """{
    "card": {"type": "$TYPE", "space": "ground"},
    "reads": {
      "plan": {"config": {
        "spaces": [{"id": "ground", "rooms": [{"id": "r", "name": "Den",
          "poly": [[0, 0], [2, 0], [2, 1], [0, 1]]}]}],
        "markers": [{"id": "m", "binding": "entity:light.sofa", "space": "ground"}]
      }},
      "placed": {"layout": {"m": {"s": "ground", "x": 1, "y": 0.5}}}
    },
    "entities": [{"entity_id": "light.sofa", "name": "Sofa lamp"}]
  }"""

private fun onHomesServer(block: suspend (HttpClient) -> Unit) = testApplication {
  val github =
    GithubAuth.fromEnvironment(
      mapOf("TRUSTED_USER_HEADER" to USER),
      createClient {},
      keyDir = Files.createTempDirectory("keys").toFile(),
    )!!
  application { designServer(LibraryHolder(emptyLibrary()), github = github) }
  block(client)
}

private fun emptyLibrary(): File {
  val dir = Files.createTempDirectory("designs").toFile()
  DesignPublisher.publish(emptyList(), serial = 1, nowEpochMs = 1_000).files.forEach { (path, bytes)
    ->
    File(dir, path).also { it.parentFile.mkdirs() }.writeBytes(bytes)
  }
  return dir
}
