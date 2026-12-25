package ee.schimke.ha.designserver

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.design.Sha256
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

val AgentAssetSourcesTest by
  testSuite(testConfig = TestConfig.testScope(isEnabled = false)) {
    test("only https on allowlisted hosts without credentials or ports") {
      val sources = AgentAssetSources()
      listOf(
          "https://preview.coo.ee/api/ui-builder/v1/designs/d/assets/a",
          "https://UI.coo.ee/x.png",
          "https://ha.coo.ee:443/x.png",
        )
        .forEach { assertNotNull(sources.allowedUri(it), it) }
      listOf(
          "http://preview.coo.ee/x.png",
          "https://preview.coo.ee:8080/x.png",
          "https://user:pw@preview.coo.ee/x.png",
          "https://preview.coo.ee.evil.test/x.png",
          "https://evil.test/x.png",
          "https://127.0.0.1/x.png",
          "https://[::1]/x.png",
          "file:///etc/passwd",
          "ftp://preview.coo.ee/x",
          "//preview.coo.ee/x",
          "not a url",
        )
        .forEach { assertNull(sources.allowedUri(it), it) }
    }

    test("an encoded path is kept as given") {
      val sources = AgentAssetSources()
      assertEquals(
        "https://preview.coo.ee/pictures/front%20door.png?v=1",
        sources.allowedUri("https://preview.coo.ee/pictures/front%20door.png?v=1#top").toString(),
      )
      assertEquals(
        "https://ui.coo.ee/a%2Fb.png",
        sources.allowedUri("https://ui.coo.ee:443/a%2Fb.png").toString(),
      )
    }

    test("urls are fetched only from the allowlist and kept only when their digest matches") {
      val seen = mutableListOf<String>()
      val sources = AgentAssetSources(http = fetcher(seen))
      val ok = sources.fromUrl("https://preview.coo.ee/pic.png", digest)
      assertContentEquals(png, assertIs<AgentAssetSources.Fetched.Bytes>(ok).bytes)
      assertIs<AgentAssetSources.Fetched.Refused>(
        sources.fromUrl("https://preview.coo.ee/pic.png", "0".repeat(64)),
      )
      // A redirect is never followed: not to an internal address, not anywhere.
      assertIs<AgentAssetSources.Fetched.Refused>(
        sources.fromUrl("https://preview.coo.ee/moved", digest),
      )
      assertIs<AgentAssetSources.Fetched.Refused>(
        sources.fromUrl("https://preview.coo.ee/missing", digest),
      )
      val before = seen.size
      assertIs<AgentAssetSources.Fetched.Refused>(
        sources.fromUrl("https://evil.test/pic.png", digest),
      )
      assertIs<AgentAssetSources.Fetched.Refused>(
        sources.fromUrl("http://preview.coo.ee/pic.png", digest),
      )
      assertEquals(before, seen.size, "a refused URL is never requested")
      assertTrue(seen.none { "169.254" in it })
    }

    test("a body over the cap is refused") {
      val big = png + ByteArray(AgentDesignSessions.MAX_ASSET_BYTES)
      val sources = AgentAssetSources(http = fetcher(mutableListOf(), big))
      assertIs<AgentAssetSources.Fetched.Refused>(
        sources.fromUrl("https://preview.coo.ee/pic.png", Sha256.hex(big)),
      )
    }

    test("a non image is refused even when its digest matches") {
      val text = "<html>".encodeToByteArray()
      val sources = AgentAssetSources(http = fetcher(mutableListOf(), text))
      assertIs<AgentAssetSources.Fetched.Refused>(
        sources.fromUrl("https://preview.coo.ee/pic.png", Sha256.hex(text)),
      )
    }

    test("design pictures come through the servers own ui builder") {
      val seen = mutableListOf<String>()
      val config = UiBuilderConfig("https://builder.test", "https://builder.test", "operator")
      val http =
        HttpClient(
          MockEngine { request ->
            seen += request.url.encodedPath
            if (request.url.encodedPath == "/api/ui-builder/v1/designs/design-1/assets/door")
              respond(png, HttpStatusCode.OK)
            else respond("", HttpStatusCode.NotFound)
          },
        )
      val sources = AgentAssetSources(UiBuilderClient(config, http))
      val ok = sources.fromDesign("design-1", "door", digest)
      assertContentEquals(png, assertIs<AgentAssetSources.Fetched.Bytes>(ok).bytes)
      assertIs<AgentAssetSources.Fetched.Refused>(
        sources.fromDesign("design-1", "door", "1".repeat(64)),
      )
      assertIs<AgentAssetSources.Fetched.Refused>(sources.fromDesign("design-1", "gone", digest))
      val before = seen.size
      assertIs<AgentAssetSources.Fetched.Refused>(sources.fromDesign("../x", "door", digest))
      assertIs<AgentAssetSources.Fetched.Refused>(sources.fromDesign("design-1", "a/b", digest))
      assertEquals(before, seen.size)
      assertIs<AgentAssetSources.Fetched.Refused>(AgentAssetSources().fromDesign("d", "k", digest))
    }

    test("digests are strict") {
      assertEquals(digest, AgentAssetSources.digestHex("sha256:$digest"))
      assertNull(AgentAssetSources.digestHex(digest))
      assertNull(AgentAssetSources.digestHex("sha256:${digest.uppercase()}"))
      assertNull(AgentAssetSources.digestHex("sha1:abc"))
      assertEquals(
        setOf("a.example", "b.example"),
        AgentAssetSources.hostsFrom(" a.example,B.example,bad host"),
      )
      assertEquals(emptySet(), AgentAssetSources.hostsFrom("off"))
      assertEquals(AgentAssetSources.DEFAULT_HOSTS, AgentAssetSources.hostsFrom(null))
    }

    test("a submitted binding the server holds by digest is attached without an upload") {
      val sessions = AgentDesignSessions()
      val first = sessions.create("First", original)
      val second = sessions.create("Second", original)
      // Nothing holds it yet: refused, as before.
      assertFailsWith<IllegalArgumentException> {
        sessions.submit(second.agent, 0, withPicture("door"))
      }
      assertTrue(sessions.putAsset(first.agent, "photo", png))
      assertContentEquals(png, assertNotNull(sessions.held(digest)).bytes)
      assertNull(sessions.held("0".repeat(64)))
      // The check sees it as submit will.
      val context = assertNotNull(sessions.context(second.agent))
      assertEquals(
        emptyList(),
        AgentDesignSessions.bindingProblems(withPicture("door"), context.assets, context.held),
      )
      // A wrong media type still doesn't match.
      assertFailsWith<IllegalArgumentException> {
        sessions.submit(second.agent, 0, withPicture("door", mediaType = "image/jpeg"))
      }
      assertTrue(sessions.submit(second.agent, 0, withPicture("door")))
      // Attached to the session the draft is in, under its own key: what the app fetches.
      assertContentEquals(png, assertNotNull(sessions.asset(second.owner, "door")).bytes)
      // Gone with the session that held it, for anyone else.
      assertTrue(sessions.revoke(first.owner))
      assertTrue(sessions.revoke(second.owner))
      assertNull(sessions.held(digest))
    }

    test("the check reports held pictures that would break the sessions limits") {
      val sessions = AgentDesignSessions()
      fun picture(fill: Int) =
        byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a) +
          ByteArray(900 * 1024) { fill.toByte() }
      // Three large pictures, each held by its own session.
      val large =
        (1..3).map { n ->
          val bytes = picture(n)
          assertTrue(sessions.putAsset(sessions.create("Holder $n", original).agent, "p", bytes))
          Sha256.hex(bytes)
        }
      val draft = sessions.create("Draft", original)
      fun problems(document: JsonObject): List<String> {
        val context = assertNotNull(sessions.context(draft.agent))
        return AgentDesignSessions.bindingProblems(document, context.assets, context.held)
      }
      val tooLarge = withPictures(large.withIndex().associate { (i, d) -> "big$i" to d })
      assertTrue(problems(tooLarge).any { "too large" in it }, problems(tooLarge).toString())
      assertFailsWith<IllegalArgumentException> { sessions.submit(draft.agent, 0, tooLarge) }
      val tooMany = withPictures((0..8).associate { "small$it" to digest })
      assertTrue(sessions.putAsset(sessions.create("Small", original).agent, "p", png))
      assertTrue(problems(tooMany).any { "too many" in it }, problems(tooMany).toString())
      assertFailsWith<IllegalArgumentException> { sessions.submit(draft.agent, 0, tooMany) }
      // Within the limits, the check and the submit agree.
      val fits = withPictures(mapOf("big" to large[0], "small" to digest))
      assertEquals(emptyList(), problems(fits))
      assertTrue(sessions.submit(draft.agent, 0, fits))
    }

    test("a card agent carries pictures by digest through the relay") {
      testApplication {
        val seen = mutableListOf<String>()
        val relay =
          AgentRelay(
            AgentDesignSessions(),
            DashboardAgentSessions(),
            maxWaitMs = 1_000,
            assets = AgentAssetSources(http = fetcher(seen)),
          )
        application { routing { agentRelayRoutes(relay) } }
        suspend fun join(title: String): Pair<AgentDesignSessions.Access, String> {
          val access = relay.cards.create(title, original)
          val code = relay.register(AgentRelay.Kind.Card, access.owner, access.agent, title)!!
          val joined = mcp("join_session", buildJsonObject { put("code", code) })
          return access to
            joined
              .getValue("structuredContent")
              .jsonObject
              .getValue("session")
              .jsonPrimitive
              .content
        }
        val (first, session) = join("Door photo")
        val refused =
          mcp(
            "put_card_asset",
            buildJsonObject {
              put("session", session)
              put("key", "door")
              put("url", "https://evil.test/pic.png")
              put("contentDigest", "sha256:$digest")
            },
          )
        assertEquals(
          true,
          refused["isError"]?.jsonPrimitive?.content?.toBoolean(),
          refused.toString(),
        )
        val fetched =
          mcp(
            "put_card_asset",
            buildJsonObject {
              put("session", session)
              put("key", "door")
              put("url", "https://preview.coo.ee/pic.png")
              put("contentDigest", "sha256:$digest")
            },
          )
        assertNull(fetched["isError"], fetched.toString())
        val binding =
          fetched.getValue("structuredContent").jsonObject.getValue("binding").jsonObject
        assertEquals("sha256:$digest", binding.getValue("contentDigest").jsonPrimitive.content)
        assertContentEquals(png, assertNotNull(relay.cards.asset(first.owner, "door")).bytes)
        val submitted =
          mcp(
            "submit_draft",
            buildJsonObject {
              put("session", session)
              put("revision", 0)
              put("document", withPicture("door"))
            },
          )
        assertNull(submitted["isError"], submitted.toString())

        // A second session reuses the picture by digest alone: no fetch, no base64.
        val fetches = seen.size
        val (second, other) = join("Same photo")
        val reused =
          mcp(
            "put_card_asset",
            buildJsonObject {
              put("session", other)
              put("key", "hero")
              put("contentDigest", "sha256:$digest")
            },
          )
        assertNull(reused["isError"], reused.toString())
        assertContentEquals(png, assertNotNull(relay.cards.asset(second.owner, "hero")).bytes)
        assertEquals(fetches, seen.size)
        val unknown =
          mcp(
            "put_card_asset",
            buildJsonObject {
              put("session", other)
              put("key", "x")
              put("contentDigest", "sha256:${"0".repeat(64)}")
            },
          )
        assertEquals(
          true,
          unknown["isError"]?.jsonPrimitive?.content?.toBoolean(),
          unknown.toString(),
        )
      }
    }
  }

