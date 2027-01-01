package ee.schimke.ha.designserver

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.composeai.rcplayer.edit.namedVariables
import ee.schimke.composeai.rcplayer.protocol.RcBitmapData
import ee.schimke.composeai.rcplayer.protocol.RcDocLayout
import ee.schimke.composeai.rcplayer.protocol.RcDocument
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcFloatConstant
import ee.schimke.composeai.rcplayer.protocol.RcFloatWord
import ee.schimke.composeai.rcplayer.protocol.RcNamedVariable
import ee.schimke.composeai.rcplayer.protocol.RcRootLayout
import ee.schimke.composeai.rcplayer.protocol.RcTextData
import ee.schimke.ha.client.design.DesignPublisher
import ee.schimke.ha.design.BuiltDesign
import ee.schimke.ha.design.DesignEntry
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignSurface
import ee.schimke.ha.design.Sha256
import ee.schimke.ha.designs.JvmCardPreviewRenderer
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.CardSnapshotBindings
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
import java.util.Base64
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** A person's own design on a small player's screen, beside other cards. */
val OwnDesignsTest by
  testSuite(testConfig = TestConfig.testScope(isEnabled = false)) {
    test("an own design is drawn where its card is on the screen") {
      val drawn = drawn(stack(light, gate))
      val document = RcDocumentCodec.decode(drawn.bytes)
      assertFalse(document.operations.any { it is RcDocLayout }, "one document, not two")
      val texts = document.operations.filterIsInstance<RcTextData>().map { it.text }
      assertTrue(texts.none { it.startsWith("terrazzo:placed-design") })
      assertEquals(Sha256.hex(drawn.bytes), drawn.match.sha256)
      assertContains(drawn.match.blob, drawn.match.sha256)
    }

    test("a device design of the library is drawn where its card is too, with no account's own") {
      val drawn =
        assertIs<OwnDesigns.Outcome.Drawn>(
          resolvePack(stack(light, JsonObject(gate + ("design_id" to JsonPrimitive(PACK))))),
        )
      val texts =
        RcDocumentCodec.decode(drawn.bytes).operations.filterIsInstance<RcTextData>().map {
          it.text
        }
      assertContains(texts, """{"entityId":"cover.s1","action":"close_cover"}""")
      assertEquals("Gate", drawn.match.bindings["cover.s1.name"]?.content)
      assertEquals(setOf(PACK), drawn.match.ownHeights?.keys)
    }

    test("one the library doesn't have leaves the screen to the ordinary designs") {
      val card = JsonObject(gate + ("design_id" to JsonPrimitive("pack:other")))
      assertNull(resolvePack(stack(light, card)))
    }

    test("its values are those of its card's own slot") {
      val drawn = drawn(stack(light, gate))
      val names = names(drawn)
      assertContains(names, "USER:cover.s1.name")
      assertTrue(names.none { "cover.s0" in it }, "$names")
      assertContains(names, "USER:light.s0.name")
      assertEquals("Gate", drawn.match.bindings["cover.s1.name"]?.content)
      assertEquals("Hall", drawn.match.bindings["light.s0.name"]?.content)
    }

    test("two of the same design keep their values apart") {
      val drawn = drawn(stack(gate, JsonObject(gate + ("entity" to JsonPrimitive("cover.barn")))))
      assertEquals("Gate", drawn.match.bindings["cover.s0.name"]?.content)
      assertEquals("Barn", drawn.match.bindings["cover.s1.name"]?.content)
      assertContains(names(drawn), "USER:cover.s0.name")
      assertContains(names(drawn), "USER:cover.s1.name")
      assertEquals(names(drawn).size, names(drawn).toSet().size, "each name once")
    }

    test("the home's sun reaches the design, and the host sees that it is read") {
      val drawn = drawn(stack(light, gate))
      val named = names(drawn).single { "sun.sun.elevation" in it }
      assertEquals("-12.5", drawn.match.bindings[named.removePrefix("USER:")]?.content)
      assertEquals("-12.5", drawn.match.bindings[SUN]?.content)
    }

    test("its buttons name its card's own slot, as the wall's kind of action") {
      val texts =
        RcDocumentCodec.decode(drawn(stack(light, gate)).bytes)
          .operations
          .filterIsInstance<RcTextData>()
          .map { it.text }
      assertContains(texts, """{"entityId":"cover.s1","action":"close_cover"}""")
      assertFalse("ha.entity_action" in texts)
    }

    test("a picture of its entity is asked for from its card's own slot") {
      val pictures =
        RcDocumentCodec.decode(drawn(stack(light, gate)).bytes)
          .operations
          .filterIsInstance<RcBitmapData>()
          .map { it.data.decodeToString() }
      assertEquals(listOf("rc-slot://cover.s1/entity_picture"), pictures)
    }

    test("it is drawn in a grid in the stack") {
      val grid = buildJsonObject {
        put("type", "grid")
        put("columns", 2)
        put("square", false)
        put("cards", JsonArray(listOf(gate)))
      }
      assertEquals("Gate", drawn(stack(light, grid)).match.bindings["cover.s1.name"]?.content)
    }

    test("alone in a grid it is a column wide, however narrow") {
      val note = note()
      val heights =
        listOf(1, 4, 8).map { columns ->
          val grid = buildJsonObject {
            put("type", "grid")
            put("columns", columns)
            put("square", false)
            put("cards", JsonArray(listOf(markdown(LONG))))
          }
          val drawn =
            assertIs<OwnDesigns.Outcome.Drawn>(
              resolve(request(stack(light, grid)).copy(ownDesigns = listOf(note))),
            )
          val values =
            drawn.match.bindings.filterKeys { "card.md" in it }.mapValues { it.value.content }
          JvmCardPreviewRenderer()
            .heightDp(
              drawn.bytes,
              400,
              1f,
              CardSnapshotBindings(values, emptyMap(), emptyMap(), emptyMap()),
            )
        }
      assertTrue(heights[1] > heights[0] * 2, "a long text in 1, 4 and 8 columns: $heights")
      assertTrue(heights[2] > heights[1] * 3 / 2, "a long text in 1, 4 and 8 columns: $heights")
    }

    test("a card alone on the screen draws its design") {
      assertEquals("Gate", drawn(gate).match.bindings["cover.s0.name"]?.content)
    }

    test("a custom card draws a design published for its entity's tile") {
      val shutter = buildJsonObject {
        put("type", "custom:enhanced-shutter-card")
        put("entities", JsonArray(listOf(buildJsonObject { put("entity", "cover.gate") })))
        put("design_id", DESIGN)
      }
      assertEquals("Gate", drawn(stack(light, shutter)).match.bindings["cover.s1.name"]?.content)
    }

    test("a card style it wasn't published for draws it all the same") {
      val request = request(stack(light, gate)).copy(cardStyle = "home-assistant")
      assertIs<OwnDesigns.Outcome.Drawn>(resolve(request))
    }

    test("its height is told at the player's width and in parts of it, not in proportion") {
      val heights = drawn(stack(light, gate)).match.ownHeights?.get(DESIGN).orEmpty()
      assertEquals(6, heights.size, "$heights")
      val widest = heights.keys.max()
      val (whole, half) = heights.getValue(widest) to heights.getValue(widest / 2)
      assertTrue(whole in 30..120, "a tile's height: $heights")
      assertTrue(half > whole * 3 / 4, "a tile is as tall in half the width: $heights")
    }

    test("its height is that of the text its card has now") {
      val note = note()
      val heights = listOf(SHORT, LONG).map { heightOf(note, markdown(it)) }
      assertTrue(heights[1] > heights[0] * 2, "a short and a long text's heights: $heights")
      assertEquals(heights[1], heightOf(note, markdown(LONG), markdown(SHORT)), "the taller one's")
    }

    test("what is placed plays on a small player") {
      val drawn = drawn(stack(light, gate))
      val folded =
        PlayerFolding.fold(
          drawn.bytes,
          PlayerFolding.Player(PlayerFolding.Display(width = 400, height = 300)),
          drawn.match.bindings.keys,
        )
      assertEquals(emptyList(), folded?.notes)
      val names =
        RcDocumentCodec.decode(folded!!.bytes).namedVariables.map { it.name.removePrefix("USER:") }
      assertContains(names, "cover.s1.name")
    }

    for ((what, card) in
      listOf(
        "names no design" to JsonObject(gate - "design_id"),
        "names another design" to JsonObject(gate + ("design_id" to JsonPrimitive("user:else"))),
        "is of another domain" to JsonObject(gate + ("entity" to JsonPrimitive("light.hall"))),
      )) {
      test("a card that $what is drawn as any other") {
        assertNull(resolve(request(stack(light, card))))
      }
    }

    for ((what, card) in listOf("alone" to gate, "in a stack" to stack(light, gate))) {
      test("a full player gets it too, $what") {
        testApplication {
          application { designServer(LibraryHolder(libraryDir())) }
          // Another compile, so that the server doesn't have the one of the tests below.
          val design = design(level = 8f)
          val sent =
            client.post("/api/cards/resolve") {
              setBody(body(design, design.data, card, player = null))
            }
          assertEquals(HttpStatusCode.OK, sent.status, sent.bodyAsText())
          val match = Json.decodeFromString(CardMatch.serializer(), sent.bodyAsText())
          assertContains(match.bindings.values.map { it.content }, "Gate")
          val blob = client.get(match.blob)
          assertEquals(HttpStatusCode.OK, blob.status)
          assertEquals(match.sha256, Sha256.hex(blob.bodyAsBytes()))
          val texts =
            RcDocumentCodec.decode(blob.bodyAsBytes()).operations.filterIsInstance<RcTextData>()
          assertTrue(texts.any { "close_cover" in it.text }, "the design's own button")
        }
      }
    }

    test("a server without the design asks for it once, and then has it") {
      testApplication {
        application { designServer(LibraryHolder(libraryDir())) }
        val design = design()
        val first = client.post("/api/cards/resolve") { setBody(body(design, null)) }
        assertEquals(HttpStatusCode.Conflict, first.status, first.bodyAsText())
        val missing =
          Json.parseToJsonElement(first.bodyAsText()).jsonObject.getValue("missing").jsonArray
        assertEquals(listOf(design.entry.sha256), missing.map { (it as JsonPrimitive).content })

        // Bytes that aren't the design's are no answer.
        val wrong = client.post("/api/cards/resolve") { setBody(body(design, byteArrayOf(1))) }
        assertEquals(HttpStatusCode.Conflict, wrong.status)

        val sent = client.post("/api/cards/resolve") { setBody(body(design, design.data)) }
        assertEquals(HttpStatusCode.OK, sent.status, sent.bodyAsText())
        val again = client.post("/api/cards/resolve") { setBody(body(design, null)) }
        assertEquals(HttpStatusCode.OK, again.status)
        val match = Json.decodeFromString(CardMatch.serializer(), again.bodyAsText())
        val blob = client.get(match.blob)
        assertEquals(HttpStatusCode.OK, blob.status)
        assertEquals(match.sha256, Sha256.hex(blob.bodyAsBytes()))
      }
    }

    test("a server with accounts has their designs, and keeps none it is sent") {
      testApplication {
        val store = UserDesignStore(Files.createTempDirectory("user-designs").toFile())
        application { designServer(LibraryHolder(libraryDir()), userDesigns = store) }
        // Not one of an account: another compile of it, so that no other test has sent it.
        val other = design(level = 7f)
        val sent = client.post("/api/cards/resolve") { setBody(body(other, other.data)) }
        assertEquals(HttpStatusCode.Conflict, sent.status, sent.bodyAsText())
        store.publish("someone", other.entry.key, other.data!!, 1, "gate", 1)
        val has = client.post("/api/cards/resolve") { setBody(body(other, null)) }
        assertEquals(HttpStatusCode.OK, has.status, has.bodyAsText())
      }
    }
  }

