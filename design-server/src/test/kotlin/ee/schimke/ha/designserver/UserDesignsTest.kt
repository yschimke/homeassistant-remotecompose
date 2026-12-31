package ee.schimke.ha.designserver

import androidx.compose.ui.graphics.toArgb
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.composeai.rcplayer.protocol.RcColorConstant
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcFloatConstant
import ee.schimke.composeai.rcplayer.protocol.RcFloatWord
import ee.schimke.composeai.rcplayer.protocol.RcLayoutContent
import ee.schimke.composeai.rcplayer.protocol.RcNamedVariable
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.client.design.DesignPublisher
import ee.schimke.ha.client.design.handoffToken
import ee.schimke.ha.design.BuiltDesign
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignManifest
import ee.schimke.ha.design.DesignSurface
import ee.schimke.ha.designs.UiBuilderDesignCompiler
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.components.namedRoleColors
import ee.schimke.rc.m3.RcAmbientValue
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.formUrlEncode
import io.ktor.http.parameters
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.io.File
import java.nio.file.Files
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * A person publishes a UI Builder design as a private variant of a library design, sees it in the
 * manifest their device token reads, and shares it into everyone's.
 */
val UserDesignsTest by testSuite {
  testFixture {
    object {
      /** The latest revision of the `live` designs in the fake UI Builder. */
      @Volatile var liveRevision = 1L

      /** How often the fake UI Builder exported a `live` design, and read one's document. */
      @Volatile var exports = 0

      @Volatile var designReads = 0

      @Volatile var flakyLeft = 1

      /** While set, the fake UI Builder holds a `live` export until it completes. */
      @Volatile var exportGate: CompletableDeferred<Unit>? = null

      val exportStarted = CompletableDeferred<Unit>()

      /** Who owns the `live` design in UI Builder. */
      @Volatile var liveOwner = "octocat"

      /**
       * Who UI Builder says may edit each design: octocat owns the test designs, mallory owns
       * `mallorys` (which exports fine) and only lets octocat view `viewed`.
       */
      fun accessOf(designId: String): String? =
        when (designId) {
          "live" -> """{"ownerActorId":"github:$liveOwner","actorGrants":[]}"""
          "mallorys" -> """{"ownerActorId":"github:mallory","actorGrants":[]}"""
          "viewed" ->
            """{"ownerActorId":"github:mallory","actorGrants":[{"actorId":"github:octocat","role":"VIEWER"}]}"""
          "made" -> """{"ownerActorId":"operator","actorGrants":[]}"""
          "garage-door-mallory" ->
            """{"ownerActorId":"github:mallory","actorGrants":[{"actorId":"github:octocat","role":"EDITOR"}]}"""
          "good",
          "bad",
          "wear",
          "framed",
          "foreign",
          "dimmed",
          "wear-sun",
          "handmade",
          "exported-handmade",
          "fitted-garage",
          "sunlit",
          "peeking",
          "mistyped",
          "themed",
          "live-broken",
          "live-flaky",
          "picker-role" -> """{"ownerActorId":"github:octocat","actorGrants":[]}"""
          else -> null
        }

      /** The designs the card studio opened in UI Builder. */
      val opened = mutableListOf<String>()

      /** The Wear container roots UI Builder was asked to export. */
      val exportedWear = mutableListOf<String>()

      /** The server with a fake UI Builder whose design `good` exports the template, `bad` junk. */
      fun ApplicationTestBuilder.fixture(
        libraryDir: File = library(),
        adminReadToken: String? = null,
        // As UI Builder does: `getDesignAccess` is answered only to a design's owner, so asked as
        // the
        // operator about a design a person owns, it refuses.
        accessForOwnerOnly: Boolean = false,
        liveDesigns: Boolean = false,
        liveDesignsCheckMs: Long = LiveDesigns.CHECK_EVERY_MS,
      ): Fixture {
        externalServices {
          hosts("http://uib") {
            routing {
              // Every design on the builder, whoever owns it: octocat made `garage-door-octocat`
              // there
              // and edits mallory's `garage-door-mallory`; `viewed` they only view, `broken` won't
              // serve, and `golden-tile` is a design of another catalog, not a card.
              get("/admin/ui-builder/designs") {
                assertEquals(adminReadToken, call.request.headers["X-Compose-Preview-Admin-Token"])
                fun row(
                  id: String,
                  owner: String,
                  collaborators: Int,
                  created: Long,
                  unusable: String? = null,
                  catalog: String = "ha-cards",
                ) =
                  """{"designId":"$id","title":"$id","revision":1,"catalogSystemId":"$catalog",""" +
                    """"ownerActorId":"$owner","collaborators":$collaborators,""" +
                    """"createdAtEpochMillis":$created,"updatedAtEpochMillis":$created,""" +
                    """"activeSubscribers":0,"unusableReason":${unusable?.let { "\"$it\"" } ?: "null"}}"""
                val designs =
                  listOf(
                    row("garage-door-octocat", "github:octocat", 0, 100),
                    row("garage-door-mallory", "github:mallory", 1, 30),
                    row("viewed", "github:mallory", 1, 200),
                    row("mallorys", "github:mallory", 0, 300),
                    row("good", "github:octocat", 0, 7),
                    row("broken", "github:octocat", 0, 400, unusable = "catalog gone"),
                    row("golden-tile", "github:octocat", 0, 500, catalog = "remote-m3"),
                  )
                call.respondText(
                  """{"designs":[${designs.joinToString(",")}],"trash":[]}""",
                  ContentType.Application.Json,
                )
              }
              post("/api/ui-builder/v1/requests") {
                assertEquals("secret", call.request.queryParameters["token"])
                val request =
                  Json.parseToJsonElement(call.receiveText()).jsonObject["request"]!!.jsonObject
                if (request["type"]!!.jsonPrimitive.content == "listCatalogs") {
                  return@post call.respondText(
                    """{"response":{"type":"catalogs","catalogs":[{"benchmark":""" +
                      """{"catalogSystemId":"ha-cards","catalogRevision":"sha256:published",""" +
                      """"nativeRuntimeId":"published-runtime"}}]}}""",
                  )
                }
                assertEquals("getDesignAccess", request["type"]!!.jsonPrimitive.content)
                val id = request["designId"]!!.jsonPrimitive.content
                if (accessForOwnerOnly && accessOf(id)?.contains("\"operator\"") == false) {
                  return@post call.respondText(
                    """{"schemaVersion":1,"requestId":"r","response":{"type":"error",""" +
                      """"error":{"code":"forbidden","message":"actor may not manage access"}}}""",
                    ContentType.Application.Json,
                  )
                }
                val access =
                  accessOf(id)
                    ?: return@post call.respondText(
                      """{"schemaVersion":1,"requestId":"r","response":{"type":"error",""" +
                        """"error":{"code":"notFound","message":"no such design"}}}""",
                      ContentType.Application.Json,
                    )
                call.respondText(
                  """{"schemaVersion":1,"requestId":"r","response":{"type":"designAccess",""" +
                    """"designId":"$id","access":$access}}""",
                  ContentType.Application.Json,
                )
              }
              // The card studio: a draft opened in UI Builder, and shared with its designer.
              put("/api/ui-builder/v1/designs/{id}") {
                opened += call.parameters["id"]!!
                call.respondText("created", status = HttpStatusCode.Created)
              }
              post("/ui-builder/{id}/access") {
                call.respondText("", status = HttpStatusCode.SeeOther)
              }
              for ((id, document) in
                listOf(
                  "handmade" to handmade,
                  // UI Builder exports it too (as pixels): the phone's copy is compiled here all
                  // the
                  // same.
                  "exported-handmade" to
                    JsonObject(handmade + ("id" to JsonPrimitive("exported-handmade"))),
                  "fitted-garage" to fittedGarage,
                  "sunlit" to sunlit,
                  "peeking" to peeking,
                  "mistyped" to mistyped,
                )) {
                get("/api/ui-builder/v1/designs/$id") {
                  call.respondText(document.toString(), ContentType.Application.Json)
                }
              }
              get("/api/ui-builder/v1/designs/{id}/assets/{key}") {
                val color =
                  if (call.parameters["key"] == "door") java.awt.Color.RED else java.awt.Color.GREEN
                call.respondBytes(picture(color), ContentType.Image.PNG)
              }
              // `wear`: a card design whose Small Wear widget exports and whose Large one doesn't.
              get("/api/ui-builder/v1/designs/{id}") {
                if (call.parameters["id"] in LIVE_IDS) {
                  designReads++
                  val revision = call.request.queryParameters["revision"]?.toLong() ?: liveRevision
                  return@get call.respondText(
                    """{"id":"${call.parameters["id"]}","revision":$revision,"title":"Live"}""",
                    ContentType.Application.Json,
                  )
                }
                // As UI Builder does: a design a person made themselves is private to them, so the
                // operator's token is refused it.
                if (accessForOwnerOnly && call.parameters["id"]!!.startsWith("garage-door-")) {
                  return@get call.respondText("forbidden", status = HttpStatusCode.Forbidden)
                }
                if (
                  call.parameters["id"] !in setOf("wear", "framed", "foreign", "dimmed", "wear-sun")
                ) {
                  return@get call.respondText("no such design", status = HttpStatusCode.NotFound)
                }
                val id = call.parameters["id"]!!
                call.respondText(
                  JsonObject(wearSource + ("id" to JsonPrimitive(id))).toString(),
                  ContentType.Application.Json,
                )
              }
              post("/api/ui-builder/v1/documents/export.rc") {
                val document = Json.parseToJsonElement(call.receiveText()).jsonObject
                if (document["id"]!!.jsonPrimitive.content.startsWith("fitted-garage-wear-")) {
                  return@post call.respondText(
                    "image export unsupported",
                    status = HttpStatusCode.UnprocessableEntity,
                  )
                }
                val root = document["nodes"]!!.jsonObject["root"]!!.jsonObject
                exportedWear += root["componentId"]!!.jsonPrimitive.content
                when (document["id"]!!.jsonPrimitive.content) {
                  "wear-wear-small" ->
                    call.respondBytes(wearSmall, ContentType.Application.OctetStream)
                  // An export the watch can't play: not a Remote Compose document at all. (A phone
                  // document is no longer a reliable stand-in, since Wear widgets now play core
                  // text.)
                  "wear-wear-large" ->
                    call.respondBytes(byteArrayOf(1, 2, 3), ContentType.Application.OctetStream)
                  // `framed`: its Wear widgets leave the container frame to the watch; `foreign`'s
                  // read values nothing supplies.
                  "framed-wear-small",
                  "framed-wear-large" ->
                    call.respondBytes(
                      wearSmallNaming("wear.container.horizontal_padding"),
                      ContentType.Application.OctetStream,
                    )
                  "foreign-wear-small" ->
                    call.respondBytes(
                      wearSmallNaming("somewhere.else"),
                      ContentType.Application.OctetStream,
                    )
                  // `dimmed`: its Wear widgets read the watch's ambient flag.
                  "dimmed-wear-small",
                  "dimmed-wear-large" ->
                    call.respondBytes(
                      wearSmallNaming(RcAmbientValue),
                      ContentType.Application.OctetStream,
                    )
                  "wear-sun-wear-small",
                  "wear-sun-wear-large" ->
                    call.respondBytes(
                      wearSmallNaming("HA:sun.sun.elevation"),
                      ContentType.Application.OctetStream,
                    )
                  // A name under the frame's prefix the watch doesn't fill.
                  "foreign-wear-large" ->
                    call.respondBytes(
                      wearSmallNaming("wear.container.opacity"),
                      ContentType.Application.OctetStream,
                    )
                  // A mobile document: not a Wear widget.
                  else -> call.respondBytes(template, ContentType.Application.OctetStream)
                }
              }
              get("/api/ui-builder/v1/designs/{id}/export.rc") {
                assertEquals("secret", call.request.queryParameters["token"])
                when (call.parameters["id"]) {
                  "good",
                  "mallorys",
                  "viewed",
                  "made",
                  "wear",
                  "framed",
                  "foreign",
                  "dimmed",
                  "exported-handmade",
                  "wear-sun" -> {
                    call.response.headers.append("X-UI-Builder-Revision", "3")
                    call.respondBytes(template, ContentType.Application.OctetStream)
                  }
                  // UI Builder's Remote JSON export of a design that names card theme roles: each
                  // the policy's `WearM3.<role>`, valued in the catalog's default (dark) theme.
                  "themed" -> {
                    call.response.headers.append("X-UI-Builder-Revision", "2")
                    call.respondBytes(
                      templateNamingColours(EXPORTED_ROLE_COLOURS),
                      ContentType.Application.OctetStream,
                    )
                  }
                  // Edited in UI Builder: revision 1 the template, revision 2 a themed export, and
                  // `live-broken` junk at revision 2.
                  "live",
                  "live-broken",
                  "live-flaky" -> {
                    exports++
                    exportGate?.let {
                      exportStarted.complete(Unit)
                      it.await()
                    }
                    // At the revision asked for, as UI Builder exports a pinned one; else the
                    // latest.
                    val revision =
                      call.request.queryParameters["revision"]?.toLong() ?: liveRevision
                    // `live-flaky`: UI Builder fails its first export of revision 2.
                    if (call.parameters["id"] == "live-flaky" && revision == 2L && flakyLeft > 0) {
                      flakyLeft--
                      return@get call.respondText(
                        "busy",
                        status = HttpStatusCode.ServiceUnavailable,
                      )
                    }
                    call.response.headers.append("X-UI-Builder-Revision", "$revision")
                    val bytes =
                      when {
                        revision < 2 -> template
                        call.parameters["id"] == "live-broken" && revision == 2L ->
                          byteArrayOf(1, 2, 3)
                        else -> templateNamingColours(EXPORTED_ROLE_COLOURS)
                      }
                    call.respondBytes(bytes, ContentType.Application.OctetStream)
                  }
                  // A picker role with no HA role: only a watch sets it.
                  "picker-role" ->
                    call.respondBytes(
                      templateNamingColours(mapOf("WearM3.onPrimary" to 0xFF210F48.toInt())),
                      ContentType.Application.OctetStream,
                    )
                  "bad" ->
                    call.respondBytes(byteArrayOf(1, 2, 3), ContentType.Application.OctetStream)
                  else -> call.respondText("no such design", status = HttpStatusCode.NotFound)
                }
              }
            }
          }
        }
        val http = createClient { followRedirects = false }
        val config =
          UiBuilderConfig(
            apiUrl = "http://uib",
            browserUrl = "https://b",
            token = "secret",
            adminReadToken = adminReadToken,
          )
        val github =
          GithubAuth(
            clientId = "id",
            clientSecret = "secret",
            publicUrl = "https://ha.example",
            sessionSecret = "session-secret",
            http = http,
          )
        val storeDir = Files.createTempDirectory("user-designs").toFile()
        val store = UserDesignStore(storeDir, clock = { 42 })
        application {
          designServer(
            LibraryHolder(libraryDir),
            UiBuilderIntegration(config, UiBuilderClient(config, http)),
            github,
            userDesigns = store,
            liveDesigns = liveDesigns,
            liveDesignsCheckMs = liveDesignsCheckMs,
          )
        }
        return Fixture(createClient { followRedirects = false }, github, storeDir, store)
      }

      /** The library as this server captures it on the JVM, which a compiled design is held to. */
      fun ApplicationTestBuilder.compilingFixture() =
        fixture(
          library(
            base =
              ee.schimke.ha.rc.CardDesignTemplates.capture(
                  ee.schimke.ha.rc.CommonCaptureHost(
                    ee.schimke.ha.designs.LibraryCaptureProfile.OPERATIONS,
                  ),
                  key,
                )
                .bytes,
          ),
        )
    }
  } asContextForEach
    {
      test("a phone card may read a card theme role only at its themes value") {
        val base =
          DecodedTemplate(
            listOf(Binding("light.s0.state", "text")),
            0,
            emptyMap(),
            emptyList(),
            null,
          )
        val light = CardDesignTemplates.paletteOf(key)
        val exported = templateNamingColours(EXPORTED_ROLE_COLOURS)
        // As UI Builder exports it: the default (dark) theme's colours, which no phone host
        // replaces.
        val unthemed = userTemplateProblem(exported, base, theme = light).orEmpty()
        assertTrue(unthemed.contains("WearM3.onSurface"), unthemed)
        // Without a theme to hold them to, no card theme role passes either.
        assertNotNull(userTemplateProblem(ThemeRoleColours.forTheme(exported, key), base))
        // Set to the theme's own: what the server publishes for it.
        assertNull(
          userTemplateProblem(ThemeRoleColours.forTheme(exported, key), base, theme = light),
        )
        // A picker role no HA role carries has no value per theme: still refused on a phone.
        val picker = templateNamingColours(mapOf("WearM3.onPrimary" to 0xFF210F48.toInt()))
        val problem =
          userTemplateProblem(ThemeRoleColours.forTheme(picker, key), base, theme = light).orEmpty()
        assertTrue(problem.contains("WearM3.onPrimary"), problem)
      }

      test("an export reading card theme roles publishes each theme in its own colours") {
        testApplication {
          val dark = "baked:Material3:dark"
          val f = fixture(library(themes = listOf(dark)))
          val published = f.publish("themed")
          assertEquals(HttpStatusCode.Created, published.status, published.bodyAsText())
          val designs = f.store.designs("octocat").filter { it.entry.key.surface == key.surface }
          assertEquals(setOf(key.theme, dark), designs.map { it.entry.key.theme }.toSet())
          for (design in designs) {
            val palette = CardDesignTemplates.paletteOf(design.entry.key).namedRoleColors()
            val bytes = assertNotNull(f.store.blob(design.entry.sha256))
            assertEquals(
              EXPORTED_ROLE_COLOURS.keys.associateWith { palette.getValue(it).toArgb() },
              namedColours(bytes, EXPORTED_ROLE_COLOURS.keys),
              design.entry.key.theme,
            )
          }
          // The light and dark copies differ: each draws its own theme.
          assertEquals(2, designs.map { it.entry.sha256 }.distinct().size)
        }
      }

      test("an export reading a picker role is refused for a phone") {
        testApplication {
          val f = fixture()
          val refused = f.publish("picker-role")
          assertEquals(HttpStatusCode.UnprocessableEntity, refused.status)
          assertTrue(refused.bodyAsText().contains("WearM3.onPrimary"))
        }
      }

      test("standard slot values must use the type the host pushes") {
        val base =
          DecodedTemplate(
            listOf(Binding("cover.s0.state", "text")),
            0,
            emptyMap(),
            emptyList(),
            null,
          )
        val problem = userTemplateProblem(wearSmallNaming("cover.s0.is_on"), base)
        assertTrue(problem.orEmpty().contains("cover.s0.is_on as the wrong type"), problem)
      }

      test("cell size bindings are allowed as floats and refused with wrong type") {
        val base =
          DecodedTemplate(
            listOf(Binding("light.s0.state", "text")),
            0,
            emptyMap(),
            emptyList(),
            null,
          )
        fun templateNaming(name: String, type: Int = RcNamedVariable.FLOAT_TYPE): ByteArray {
          val document = RcDocumentCodec.decode(template, RcWireLimits())
          val at = document.operations.indexOfFirst { it is RcLayoutContent } + 1
          val id = 4_000
          val ops = buildList {
            add(RcNamedVariable(id, type, "USER:$name"))
            if (type == RcNamedVariable.FLOAT_TYPE)
              add(RcFloatConstant(id, RcFloatWord.literal(8f)))
          }
          return RcDocumentCodec.encode(
            document.copy(
              operations = document.operations.take(at) + ops + document.operations.drop(at),
            ),
          )
        }
        assertNull(
          userTemplateProblem(
            templateNaming(ee.schimke.ha.rc.components.HaCellSize.WIDTH_DP),
            base,
          ),
        )
        assertNull(
          userTemplateProblem(
            templateNaming(ee.schimke.ha.rc.components.HaCellSize.HEIGHT_DP),
            base,
          ),
        )
        val problem =
          userTemplateProblem(
            templateNaming(
              ee.schimke.ha.rc.components.HaCellSize.WIDTH_DP,
              RcNamedVariable.INT_TYPE,
            ),
            base,
          )
        assertTrue(
          problem
            .orEmpty()
            .contains("${ee.schimke.ha.rc.components.HaCellSize.WIDTH_DP} as the wrong type"),
          problem,
        )
      }

      test("an edit in ui builder reaches the phone with no publish step") {
        testApplication {
          val dark = "baked:Material3:dark"
          val f = fixture(library(themes = listOf(dark)), liveDesigns = true)
          assertEquals(HttpStatusCode.Created, f.publish("live").status)
          val first = f.store.designs("octocat").filter { it.sourceDesignId == "live" }
          assertEquals(setOf(1L), first.map { it.revision }.toSet())
          val token = f.deviceToken()

          // Edited in UI Builder: the phone's next manifest read has revision 2, for every theme,
          // under
          // the same key, variant and id, each theme in its own colours.
          liveRevision = 2
          val manifest = f.client.manifest(token)
          val live = manifest.designs.filter { it.designId == "user:live" }
          assertEquals(first.map { it.entry.key }.toSet(), live.map { it.key }.toSet())
          val now = f.store.designs("octocat").filter { it.sourceDesignId == "live" }
          assertEquals(setOf(2L), now.map { it.revision }.toSet())
          assertEquals(now.map { it.entry }.toSet(), live.toSet())
          for (entry in live) {
            val palette = CardDesignTemplates.paletteOf(entry.key).namedRoleColors()
            val bytes = f.client.get("$API_BASE/blobs/${entry.sha256}.rc").bodyAsBytes()
            assertEquals(
              palette.getValue("WearM3.onSurface").toArgb(),
              namedColours(bytes, listOf("WearM3.onSurface")).getValue("WearM3.onSurface"),
            )
          }
          // A signed-in manifest with live designs is polled often; anyone's keeps the library's
          // TTL.
          assertEquals(LiveDesigns.MANIFEST_TTL_SECONDS, manifest.ttlSeconds)
          assertTrue(f.client.manifest().ttlSeconds > LiveDesigns.MANIFEST_TTL_SECONDS)

          // Unchanged since: within a minute no lookup at all, and no export.
          val (reads, exported) = designReads to exports
          f.client.manifest(token)
          f.myDesigns()
          assertEquals(reads to exported, designReads to exports)
        }
      }

      test("an edit that cant publish keeps the last good revision and isnt retried") {
        testApplication {
          // Checked on every read, so only the memory of the refusal keeps it from exporting again.
          val f = fixture(liveDesigns = true, liveDesignsCheckMs = 0)
          assertEquals(HttpStatusCode.Created, f.publish("live-broken").status)
          val published = f.myDesigns().single()
          assertEquals(1L, published.revision)

          liveRevision = 2
          // The list Home Assistant's account-designs proxy reads checks too.
          assertEquals(published.entry, f.myDesigns().single().entry)
          val exported = exports
          // Revision 2 is remembered as refused: later checks don't export it again.
          f.myDesigns()
          val token = f.deviceToken()
          val refusedManifest = f.client.manifest(token)
          val refusalNote = refusedManifest.refusals["user:live-broken"]
          assertNotNull(
            refusalNote,
            "signed-in manifest should surface refusal: ${refusedManifest.refusals}",
          )
          assertTrue(refusalNote.startsWith("r2: "), refusalNote)
          // Anonymous manifests never leak private live-design refusals.
          assertTrue(f.client.manifest().refusals.isEmpty())
          val pub = f.publications().single()
          assertEquals(2L, pub.refusal?.revision)
          assertTrue(pub.refusal?.message.orEmpty().isNotBlank())
          val myHtml = f.client.get("/my") { header(HttpHeaders.Cookie, f.cookie) }.bodyAsText()
          assertTrue(myHtml.contains("class=\"live-refusal\""), myHtml)
          assertTrue(myHtml.contains("r2 couldn't publish:"), myHtml)
          val historyHtml =
            f.client
              .get("/my/publications/${pub.id}") { header(HttpHeaders.Cookie, f.cookie) }
              .bodyAsText()
          assertTrue(historyHtml.contains("id=\"live-refusal\""), historyHtml)
          assertTrue(historyHtml.contains("Latest edit (r2) couldn't publish:"), historyHtml)

          assertEquals(exported, exports)
          assertEquals(published.entry, f.store.designs("octocat").single().entry)
          // Restoring r1 clears the refusal while pinned; following latest again rehydrates it
          // without
          // re-exporting r2.
          val r1Id = pub.revisions.single().id
          assertEquals(HttpStatusCode.OK, f.restore(published.entry.sha256, r1Id).status)
          assertNull(f.publications().single().refusal)
          assertTrue(f.client.manifest(token).refusals.isEmpty())
          val followed = f.follow(published.entry.sha256)
          assertEquals(2L, followed.refusal?.revision)
          assertTrue(
            f.client.manifest(token).refusals["user:live-broken"].orEmpty().startsWith("r2: "),
          )
          assertEquals(exported, exports)

          // A new revision is tried, publishes, and clears the refusal everywhere.
          liveRevision = 3
          assertEquals(3L, f.myDesigns().single().revision)
          assertTrue(f.client.manifest(token).refusals.isEmpty())
          assertNull(f.publications().single().refusal)
        }
      }

      test("a styled publications refusal is visible in publications api") {
        testApplication {
          val braun = "baked:Material3:light:style=braun"
          val f =
            fixture(library(themes = listOf(braun)), liveDesigns = true, liveDesignsCheckMs = 0)
          assertEquals(
            HttpStatusCode.Created,
            f.publish("live-broken", forKey = key.copy(theme = braun)).status,
          )
          liveRevision = 2
          f.myDesigns()
          val pub = f.publications().single()
          assertEquals("style=braun", pub.key.theme)
          assertEquals(2L, pub.refusal?.revision)
          assertTrue(pub.refusal?.message.orEmpty().isNotBlank())
        }
      }

      test("a compiled photo with controls design passes user template validation") {
        val coverKey =
          DesignKey(
            cardType = "tile",
            surface = DesignSurface.MobileApp,
            rcApiLevel = 8,
            shape = "domain=cover",
            theme = "baked:Material3:light",
          )
        val base =
          DecodedTemplate(
            listOf(
              Binding("cover.s0.state", "text"),
              Binding("cover.s0.current_position", "float"),
            ),
            0,
            emptyMap(),
            emptyList(),
            null,
          )
        val doc =
          json
            .parseToJsonElement(
              """
              {
                "schema": "compose-preview/ui-builder-document/v1",
                "id": "garage-e2e",
                "title": "Garage",
                "revision": 1,
                "catalogPin": {"systemId": "ha-cards"},
                "roots": ["stage"],
                "stateVariables": {
                  "cover.s0.is_on": {"type": "value", "valueType": "bool", "nullable": false, "initialValue": false},
                  "cover.s0.current_position": {"type": "value", "valueType": "float", "nullable": false, "initialValue": 0.0},
                  "HA:sun.sun.elevation": {"type": "value", "valueType": "float", "nullable": false, "initialValue": 45.0}
                },
                "assets": {"photo": {"mimeType": "image/png"}},
                "nodes": {
                  "stage": {
                    "id": "stage",
                    "componentId": "layout/box",
                    "properties": {},
                    "modifiers": [{"type": "size", "widthDp": 400, "heightDp": 240}],
                    "slots": {"children": ["bg", "controls"]}
                  },
                  "bg": {
                    "id": "bg",
                    "componentId": "asset/image",
                    "properties": {"assetKey": {"type": "string", "value": "photo"}},
                    "modifiers": [{"type": "size", "widthDp": 400, "heightDp": 240}],
                    "slots": {}
                  },
                  "controls": {
                    "id": "controls",
                    "componentId": "layout/column",
                    "properties": {},
                    "modifiers": [{"type": "offset", "xDp": 320, "yDp": 0}, {"type": "size", "widthDp": 80, "heightDp": 240}],
                    "slots": {"children": ["open"]}
                  },
                  "open": {
                    "id": "open",
                    "componentId": "ha-cards/button",
                    "properties": {
                      "name": {"type": "string", "value": "Open"},
                      "entityId": {"type": "string", "value": "cover.s0"},
                      "icon": {"type": "string", "value": "door"},
                      "action": {"type": "string", "value": "open_cover"}
                    },
                    "modifiers": [{"type": "size", "widthDp": 80, "heightDp": 120}],
                    "slots": {}
                  }
                }
              }
              """
                .trimIndent(),
            )
            .let { it as kotlinx.serialization.json.JsonObject }
        val png =
          java.io.ByteArrayOutputStream().use { out ->
            val img = java.awt.image.BufferedImage(4, 4, java.awt.image.BufferedImage.TYPE_INT_ARGB)
            javax.imageio.ImageIO.write(img, "png", out)
            out.toByteArray()
          }
        val compiled = UiBuilderDesignCompiler().compile(doc, mapOf("photo" to png), coverKey)
        val problem =
          userTemplateProblem(
            compiled,
            base,
            likeBase = true,
            theme = CardDesignTemplates.paletteOf(coverKey),
          )
        assertNull(
          problem,
          "Compiled PhotoWithControls design must pass userTemplateProblem: $problem",
        )
      }

      test("an export ui builder failed to serve is tried again at the next check") {
        testApplication {
          val f = fixture(liveDesigns = true, liveDesignsCheckMs = 0)
          assertEquals(HttpStatusCode.Created, f.publish("live-flaky").status)
          liveRevision = 2
          // UI Builder failed the export: not the design's fault, so it isn't remembered as
          // refused.
          assertEquals(1L, f.myDesigns().single().revision)
          assertEquals(0, flakyLeft)
          assertEquals(2L, f.myDesigns().single().revision)
        }
      }

      test("without live designs a published design stays at its revision") {
        testApplication {
          val f = fixture()
          assertEquals(HttpStatusCode.Created, f.publish("live").status)
          liveRevision = 2
          assertEquals(1L, f.myDesigns().single().revision)
          assertEquals(
            f.client.manifest().ttlSeconds,
            f.client.manifest(f.deviceToken()).ttlSeconds,
          )
        }
      }

      test("an older compiler version republishes at the same revision once") {
        testApplication {
          val f = fixture(liveDesigns = true, liveDesignsCheckMs = 0)
          // Stored at UI Builder's current revision (1), but by an older compiler (0).
          f.store.publish(
            "octocat",
            key.copy(variant = "garage"),
            template,
            1,
            "live",
            1,
            compilerVersion = 0,
          )
          assertEquals(0, exports)

          // Same revision, newer compiler: LiveDesigns republishes once and stamps the current
          // version.
          assertEquals(1L, f.myDesigns().single().revision)
          assertEquals(
            UiBuilderDesignCompiler.COMPILER_VERSION,
            f.store.designs("octocat").single().compilerVersion,
          )
          assertEquals(1, exports)

          // Subsequent refreshes at the same revision and compiler version do not re-export.
          f.myDesigns()
          f.client.manifest(f.deviceToken())
          assertEquals(1, exports)
        }
      }

      test("a pinned design with an older compiler version is left alone") {
        testApplication {
          val f = fixture(liveDesigns = true, liveDesignsCheckMs = 0)
          val stored =
            f.store.publish(
              "octocat",
              key.copy(variant = "garage"),
              template,
              1,
              "live",
              1,
              compilerVersion = 0,
            )
          f.store.record("octocat", stored, pinned = true)

          assertEquals(1L, f.myDesigns().single().revision)
          assertEquals(0, f.store.designs("octocat").single().compilerVersion)
          assertEquals(0, exports)
        }
      }

      test("an untouched theme copy does not cause repeated compiler upgrade republishes") {
        testApplication {
          val f = fixture(liveDesigns = true, liveDesignsCheckMs = 0)
          // Active theme copy and a stale theme copy that is no longer in the library, both at v0.
          f.store.publish(
            "octocat",
            key.copy(variant = "garage"),
            template,
            1,
            "live",
            1,
            compilerVersion = 0,
          )
          f.store.publish(
            "octocat",
            key.copy(variant = "garage", theme = "baked:Material3:removed"),
            template,
            1,
            "live",
            1,
            compilerVersion = 0,
          )
          assertEquals(0, exports)

          // First refresh upgrades the active theme copy to the current compiler version.
          f.myDesigns()
          assertEquals(1, exports)
          assertEquals(
            UiBuilderDesignCompiler.COMPILER_VERSION,
            f.store
              .designs("octocat")
              .first { it.entry.key == key.copy(variant = "garage") }
              .compilerVersion,
          )
          assertEquals(
            0,
            f.store
              .designs("octocat")
              .first { it.entry.key.theme == "baked:Material3:removed" }
              .compilerVersion,
          )

          // Subsequent refreshes must not loop because of the untouched stale theme copy.
          f.myDesigns()
          f.client.manifest(f.deviceToken())
          assertEquals(1, exports)
        }
      }

      test("a publication keeps only its last few revisions") {
        testApplication {
          val f = fixture()
          val total = UserDesignStore.MAX_HISTORY + 3L
          for (revision in 1..total) {
            assertEquals(
              HttpStatusCode.Created,
              f.publish("live", revision = revision).status,
            )
          }
          val design = f.myDesigns().single()
          assertEquals(total, design.revision)
          val history = f.historyOf(design.entry.sha256)
          assertEquals(
            (total downTo total - UserDesignStore.MAX_HISTORY + 1).toList(),
            history.revisions.map { it.revision },
          )
          assertEquals(listOf(total), history.revisions.filter { it.current }.map { it.revision })
          // The same revision published again is one entry, newest.
          assertEquals(
            HttpStatusCode.Created,
            f.publish("live", revision = total - 1).status,
          )
          val again = f.historyOf(f.myDesigns().single().entry.sha256).revisions
          assertEquals(UserDesignStore.MAX_HISTORY, again.size)
          assertEquals(listOf(total - 1, total), again.take(2).map { it.revision })
          assertTrue(again.first().current)
        }
      }

      test("a publish at an explicit revision is pinned until it follows the latest again") {
        testApplication {
          val f = fixture(liveDesigns = true, liveDesignsCheckMs = 0)
          liveRevision = 2
          assertEquals(HttpStatusCode.Created, f.publish("live", revision = 1).status)
          // UI Builder has revision 2 (and then 3), but the publication is pinned at 1.
          assertEquals(1L, f.myDesigns().single().revision)
          liveRevision = 3
          f.client.manifest(f.deviceToken())
          val pinned = f.myDesigns().single()
          assertEquals(1L, pinned.revision)
          assertTrue(f.historyOf(pinned.entry.sha256).pinned)

          // Following the latest again publishes it at once, and later edits follow.
          val followed = f.follow(pinned.entry.sha256)
          assertFalse(followed.pinned)
          assertEquals(listOf(3L, 1L), followed.revisions.map { it.revision })
          assertEquals(3L, f.myDesigns().single().revision)
          liveRevision = 4
          assertEquals(4L, f.myDesigns().single().revision)

          // A publish with no revision follows the latest too.
          assertEquals(HttpStatusCode.Created, f.publish("live", revision = 2).status)
          assertTrue(f.historyOf(f.myDesigns().single().entry.sha256).pinned)
          assertEquals(HttpStatusCode.Created, f.publish("live").status)
          assertFalse(f.historyOf(f.myDesigns().single().entry.sha256).pinned)
        }
      }

      test("restoring a kept revision serves it again pinned and shared as before") {
        testApplication {
          val dark = "baked:Material3:dark"
          val f =
            fixture(library(themes = listOf(dark)), liveDesigns = true, liveDesignsCheckMs = 0)
          assertEquals(HttpStatusCode.Created, f.publish("live").status)
          val first = f.store.designs("octocat").filter { it.wearOf == null }
          // A bad edit in UI Builder reaches the phone...
          liveRevision = 2
          val edited = f.myDesigns().filter { it.wearOf == null }
          assertEquals(setOf(2L), edited.map { it.revision }.toSet())
          val handle = edited.single { it.entry.key.theme == key.theme }
          f.client.post("/api/my/designs/${handle.entry.sha256}/share") {
            header(HttpHeaders.Cookie, f.cookie)
            setBody("""{"shared":true}""")
          }
          val history = f.historyOf(handle.entry.sha256)
          assertFalse(history.pinned)
          assertEquals(listOf(2L, 1L), history.revisions.map { it.revision })
          assertEquals(listOf(true, false), history.revisions.map { it.current })
          val earlier = history.revisions.last()
          assertEquals(
            first.single { it.entry.key.theme == key.theme }.entry.sha256,
            earlier.sha256,
          )

          // ...and is undone: revision 1, every theme, served again, still shared, and pinned.
          val restored = f.restore(handle.entry.sha256, earlier.id)
          assertEquals(HttpStatusCode.OK, restored.status, restored.bodyAsText())
          val design = json.decodeFromString(UserDesign.serializer(), restored.bodyAsText())
          assertEquals(earlier.sha256, design.entry.sha256)
          val now = f.store.designs("octocat").filter { it.wearOf == null }
          assertEquals(first.map { it.entry }.toSet(), now.map { it.entry }.toSet())
          // Only the theme that was shared is shared again: the dark copy stays private.
          assertEquals(
            mapOf(key.theme to true, dark to false),
            now.associate { it.entry.key.theme to it.shared },
          )
          val served =
            f.client.manifest().designs.filter { it.designId == "user:live" }.map { it.sha256 }
          assertTrue(served.containsAll(first.map { it.entry.sha256 }), "$served")
          assertTrue(edited.none { it.entry.sha256 in served }, "$served")
          val after = f.historyOf(design.entry.sha256)
          assertTrue(after.pinned)
          assertEquals(listOf(false, true), after.revisions.map { it.current })

          // A later edit doesn't replace it while it's pinned.
          liveRevision = 3
          assertEquals(
            setOf(1L),
            f.myDesigns().filter { it.wearOf == null }.map { it.revision }.toSet(),
          )

          // The browser page lists the versions, with the way back to the latest.
          val page =
            f.client.get("/my/publications/${f.idOf(design.entry.sha256)}") {
              header(HttpHeaders.Cookie, f.cookie)
            }
          assertEquals(HttpStatusCode.OK, page.status)
          val html = page.bodyAsText()
          assertTrue("Restore" in html && "/follow" in html && "r2" in html, html)
          val mine = f.client.get("/my") { header(HttpHeaders.Cookie, f.cookie) }.bodyAsText()
          assertTrue("pinned" in mine && "Previous versions" in mine, mine)

          // Following the latest again publishes revision 3 over it.
          val back =
            f.client.post("/my/publications/${f.idOf(design.entry.sha256)}/follow") {
              header(HttpHeaders.Cookie, f.cookie)
            }
          assertEquals(HttpStatusCode.Found, back.status)
          assertEquals(
            setOf(3L),
            f.myDesigns().filter { it.wearOf == null }.map { it.revision }.toSet(),
          )
          assertFalse(f.historyOf(f.myDesigns().first { it.wearOf == null }.entry.sha256).pinned)
        }
      }

      test("a restore while a live export runs isnt overwritten by it") {
        testApplication {
          val f = fixture(liveDesigns = true, liveDesignsCheckMs = 0)
          assertEquals(HttpStatusCode.Created, f.publish("live").status)
          liveRevision = 2
          val edited = f.myDesigns().single()
          assertEquals(2L, edited.revision)
          val earlier = f.historyOf(edited.entry.sha256).revisions.last()
          // Revision 3 is being exported when the person restores revision 1.
          liveRevision = 3
          val gate = CompletableDeferred<Unit>().also { exportGate = it }
          coroutineScope {
            val read = async { f.myDesigns() }
            exportStarted.await()
            assertEquals(HttpStatusCode.OK, f.restore(edited.entry.sha256, earlier.id).status)
            gate.complete(Unit)
            read.await()
          }
          exportGate = null
          val now = f.store.designs("octocat").single()
          assertEquals(1L, now.revision)
          assertTrue(f.historyOf(now.entry.sha256).pinned)
        }
      }

      test("a publications wear widgets are its own when another publishes the same bytes") {
        val store =
          UserDesignStore(Files.createTempDirectory("user-designs").toFile(), clock = { 42 })
        val container = DesignKey.WEAR_CONTAINERS.first()
        // The same card and Wear widget bytes under two variants.
        for (variant in listOf("porch", "garage")) {
          val card = store.publish("octocat", key.copy(variant = variant), template, 1, "live", 1)
          store.publishWear("octocat", card, mapOf(container to wearSmall))
          store.record("octocat", card, pinned = false)
        }
        val garage = key.copy(variant = "garage")
        val kept = store.publication("octocat", garage, null).history.single()
        assertEquals(
          setOf(garage, garage.forWearWidget(container)),
          kept.designs.map { it.entry.key }.toSet(),
        )
        // Garage moves on, without a Wear widget, then goes back: porch's designs are untouched.
        val next = store.publish("octocat", garage, byteArrayOf(9, 9), 1, "live", 2)
        store.publishWear("octocat", next, emptyMap())
        store.record("octocat", next, pinned = false)
        val id = store.publication("octocat", garage, null).id
        assertNotNull(store.restore("octocat", id, kept.id))
        assertEquals(
          listOf("garage", "garage", "porch", "porch"),
          store.designs("octocat").map { it.entry.key.variant }.sorted(),
        )
        assertEquals(
          kept.designs.map { it.entry }.toSet(),
          store
            .designs("octocat")
            .filter { it.entry.key.variant == "garage" }
            .map { it.entry }
            .toSet(),
        )
      }

      test("two publications of the same bytes keep their own history pin and restore") {
        testApplication {
          val f = fixture(liveDesigns = true, liveDesignsCheckMs = 0)
          // The same UI Builder design under two variants: the very same blobs.
          for (variant in listOf("porch", "garage")) {
            assertEquals(
              HttpStatusCode.Created,
              f.publish("live", variant = variant).status,
            )
          }
          liveRevision = 2
          val designs = f.myDesigns().filter { it.wearOf == null }
          assertEquals(setOf(2L), designs.map { it.revision }.toSet())
          assertEquals(1, designs.map { it.entry.sha256 }.distinct().size)
          val publications = f.publications().associateBy { it.key.variant }
          assertEquals(setOf("porch", "garage"), publications.keys)
          val garage = publications.getValue("garage")
          val porch = publications.getValue("porch")
          assertTrue(garage.id != porch.id)
          // /my links each to its own history.
          val mine = f.client.get("/my") { header(HttpHeaders.Cookie, f.cookie) }.bodyAsText()
          assertTrue(
            "/my/publications/${garage.id}" in mine && "/my/publications/${porch.id}" in mine,
          )

          // Restoring garage's revision 1 changes garage alone.
          val restored = f.restoreById(garage.id, garage.revisions.last().id)
          assertEquals(HttpStatusCode.OK, restored.status, restored.bodyAsText())
          val now =
            f.store
              .designs("octocat")
              .filter { it.wearOf == null }
              .associateBy { it.entry.key.variant }
          assertEquals(1L, now.getValue("garage").revision)
          assertEquals(2L, now.getValue("porch").revision)
          val after = f.publications().associateBy { it.key.variant }
          assertTrue(after.getValue("garage").pinned)
          assertFalse(after.getValue("porch").pinned)
          // Porch still follows UI Builder; garage stays pinned.
          liveRevision = 3
          val later =
            f.myDesigns().filter { it.wearOf == null }.associateBy { it.entry.key.variant }
          assertEquals(3L, later.getValue("porch").revision)
          assertEquals(1L, later.getValue("garage").revision)
          // Following garage again moves garage, by its own id.
          val followed =
            f.client.post("/my/publications/${garage.id}/follow") {
              header(HttpHeaders.Cookie, f.cookie)
            }
          assertEquals("/my/publications/${garage.id}", followed.headers[HttpHeaders.Location])
          assertFalse(f.publications().single { it.id == garage.id }.pinned)
          assertEquals(
            3L,
            f.store
              .designs("octocat")
              .single { it.wearOf == null && it.entry.key.variant == "garage" }
              .revision,
          )
        }
      }

      test("a styled publication follows its edits next to a pinned classic one") {
        testApplication {
          val braun = "style:braun:light"
          val f =
            fixture(library(themes = listOf(braun)), liveDesigns = true, liveDesignsCheckMs = 0)
          // The same design and variant in two card styles: Classic pinned at 1, Braun following.
          assertEquals(HttpStatusCode.Created, f.publish("live", revision = 1).status)
          val styled = f.publish("live", forKey = key.copy(theme = braun))
          assertEquals(HttpStatusCode.Created, styled.status, styled.bodyAsText())
          // A publication's key is in its card style: its theme is the style's name.
          val styles = f.publications().associate { it.key.theme to it.pinned }
          assertEquals(mapOf("classic" to true, "braun" to false), styles)
          liveRevision = 2
          val now =
            f.myDesigns()
              .filter { it.wearOf == null }
              .associate { it.entry.key.cardStyle to it.revision }
          assertEquals(mapOf("classic" to 1L, "braun" to 2L), now)
        }
      }

      test("only the owner sees or restores a publications history") {
        testApplication {
          val f = fixture(liveDesigns = true, liveDesignsCheckMs = 0)
          assertEquals(HttpStatusCode.Created, f.publish("live").status)
          liveRevision = 2
          val design = f.myDesigns().single()
          val earlier = f.historyOf(design.entry.sha256).revisions.last()
          val mallory = "design-server-session=" + f.github.sign("mallory|${Long.MAX_VALUE}")
          assertEquals(HttpStatusCode.NotFound, f.history(design.entry.sha256, mallory).status)
          assertEquals(
            HttpStatusCode.NotFound,
            f.restore(design.entry.sha256, earlier.id, mallory).status,
          )
          assertEquals(
            HttpStatusCode.Unauthorized,
            f.client.get("/api/my/publications/${f.idOf(design.entry.sha256)}").status,
          )
          // An id no kept revision has.
          assertEquals(HttpStatusCode.NotFound, f.restore(design.entry.sha256, "nope").status)
          // No longer theirs to publish in UI Builder: not theirs to restore either.
          liveOwner = "mallory"
          assertEquals(HttpStatusCode.Forbidden, f.restore(design.entry.sha256, earlier.id).status)
          assertEquals(design.entry, f.store.designs("octocat").single().entry)
        }
      }

      test("a publication from before history keeps what it served when next published") {
        val dir = Files.createTempDirectory("user-designs").toFile()
        val store = UserDesignStore(dir, clock = { 42 })
        // Published as the store did before it kept history: no record of the publication.
        store.publish("octocat", key.copy(variant = "garage"), template, 1, "live", 1)
        val handle = store.designs("octocat").single()
        assertEquals(emptyList(), store.publicationOf(handle)!!.history)
        assertFalse(store.pinned("octocat", handle.entry.key, null))

        val reopened = UserDesignStore(dir, clock = { 43 })
        val next =
          reopened.publish(
            "octocat",
            key.copy(variant = "garage"),
            wearSmall,
            1,
            "live",
            2,
          )
        reopened.record("octocat", next, pinned = false)
        val publication = reopened.publicationOf(next)!!
        assertEquals(listOf(1L, 2L), publication.history.map { it.revision })
        // Restorable after a restart, from the index on disk.
        val restored =
          UserDesignStore(dir).restore("octocat", publication.id, publication.history.first().id)
        assertEquals(handle.entry, restored?.entry)
        assertTrue(UserDesignStore(dir).pinned("octocat", next.entry.key, null))
      }

      test("the served serial never falls across unsharing and restarts") {
        val lib = DesignLibrary.load(library())
        val dir = Files.createTempDirectory("user-designs").toFile()
        val store = UserDesignStore(dir, clock = { 42 })
        val seen = mutableListOf<Pair<Long, Long>>()
        fun record(s: UserDesignStore) {
          seen += lib.serialFor(s, null) to lib.serialFor(s, "octocat")
        }

        record(store)
        val design = store.publish("octocat", key.copy(variant = "garage"), template, 1, "good", 3)
        record(store)
        store.share("octocat", design.entry.sha256, true)
        record(store)
        // The last shared design goes private: anyone's manifest loses it, but not its serial.
        store.share("octocat", design.entry.sha256, false)
        record(store)
        // A restart reads the persisted revisions back.
        record(UserDesignStore(dir, clock = { 42 }))

        seen.zipWithNext().forEach { (before, after) ->
          assertTrue(after.first >= before.first, "anonymous serial fell: $seen")
          assertTrue(after.second >= before.second, "signed-in serial fell: $seen")
        }
        assertTrue(seen.last().first > seen.first().first, "unsharing still raised it: $seen")
        // A private publish leaves everyone else's manifest the library's, signature and all.
        assertEquals(5, seen[1].first)
      }

      test("an index from before shared revisions keeps its anonymous serial") {
        val lib = DesignLibrary.load(library())
        val dir = Files.createTempDirectory("user-designs").toFile()
        val store = UserDesignStore(dir, clock = { 42 })
        val design = store.publish("octocat", key.copy(variant = "garage"), template, 1, "good", 3)
        store.share("octocat", design.entry.sha256, true)
        // As an older server wrote it: anyone's serial was library + revision.
        val index = File(dir, "index.json")
        index.writeText(index.readText().replace(Regex(""",?\s*"sharedRevision":\s*\d+"""), ""))
        val legacy = UserDesignStore(dir, clock = { 42 })
        assertEquals(5 + legacy.revision, lib.serialFor(legacy, null))
      }

      test("publishing needs sign in") {
        testApplication {
          val f = fixture()
          val response =
            f.client.post("/api/my/designs") {
              contentType(ContentType.Application.Json)
              setBody(publishBody("good"))
            }
          assertEquals(HttpStatusCode.Unauthorized, response.status)
        }
      }

      test("a published design is private until shared") {
        testApplication {
          val f = fixture()
          val published = f.publish("good")
          assertEquals(HttpStatusCode.Created, published.status)
          val design = json.decodeFromString(UserDesign.serializer(), published.bodyAsText())
          assertEquals("github:octocat", design.entry.author)
          assertEquals(key.copy(variant = "garage"), design.entry.key)
          assertEquals(3, design.revision)
          assertFalse(design.shared)

          // Anyone: the library alone, exactly as published.
          val anonymous = f.client.manifest()
          assertEquals(5, anonymous.serial)
          assertEquals(1, anonymous.designs.size)

          // Its author's device: the library plus their private variant, at a higher serial.
          val token =
            json
              .parseToJsonElement(
                f.client
                  .post("/api/my/device-token") { header(HttpHeaders.Cookie, f.cookie) }
                  .bodyAsText(),
              )
              .jsonObject["token"]!!
              .jsonPrimitive
              .content
          assertEquals("octocat", f.github.deviceLogin(token))
          val own = f.client.manifest(token)
          assertTrue(own.serial > anonymous.serial)
          assertEquals(design.entry, own.designs.single { it.author == "github:octocat" })
          assertContentEquals(
            template,
            f.client.get("$API_BASE/blobs/${design.entry.sha256}.rc").bodyAsBytes(),
          )

          // Shared: in everyone's manifest.
          val share =
            f.client.post("/api/my/designs/${design.entry.sha256}/share") {
              header(HttpHeaders.Cookie, f.cookie)
              setBody("""{"shared":true}""")
            }
          assertEquals(HttpStatusCode.OK, share.status)
          assertTrue(f.client.manifest().designs.any { it == design.entry })
        }
      }

      test("a card set to a private design resolves to it for its owner until its shared") {
        testApplication {
          val f = fixture()
          val design =
            json.decodeFromString(UserDesign.serializer(), f.publish("good").bodyAsText())
          suspend fun resolve(token: String?, player: Boolean = false): CardMatch? {
            val size = if (player) ""","player":{"density":1,"fontScale":1}""" else ""
            val response =
              f.client.post("/api/cards/resolve") {
                token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
                contentType(ContentType.Application.Json)
                setBody(
                  """{"card":{"type":"tile","entity":"light.kitchen"},"palette":"Material3",""" +
                    """"dark":false,"designId":"${design.entry.stableDesignId}"$size}""",
                )
              }
            return if (response.status == HttpStatusCode.OK) {
              json.decodeFromString(CardMatch.serializer(), response.bodyAsText())
            } else {
              null
            }
          }
          val token = f.deviceToken()
          assertEquals("garage", assertNotNull(resolve(token)).key.variant)
          assertTrue(resolve(null)?.key?.variant != "garage")
          assertTrue(resolve("someone-elses")?.key?.variant != "garage")
          // A small player's copy of it is made and served like any other.
          val small = assertNotNull(resolve(token, player = true))
          assertEquals("garage", small.key.variant)
          assertTrue(small.notes.none { "Couldn't simplify" in it }, "${small.notes}")
          assertEquals(HttpStatusCode.OK, f.client.get(small.blob).status)

          f.client.post("/api/my/designs/${design.entry.sha256}/share") {
            header(HttpHeaders.Cookie, f.cookie)
            setBody("""{"shared":true}""")
          }
          assertEquals("garage", assertNotNull(resolve(null)).key.variant)
        }
      }

      test("with the hosts sign in my pages follow its session and only its cookie is sent") {
        testApplication {
          val forwarded = mutableListOf<String?>()
          externalServices {
            hosts("http://preview") {
              routing {
                get(GithubAuth.HOST_WHOAMI_PATH) {
                  val cookie = call.request.headers[HttpHeaders.Cookie]
                  forwarded += cookie
                  if (cookie == "__Host-cp_gh_auth=live")
                    call.respondText(
                      """{"login":"octocat","guest":false}""",
                      ContentType.Application.Json,
                    )
                  else call.respondText("Not signed in.", status = HttpStatusCode.Unauthorized)
                }
              }
            }
          }
          val github =
            GithubAuth(
              GithubAuth.SignIn.Host("http://preview"),
              sessionSecret = "session-secret",
              http = createClient { followRedirects = false },
            )
          val store = UserDesignStore(Files.createTempDirectory("user-designs").toFile())
          application {
            designServer(LibraryHolder(library()), github = github, userDesigns = store)
          }
          val browser = createClient { followRedirects = false }

          // Signed out: sign-in is the host's, and an anonymous request never asks it.
          val signedOut = browser.get("/my")
          assertEquals(HttpStatusCode.Found, signedOut.status)
          assertEquals("/auth/github/start?return=%2Fmy", signedOut.headers[HttpHeaders.Location])
          assertEquals(
            "/auth/github/start?return=%2Fmy",
            browser.get(GithubAuth.START_PATH).headers[HttpHeaders.Location],
          )
          assertEquals(HttpStatusCode.Unauthorized, browser.get("/api/my/studio").status)
          assertTrue(forwarded.isEmpty())

          val session = "__Host-cp_gh_auth=live; design-server-edit=other"
          val page = browser.get("/my") { header(HttpHeaders.Cookie, session) }
          assertEquals(HttpStatusCode.OK, page.status)
          assertTrue("octocat" in page.bodyAsText())
          assertEquals("__Host-cp_gh_auth=live", forwarded.last(), "only the host's session cookie")

          // A sibling host's page (same site, so the cookie goes along) is refused; this host's
          // isn't.
          for (path in
            listOf("/api/my/device-token", "/my/device-token", "/my/designs/abc/share")) {
            val sibling =
              browser.post(path) {
                header(HttpHeaders.Cookie, session)
                header(HttpHeaders.Host, "ha.coo.ee")
                header(HttpHeaders.Origin, "https://preview.coo.ee")
              }
            assertEquals(HttpStatusCode.Forbidden, sibling.status, path)
          }
          val minted =
            browser.post("/api/my/device-token") {
              header(HttpHeaders.Cookie, session)
              // As Caddy forwards it: the browser's host, and its page's origin.
              header(HttpHeaders.Host, "ha.coo.ee")
              header(HttpHeaders.Origin, "https://ha.coo.ee")
            }
          assertEquals(HttpStatusCode.OK, minted.status)
          val token =
            json.parseToJsonElement(minted.bodyAsText()).jsonObject["token"]!!.jsonPrimitive
          assertEquals("octocat", github.deviceLogin(token.content))

          val ended = browser.get("/my") { header(HttpHeaders.Cookie, "__Host-cp_gh_auth=ended") }
          assertEquals(HttpStatusCode.Found, ended.status)
          assertEquals(
            HttpStatusCode.Unauthorized,
            browser
              .post("/api/my/device-token") { header(HttpHeaders.Cookie, "cp_gh_auth=ended") }
              .status,
          )
        }
      }

      test("behind a trusted proxy the header is who is signed in") {
        testApplication {
          val github =
            GithubAuth.fromEnvironment(
              mapOf("TRUSTED_USER_HEADER" to "X-Remote-User-Name"),
              createClient {},
              keyDir = Files.createTempDirectory("keys").toFile(),
            )!!
          val store = UserDesignStore(Files.createTempDirectory("user-designs").toFile())
          application {
            designServer(LibraryHolder(library()), github = github, userDesigns = store)
          }
          val browser = createClient { followRedirects = false }

          val page = browser.get("/my") { header("X-Remote-User-Name", "yuri") }
          assertEquals(HttpStatusCode.OK, page.status)
          assertTrue("yuri" in page.bodyAsText())
          assertEquals(null, github.signOutPath, "the proxy's sign-in has no sign-out here")
          val minted = browser.post("/api/my/device-token") { header("X-Remote-User-Name", "yuri") }
          assertEquals(HttpStatusCode.OK, minted.status)

          // Nobody named: no sign-in of its own to send them to.
          val anonymous = browser.get("/my")
          assertEquals(HttpStatusCode.Found, anonymous.status)
          assertEquals(HttpStatusCode.Unauthorized, browser.get(GithubAuth.START_PATH).status)
          assertEquals(HttpStatusCode.Unauthorized, browser.post("/api/my/device-token").status)
        }
      }

      test("a trusted header is one way to sign in") {
        val failure = runCatching {
          GithubAuth.fromEnvironment(
            mapOf("TRUSTED_USER_HEADER" to "X-Remote-User-Name", "HOST_SIGN_IN_URL" to "http://x"),
            HttpClient(),
            keyDir = Files.createTempDirectory("keys").toFile(),
          )
        }
          .exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
      }

      test("the app signs in with pkce and gets a device token") {
        testApplication {
          externalServices {
            hosts("http://preview") {
              routing {
                get(GithubAuth.HOST_WHOAMI_PATH) {
                  if (call.request.headers[HttpHeaders.Cookie] == "__Host-cp_gh_auth=live")
                    call.respondText(
                      """{"login":"octocat","guest":false}""",
                      ContentType.Application.Json,
                    )
                  else call.respondText("Not signed in.", status = HttpStatusCode.Unauthorized)
                }
              }
            }
          }
          val github =
            GithubAuth(
              GithubAuth.SignIn.Host("http://preview"),
              sessionSecret = "session-secret",
              http = createClient { followRedirects = false },
            )
          val store = UserDesignStore(Files.createTempDirectory("user-designs").toFile())
          application {
            designServer(LibraryHolder(library()), github = github, userDesigns = store)
          }
          val browser = createClient { followRedirects = false }
          val verifier = "v".repeat(20) + "erifier-of-forty-three-chars"
          val request = parameters {
            append("response_type", "code")
            append("client_id", "harc")
            append("redirect_uri", "rcha://auth-callback")
            append("state", "the-state")
            append("code_challenge", AppSignIn.challengeOf(verifier))
            append("code_challenge_method", "S256")
          }
          val query = request.formUrlEncode()

          // Signed out, it signs in first and comes back to the same request.
          val signIn = browser.get("${AppSignIn.AUTHORIZE_PATH}?$query")
          assertEquals(HttpStatusCode.Found, signIn.status)
          assertTrue(
            signIn.headers[HttpHeaders.Location]!!.startsWith(
              "/auth/github/start?return=%2Fmy%2Foauth",
            ),
          )
          // A redirect elsewhere, or no PKCE, is refused outright.
          val elsewhere = query.replace("rcha%3A%2F%2Fauth-callback", "https%3A%2F%2Fevil.example")
          assertEquals(
            HttpStatusCode.BadRequest,
            browser.get("${AppSignIn.AUTHORIZE_PATH}?$elsewhere").status,
          )

          val session = "__Host-cp_gh_auth=live"
          val consent =
            browser.get("${AppSignIn.AUTHORIZE_PATH}?$query") {
              header(HttpHeaders.Cookie, session)
            }
          assertEquals(HttpStatusCode.OK, consent.status)
          assertTrue("octocat" in consent.bodyAsText())

          val sibling =
            browser.submitForm(AppSignIn.AUTHORIZE_PATH, request) {
              header(HttpHeaders.Cookie, session)
              header(HttpHeaders.Host, "ha.coo.ee")
              header(HttpHeaders.Origin, "https://preview.coo.ee")
            }
          assertEquals(HttpStatusCode.Forbidden, sibling.status)
          val approved =
            browser.submitForm(AppSignIn.AUTHORIZE_PATH, request) {
              header(HttpHeaders.Cookie, session)
              header(HttpHeaders.Host, "ha.coo.ee")
              header(HttpHeaders.Origin, "https://ha.coo.ee")
            }
          assertEquals(HttpStatusCode.Found, approved.status)
          val callback = approved.headers[HttpHeaders.Location]!!
          assertTrue(callback.startsWith("rcha://auth-callback?code="), callback)
          assertTrue(callback.endsWith("&state=the-state"), callback)
          val code = callback.substringAfter("code=").substringBefore('&')

          fun exchange(code: String, verifier: String) = parameters {
            append("grant_type", "authorization_code")
            append("code", code)
            append("redirect_uri", "rcha://auth-callback")
            append("client_id", "harc")
            append("code_verifier", verifier)
          }
          // The wrong verifier spends the code too.
          val stolen = browser.submitForm(AppSignIn.TOKEN_PATH, exchange(code, "x".repeat(43)))
          assertEquals(HttpStatusCode.BadRequest, stolen.status)
          assertEquals(
            HttpStatusCode.BadRequest,
            browser.submitForm(AppSignIn.TOKEN_PATH, exchange(code, verifier)).status,
          )

          val again =
            browser.submitForm(AppSignIn.AUTHORIZE_PATH, request) {
              header(HttpHeaders.Cookie, session)
              header(HttpHeaders.Host, "ha.coo.ee")
              header(HttpHeaders.Origin, "https://ha.coo.ee")
            }
          val fresh =
            again.headers[HttpHeaders.Location]!!.substringAfter("code=").substringBefore('&')
          val tokens = browser.submitForm(AppSignIn.TOKEN_PATH, exchange(fresh, verifier))
          assertEquals(HttpStatusCode.OK, tokens.status)
          val body = json.parseToJsonElement(tokens.bodyAsText()).jsonObject
          assertEquals("Bearer", body["token_type"]!!.jsonPrimitive.content)
          assertEquals("octocat", github.deviceLogin(body["access_token"]!!.jsonPrimitive.content))
          assertEquals(
            HttpStatusCode.BadRequest,
            browser.submitForm(AppSignIn.TOKEN_PATH, exchange(fresh, verifier)).status,
            "a code is single-use",
          )
        }
      }

      test("the host sign ins device token key is made once and kept") {
        val dir = Files.createTempDirectory("user-designs").toFile()
        val key = GithubAuth.storedKey(dir)
        assertTrue(key.length >= 32)
        assertEquals(key, GithubAuth.storedKey(dir))
        assertEquals(
          "rw-------",
          java.nio.file.attribute.PosixFilePermissions.toString(
            Files.getPosixFilePermissions(File(dir, "device-token-key").toPath()),
          ),
        )
      }

      test("a device token cannot mint another") {
        testApplication {
          val f = fixture()
          val token = f.github.deviceToken("octocat")
          val response =
            f.client.post("/api/my/device-token") {
              header(HttpHeaders.Authorization, "Bearer $token")
            }
          assertEquals(HttpStatusCode.Unauthorized, response.status)
          assertNull(f.github.deviceLogin(token + "x"))
        }
      }

      test("a wear widget that leaves its frame to the watch is kept") {
        testApplication {
          val f = fixture()
          assertEquals(HttpStatusCode.Created, f.publish("framed").status)
          val wear =
            UserDesignStore(f.storeDir)
              .designs("octocat")
              .mapNotNull { it.entry.key.container }
              .toSet()
          assertEquals(setOf(DesignKey.WEAR_SMALL, DesignKey.WEAR_LARGE), wear)
        }
      }

      test("a wear widget says whether it reads the watchs ambient flag") {
        testApplication {
          val f = fixture()
          assertEquals(HttpStatusCode.Created, f.publish("dimmed").status)
          val dimmed =
            UserDesignStore(f.storeDir).designs("octocat").filter { it.entry.key.container != null }
          assertEquals(2, dimmed.size)
          assertTrue(dimmed.all { it.readsAmbient == true })
          val card =
            UserDesignStore(f.storeDir).designs("octocat").single { it.entry.key.container == null }
          assertNull(card.readsAmbient, "a card design isn't a Wear widget")
          assertFalse(
            "ambient-note" in
              f.client.get("/my") { header(HttpHeaders.Cookie, f.cookie) }.bodyAsText(),
          )

          // One that doesn't still publishes, and the page says what it means on the watch.
          assertEquals(HttpStatusCode.Created, f.publish("wear").status)
          val plain =
            UserDesignStore(f.storeDir).designs("octocat").filter {
              it.entry.key.container != null && it.readsAmbient == false
            }
          assertTrue(plain.isNotEmpty())
          val page = f.client.get("/my") { header(HttpHeaders.Cookie, f.cookie) }.bodyAsText()
          assertTrue("ambient-note" in page && RcAmbientValue in page, page)
        }
      }

      test("a wear widget reading a value nothing supplies is left out") {
        testApplication {
          val f = fixture()
          assertEquals(HttpStatusCode.Created, f.publish("foreign").status)
          assertTrue(
            UserDesignStore(f.storeDir).designs("octocat").none { it.entry.key.container != null },
          )
        }
      }

      test("wear widgets may read shared sun elevation") {
        testApplication {
          val f = fixture()
          assertEquals(HttpStatusCode.Created, f.publish("wear-sun").status)
          assertEquals(
            setOf(DesignKey.WEAR_SMALL, DesignKey.WEAR_LARGE),
            UserDesignStore(f.storeDir)
              .designs("octocat")
              .mapNotNull { it.entry.key.container }
              .toSet(),
          )
        }
      }

      test("a card design gets the wear widgets that export and they share with it") {
        testApplication {
          val f = fixture()
          val published = f.publish("wear")
          assertEquals(HttpStatusCode.Created, published.status)
          val card = json.decodeFromString(UserDesign.serializer(), published.bodyAsText())
          assertEquals(listOf(HaCardsSeed.WEAR_SMALL, HaCardsSeed.WEAR_LARGE), exportedWear)

          // The Small one plays as a Wear widget; the Large export didn't, so there is none.
          val store = UserDesignStore(f.storeDir)
          val wear = store.designs("octocat").single { it.entry.key.container != null }
          assertEquals(card.entry.key.forWearWidget(DesignKey.WEAR_SMALL), wear.entry.key)
          assertEquals(card.entry.sha256, wear.wearOf)
          assertEquals(card.revision, wear.revision)
          assertContentEquals(wearSmall, store.blob(wear.entry.sha256))
          assertFalse(wear.shared)

          // Shared with its card, so everyone's manifest has both.
          f.client.post("/api/my/designs/${card.entry.sha256}/share") {
            header(HttpHeaders.Cookie, f.cookie)
            setBody("""{"shared":true}""")
          }
          val shared = f.client.manifest().designs.filter { it.author == "github:octocat" }
          assertEquals(setOf(card.entry.key, wear.entry.key), shared.map { it.key }.toSet())

          // Unsharing from the Wear widget's own row unshares its card too: one group.
          f.client.post("/api/my/designs/${wear.entry.sha256}/share") {
            header(HttpHeaders.Cookie, f.cookie)
            setBody("""{"shared":false}""")
          }
          assertTrue(f.client.manifest().designs.none { it.author == "github:octocat" })

          // A republish whose Wear widgets no longer export drops the stale one.
          f.publish("good")
          assertTrue(
            UserDesignStore(f.storeDir).designs("octocat").none { it.entry.key.container != null },
          )
        }
      }

      test("bad designs are refused") {
        testApplication {
          val f = fixture()
          assertEquals(HttpStatusCode.UnprocessableEntity, f.publish("bad").status)
          assertTrue("can't be published" in f.publish("bad").bodyAsText())
          // Nobody can say who edits it, so it isn't published.
          assertEquals(HttpStatusCode.Forbidden, f.publish("missing").status)
          assertEquals(
            HttpStatusCode.BadRequest,
            f.publish("good", variant = "default").status,
          )
          assertEquals(
            HttpStatusCode.BadRequest,
            f.publish("good", variant = "Not OK").status,
          )
          assertEquals(
            HttpStatusCode.UnprocessableEntity,
            f.publish("good", forKey = key.copy(cardType = "gauge")).status,
          )
        }
      }

      test("republishing replaces and the store survives a restart") {
        testApplication {
          val f = fixture()
          f.publish("good")
          f.publish("good")
          val reloaded = UserDesignStore(f.storeDir)
          assertEquals(1, reloaded.designs("octocat").size)
          assertEquals(2, reloaded.revision)
          assertNotNull(reloaded.blob(reloaded.designs("octocat").single().entry.sha256))
          assertTrue(reloaded.designs("someone-else").isEmpty())
        }
      }

      test("the my page lists designs and mints a token") {
        testApplication {
          val f = fixture()
          assertEquals(HttpStatusCode.Found, f.client.get("/my").status)
          f.publish("good")
          val page = f.client.get("/my") { header(HttpHeaders.Cookie, f.cookie) }.bodyAsText()
          assertTrue("garage" in page)
          assertTrue("Share" in page)
          val withToken =
            f.client.post("/my/device-token") { header(HttpHeaders.Cookie, f.cookie) }.bodyAsText()
          assertTrue("device-token" in withToken)
        }
      }

      test("the my page publishes from a form") {
        testApplication {
          val f = fixture()
          val base = DesignLibrary.idOf(key)
          val done =
            f.client.submitForm(
              "/my/designs",
              parameters {
                append("designId", "good")
                append("base", base)
                append("variant", "garage")
              },
            ) {
              header(HttpHeaders.Cookie, f.cookie)
            }
          assertEquals(HttpStatusCode.Found, done.status)
          assertEquals("/my", done.headers[HttpHeaders.Location])
          val refused =
            f.client.submitForm(
              "/my/designs",
              parameters {
                append("designId", "bad")
                append("base", base)
                append("variant", "garage")
              },
            ) {
              header(HttpHeaders.Cookie, f.cookie)
            }
          assertEquals(HttpStatusCode.UnprocessableEntity, refused.status)
          assertTrue("role=\"alert\"" in refused.bodyAsText())
        }
      }

      test("a design can be made for one kind of device") {
        testApplication {
          val f = fixture()
          val body =
            """{"designId":"good","variant":"boiler","key":${
        Json.encodeToString(DesignKey.serializer(), key)
      },"device":{"integration":"vaillant","model":"ecoTEC*"}}"""
          val published =
            f.client.post("/api/my/designs") {
              header(HttpHeaders.Cookie, f.cookie)
              contentType(ContentType.Application.Json)
              setBody(body)
            }
          assertEquals(HttpStatusCode.Created, published.status)
          val design = json.decodeFromString(UserDesign.serializer(), published.bodyAsText())
          assertEquals(
            ee.schimke.ha.design.DeviceMatch(integration = "vaillant", model = "ecotec*"),
            design.entry.device,
          )
          // A generic design for the same key sits beside it rather than replacing it.
          f.publish("good", variant = "boiler")
          assertEquals(2, UserDesignStore(f.storeDir).designs("octocat").size)
          // The same match in other letter case replaces it rather than adding a third.
          val recased =
            f.client.post("/api/my/designs") {
              header(HttpHeaders.Cookie, f.cookie)
              contentType(ContentType.Application.Json)
              setBody(body.replace("vaillant", "Vaillant").replace("ecoTEC*", "ECOTEC*"))
            }
          assertEquals(HttpStatusCode.Created, recased.status)
          assertEquals(2, UserDesignStore(f.storeDir).designs("octocat").size)
          val empty =
            f.client.post("/api/my/designs") {
              header(HttpHeaders.Cookie, f.cookie)
              contentType(ContentType.Application.Json)
              setBody(body.replace("""{"integration":"vaillant","model":"ecoTEC*"}""", "{}"))
            }
          assertEquals(HttpStatusCode.BadRequest, empty.status)
        }
      }

      test("a published design is one design id across its keys with its ui builder title") {
        testApplication {
          val f = fixture()
          val published = f.publish("wear")
          val design = json.decodeFromString(UserDesign.serializer(), published.bodyAsText())
          assertEquals("user:wear", design.entry.designId)
          assertEquals("Tile", design.entry.title)
          // Its Wear widget designs are the same design on another surface.
          val all = UserDesignStore(f.storeDir).designs("octocat")
          assertTrue(all.size > 1)
          assertTrue(all.all { it.entry.designId == "user:wear" })
          // A design UI Builder can't describe still gets its id, untitled.
          val untitled =
            json.decodeFromString(
              UserDesign.serializer(),
              f.publish("good", variant = "g").bodyAsText(),
            )
          assertEquals("user:good", untitled.entry.designId)
          assertEquals(null, untitled.entry.title)
        }
      }

      test("a design published before ids is served with one") {
        val store =
          UserDesignStore(Files.createTempDirectory("user-designs").toFile(), clock = { 7 })
        val design = store.publish("octocat", key.copy(variant = "garage"), template, 1, "good", 3)
        val old = design.copy(entry = design.entry.copy(designId = null))
        assertEquals("user:good", old.served.designId)
        assertEquals(design.entry, design.served)
        // Nothing to name it by: served as stored.
        assertEquals(null, old.copy(sourceDesignId = null).served.designId)
      }

      test("only a design they own or edit publishes") {
        testApplication {
          val f = fixture()
          // Someone else's private design: the operator token could read it, but it isn't theirs.
          val foreign = f.publish("mallorys")
          assertEquals(HttpStatusCode.Forbidden, foreign.status)
          assertTrue("own or edit" in foreign.bodyAsText())
          // Shared with them to view is still not theirs to publish.
          assertEquals(HttpStatusCode.Forbidden, f.publish("viewed").status)
          assertTrue(UserDesignStore(f.storeDir).designs("octocat").isEmpty())
        }
      }

      test("a design the server made for them publishes and is listed for the app") {
        testApplication {
          val f = fixture()
          val token = f.github.deviceToken("octocat")
          // UI Builder records the server as its owner and shares it with nobody it can name here.
          assertEquals(HttpStatusCode.Forbidden, f.publish("made").status)
          // The server recorded who it made it for (the card studio does, on opening a draft).
          f.store.recordMade("octocat", "made", cardType = "tile")
          assertEquals(HttpStatusCode.Created, f.publish("made").status)
          // The app lists what it can publish with its device token; nobody else sees it.
          val listed =
            f.client.get("/api/my/studio") { header(HttpHeaders.Authorization, "Bearer $token") }
          assertEquals(HttpStatusCode.OK, listed.status)
          val made =
            json.decodeFromString(ListSerializer(MadeDesign.serializer()), listed.bodyAsText())
          assertEquals(listOf(MadeDesign("made", "octocat", "tile", 42)), made)
          assertEquals(HttpStatusCode.Unauthorized, f.client.get("/api/my/studio").status)
          // Recording it doesn't move anyone's manifest.
          assertEquals(5, f.client.manifest().serial)
        }
      }

      test("the designs they own or edit in ui builder are listed for the app too") {
        testApplication {
          val f = fixture(adminReadToken = "admin-read")
          f.store.recordMade("octocat", "made", cardType = "tile")
          // Made by this server and owned in UI Builder too: listed once, as the server recorded
          // it.
          f.store.recordMade("octocat", "good", cardType = "tile")
          suspend fun studio(login: String): List<MadeDesign> {
            val listed =
              f.client.get("/api/my/studio") {
                header(HttpHeaders.Authorization, "Bearer ${f.github.deviceToken(login)}")
              }
            assertEquals(HttpStatusCode.OK, listed.status, listed.bodyAsText())
            return json.decodeFromString(
              ListSerializer(MadeDesign.serializer()),
              listed.bodyAsText(),
            )
          }
          assertEquals(
            listOf(
              MadeDesign("garage-door-octocat", "octocat", createdAtEpochMs = 100),
              MadeDesign("made", "octocat", "tile", 42),
              MadeDesign("good", "octocat", "tile", 42),
              MadeDesign("garage-door-mallory", "octocat", createdAtEpochMs = 30),
            ),
            studio("octocat"),
          )
          // Mallory sees their own, never octocat's.
          assertEquals(
            listOf("mallorys", "viewed", "garage-door-mallory"),
            studio("mallory").map { it.designId },
          )
          // And a design they made in UI Builder publishes like one the server made.
          assertEquals(HttpStatusCode.Created, f.publish("good").status)
        }
      }

      test("a design they own publishes when ui builder wont say who edits it") {
        testApplication {
          // ha.coo.ee: UI Builder answers who edits a design only to its owner, never to the
          // operator,
          // so the owner comes from its admin listing.
          val f = fixture(adminReadToken = "admin-read", accessForOwnerOnly = true)
          val published = f.publish("good")
          assertEquals(HttpStatusCode.Created, published.status, published.bodyAsText())
          // Someone else's is still refused, and says why.
          val foreign = f.publish("mallorys")
          assertEquals(HttpStatusCode.Forbidden, foreign.status)
          assertTrue("own or edit" in foreign.bodyAsText())
        }
      }

      test("a design private to its owner answers with the link to share it with this server") {
        testApplication {
          // octocat made `garage-door-octocat` on UI Builder and hasn't shared it, so the operator
          // can
          // list it but not open it: publishing it says so and hands them the one-click share page.
          val f = fixture(adminReadToken = "admin-read", accessForOwnerOnly = true)
          val refused = f.publish("garage-door-octocat")
          assertEquals(HttpStatusCode.Forbidden, refused.status)
          val message = refused.bodyAsText()
          assertTrue("/ui-builder/garage-door-octocat/access?share=operator" in message, message)
          assertTrue("private to you" in message, message)
        }
      }

      test("their designs are listed when ui builder wont say who edits others") {
        testApplication {
          val f = fixture(adminReadToken = "admin-read", accessForOwnerOnly = true)
          val listed =
            f.client.get("/api/my/studio") {
              header(HttpHeaders.Authorization, "Bearer ${f.github.deviceToken("octocat")}")
            }
          assertEquals(HttpStatusCode.OK, listed.status, listed.bodyAsText())
          // Their own are listed; mallory's that they edit can't be told apart from one they don't.
          assertEquals(
            listOf("garage-door-octocat", "good"),
            json
              .decodeFromString(ListSerializer(MadeDesign.serializer()), listed.bodyAsText())
              .map {
                it.designId
              },
          )
        }
      }

      test("a design ui builder cannot export is built here and binds the card") {
        testApplication {
          val f = compilingFixture()
          val published = f.publish("handmade")
          assertEquals(HttpStatusCode.Created, published.status, published.bodyAsText())
          val design = json.decodeFromString(UserDesign.serializer(), published.bodyAsText())
          assertEquals("Garage", design.entry.title)
          assertEquals(7, design.revision)
          val bytes = assertNotNull(UserDesignStore(f.storeDir).blob(design.entry.sha256))
          val names =
            RcDocumentCodec.decode(bytes, RcWireLimits())
              .operations
              .filterIsInstance<RcNamedVariable>()
              .map { it.name }
          assertTrue("USER:light.s0.is_on" in names, "named: $names")
        }
      }

      test(
        "publishing an image scene also builds playable wear widgets when export is unavailable",
      ) {
        testApplication {
          val f = compilingFixture()
          val published = f.publish("fitted-garage")
          assertEquals(HttpStatusCode.Created, published.status, published.bodyAsText())
          val store = UserDesignStore(f.storeDir)
          val widgets = store.designs("octocat").filter { it.entry.key.container != null }
          assertEquals(
            setOf(DesignKey.WEAR_SMALL, DesignKey.WEAR_LARGE),
            widgets.map { it.entry.key.container }.toSet(),
          )
          for (widget in widgets) {
            val bytes = assertNotNull(store.blob(widget.entry.sha256))
            val document = RcDocumentCodec.decode(bytes, RcWireLimits())
            val names = document.operations.filterIsInstance<RcNamedVariable>().map { it.name }
            assertTrue("USER:light.s0.is_on" in names)
            assertTrue("USER:wear.container.horizontal_padding" in names)
          }
        }
      }

      test("a phone card is compiled here even when ui builder exports it") {
        testApplication {
          val f = compilingFixture()
          val published = f.publish("exported-handmade")
          assertEquals(HttpStatusCode.Created, published.status, published.bodyAsText())
          val design = json.decodeFromString(UserDesign.serializer(), published.bodyAsText())
          val bytes = assertNotNull(UserDesignStore(f.storeDir).blob(design.entry.sha256))
          // Not UI Builder's export (drawn at its pixel size, every picture full size), but the
          // design
          // compiled in dp.
          assertTrue(!bytes.contentEquals(ThemeRoleColours.forTheme(template, key)), "the export")
          val names =
            RcDocumentCodec.decode(bytes, RcWireLimits())
              .operations
              .filterIsInstance<RcNamedVariable>()
              .map { it.name }
          assertTrue("USER:light.s0.is_on" in names, "named: $names")
        }
      }

      test("a design may read the values every home shares") {
        testApplication {
          val f = compilingFixture()
          val published = f.publish("sunlit")
          assertEquals(HttpStatusCode.Created, published.status, published.bodyAsText())
          val design = json.decodeFromString(UserDesign.serializer(), published.bodyAsText())
          val bytes = assertNotNull(UserDesignStore(f.storeDir).blob(design.entry.sha256))
          val named =
            RcDocumentCodec.decode(bytes, RcWireLimits())
              .operations
              .filterIsInstance<RcNamedVariable>()
              .associate { it.name to it.type }
          // In the shared domain, not the card's own, as a float: the type the app pushes it as.
          assertEquals(RcNamedVariable.FLOAT_TYPE, named["HA:sun.sun.elevation"], "named: $named")
          assertTrue(named.keys.none { it.startsWith("USER:HA") }, "named: $named")
        }
      }

      test("a design cannot read an entity of the home it plays in") {
        testApplication {
          val f = compilingFixture()
          val refused = f.publish("peeking")
          assertEquals(HttpStatusCode.UnprocessableEntity, refused.status)
          val message = refused.bodyAsText()
          assertTrue("HA:lock.front_door.numeric_state" in message, message)
          // It says what a design may read instead.
          assertTrue("HA:sun.sun.elevation" in message, message)
        }
      }

      test("a shared value read as the wrong type is refused") {
        testApplication {
          val f = compilingFixture()
          val refused = f.publish("mistyped")
          assertEquals(HttpStatusCode.UnprocessableEntity, refused.status)
          assertTrue("wrong type" in refused.bodyAsText(), refused.bodyAsText())
        }
      }

      test("a design publishes for its card in each theme of its style") {
        testApplication {
          val dark = "baked:Material3:dark"
          val f = fixture(library(themes = listOf(dark, "style:braun:light")))
          val published = f.publish("good")
          assertEquals(HttpStatusCode.Created, published.status)
          // Classic in light and dark; another card style is another choice, published on its own.
          val keys = UserDesignStore(f.storeDir).designs("octocat").map { it.entry.key }.toSet()
          assertEquals(
            setOf(key.copy(variant = "garage"), key.copy(variant = "garage", theme = dark)),
            keys,
          )
          // One design to the app, whichever of them it draws in.
          assertEquals(
            setOf("user:good"),
            UserDesignStore(f.storeDir).designs("octocat").map { it.entry.designId }.toSet(),
          )
        }
      }

      test("a draft opened from the apps card studio is theirs to publish") {
        testApplication {
          val f = fixture()
          val studio =
            ee.schimke.ha.client.design.CardStudioClient("https://localhost", f.client.engine)
          val card =
            ee.schimke.ha.model.CardConfig(
              "tile",
              Json.parseToJsonElement("""{"type":"tile","entity":"light.kitchen"}""").jsonObject,
            )
          val snapshot =
            ee.schimke.ha.model.HaSnapshot(
              states =
                mapOf("light.kitchen" to ee.schimke.ha.model.EntityState("light.kitchen", "on")),
            )
          // The app may rename its draft; the card type comes from the seed.
          val draft = JsonObject(studio.seed(card, snapshot) + ("title" to JsonPrimitive("Mine")))
          val handoff = studio.handoff(draft)
          studio.close()
          val opening =
            f.client.post(handoff.removePrefix("https://localhost")) {
              header(HttpHeaders.Cookie, f.cookie)
            }
          assertEquals(HttpStatusCode.Found, opening.status)
          val designId = opened.single()
          // Recorded with the handoff the app holds for this card, so it publishes this card's
          // design.
          assertEquals(
            listOf(MadeDesign(designId, "octocat", "tile", 42, handoff = handoffToken(handoff))),
            f.store.made("octocat"),
          )
        }
      }
    }
}

