package ee.schimke.ha.designserver

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.ha.client.design.DesignPublisher
import ee.schimke.ha.design.BuiltDesign
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignSurface
import ee.schimke.ha.design.GeneratedDesign
import ee.schimke.ha.design.Sha256
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.components.ThemeStyle
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Designs by key: the library's, or captured on request when the library has none. */
val DesignGeneratorTest by
  testSuite(testConfig = TestConfig.testScope(isEnabled = false)) {
    test("a key the library lacks is captured and served") {
      testApplication {
        application { designServer(LibraryHolder(libraryDir())) }
        val response =
          client.post("$API_BASE/generate") {
            setBody(json.encodeToString(DesignKey.serializer(), kitchenKey))
          }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        val design = json.decodeFromString(GeneratedDesign.serializer(), response.bodyAsText())
        assertTrue(design.generated)
        assertEquals(kitchenKey, design.key)

        val blob = client.get(design.blob)
        assertEquals(HttpStatusCode.OK, blob.status)
        val bytes = blob.bodyAsBytes()
        assertEquals(design.sha256, Sha256.hex(bytes))
        // A document the player reads, binding the tile's slot.
        val names = RcDocumentCodec.decode(bytes).operations.toString()
        assertTrue("light.s0" in names, "the template binds the tile's slot")

        // Asked again, the same design: captured once.
        val again =
          client.post("$API_BASE/generate") {
            setBody(json.encodeToString(DesignKey.serializer(), kitchenKey))
          }
        assertEquals(
          design,
          json.decodeFromString(GeneratedDesign.serializer(), again.bodyAsText()),
        )
      }
    }

    test("a captured blob is served after its channel is let go of") {
      testApplication {
        // With no pull request channel kept loaded, the blob request after /generate loads the
        // channel
        // afresh, with a generator that never captured it.
        val channels =
          LibraryChannels(
            Files.createTempDirectory("store").toFile(),
            libraryDir(),
            maxLoadedChannels = 0,
          )
        channels.install(
          "pr-7",
          channels.stagingDir().also { libraryDir().copyRecursively(it, true) },
          "ci",
        )
        application { designServer(channels.main, channels = channels) }
        val response =
          client.post("$API_BASE/channels/pr-7/generate") {
            setBody(json.encodeToString(DesignKey.serializer(), kitchenKey))
          }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        val design = json.decodeFromString(GeneratedDesign.serializer(), response.bodyAsText())
        assertTrue(design.generated)
        assertEquals(emptyList(), channels.loadedChannels())
        val blob = client.get(design.blob)
        assertEquals(HttpStatusCode.OK, blob.status)
        assertEquals(design.sha256, Sha256.hex(blob.bodyAsBytes()))
      }
    }

    test("a blob two keys share outlives evicting one") {
      // Keys that differ only in a variant the template doesn't draw capture the same bytes; with
      // room for one key, evicting the first must leave the blob the second still serves.
      val generator = DesignGenerator(LibraryHolder(libraryDir()), maxGenerated = 1)
      val first = generator.design(kitchenKey)
      val second = generator.design(kitchenKey.copy(variant = "undrawn"))
      assertEquals(first.sha256, second.sha256)
      assertNotNull(generator.blob(second.sha256))
    }

    test("a key the library holds is the librarys") {
      testApplication {
        application { designServer(LibraryHolder(libraryDir())) }
        val held =
          kitchenKey.copy(theme = DesignKey.bakedTheme(ThemeStyle.entries.first().name, true))
        val response =
          client.post("$API_BASE/generate") {
            setBody(json.encodeToString(DesignKey.serializer(), held))
          }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        assertFalse(
          json.decodeFromString(GeneratedDesign.serializer(), response.bodyAsText()).generated,
        )
      }
    }

    test("a key that cant be captured here is not found") {
      testApplication {
        application { designServer(LibraryHolder(libraryDir())) }
        for (key in
          listOf(
            kitchenKey.copy(cardType = "no-such-card"),
            kitchenKey.copy(shape = "no=such;shape=at-all"),
            kitchenKey.copy(surface = DesignSurface.Launcher),
            kitchenKey.copy(rcApiLevel = kitchenKey.rcApiLevel + 1),
          )) {
          val response =
            client.post("$API_BASE/generate") {
              setBody(json.encodeToString(DesignKey.serializer(), key))
            }
          assertEquals(HttpStatusCode.NotFound, response.status, "$key: ${response.bodyAsText()}")
        }
        assertEquals(
          HttpStatusCode.BadRequest,
          client.post("$API_BASE/generate") { setBody("not a key") }.status,
        )
      }
    }

    test("a card with its states resolves exactly with the converters values") {
      testApplication {
        application { designServer(LibraryHolder(libraryDir())) }
        val body = buildJsonObject {
          put("card", kitchen)
          put(
            "states",
            buildJsonObject { put("light.kitchen", buildJsonObject { put("state", "on") }) },
          )
        }
        val response = client.post("/api/cards/resolve") { setBody(body.toString()) }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        val match = json.decodeFromString(CardMatch.serializer(), response.bodyAsText())
        assertTrue(match.exact)
        assertEquals(kitchenKey, match.key)
        assertEquals(JsonPrimitive("Kitchen"), match.bindings["light.s0.name"], "${match.bindings}")
        assertNotNull(client.get(match.blob).takeIf { it.status == HttpStatusCode.OK })
      }
    }

    // A card that binds no entity has no states to wait for: its converter always knows its words.
    for ((name, card) in
      mapOf(
        "a markdown card" to markdown("Hello there."),
        "a markdown card naming an entity" to markdown("{{ states('light.kitchen') }} there."),
        "a wrapped markdown card" to
          buildJsonObject {
            put("type", "custom:remote-compose-card")
            put("card", markdown("Hello there."))
          },
      )) {
      test("$name resolves exactly with its own words") {
        testApplication {
          application { designServer(LibraryHolder(markdownLibraryDir())) }
          val body = buildJsonObject {
            put("card", card)
            put(
              "states",
              buildJsonObject { put("light.kitchen", buildJsonObject { put("state", "Hello") }) },
            )
          }
          val response = client.post("/api/cards/resolve") { setBody(body.toString()) }
          assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
          val match = json.decodeFromString(CardMatch.serializer(), response.bodyAsText())
          assertTrue(match.exact)
          assertEquals("blocks=P", match.key.shape)
          assertEquals(mapOf("card.md.0" to JsonPrimitive("Hello there.")), match.bindings)
        }
      }
    }

    test("a homes clock card with no settings resolves exactly") {
      val generator = DesignGenerator(LibraryHolder(libraryDir()))
      val clock = buildJsonObject { put("type", "clock") }
      assertNull(CardResolve.resolveExact(generator, ResolveRequest(clock, emptyMap())))
      val match =
        CardResolve.resolveExact(
          generator,
          ResolveRequest(clock, emptyMap(), timeZone = "Europe/Tallinn"),
        )
      assertTrue(requireNotNull(match).exact)
    }

    test("a markdown card no design can draw is never drawn with the librarys example") {
      // A link has no template, and the library's design has a second block the card lacks.
      val card = markdown("Read [this](https://example.test).")
      val library = LibraryHolder(markdownLibraryDir()).current()
      assertNull(CardResolve.resolve(library, ResolveRequest(card, emptyMap())))
      // Only its type, as a client that keeps the text to itself asks: any design of the type.
      val anonymous = buildJsonObject { put("type", "markdown") }
      assertNotNull(CardResolve.resolve(library, ResolveRequest(anonymous, emptyMap())))
    }

    test("a resolve carries only the shared values its document reads") {
      testApplication {
        application { designServer(LibraryHolder(libraryDir())) }
        // As the wall API sends it: the card's states, the sun's beside them, and the home's zone.
        val body = buildJsonObject {
          put("card", kitchen)
          put(
            "states",
            buildJsonObject {
              put("light.kitchen", buildJsonObject { put("state", "on") })
              put(
                "sun.sun",
                buildJsonObject {
                  put("state", "below_horizon")
                  put("attributes", buildJsonObject { put("elevation", -12.5) })
                },
              )
            },
          )
          put("timeZone", "Europe/Tallinn")
        }
        val response = client.post("/api/cards/resolve") { setBody(body.toString()) }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        val match = json.decodeFromString(CardMatch.serializer(), response.bodyAsText())
        assertTrue(match.exact)
        // A light tile reads no `HA:` value: none is pushed, so no host stores daytime stubs for
        // it.
        assertTrue(match.bindings.keys.none { it.startsWith("HA:") }, "${match.bindings.keys}")
      }
    }

    test("a player gets a text or a heading with its own words, never an examples") {
      testApplication {
        application { designServer(LibraryHolder(libraryDir())) }
        suspend fun resolve(card: JsonObject) =
          client.post("/api/cards/resolve") {
            setBody(
              buildJsonObject {
                put("card", card)
                put("player", buildJsonObject { put("profile", "androidx") })
              }
                .toString(),
            )
          }
        for ((type, field) in listOf("markdown" to "content", "heading" to "heading")) {
          val response =
            resolve(
              buildJsonObject {
                put("type", type)
                put(field, "Bins go out")
              },
            )
          assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
          val match = json.decodeFromString(CardMatch.serializer(), response.bodyAsText())
          assertTrue(match.exact, type)
          assertTrue(JsonPrimitive("Bins go out") in match.bindings.values, "${match.bindings}")
        }
        // Nothing says what a card without a converter would show.
        val unknown = buildJsonObject { put("type", "custom:nothing-knows-this") }
        assertEquals(HttpStatusCode.NotFound, resolve(unknown).status)
      }
    }

    test("a resolve request reads the homes time zone") {
      fun parse(zone: String?) =
        ResolveRequest.parse(
          buildJsonObject {
            put("card", kitchen)
            if (zone != null) put("timeZone", zone)
          },
        )
      assertEquals("Europe/Tallinn", parse("Europe/Tallinn").clock.zone().id)
      assertEquals(ee.schimke.ha.rc.SystemHaClock, parse(null).clock)
      assertEquals(ee.schimke.ha.rc.SystemHaClock, parse("Not/AZone").clock)
    }
  }