private const val DESIGN = "user:gate"
private const val PACK = "pack:gate"
private const val SHORT = "Bins out"
private val LONG = "Put the bins out before the lorry comes. ".repeat(12).trim()
private const val SUN = "HA:sun.sun.elevation"

private val light = buildJsonObject {
  put("type", "tile")
  put("entity", "light.hall")
}

/** As the wall API has it: with a tap and a feature that a small player's tile leaves out. */
private val gate = buildJsonObject {
  put("type", "tile")
  put("entity", "cover.gate")
  put("design_id", DESIGN)
  put("features_position", "inline")
}

private fun stack(vararg cards: JsonObject) = buildJsonObject {
  put("type", "vertical-stack")
  put("cards", JsonArray(cards.toList()))
}

private val states = buildJsonObject {
  fun entity(id: String, state: String, name: String) =
    put(
      id,
      buildJsonObject {
        put("state", state)
        put("attributes", buildJsonObject { put("friendly_name", name) })
      },
    )
  entity("light.hall", "on", "Hall")
  entity("cover.gate", "open", "Gate")
  entity("cover.barn", "closed", "Barn")
  put(
    "sun.sun",
    buildJsonObject {
      put("state", "below_horizon")
      put("attributes", buildJsonObject { put("elevation", -12.5) })
    },
  )
}