private class Fixture(
  val client: HttpClient,
  val github: GithubAuth,
  val storeDir: File,
  /** The server's own store. */
  val store: UserDesignStore,
) {
  val cookie = "design-server-session=" + github.sign("octocat|${Long.MAX_VALUE}")
}

private val template = object {}.javaClass.getResource("/tile-light.rc")!!.readBytes()

private val key =
  DesignKey(
    cardType = "tile",
    surface = DesignSurface.MobileApp,
    rcApiLevel = 8,
    shape = "domain=light",
    theme = "baked:Material3:light",
  )

private val json = Json { ignoreUnknownKeys = true }

/** A Small Wear widget of [template]'s card, as Glance Wear captures it (`:wear`'s tests). */
private val wearSmall = object {}.javaClass.getResource("/tile-light-wear-small.rc")!!.readBytes()

/**
 * [wearSmall] with a named value added: the container frame a `hostFrame: device` export leaves to
 * the watch, or (for [name] outside it) a value no card provides.
 */
private fun wearSmallNaming(name: String): ByteArray {
  val document = RcDocumentCodec.decode(wearSmall, RcWireLimits())
  val at = document.operations.indexOfFirst { it is RcLayoutContent } + 1
  val id = 4_000
  val named =
    listOf(
      RcNamedVariable(id, RcNamedVariable.FLOAT_TYPE, if (':' in name) name else "USER:$name"),
      RcFloatConstant(id, RcFloatWord.literal(8f)),
    )
  return RcDocumentCodec.encode(
    document.copy(
      operations = document.operations.take(at) + named + document.operations.drop(at),
    ),
  )
}

