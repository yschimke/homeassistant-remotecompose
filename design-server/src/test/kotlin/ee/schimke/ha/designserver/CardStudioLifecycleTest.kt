package ee.schimke.ha.designserver

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.design.CardStudioClient
import ee.schimke.ha.client.design.CardStudioException
import ee.schimke.ha.client.design.DesignPublisher
import ee.schimke.ha.design.Sha256
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.options
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receiveStream
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.*

val CardStudioLifecycleTest by testSuite {
  test("expired contract recovery works across the real client and server") {
    testApplication {
      val dir = library()
      var now = 0L
      val seeds = CardStudioDrafts { now }
      val http = createClient { followRedirects = false }
      val config = UiBuilderConfig("https://builder.test", "https://builder.test", "operator")
      val relay = AgentRelay(AgentDesignSessions { now }, DashboardAgentSessions { now }, { now })
      application {
        routing {
          cardStudioRoutes(
            LibraryHolder(dir),
            UiBuilderIntegration(config, UiBuilderClient(config, http)),
            null,
            seeds = seeds,
            relay = relay,
            upstream = "https://upstream.example",
          )
          agentRelayRoutes(relay)
        }
      }
      val studio = CardStudioClient("https://localhost", http.engine)
      try {
        assertEquals("https://upstream.example", studio.upstreamServer())
        val original = studio.seed(card, snapshot("21"))
        val edited = JsonObject(original + ("title" to JsonPrimitive("My layout")))
        val owner = studio.startAgentSession(original, "Make a new layout")
        val agent = agentJoins(owner)
        val submitted =
          client.post("/api/studio/agent-session") {
            header(HttpHeaders.Authorization, "Bearer $agent")
            setBody(
              buildJsonObject {
                put("revision", 0)
                put("document", edited)
              }
                .toString(),
            )
          }
        assertEquals(HttpStatusCode.OK, submitted.status)
        now = 600_000
        val (received, revision) = studio.agentSessionDraft(owner)
        assertEquals(1L, revision)
        val opened = studio.openDraft(received, card, snapshot("22"))
        assertNotEquals(original["id"], opened.document["id"])
        assertEquals(edited["nodes"], opened.document["nodes"])
        assertEquals("My layout", opened.document["title"]!!.jsonPrimitive.content)
        assertTrue(opened.document["stateVariables"].toString().contains("22"))
        assertFalse(opened.document.toString().contains("private_temp"))
        assertEquals(HttpStatusCode.OK, client.get(opened.url).status)
      } finally {
        studio.close()
        dir.deleteRecursively()
      }
    }
  }

  test("concurrent browser posts create only one design") {
    testApplication {
      val dir = library()
      val entered = CompletableDeferred<Unit>()
      val release = CompletableDeferred<Unit>()
      val creates = AtomicInteger()
      externalServices {
        hosts("https://builder.test") {
          routing {
            studioCatalogFixture()
            put("/api/ui-builder/v1/designs/{id}") {
              creates.incrementAndGet()
              entered.complete(Unit)
              release.await()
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
      val studio = CardStudioClient("https://localhost", http.engine)
      val browser = createClient { followRedirects = false }
      try {
        val link = studio.handoff(studio.seed(card, snapshot("21")))
        coroutineScope {
          val first = async {
            browser.post(link) { header(HttpHeaders.Cookie, "design-server-edit=operator") }
          }
          try {
            entered.await()
            assertEquals(
              HttpStatusCode.Conflict,
              browser
                .post(link) { header(HttpHeaders.Cookie, "design-server-edit=operator") }
                .status,
            )
            assertEquals(1, creates.get())
          } finally {
            release.complete(Unit)
          }
          assertEquals(HttpStatusCode.Found, first.await().status)
        }
        assertEquals(
          HttpStatusCode.Gone,
          browser.post(link) { header(HttpHeaders.Cookie, "design-server-edit=operator") }.status,
        )
        assertEquals(1, creates.get())
      } finally {
        release.complete(Unit)
        studio.close()
        dir.deleteRecursively()
      }
    }
  }

  test("failed builder create can retry the same handoff") {
    testApplication {
      val dir = library()
      val creates = AtomicInteger()
      externalServices {
        hosts("https://builder.test") {
          routing {
            studioCatalogFixture(failFirstLookup = true)
            put("/api/ui-builder/v1/designs/{id}") {
              val status =
                if (creates.incrementAndGet() == 1) HttpStatusCode.ServiceUnavailable
                else HttpStatusCode.Created
              call.respondText("operator-private-preview", status = status)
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
      val studio = CardStudioClient("https://localhost", http.engine)
      val browser = createClient { followRedirects = false }
      try {
        val link = studio.handoff(studio.seed(card, snapshot("21")))
        val failed =
          browser.post(link) { header(HttpHeaders.Cookie, "design-server-edit=operator") }
        assertEquals(HttpStatusCode.BadGateway, failed.status)
        assertFalse(failed.bodyAsText().contains("operator-private-preview"))
        assertFalse(failed.bodyAsText().contains("private catalog error"))
        assertTrue(failed.bodyAsText().contains("catalog"))
        assertTrue(failed.bodyAsText().contains("Try again"))
        assertEquals(0, creates.get())
        assertEquals(
          HttpStatusCode.BadGateway,
          browser.post(link) { header(HttpHeaders.Cookie, "design-server-edit=operator") }.status,
        )
        assertEquals(1, creates.get())
        assertEquals(HttpStatusCode.OK, browser.get(link).status)
        assertEquals(
          HttpStatusCode.Found,
          browser.post(link) { header(HttpHeaders.Cookie, "design-server-edit=operator") }.status,
        )
        assertEquals(2, creates.get())
      } finally {
        studio.close()
        dir.deleteRecursively()
      }
    }
  }

  test("the app opens a draft with its device token and no web sign in") {
    testApplication {
      val dir = library()
      val shared = mutableListOf<String>()
      val uploaded = mutableMapOf<String, ByteArray>()
      var storeUploads = true
      externalServices {
        hosts("https://builder.test") {
          routing {
            studioCatalogFixture()
            put("/api/ui-builder/v1/designs/{id}") {
              call.respondText("created", status = HttpStatusCode.Created)
            }
            put("/api/ui-builder/v1/designs/{id}/assets/{key}") {
              val bytes = call.receiveStream().readBytes()
              if (storeUploads) uploaded[call.parameters["key"]!!] = bytes
              call.respondText("stored")
            }
            get("/api/ui-builder/v1/designs/{id}/assets/{key}") {
              val bytes = uploaded[call.parameters["key"]]
              if (bytes == null) call.respondText("missing", status = HttpStatusCode.NotFound)
              else call.respondBytes(bytes)
            }
            post("/ui-builder/{id}/access") {
              shared += call.receiveText()
              call.response.header(HttpHeaders.Location, "/ui-builder/x/access")
              call.respondText("", status = HttpStatusCode.SeeOther)
            }
          }
        }
      }
      val http = createClient { followRedirects = false }
      val config = UiBuilderConfig("https://builder.test", "https://builder.test", "operator")
      val github =
        GithubAuth(
          clientId = "id",
          clientSecret = "secret",
          publicUrl = "https://ha.example",
          sessionSecret = "session-secret",
          http = http,
        )
      val storeDir = Files.createTempDirectory("studio-open").toFile()
      val store = UserDesignStore(storeDir)
      application {
        designServer(
          LibraryHolder(dir),
          UiBuilderIntegration(config, UiBuilderClient(config, http)),
          github,
          userDesigns = store,
        )
      }
      val studio = CardStudioClient("https://localhost", http.engine)
      try {
        val seed = studio.seed(card, snapshot("21"))
        val refused =
          assertFailsWith<CardStudioException> {
            studio.openAsUser("not-a-token", seed, card, snapshot("21"))
          }
        assertEquals(401, refused.status)
        val opened = studio.openAsUser(github.deviceToken("octocat"), seed, card, snapshot("21"))
        assertTrue(opened.url.startsWith("https://builder.test/ui-builder/card-"))
        assertFalse(opened.url.contains("token="))
        assertTrue(shared.single().contains("github%3Aoctocat"))
        assertEquals(opened.handoff, store.made("octocat").single().handoff)
        val encodedPng =
          "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/a9sAAAAASUVORK5CYII="
        val png = Base64.getDecoder().decode(encodedPng)
        val digest = "sha256:${Sha256.hex(png)}"
        val binding =
          Json.parseToJsonElement(
            """{"mediaType":"image/png","contentDigest":"$digest","source":{"type":"uploaded","storageKey":"$digest"}}""",
          )
        val rootId = seed.getValue("roots").jsonArray.single().jsonPrimitive.content
        val nodes = seed.getValue("nodes").jsonObject
        val root = nodes.getValue(rootId).jsonObject
        val slots = root.getValue("slots").jsonObject
        val slotName = slots.keys.first()
        val rootWithImage =
          JsonObject(
            root +
              ("slots" to
                JsonObject(
                  slots +
                    (slotName to
                      JsonArray(
                        slots.getValue(slotName).jsonArray + JsonPrimitive("garage-image"),
                      )),
                )),
          )
        val imageNode =
          Json.parseToJsonElement(
            """{"id":"garage-image","componentId":"asset/image","properties":{"assetKey":{"type":"string","value":"door"}},"modifiers":[{"type":"alpha","alpha":{"type":"expr","op":"smoothstep","args":[{"type":"float","value":-6},{"type":"float","value":6},{"type":"state","variable":"HA:sun.sun.elevation"}]}}],"slots":{}}""",
          )
        val sun = seed.getValue("stateVariables").jsonObject.getValue("HA:sun.sun.elevation")
        val withImage =
          JsonObject(
            seed +
              ("assets" to JsonObject(mapOf("door" to binding))) +
              ("nodes" to
                JsonObject(nodes + (rootId to rootWithImage) + ("garage-image" to imageNode))) +
              ("stateVariables" to
                JsonObject(
                  seed.getValue("stateVariables").jsonObject + ("HA:sun.sun.elevation" to sun),
                )),
          )
        ee.schimke.ha.client.design.validateCardDraft(seed, withImage)
        val owner = studio.startAgentSession(seed, "Use the garage image")
        val agent = agentJoins(owner)
        val attached =
          client.post("/api/studio/agent-mcp") {
            header(HttpHeaders.Authorization, "Bearer $agent")
            setBody(
              """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"put_card_asset","arguments":{"key":"door","imageBase64":"$encodedPng"}}}""",
            )
          }
        assertEquals(HttpStatusCode.OK, attached.status)
        val submitted =
          client.post("/api/studio/agent-session") {
            header(HttpHeaders.Authorization, "Bearer $agent")
            setBody(
              buildJsonObject {
                put("revision", 0)
                put("document", withImage)
              }
                .toString(),
            )
          }
        assertEquals(HttpStatusCode.OK, submitted.status, submitted.bodyAsText())
        val (received, revision) = studio.agentSessionDraft(owner)
        assertEquals(1L, revision)
        assertEquals(withImage, received)
        val transferred = studio.agentSessionAsset(owner, "door", Sha256.hex(png))
        assertContentEquals(png, transferred)
        assertFailsWith<IllegalArgumentException> {
          studio.agentSessionAsset(owner, "door", "0".repeat(64))
        }
        // Before Use it, the app plays the draft built exactly as Use it would publish it.
        val key =
          assertNotNull(
            ee.schimke.ha.rc.CardDesignTemplates.selectedDesignKeyFor(
              card,
              snapshot("21"),
              ee.schimke.ha.rc.components.ThemeStyle.entries.first(),
              dark = false,
            ),
          )
        val preview = studio.agentSessionPreview(owner, key, revision)
        // Only the draft the app loaded: a stale revision is refused rather than shown.
        assertEquals(
          409,
          assertFailsWith<CardStudioException> { studio.agentSessionPreview(owner, key, 0) }.status,
        )
        val names =
          ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec.decode(
              preview,
              ee.schimke.composeai.rcplayer.protocol.RcWireLimits(),
            )
            .operations
            .filterIsInstance<ee.schimke.composeai.rcplayer.protocol.RcNamedVariable>()
            .map { it.name }
        assertTrue(names.any { it.endsWith("sun.sun.elevation") }, "the draft's live value: $names")
        val imageDraft =
          studio.openAsUser(
            github.deviceToken("octocat"),
            withImage,
            card,
            snapshot("21"),
            mapOf("door" to transferred),
          )
        assertTrue(imageDraft.url.startsWith("https://builder.test/ui-builder/card-"))
        assertContentEquals(png, uploaded["door"])
        val refusedImage =
          assertFailsWith<CardStudioException> {
            studio.openAsUser(
              github.deviceToken("octocat"),
              withImage,
              card,
              snapshot("21"),
              mapOf("door" to byteArrayOf(1)),
            )
          }
        assertEquals(400, refusedImage.status)
        uploaded.clear()
        storeUploads = false
        val missingImage =
          assertFailsWith<CardStudioException> {
            studio.openAsUser(
              github.deviceToken("octocat"),
              withImage,
              card,
              snapshot("21"),
              mapOf("door" to png),
            )
          }
        assertEquals(502, missingImage.status)
      } finally {
        studio.close()
        dir.deleteRecursively()
        storeDir.deleteRecursively()
      }
    }
  }

  test("a builder without the catalog says so before sign in") {
    testApplication {
      val dir = library()
      externalServices {
        hosts("https://builder.test") {
          routing {
            post("/api/ui-builder/v1/requests") {
              call.respondText("""{"response":{"type":"catalogs","catalogs":[]}}""")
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
      val studio = CardStudioClient("https://localhost", http.engine)
      try {
        val link = studio.handoff(studio.seed(card, snapshot("21")))
        val page = createClient { followRedirects = false }.get(link)
        assertEquals(HttpStatusCode.OK, page.status)
        val body = page.bodyAsText()
        assertTrue(body.contains("isn't serving the <code>ha-cards</code> catalog"))
        assertFalse(body.contains("<form"))
      } finally {
        studio.close()
        dir.deleteRecursively()
      }
    }
  }

  test("malformed cards are rejected") {
    testApplication {
      val dir = library()
      val http = createClient { followRedirects = false }
      val config = UiBuilderConfig("https://builder.test", "https://builder.test", "operator")
      application {
        designServer(
          LibraryHolder(dir),
          UiBuilderIntegration(config, UiBuilderClient(config, http)),
        )
      }
      try {
        for (body in
          listOf(
            "not-json",
            "{}",
            "[]",
            "{\"type\":\"tile\",\"entity\":[]}",
            " ".repeat(128_001),
          )) {
          assertEquals(
            HttpStatusCode.BadRequest,
            client.post("/api/studio/seed") { setBody(body) }.status,
          )
        }
      } finally {
        http.close()
        dir.deleteRecursively()
      }
    }
  }

  test("missing builder returns service unavailable before creating previews") {
    testApplication {
      val dir = library()
      application { designServer(LibraryHolder(dir)) }
      try {
        assertEquals(
          HttpStatusCode.ServiceUnavailable,
          client.post("/api/studio/seed") { setBody("{}") }.status,
        )
        assertEquals(
          HttpStatusCode.ServiceUnavailable,
          client.post("/api/studio/handoffs") { setBody("{}") }.status,
        )
      } finally {
        dir.deleteRecursively()
      }
    }
  }

  test("cross origin wasm can preflight and create a studio handoff") {
    testApplication {
      val dir = library()
      val http = createClient { followRedirects = false }
      val config = UiBuilderConfig("https://builder.test", "https://builder.test", "operator")
      application {
        designServer(
          LibraryHolder(dir),
          UiBuilderIntegration(config, UiBuilderClient(config, http)),
        )
      }
      val origin = "https://yschimke.github.io"
      try {
        for (path in listOf("/api/studio/seed", "/api/studio/handoffs")) {
          val preflight =
            client.options(path) {
              header(HttpHeaders.Origin, origin)
              header(HttpHeaders.AccessControlRequestMethod, "POST")
              header(HttpHeaders.AccessControlRequestHeaders, "content-type")
            }
          assertEquals(HttpStatusCode.NoContent, preflight.status)
          assertEquals("*", preflight.headers[HttpHeaders.AccessControlAllowOrigin])
          assertTrue(preflight.headers[HttpHeaders.AccessControlAllowMethods]!!.contains("POST"))
          assertEquals("Content-Type", preflight.headers[HttpHeaders.AccessControlAllowHeaders])
          assertNull(preflight.headers[HttpHeaders.AccessControlAllowCredentials])
        }
        val seed =
          client.post("/api/studio/seed") {
            header(HttpHeaders.Origin, origin)
            header(HttpHeaders.ContentType, "application/json")
            setBody("""{"type":"entities","entities":["sensor.temp"]}""")
          }
        assertEquals(HttpStatusCode.OK, seed.status)
        assertEquals("*", seed.headers[HttpHeaders.AccessControlAllowOrigin])
        val handoff =
          client.post("/api/studio/handoffs") {
            header(HttpHeaders.Origin, origin)
            header(HttpHeaders.ContentType, "application/json")
            setBody(seed.bodyAsText())
          }
        assertEquals(HttpStatusCode.OK, handoff.status)
        assertEquals("*", handoff.headers[HttpHeaders.AccessControlAllowOrigin])
        val path =
          Json.parseToJsonElement(handoff.bodyAsText()).jsonObject["path"]!!.jsonPrimitive.content
        assertNull(
          client
            .options(path) { header(HttpHeaders.Origin, origin) }
            .headers[HttpHeaders.AccessControlAllowOrigin],
        )
        assertNull(
          client
            .get(path) { header(HttpHeaders.Origin, origin) }
            .headers[HttpHeaders.AccessControlAllowOrigin],
        )
        assertNull(
          client
            .post(path) { header(HttpHeaders.Origin, origin) }
            .headers[HttpHeaders.AccessControlAllowOrigin],
        )
        val rejected =
          client.post("/api/studio/handoffs") {
            header(HttpHeaders.Origin, origin)
            setBody("not JSON")
          }
        assertEquals(HttpStatusCode.BadRequest, rejected.status)
        assertEquals("*", rejected.headers[HttpHeaders.AccessControlAllowOrigin])
      } finally {
        http.close()
        dir.deleteRecursively()
      }
    }
  }

  test("claims are released for retry and expiration still applies") {
    var now = 0L
    val drafts = CardStudioDrafts { now }
    val document = buildJsonObject { put("title", "Kitchen") }
    val token = drafts.put(document)
    assertEquals(CardStudioDrafts.Claim.Ready(document), drafts.claim(token))
    assertEquals(CardStudioDrafts.Claim.Busy, drafts.claim(token))
    drafts.release(token)
    assertEquals(CardStudioDrafts.Claim.Ready(document), drafts.claim(token))
    now = 600_000
    assertEquals(CardStudioDrafts.Claim.Missing, drafts.claim(token))
    drafts.release(token)
    assertNull(drafts.get(token))
  }
}

/** An agent joins as a real one does: with the code the person's app shows. */
private suspend fun io.ktor.server.testing.ApplicationTestBuilder.agentJoins(
  owner: String,
): String {
  val state =
    client.get("/api/agent/session") { header(HttpHeaders.Authorization, "Bearer $owner") }
  val code =
    Json.parseToJsonElement(state.bodyAsText())
      .jsonObject
      .getValue("joinCode")
      .jsonPrimitive
      .content
  val joined =
    client.post("/api/agent/join") { setBody(buildJsonObject { put("code", code) }.toString()) }
  assertEquals(HttpStatusCode.OK, joined.status)
  return Json.parseToJsonElement(joined.bodyAsText())
    .jsonObject
    .getValue("session")
    .jsonPrimitive
    .content
}

private val card =
  CardConfig(
    "entities",
    Json.parseToJsonElement(
        """{"type":"entities","title":"Kitchen","entities":["sensor.private_temp"]}""",
      )
      .jsonObject,
  )

private fun snapshot(value: String) =
  HaSnapshot(states = mapOf("sensor.private_temp" to EntityState("sensor.private_temp", value)))

private fun library(): File {
  val dir = Files.createTempDirectory("studio-lifecycle").toFile()
  DesignPublisher.publish(emptyList(), serial = 1, nowEpochMs = 1_000).files.forEach { (path, bytes)
    ->
    File(dir, path).also { it.parentFile.mkdirs() }.writeBytes(bytes)
  }
  return dir
}