private suspend fun body(
  design: OwnDesigns.Offered,
  data: ByteArray?,
  card: JsonObject = stack(light, gate),
  player: JsonObject? = smallPlayer,
): String {
  val entry = Json.encodeToJsonElement(DesignEntry.serializer(), design.entry).jsonObject
  val offered =
    if (data == null) entry
    else JsonObject(entry + ("data" to JsonPrimitive(Base64.getEncoder().encodeToString(data))))
  return buildJsonObject {
    put("card", card)
    put("states", states)
    put("dark", true)
    if (player != null) put("player", player)
    put("ownDesigns", JsonArray(listOf(offered)))
  }
    .toString()
}

private val smallPlayer = buildJsonObject {
  put(
    "display",
    buildJsonObject {
      put("width", 400)
      put("height", 300)
    },
  )
}

private suspend fun request(card: JsonObject): ResolveRequest =
  ResolveRequest.parse(
      buildJsonObject {
        put("card", card)
        put("states", states)
        put("dark", true)
        put("player", smallPlayer)
      },
    )
    .copy(ownDesigns = listOf(design()))

private suspend fun resolve(request: ResolveRequest): OwnDesigns.Outcome? =
  OwnDesigns.resolve(
    DesignGenerator(LibraryHolder(libraryDir())),
    request,
    stored = { sha -> request.ownDesigns.single().data.takeIf { sha == Sha256.hex(it!!) } },
    keepsSent = false,
  )