/** [template] with each of [colours] added as a named colour and its default. */
private fun templateNamingColours(colours: Map<String, Int>): ByteArray {
  val document = RcDocumentCodec.decode(template, RcWireLimits())
  val at = document.operations.indexOfFirst { it is RcLayoutContent } + 1
  val named =
    colours.entries.flatMapIndexed { i, (name, argb) ->
      listOf(
        RcNamedVariable(5_000 + i, RcNamedVariable.COLOR_TYPE, "USER:$name"),
        RcColorConstant(5_000 + i, argb),
      )
    }
  return RcDocumentCodec.encode(
    document.copy(
      operations = document.operations.take(at) + named + document.operations.drop(at),
    ),
  )
}

/** The default each of [names] takes in [bytes]. */
private fun namedColours(bytes: ByteArray, names: Collection<String>): Map<String, Int> {
  val document = RcDocumentCodec.decode(bytes, RcWireLimits())
  val constants =
    document.operations.filterIsInstance<RcColorConstant>().associate { it.id to it.argb }
  return names.associateWith { name ->
    val variable =
      document.operations.filterIsInstance<RcNamedVariable>().first {
        it.name.removePrefix("USER:") == name
      }
    constants.getValue(variable.id)
  }
}

private suspend fun Fixture.myDesigns(): List<UserDesign> =
  json.decodeFromString(
    ListSerializer(UserDesign.serializer()),
    client.get("/api/my/designs") { header(HttpHeaders.Cookie, cookie) }.bodyAsText(),
  )