private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 7)

private val digest = Sha256.hex(png)

/** A client that answers [png] at `/pic.png` and records every URL it was asked for. */
private fun fetcher(seen: MutableList<String>, body: ByteArray = png) =
  HttpClient(
    MockEngine { request ->
      seen += request.url.toString()
      when (request.url.encodedPath) {
        "/pic.png" -> respond(body, HttpStatusCode.OK)
        "/moved" ->
          respond(
            "",
            HttpStatusCode.Found,
            headersOf(HttpHeaders.Location, "http://169.254.169.254/latest"),
          )
        else -> respond("", HttpStatusCode.NotFound)
      }
    },
  ) {
    followRedirects = false
    expectSuccess = false
  }

// ---- The store: pictures it already holds, by digest ----

private val original: JsonObject =
  UiBuilderSeed.document(
    CardSchema.fromCard(
      Json.parseToJsonElement("""{"type":"tile","entity":"light.s0"}""").jsonObject,
    ),
    "card-seed",
    "tile",
    HaCardsSeed.card(null),
  )

private fun withPicture(
  key: String,
  digestHex: String = digest,
  mediaType: String = "image/png",
) =
  JsonObject(
    original +
      ("assets" to
        buildJsonObject {
          putJsonObject(key) {
            put("mediaType", mediaType)
            put("contentDigest", "sha256:$digestHex")
            putJsonObject("source") {
              put("type", "uploaded")
              put("storageKey", "sha256:$digestHex")
            }
          }
        }),
  )

private fun withPictures(pictures: Map<String, String>) =
  JsonObject(
    original +
      ("assets" to
        buildJsonObject {
          pictures.forEach { (key, digestHex) ->
            putJsonObject(key) {
              put("mediaType", "image/png")
              put("contentDigest", "sha256:$digestHex")
              putJsonObject("source") {
                put("type", "uploaded")
                put("storageKey", "sha256:$digestHex")
              }
            }
          }
        }),
  )

// ---- The relay's put_card_asset ----

private suspend fun ApplicationTestBuilder.mcp(tool: String, args: JsonObject): JsonObject {
  val response =
    client.post("/api/agent/mcp") {
      setBody(
        buildJsonObject {
          put("jsonrpc", "2.0")
          put("id", 1)
          put("method", "tools/call")
          putJsonObject("params") {
            put("name", tool)
            put("arguments", args)
          }
        }
          .toString(),
      )
    }
  assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
  return Json.parseToJsonElement(response.bodyAsText()).jsonObject.getValue("result").jsonObject
}