/** [card] on a server whose library has [design] as a device design, asked by nobody's account. */
private suspend fun resolvePack(card: JsonObject): OwnDesigns.Outcome? {
  val made = design()
  val pack = BuiltDesign(made.entry.key, 1, made.data!!, designId = PACK)
  return OwnDesigns.resolve(
    DesignGenerator(LibraryHolder(libraryDir(pack))),
    request(card).copy(ownDesigns = emptyList()),
    stored = { null },
    keepsSent = false,
  )
}

private suspend fun drawn(card: JsonObject): OwnDesigns.Outcome.Drawn =
  assertIs<OwnDesigns.Outcome.Drawn>(resolve(request(card)))

private fun names(drawn: OwnDesigns.Outcome.Drawn): List<String> =
  RcDocumentCodec.decode(drawn.bytes).namedVariables.map { it.name }

private fun markdown(text: String) = buildJsonObject {
  put("type", "markdown")
  put("content", text)
  put("design_id", DESIGN)
}

/** A made-up design of a markdown card: the built-in one, compiled for a short text. */
private suspend fun note(): OwnDesigns.Offered {
  val key =
    CardDesignTemplates.selectedDesignKeyFor(
      CardConfig("markdown", JsonObject(markdown(SHORT) - "design_id")),
      HaSnapshot(states = emptyMap()),
      ThemeStyle.entries.first(),
      true,
    )!!
  val generator = DesignGenerator(LibraryHolder(libraryDir()))
  val bytes = generator.bytes(generator.design(key))!!
  return OwnDesigns.Offered(
    DesignEntry(key, Sha256.hex(bytes), bytes.size, 0, designId = DESIGN),
    bytes,
  )
}