private suspend fun Fixture.deviceToken(): String =
  json
    .parseToJsonElement(
      client.post("/api/my/device-token") { header(HttpHeaders.Cookie, cookie) }.bodyAsText(),
    )
    .jsonObject["token"]!!
    .jsonPrimitive
    .content

/** The id of the publication octocat's design [sha] belongs to, as `/my` links it. */
private fun Fixture.idOf(sha: String): String =
  store.publicationOf(store.designs("octocat").first { it.entry.sha256 == sha })!!.id

private suspend fun Fixture.history(sha: String, cookie: String = this.cookie) =
  client.get("/api/my/publications/${idOf(sha)}") { header(HttpHeaders.Cookie, cookie) }

private suspend fun Fixture.historyOf(sha: String): PublicationHistory =
  json.decodeFromString(PublicationHistory.serializer(), history(sha).bodyAsText())

private suspend fun Fixture.publications(): List<PublicationHistory> =
  json.decodeFromString(
    ListSerializer(PublicationHistory.serializer()),
    client.get("/api/my/publications") { header(HttpHeaders.Cookie, cookie) }.bodyAsText(),
  )

private suspend fun Fixture.restore(sha: String, to: String, cookie: String = this.cookie) =
  restoreById(idOf(sha), to, cookie)

private suspend fun Fixture.restoreById(id: String, to: String, cookie: String = this.cookie) =
  client.post("/api/my/publications/$id/restore") {
    header(HttpHeaders.Cookie, cookie)
    contentType(ContentType.Application.Json)
    setBody("""{"to":"$to"}""")
  }

