package ee.schimke.ha.client.design

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.REMOTE_COMPOSE_CARD_TYPE
import kotlin.test.*
import kotlinx.serialization.json.*

val CardStudioTest by testSuite {
  test("preview includes only selected entities and presentation attributes") {
    val card =
      CardConfig(
        "gauge",
        Json.parseToJsonElement(
            """{"type":"gauge","entity":"sensor.private_id","max":100,"image":"https://camera.test/?token=private","access_token":"secret"}""",
          )
          .jsonObject,
      )
    val states =
      HaSnapshot(
        states =
          mapOf(
            "sensor.private_id" to
              EntityState(
                "sensor.private_id",
                "21",
                buildJsonObject {
                  put("friendly_name", "Kitchen")
                  put("unit_of_measurement", "°C")
                  put("entity_picture", "https://camera.test/?token=private")
                  put("access_token", "secret")
                },
              ),
            "person.owner" to EntityState("person.owner", "home"),
          ),
      )
    val preview = cardPreviewData(card, states)
    assertEquals("sensor.s0", preview["card"]!!.jsonObject["entity"]!!.jsonPrimitive.content)
    assertEquals(setOf("sensor.s0"), preview["states"]!!.jsonObject.keys)
    assertTrue(preview.toString().contains("Kitchen"))
    for (private in listOf("private_id", "person.owner", "camera.test", "secret")) assertFalse(
      preview.toString().contains(private),
    )
  }

  test("a remote compose card previews as the card it wraps") {
    // The Security dashboard's Garage tile: a design named on a Remote Compose card around a
    // cover tile. Its design binds the cover as `cover.s0`, as every host draws it.
    val card =
      CardConfig(
        REMOTE_COMPOSE_CARD_TYPE,
        Json.parseToJsonElement(
            """{"type":"$REMOTE_COMPOSE_CARD_TYPE","design_id":"user:garage-door-private",
              "card_style":"braun","device_id":"private-device",
              "card":{"type":"tile","entity":"cover.private_garage","name":"Garage"}}""",
          )
          .jsonObject,
      )
    val states =
      HaSnapshot(
        states =
          mapOf(
            "cover.private_garage" to
              EntityState(
                "cover.private_garage",
                "closed",
                buildJsonObject {
                  put("friendly_name", "Garage door")
                  put("device_class", "garage")
                },
              ),
            "sun.sun" to EntityState("sun.sun", "above_horizon"),
          ),
      )
    assertEquals("tile", studioCard(card).type)
    val preview = cardPreviewData(card, states)
    val previewCard = preview["card"]!!.jsonObject
    assertEquals("tile", previewCard["type"]!!.jsonPrimitive.content)
    assertEquals("cover.s0", previewCard["entity"]!!.jsonPrimitive.content)
    assertEquals("Garage", previewCard["name"]!!.jsonPrimitive.content)
    val cover = preview["states"]!!.jsonObject["cover.s0"]!!.jsonObject
    assertEquals("closed", cover["state"]!!.jsonPrimitive.content)
    assertEquals(setOf("cover.s0"), preview["states"]!!.jsonObject.keys)
    for (private in
      listOf("private_garage", "garage-door-private", "private-device", "braun")) assertFalse(
      preview.toString().contains(private),
      private,
    )
  }

  test("a card that wraps nothing previews as itself") {
    val tile =
      CardConfig(
        "tile",
        Json.parseToJsonElement("""{"type":"tile","entity":"cover.garage"}""").jsonObject,
      )
    assertSame(tile, studioCard(tile))
    val empty =
      CardConfig(
        REMOTE_COMPOSE_CARD_TYPE,
        Json.parseToJsonElement("""{"type":"$REMOTE_COMPOSE_CARD_TYPE"}""").jsonObject,
      )
    assertSame(empty, studioCard(empty))
  }

  test("draft gate rejects contract changes unknown bindings and cycles") {
    assertFailsWith<IllegalArgumentException> {
      validateCardDraft(
        document,
        JsonObject(document + ("catalogPin" to buildJsonObject { put("systemId", "other") })),
      )
    }
    val unknown =
      Json.parseToJsonElement(
          document
            .toString()
            .replace("\"variable\":\"sensor.s0.state\"", "\"variable\":\"person.owner\""),
        )
        .jsonObject
    assertFailsWith<IllegalArgumentException> { validateCardDraft(document, unknown) }
    val cycle =
      Json.parseToJsonElement(
          document.toString().replace("\"content\":[\"text\"]", "\"content\":[\"root\"]"),
        )
        .jsonObject
    assertFailsWith<IllegalArgumentException> { validateCardDraft(document, cycle) }
  }

  test("draft gate rejects replacing live values with frozen preview text") {
    val frozen =
      Json.parseToJsonElement(
          document
            .toString()
            .replace(
              "\"type\":\"state\",\"variable\":\"sensor.s0.state\"",
              "\"type\":\"string\",\"value\":\"21 °C\"",
            ),
        )
        .jsonObject
    assertFailsWith<IllegalArgumentException> { validateCardDraft(document, frozen) }
  }

  test("draft can use an existing card binding not read by the seed layout") {
    val state = document.getValue("stateVariables").jsonObject
    val bindings = JsonObject(state + ("sensor.s0.is_on" to state.getValue("sensor.s0.state")))
    val extended = JsonObject(document + ("stateVariables" to bindings))
    val redesigned =
      Json.parseToJsonElement(
          extended
            .toString()
            .replace("\"variable\":\"sensor.s0.state\"", "\"variable\":\"sensor.s0.is_on\""),
        )
        .jsonObject
    validateCardDraft(extended, redesigned)
  }

  test("draft can add only known shared values with their declared types") {
    val original = document.getValue("stateVariables").jsonObject
    val sun =
      Json.parseToJsonElement(
        """{"type":"value","valueType":"float","nullable":false,"initialValue":45,"persistence":"design"}""",
      )
    fun with(name: String, value: JsonElement) =
      JsonObject(document + ("stateVariables" to JsonObject(original + (name to value))))
    validateCardDraft(document, with("HA:sun.sun.elevation", sun))
    assertFailsWith<IllegalArgumentException> {
      validateCardDraft(document, with("HA:person.private.state", sun))
    }
    assertFailsWith<IllegalArgumentException> {
      validateCardDraft(
        document,
        with(
          "HA:sun.sun.elevation",
          JsonObject(sun.jsonObject + ("valueType" to JsonPrimitive("bool"))),
        ),
      )
    }
  }

  test("an image node requires an uploaded digest and cannot introduce actions") {
    val digest = "sha256:" + "a".repeat(64)
    val binding =
      Json.parseToJsonElement(
        """{"mediaType":"image/png","contentDigest":"$digest","source":{"type":"uploaded","storageKey":"$digest"}}""",
      )
    val nodes = document.getValue("nodes").jsonObject
    val root = nodes.getValue("root").jsonObject
    val image =
      Json.parseToJsonElement(
          """{"id":"image","componentId":"asset/image","properties":{"assetKey":{"type":"string","value":"door"}},"slots":{}}""",
        )
        .jsonObject
    val changed =
      JsonObject(
        document +
          ("assets" to JsonObject(mapOf("door" to binding))) +
          ("nodes" to
            JsonObject(
              nodes +
                ("root" to
                  JsonObject(
                    root + ("slots" to Json.parseToJsonElement("""{"content":["text","image"]}""")),
                  )) +
                ("image" to image),
            )),
      )
    validateCardDraft(document, changed)
    assertFailsWith<IllegalArgumentException> {
      validateCardDraft(document, JsonObject(changed - "assets"))
    }
    val unsafe =
      JsonObject(
        changed +
          ("nodes" to
            JsonObject(
              changed.getValue("nodes").jsonObject +
                ("image" to
                  JsonObject(
                    image +
                      ("eventBindings" to
                        Json.parseToJsonElement("""{"click":{"type":"callService"}}""")),
                  )),
            )),
      )
    assertFailsWith<IllegalArgumentException> { validateCardDraft(document, unsafe) }
  }

  test("draft may stop reading an unneeded value but must keep a live card binding") {
    val state = document.getValue("stateVariables").jsonObject
    val nodes = document.getValue("nodes").jsonObject
    val root = nodes.getValue("root").jsonObject
    val original =
      JsonObject(
        document +
          ("stateVariables" to
            JsonObject(state + ("sensor.s0.name" to state.getValue("sensor.s0.state")))) +
          ("nodes" to
            JsonObject(
              nodes +
                ("root" to
                  JsonObject(
                    root + ("slots" to Json.parseToJsonElement("""{"content":["text","name"]}""")),
                  )) +
                ("name" to
                  Json.parseToJsonElement(
                    """{"id":"name","componentId":"ha-cards/remote-text","properties":{"text":{"type":"state","variable":"sensor.s0.name"}},"slots":{}}""",
                  )),
            )),
      )
    val simplified =
      JsonObject(document + ("stateVariables" to original.getValue("stateVariables")))
    validateCardDraft(original, simplified)
  }

  test("server settings accept library url and reject credentials or insecure urls") {
    assertEquals("https://designs.test", studioServerUrl("https://designs.test/designs/v1/"))
    for (url in
      listOf(
        "http://designs.test",
        "https://key@designs.test",
        "https://designs.test/?token=key",
        "https://designs.test/#key",
      )) assertFailsWith<IllegalArgumentException> { studioServerUrl(url) }
  }
}

private val document =
  Json.parseToJsonElement(
      """{
    "schema":"compose-ui-builder-document/v1-candidate","id":"card-test",
    "catalogPin":{"systemId":"ha-cards"},"stateVariables":{"sensor.s0.state":{"type":"text","initialValue":"21 °C"}},
    "roots":["root"],"nodes":{
      "root":{"id":"root","componentId":"ha-cards/dashboard-card","properties":{},"slots":{"content":["text"]}},
      "text":{"id":"text","componentId":"ha-cards/remote-text","properties":{"text":{"type":"state","variable":"sensor.s0.state"}},"slots":{}}
    }}""",
    )
    .jsonObject