/** How tall [design] is told to be across the screen for [cards] that are set to it. */
private suspend fun heightOf(design: OwnDesigns.Offered, vararg cards: JsonObject): Int {
  val request = request(stack(light, *cards)).copy(ownDesigns = listOf(design))
  val drawn = assertIs<OwnDesigns.Outcome.Drawn>(resolve(request))
  return drawn.match.ownHeights!!.getValue(DESIGN).maxBy { it.key }.value
}

/**
 * A made-up design of a cover's tile: the built-in one, which also reads the sun ([level] until it
 * is told), and names an action and its entity's picture.
 */
private suspend fun design(level: Float = 45f): OwnDesigns.Offered {
  val key =
    DesignKey(
      cardType = "tile",
      surface = DesignSurface.MobileApp,
      rcApiLevel = CardDesignTemplates.MOBILE_APP_API_LEVEL,
      shape = "domain=cover;state_icon=window-open",
      theme = DesignKey.bakedTheme(ThemeStyle.entries.first().name, true),
    )
  val generator = DesignGenerator(LibraryHolder(libraryDir()))
  val made = RcDocumentCodec.decode(generator.bytes(generator.design(key))!!)
  val root = made.operations.indexOfFirst { it is RcRootLayout }
  val more =
    listOf(
      RcNamedVariable(9_001, RcNamedVariable.FLOAT_TYPE, SUN),
      RcFloatConstant(9_001, RcFloatWord.literal(level)),
      RcTextData(9_002, "ha.entity_action"),
      RcTextData(9_003, """{"entityId":"cover.s0","action":"close_cover"}"""),
      RcBitmapData(
        imageId = 9_004,
        width = 16,
        height = 9,
        type = RcBitmapData.TYPE_PNG_8888,
        encoding = RcBitmapData.ENCODING_URL,
        data = "rc-slot://cover.s0/entity_picture".encodeToByteArray(),
      ),
    )
  val bytes =
    RcDocumentCodec.encode(
      RcDocument(
        made.header,
        made.operations.take(root) + more + made.operations.drop(root),
      ),
    )
  return OwnDesigns.Offered(
    DesignEntry(
      key = key.copy(variant = "mine-1"),
      sha256 = Sha256.hex(bytes),
      bytes = bytes.size,
      slots = 1,
      author = "github:someone",
      designId = DESIGN,
    ),
    bytes,
  )
}

/** A library with one design, of none of these cards. */
private fun libraryDir(vararg packs: BuiltDesign): File {
  val dir = Files.createTempDirectory("designs").toFile()
  val key =
    DesignKey(
      cardType = "tile",
      surface = DesignSurface.MobileApp,
      rcApiLevel = CardDesignTemplates.MOBILE_APP_API_LEVEL,
      shape = "domain=light;icon=none",
      theme = DesignKey.bakedTheme(ThemeStyle.entries.first().name, true),
    )
  val bytes = object {}.javaClass.getResource("/tile-light.rc")!!.readBytes()
  val output =
    DesignPublisher.publish(
      listOf(BuiltDesign(key, 1, bytes), *packs),
      serial = 1,
      nowEpochMs = 1_000,
    )
  for ((path, file) in output.files) File(dir, path)
    .also { it.parentFile.mkdirs() }
    .writeBytes(file)
  return dir
}