private val kitchen = buildJsonObject {
  put("type", "tile")
  put("entity", "light.kitchen")
  put("name", "Kitchen")
}

private val states = mapOf("light.kitchen" to EntityState("light.kitchen", "on"))

/** The key the app gives the kitchen tile, as the app computes it. */
private val kitchenKey: DesignKey by lazy {
  requireNotNull(
    CardDesignTemplates.keyFor(
      CardConfig("tile", kitchen),
      HaSnapshot(states = states),
      ThemeStyle.entries.first(),
      dark = false,
    ),
  )
}

/** A library holding one design, for another key than the kitchen tile's. */
private fun libraryDir(): File {
  val dir = Files.createTempDirectory("designs").toFile()
  val held = kitchenKey.copy(theme = DesignKey.bakedTheme(ThemeStyle.entries.first().name, true))
  val output =
    DesignPublisher.publish(
      listOf(BuiltDesign(held, 1, object {}.javaClass.getResource("/tile-light.rc")!!.readBytes())),
      serial = 1,
      nowEpochMs = 1_000,
    )
  for ((path, bytes) in output.files) File(dir, path)
    .also { it.parentFile.mkdirs() }
    .writeBytes(bytes)
  return dir
}

private fun markdown(content: String) = buildJsonObject {
  put("type", "markdown")
  put("content", content)
}

/** A library holding one markdown design, of a heading and a paragraph. */
private suspend fun markdownLibraryDir(): File {
  val key = kitchenKey.copy(cardType = "markdown", shape = "blocks=H2,P")
  val generator = DesignGenerator(LibraryHolder(libraryDir()))
  val bytes = requireNotNull(generator.bytes(generator.design(key)))
  val dir = Files.createTempDirectory("designs").toFile()
  val output = DesignPublisher.publish(listOf(BuiltDesign(key, 1, bytes)), 1, 1_000)
  for ((path, content) in output.files) File(dir, path)
    .also { it.parentFile.mkdirs() }
    .writeBytes(content)
  return dir
}

private val json = Json { ignoreUnknownKeys = true }