private suspend fun Fixture.follow(sha: String): PublicationHistory =
  json.decodeFromString(
    PublicationHistory.serializer(),
    client
      .post("/api/my/publications/${idOf(sha)}/follow") { header(HttpHeaders.Cookie, cookie) }
      .bodyAsText(),
  )

/** The UI Builder source of design `wear`: a card surface in a section. */
private val wearSource =
  UiBuilderSeed.envelope(
    HaCardsSeed.section(template = null),
    designId = "wear",
    title = "Tile",
    heightDp = 120,
    stateVariables = emptyList(),
    nodes =
      mapOf(
        "root" to
          UiBuilderSeed.node(
            "root",
            HaCardsSeed.DASHBOARD_SECTION,
            slots = mapOf("content" to listOf("surface")),
          ),
        "surface" to
          UiBuilderSeed.node(
            "surface",
            HaCardsSeed.CARD_SURFACE,
            slots = mapOf("content" to listOf("tile")),
          ),
        "tile" to UiBuilderSeed.node("tile", HaCardsSeed.TILE),
      ),
  )

/** The library: [key]'s design, and the same card in each of [themes] too. */
private fun library(themes: List<String> = emptyList(), base: ByteArray = template): File {
  val dir = Files.createTempDirectory("designs").toFile()
  val designs = (listOf(key) + themes.map { key.copy(theme = it) }).map { BuiltDesign(it, 1, base) }
  val output = DesignPublisher.publish(designs, serial = 5, nowEpochMs = 1_000)
  for ((path, bytes) in output.files) File(dir, path)
    .also { it.parentFile.mkdirs() }
    .writeBytes(bytes)
  return dir
}

