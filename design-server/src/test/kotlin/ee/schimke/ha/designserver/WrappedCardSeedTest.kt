package ee.schimke.ha.designserver

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.design.DesignPublisher
import ee.schimke.ha.client.design.cardPreviewData
import ee.schimke.ha.client.design.validateCardDraft
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.REMOTE_COMPOSE_CARD_TYPE
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respondText
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import java.io.File
import java.nio.file.Files
import kotlin.test.*
import kotlinx.serialization.json.*

/**
 * Card Studio on a Remote Compose card (`custom:remote-compose-card`) around a garage cover tile:
 * the seed is the wrapped tile's contract, so a design made for it binds the cover (`cover.s0.*`)
 * as the dashboard draws it, beside the shared `HA:` values.
 */
val WrappedCardSeedTest by testSuite {
  test("a wrapped cards schema is the card it wraps") {
    val schema = CardSchema.fromCard(wrapper, snapshot.states)
    assertEquals("tile", schema.cardType)
    assertEquals(listOf("cover.s0"), schema.slots.map { it.slot })
    assertEquals("cover.garage_door", schema.slots.single().entity)
    val isOn = schema.bindings.single { it.name == "cover.s0.is_on" }
    assertEquals(BindingType.Bool, isOn.type)
    assertEquals(JsonPrimitive(true), isOn.example)
    assertEquals(
      JsonPrimitive("Garage"),
      schema.bindings.single { it.name == "cover.s0.name" }.example,
    )
  }

  test("the seed carries the cover and shared values and accepts a garage draft") {
    // What the app sends (cardPreviewData), and the wrapper itself as an agent's tool might.
    val fromApp = seed(cardPreviewData(CardConfig(REMOTE_COMPOSE_CARD_TYPE, wrapper), snapshot))
    val fromWrapper = seed(buildJsonObject { put("card", wrapper) })
    for (seed in listOf(fromApp, fromWrapper)) {
      val state = seed.getValue("stateVariables").jsonObject
      for (name in
        listOf(
          "cover.s0.is_on",
          "cover.s0.state",
          "cover.s0.name",
          "HA:sun.sun.elevation",
        )) assertTrue(name in state, "$name in ${state.keys}")
      assertEquals(JsonPrimitive("bool"), state.getValue("cover.s0.is_on").jsonObject["valueType"])
    }
    assertEquals(
      JsonPrimitive(true),
      fromApp
        .getValue("stateVariables")
        .jsonObject
        .getValue("cover.s0.is_on")
        .jsonObject["initialValue"],
    )
    // The garage design: the door swings on `cover.s0.is_on`, its sky follows the sun.
    validateCardDraft(fromApp, garageDraft(fromApp))
  }

  test("a seed without the cover refuses the garage draft") {
    // The seed before this fix: the wrapper's tile was dropped, so only the shared values were
    // there to bind, and a draft that reads the cover can't be used.
    val unwrapped =
      seed(
        buildJsonObject { put("card", buildJsonObject { put("type", REMOTE_COMPOSE_CARD_TYPE) }) },
      )
    assertFalse("cover.s0.is_on" in unwrapped.getValue("stateVariables").jsonObject)
    assertFailsWith<IllegalArgumentException> {
      validateCardDraft(unwrapped, garageDraft(unwrapped))
    }
  }

  test("studio seed route seeds the wrapped cover") {
    testApplication {
      val dir = Files.createTempDirectory("wrapped-seed-library").toFile()
      DesignPublisher.publish(emptyList(), serial = 1, nowEpochMs = 1_000).files.forEach {
        (path, bytes) ->
        File(dir, path).also { it.parentFile.mkdirs() }.writeBytes(bytes)
      }
      externalServices {
        hosts("https://builder.test") {
          routing {
            studioCatalogFixture()
            put("/api/ui-builder/v1/designs/{id}") {
              call.respondText("created", status = HttpStatusCode.Created)
            }
          }
        }
      }
      val http = createClient { followRedirects = false }
      val config = UiBuilderConfig("https://builder.test", "https://builder.test", "operator")
      application {
        designServer(
          LibraryHolder(dir),
          UiBuilderIntegration(config, UiBuilderClient(config, http)),
        )
      }
      val response =
        client.post("/api/studio/seed") {
          setBody(
            cardPreviewData(CardConfig(REMOTE_COMPOSE_CARD_TYPE, wrapper), snapshot).toString(),
          )
        }
      assertEquals(HttpStatusCode.OK, response.status)
      val document = Json.parseToJsonElement(response.bodyAsText()).jsonObject
      val state = document.getValue("stateVariables").jsonObject
      assertTrue("cover.s0.is_on" in state, "${state.keys}")
      assertTrue("HA:sun.sun.elevation" in state, "${state.keys}")
      // An agent session starts from it with the garage draft's bindings in its contract.
      val session =
        client.post("/api/studio/agent-sessions") {
          setBody(
            buildJsonObject {
              put("instruction", "Swing the garage door")
              put("document", document)
            }
              .toString(),
          )
        }
      assertEquals(HttpStatusCode.OK, session.status)
    }
  }
}

