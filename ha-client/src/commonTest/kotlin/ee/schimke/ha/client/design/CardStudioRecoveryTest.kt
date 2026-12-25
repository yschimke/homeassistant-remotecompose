package ee.schimke.ha.client.design

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlin.test.*
import kotlinx.serialization.json.*

val CardStudioRecoveryTest by testSuite {
  test("refreshing preserves added shared bindings while updating the card values") {
    val sun =
      Json.parseToJsonElement(
        """{"type":"value","valueType":"float","nullable":false,"initialValue":45,"persistence":"design"}""",
      )
    val state = document.getValue("stateVariables").jsonObject
    val changed =
      JsonObject(
        document + ("stateVariables" to JsonObject(state + ("HA:sun.sun.elevation" to sun))),
      )
    val result = refreshCardDraft(changed, fresh)
    assertEquals(sun, result.getValue("stateVariables").jsonObject["HA:sun.sun.elevation"])
    assertEquals(
      fresh.getValue("stateVariables").jsonObject["sensor.s0.state"],
      result.getValue("stateVariables").jsonObject["sensor.s0.state"],
    )
  }

  test("expired draft automatically refreshes current values and keeps edits") {
    val paths = mutableListOf<String>()
    val engine = MockEngine { request ->
      paths += request.url.encodedPath
      when (paths.size) {
        1 -> respond("expired private document", HttpStatusCode.Gone)
        2 -> {
          val sent = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
          assertEquals(
            "22",
            sent["states"]!!.jsonObject["sensor.s0"]!!.jsonObject["state"]!!.jsonPrimitive.content,
          )
          respond(fresh.toString())
        }
        else -> {
          val sent = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
          assertEquals("card-new", sent["id"]!!.jsonPrimitive.content)
          assertEquals("My edited design", sent["title"]!!.jsonPrimitive.content)
          assertEquals(fresh["stateVariables"], sent["stateVariables"])
          respond(buildJsonObject { put("path", link) }.toString())
        }
      }
    }
    val studio = CardStudioClient("https://designs.test/designs/v1", engine)
    try {
      val opened = studio.openDraft(edited, card, snapshot)
      assertEquals("https://designs.test$link", opened.url)
      assertEquals(edited["nodes"], opened.document["nodes"])
      assertEquals(
        listOf("/api/studio/handoffs", "/api/studio/seed", "/api/studio/handoffs"),
        paths,
      )
    } finally {
      studio.close()
    }
  }

  test("repeated expiry stops after one refresh") {
    var calls = 0
    val studio =
      CardStudioClient(
        "https://designs.test",
        MockEngine {
          calls++
          if (it.url.encodedPath.endsWith("seed")) respond(fresh.toString())
          else respond("expired", HttpStatusCode.Gone)
        },
      )
    try {
      assertEquals(
        410,
        assertFailsWith<CardStudioException> { studio.openDraft(edited, card, snapshot) }.status,
      )
      assertEquals(3, calls)
    } finally {
      studio.close()
    }
  }

  testSuite("server errors are actionable without leaking bodies or retrying") {
    for (status in
      listOf(
        HttpStatusCode.NotFound,
        HttpStatusCode.TooManyRequests,
        HttpStatusCode.ServiceUnavailable,
        HttpStatusCode.Forbidden,
      )) {
      test("$status") {
        var calls = 0
        val studio =
          CardStudioClient(
            "https://designs.test",
            MockEngine {
              calls++
              respond("private data and operator token", status)
            },
          )
        try {
          val failure =
            assertFailsWith<CardStudioException> { studio.openDraft(edited, card, snapshot) }
          assertEquals(status.value, failure.status)
          assertFalse(failure.message.orEmpty().contains("private"))
          assertFalse(failure.message.orEmpty().contains("operator"))
          assertEquals(1, calls)
        } finally {
          studio.close()
        }
      }
    }
  }

  test("refresh rejects changed catalog or binding type instead of dropping edits") {
    val changedType =
      Json.parseToJsonElement(
          fresh.toString().replace("\"valueType\":\"string\"", "\"valueType\":\"bool\""),
        )
        .jsonObject
    assertFailsWith<IllegalArgumentException> { refreshCardDraft(edited, changedType) }
    val changedCatalog =
      JsonObject(fresh + ("catalogPin" to buildJsonObject { put("systemId", "other") }))
    assertFailsWith<IllegalArgumentException> { refreshCardDraft(edited, changedCatalog) }
  }

  testSuite("handoff cannot redirect the app to another origin or carry credentials") {
    for (path in
      listOf("https://evil.test/", "//evil.test/", "$link?token=private", "$link/../edit")) {
      test(path) {
        val studio =
          CardStudioClient(
            "https://designs.test",
            MockEngine { respond(buildJsonObject { put("path", path) }.toString()) },
          )
        try {
          assertFailsWith<IllegalArgumentException> { studio.handoff(document) }
        } finally {
          studio.close()
        }
      }
    }
  }
}

private val document =
  Json.parseToJsonElement(
      """{
    "schema":"compose-ui-builder-document/v1-candidate","id":"card-old","title":"Original",
    "catalogPin":{"systemId":"ha-cards"},"stateVariables":{"sensor.s0.state":{"type":"text","valueType":"string","initialValue":"21 °C"}},
    "roots":["root"],"nodes":{
      "root":{"id":"root","componentId":"ha-cards/dashboard-card","properties":{},"slots":{"content":["text"]}},
      "text":{"id":"text","componentId":"ha-cards/remote-text","properties":{"text":{"type":"state","variable":"sensor.s0.state"}},"slots":{}}
    }}""",
    )
    .jsonObject

private val edited = JsonObject(document + ("title" to JsonPrimitive("My edited design")))

private val fresh =
  Json.parseToJsonElement(
      document.toString().replace("card-old", "card-new").replace("21 °C", "22 °C"),
    )
    .jsonObject

private val card =
  CardConfig(
    "gauge",
    buildJsonObject {
      put("type", "gauge")
      put("entity", "sensor.temperature")
    },
  )

private val snapshot =
  HaSnapshot(states = mapOf("sensor.temperature" to EntityState("sensor.temperature", "22")))

private val link = "/studio/" + "a".repeat(32)