/** A picture of one [color], as UI Builder serves an uploaded asset. */
private fun picture(color: java.awt.Color): ByteArray {
  val image = java.awt.image.BufferedImage(32, 24, java.awt.image.BufferedImage.TYPE_INT_RGB)
  image.createGraphics().apply {
    this.color = color
    fillRect(0, 0, 32, 24)
    dispose()
  }
  return java.io
    .ByteArrayOutputStream()
    .also { javax.imageio.ImageIO.write(image, "png", it) }
    .toByteArray()
}

/**
 * `handmade`: a card drawn from two pictures, the door's height following `light.s0.is_on`. UI
 * Builder can't export it, so the server builds it.
 */
private val handmade =
  Json.parseToJsonElement(
      """
        {"schema": "compose-ui-builder-document/v1-candidate", "id": "handmade",
         "title": "Garage", "revision": 7,
         "catalogPin": {"systemId": "ha-cards", "catalogRevision": "candidate",
           "capabilityDigest": "candidate", "nativeRuntimeId": "candidate"},
         "environment": {"widthDp": 360, "heightDp": 200, "density": 2, "theme": "light",
           "locale": "en-GB", "fontScale": 1, "layoutDirection": "ltr"},
         "stateVariables": {"light.s0.is_on": {"type": "value", "valueType": "bool",
           "nullable": false, "initialValue": false, "persistence": "preview"}},
         "roots": ["stage"],
         "nodes": {
           "stage": {"id": "stage", "componentId": "layout/box",
             "modifiers": [{"type": "size", "widthDp": 360, "heightDp": 200}],
             "slots": {"children": ["inside", "door"]}},
           "inside": {"id": "inside", "componentId": "asset/image",
             "properties": {"assetKey": {"type": "string", "value": "inside"}},
             "modifiers": [{"type": "fillMaxSize"}]},
           "door": {"id": "door", "componentId": "asset/image",
             "properties": {"assetKey": {"type": "string", "value": "door"}},
             "modifiers": [{"type": "fillMaxWidth"}, {"type": "height", "heightDp":
               {"type": "expr", "op": "select", "args": [
                 {"type": "state", "variable": "light.s0.is_on"},
                 {"type": "float", "value": 4}, {"type": "float", "value": 200}]}}]}
         },
         "assets": {
           "inside": {"mediaType": "image/png", "contentDigest": "sha256:1",
             "source": {"type": "uploaded", "storageKey": "sha256:1"}},
           "door": {"mediaType": "image/png", "contentDigest": "sha256:2",
             "source": {"type": "uploaded", "storageKey": "sha256:2"}}
         }}
        """,
    )
    .jsonObject