private val wrapper =
  Json.parseToJsonElement(
      """{"type":"$REMOTE_COMPOSE_CARD_TYPE","design_id":"user:garage-door-test",
          "card":{"type":"tile","entity":"cover.garage_door","name":"Garage"}}""",
    )
    .jsonObject

private val snapshot =
  HaSnapshot(
    states =
      mapOf(
        "cover.garage_door" to
          EntityState(
            "cover.garage_door",
            "open",
            buildJsonObject {
              put("friendly_name", "Garage door")
              put("device_class", "garage")
            },
          ),
      ),
  )

private fun seed(request: JsonObject): JsonObject {
  val (card, states) = CardSchema.parseRequest(request)
  val schema = CardSchema.fromCard(card, states)
  return JsonObject(
    UiBuilderSeed.document(
      schema,
      "card-preview",
      schema.cardType,
      HaCardsSeed.card("app-card"),
    ) - "template" + ("id" to JsonPrimitive("card-test")),
  )
}

/** [seed] with a text bound to the door's `is_on` and one to the sun's elevation added. */
private fun garageDraft(seed: JsonObject): JsonObject {
  val nodes = seed.getValue("nodes").jsonObject
  val rootId = seed.getValue("roots").jsonArray.first().jsonPrimitive.content
  val root = nodes.getValue(rootId).jsonObject
  val slots = root.getValue("slots").jsonObject
  val (slot, children) = slots.entries.first()
  fun text(id: String, variable: String) = buildJsonObject {
    put("id", id)
    put("componentId", "ha-cards/remote-text")
    putJsonObject("properties") {
      putJsonObject("text") {
        put("type", "state")
        put("variable", variable)
      }
    }
    putJsonObject("slots") {}
  }
  val door = text("door", "cover.s0.is_on")
  val sky = text("sky", "HA:sun.sun.elevation")
  val newRoot =
    JsonObject(
      root +
        ("slots" to
          JsonObject(
            slots +
              (slot to
                JsonArray(children.jsonArray + JsonPrimitive("door") + JsonPrimitive("sky"))),
          )),
    )
  val state = seed.getValue("stateVariables").jsonObject
  val sun =
    if ("HA:sun.sun.elevation" in state) state
    else
      JsonObject(
        state +
          ("HA:sun.sun.elevation" to
            buildJsonObject {
              put("type", "value")
              put("valueType", "float")
              put("initialValue", 30.0)
            }),
      )
  return JsonObject(
    seed +
      mapOf(
        "nodes" to JsonObject(nodes + (rootId to newRoot) + ("door" to door) + ("sky" to sky)),
        "stateVariables" to sun,
      ),
  )
}