/**
 * [handmade], its inside dimmed by [variable], a value its card doesn't push, declared as
 * [valueType]. The app pushes the `HA:` values every home shares to every design.
 */
private fun dimmedBy(variable: String, valueType: String = "float"): JsonObject {
  val read =
    if (valueType == "bool")
      """{"type": "expr", "op": "select", "args": [{"type": "state", "variable": "$variable"},""" +
        """ {"type": "float", "value": 1}, {"type": "float", "value": 0}]}"""
    else """{"type": "state", "variable": "$variable"}"""
  val initial = if (valueType == "bool") "false" else "0"
  val document = handmade.toString()
  val dimmed =
    document
      .replace(
        """"stateVariables":{""",
        """"stateVariables":{"$variable":{"type":"value","valueType":"$valueType",""" +
          """"nullable":false,"initialValue":$initial,"persistence":"design"},""",
      )
      .replace(
        """"modifiers":[{"type":"fillMaxSize"}]}""",
        """"modifiers":[{"type":"fillMaxSize"},{"type":"alpha","alpha":""" +
          """{"type":"expr","op":"smoothstep","args":[{"type":"float","value":-6},""" +
          """{"type":"float","value":6},$read]}}]}""",
      )
  check(dimmed.length > document.length + 200) { "the fixture changed shape" }
  return Json.parseToJsonElement(dimmed).jsonObject
}

private val sunlit = dimmedBy("HA:sun.sun.elevation")

private val fittedGarage: JsonObject = run {
  val nodes = handmade.getValue("nodes").jsonObject
  val door = nodes.getValue("door").jsonObject
  val modifiers =
    Json.parseToJsonElement(
      """[{"type":"size","widthDp":280,"heightDp":160},
      {"type":"remoteCall","name":"graphicsLayer","args":{"rotationX":{"type":"expr","op":"select","args":[{"type":"state","variable":"light.s0.is_on"},{"type":"float","value":85},{"type":"float","value":0}]}}}]""",
    )
  JsonObject(
    handmade +
      ("id" to JsonPrimitive("fitted-garage")) +
      ("nodes" to JsonObject(nodes + ("door" to JsonObject(door + ("modifiers" to modifiers))))),
  )
}

private val peeking = dimmedBy("HA:lock.front_door.numeric_state")

private val mistyped = dimmedBy("HA:sun.sun.elevation", valueType = "bool")

private fun publishBody(
  designId: String,
  variant: String = "garage",
  forKey: DesignKey = key,
  revision: Long? = null,
) =
  """{"designId":"$designId","variant":"$variant",${
      revision?.let { "\"revision\":$it," }.orEmpty()
    }"key":${Json.encodeToString(DesignKey.serializer(), forKey)}}"""

private suspend fun Fixture.publish(
  designId: String,
  variant: String = "garage",
  forKey: DesignKey = key,
  revision: Long? = null,
) =
  client.post("/api/my/designs") {
    header(HttpHeaders.Cookie, cookie)
    contentType(ContentType.Application.Json)
    setBody(publishBody(designId, variant, forKey, revision))
  }

private suspend fun HttpClient.manifest(token: String? = null): DesignManifest =
  json.decodeFromString(
    DesignManifest.serializer(),
    get("$API_BASE/manifest.json") {
        token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
      }
      .bodyAsText(),
  )

private fun DesignLibrary.serialFor(store: UserDesignStore, login: String?): Long =
  json
    .decodeFromString(
      DesignManifest.serializer(),
      manifestFor(store, login).bytes.decodeToString(),
    )
    .serial

/**
 * The card theme roles the garage design's revision 2 reads, as UI Builder's Remote JSON export
 * writes them (`ha-cards-catalog/ui-builder.policy.json`'s `remoteJson.colors`): `cardBackground`,
 * `primaryText`, `divider` and `accent`, valued in the catalog's default (dark) theme.
 */
private val EXPORTED_ROLE_COLOURS =
  mapOf(
    "WearM3.surfaceContainerHigh" to 0xFF494453.toInt(),
    "WearM3.onSurface" to 0xFFF6EDFF.toInt(),
    "WearM3.outlineVariant" to 0xFF615D67.toInt(),
    "WearM3.primary" to 0xFFE9DDFF.toInt(),
  )

/** The fake UI Builder's designs that change revision under a test (`liveRevision`). */
private val LIVE_IDS = setOf("live", "live-broken", "live-flaky")
