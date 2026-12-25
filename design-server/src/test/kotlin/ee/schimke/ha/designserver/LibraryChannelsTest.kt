package ee.schimke.ha.designserver

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.design.DesignLibraryInfo
import ee.schimke.ha.client.design.DesignPublisher
import ee.schimke.ha.design.BuiltDesign
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignManifest
import ee.schimke.ha.design.DesignSurface
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Publishing libraries without redeploying (card-design-server.md, "Publishing"): a store of
 * channels seeded from the image, CI uploads to `main` and to each pull request's preview, only the
 * files the server lacks, and edits to the library's designs in UI Builder published as they save.
 */
val LibraryChannelsTest by testSuite {
  test("main is seeded from the image and stamped by the server") {
    var now = 50_000L
    val channels =
      LibraryChannels(store(), library(generatedAt = 1_000), ttlSeconds = 600, clock = { now })
    val manifest = channels.main.current().manifest
    assertEquals(50_000, manifest.serial, "the server's own serial, not the build's")
    assertEquals(600, manifest.ttlSeconds)
    assertEquals(1_000, manifest.generatedAtEpochMs, "when it was built")
    assertEquals("image", channels.list().single().published?.origin)
  }

  test("a newer image replaces an older publish and never a newer one") {
    val root = store()
    var now = 10_000L
    LibraryChannels(root, library(generatedAt = 1_000), clock = { now })
    // CI published a library built at 5 000 since.
    now = 20_000
    val first = LibraryChannels(root, library(generatedAt = 1_000), clock = { now })
    val ci = library(generatedAt = 5_000, withDark = false)
    first.install(LibraryPaths.MAIN, first.stagingDir().also { ci.copyRecursively(it, true) }, "ci")
    assertEquals(1, first.main.current().designs.size)

    // An image built before that publish keeps it; one built after replaces it.
    now = 30_000
    assertEquals(
      1,
      LibraryChannels(root, library(generatedAt = 4_000), clock = { now })
        .main
        .current()
        .designs
        .size,
    )
    now = 40_000
    val newer = LibraryChannels(root, library(generatedAt = 6_000), clock = { now })
    assertEquals(2, newer.main.current().designs.size)
    assertTrue(newer.main.current().manifest.serial >= 40_000)
  }

  test("a channels info leaves out private designs it cannot serve") {
    val channels = LibraryChannels(store(), library())
    testApplication {
      val github =
        GithubAuth(
          clientId = "id",
          clientSecret = "secret",
          publicUrl = "https://ha.example",
          sessionSecret = "session-secret",
          http = client,
        )
      application {
        designServer(
          channels.main,
          github = github,
          userDesigns = UserDesignStore(Files.createTempDirectory("user-designs").toFile()),
          channels = channels,
          publishToken = "ci-token",
        )
      }
      val bundle = zip(library(generatedAt = 2_000, withDark = false))
      client.put("$LIBRARY_CHANNELS_PATH/pr-42") {
        header(HttpHeaders.Authorization, "Bearer ci-token")
        setBody(bundle)
      }
      fun info(body: String) =
        DesignLibraryInfo.json.decodeFromString(DesignLibraryInfo.serializer(), body)
      val main = info(client.get("$API_BASE/info").bodyAsText())
      assertEquals(1, main.capabilities.privateDesigns)
      // The channel's manifest and blobs never include anyone's private designs.
      val preview = info(client.get("$API_BASE/channels/pr-42/info").bodyAsText())
      assertNull(preview.capabilities.privateDesigns)
      assertEquals(main.capabilities.copy(privateDesigns = null), preview.capabilities)
      assertEquals(HttpStatusCode.NotFound, client.get("$API_BASE/channels/pr-9/info").status)
    }
  }

  test("a pull request is published to its own channel and shown until it closes") {
    val channels = LibraryChannels(store(), library())
    serve(channels) {
      val bundle = zip(library(generatedAt = 2_000, withDark = false))
      val published =
        client.put(
          "$LIBRARY_CHANNELS_PATH/pr-42?commit=abc1234def&title=Wrap+markdown&branch=agent%2Fmd&url=https%3A%2F%2Fgithub.com%2Fx%2Fy%2Fpull%2F42",
        ) {
          header(HttpHeaders.Authorization, "Bearer ci-token")
          setBody(bundle)
        }
      assertEquals(HttpStatusCode.OK, published.status, published.bodyAsText())

      // The app plays it from the channel's own base; main is untouched.
      val manifest = Json {
        ignoreUnknownKeys = true
      }
        .decodeFromString(
          DesignManifest.serializer(),
          client.get("$API_BASE/channels/pr-42/manifest.json").bodyAsText(),
        )
      assertEquals(1, manifest.designs.size)
      val sha = manifest.designs.single().sha256
      assertEquals(HttpStatusCode.OK, client.get("$API_BASE/channels/pr-42/blobs/$sha.rc").status)
      assertEquals(2, channels.main.current().designs.size)

      // The browser lists it as in flight, and shows which pull request a page previews.
      val browser = client.get("/designs").bodyAsText()
      assertTrue("In-flight pull requests" in browser, browser)
      assertTrue("#42 Wrap markdown" in browser)
      val preview = client.get("/designs?channel=pr-42").bodyAsText()
      assertTrue(
        "Preview: <a href=\"https://github.com/x/y/pull/42\">#42 Wrap markdown</a>" in preview,
        preview,
      )
      assertTrue("abc1234def" in preview)
      assertTrue("$API_BASE/channels/pr-42" in preview, "the app URL that plays it")
      val id = DesignLibrary.idOf(light)
      assertTrue("/designs/$id?channel=pr-42" in preview, "its designs link within the channel")
      assertEquals(HttpStatusCode.OK, client.get("/designs/$id?channel=pr-42").status)
      val listed = Json.parseToJsonElement(client.get(LIBRARY_CHANNELS_PATH).bodyAsText()).jsonArray
      assertEquals(
        listOf("main", "pr-42"),
        listed.map { it.jsonObject["channel"]!!.jsonPrimitive.content },
      )

      // Closed: gone from the app and the browser.
      val deleted =
        client.delete("$LIBRARY_CHANNELS_PATH/pr-42") {
          header(HttpHeaders.Authorization, "Bearer ci-token")
        }
      assertEquals(HttpStatusCode.NoContent, deleted.status)
      assertEquals(
        HttpStatusCode.NotFound,
        client.get("$API_BASE/channels/pr-42/manifest.json").status,
      )
      assertEquals(HttpStatusCode.NotFound, client.get("/designs?channel=pr-42").status)
      assertFalse("In-flight pull requests" in client.get("/designs").bodyAsText())
    }
  }

  test("a preview link names its pull request and hands it to the app") {
    val channels = LibraryChannels(store(), library())
    serve(channels) {
      val published =
        client.put(
          "$LIBRARY_CHANNELS_PATH/pr-42?commit=abc1234def&title=Wrap+markdown&url=https%3A%2F%2Fgithub.com%2Fx%2Fy%2Fpull%2F42",
        ) {
          header(HttpHeaders.Authorization, "Bearer ci-token")
          setBody(zip(library(generatedAt = 2_000, withDark = false)))
        }
      assertEquals(HttpStatusCode.OK, published.status, published.bodyAsText())

      val page = client.get("$PREVIEW_LINK_PATH/pr-42")
      assertEquals(HttpStatusCode.OK, page.status)
      val html = page.bodyAsText()
      assertTrue("pull request #42" in html, html)
      assertTrue("<a href=\"https://github.com/x/y/pull/42\">#42 Wrap markdown</a>" in html, html)
      assertTrue("abc1234def" in html)
      // The button re-opens this very link in the app, falling back to the channel's browser.
      assertTrue(
        "intent://localhost$PREVIEW_LINK_PATH/pr-42#Intent;scheme=https;package=ee.schimke.harc;" +
          "S.browser_fallback_url=https%3A%2F%2Flocalhost%2Fdesigns%3Fchannel%3Dpr-42;end" in html,
        html,
      )
      assertTrue("$API_BASE/channels/pr-42" in html, "the manual setting")

      // main takes the app back to the published library.
      assertTrue("published" in client.get("$PREVIEW_LINK_PATH/main").bodyAsText())
      // Unknown, closed or malformed channels say so.
      assertEquals(HttpStatusCode.NotFound, client.get("$PREVIEW_LINK_PATH/pr-7").status)
      assertEquals(HttpStatusCode.NotFound, client.get("$PREVIEW_LINK_PATH/..%2Fx").status)
      // No apps configured: an empty statement list, never an error.
      assertEquals("[]", client.get("/.well-known/assetlinks.json").bodyAsText())
    }
  }

  test("a draft link opens the app and never learns which home") {
    serve(LibraryChannels(store(), library())) {
      val html = client.get("$DRAFT_LINK_PATH/aB3_-x").bodyAsText()
      assertTrue(
        "intent://localhost/drafts/aB3_-x#Intent;scheme=https;package=ee.schimke.harc;end" in html,
      )
      // The home comes from the address's #, read by the page itself.
      assertTrue("location.hash" in html)
      assertTrue("/terrazzo?draft=aB3_-x" in html)
      assertEquals(HttpStatusCode.NotFound, client.get("$DRAFT_LINK_PATH/a%27b").status)
    }
  }

  test("app links are parsed from the environment and served as asset links") {
    val fp = (0 until 32).joinToString(":") { "%02x".format(it) }
    val other = (0 until 32).joinToString(":") { "AB" }
    val targets = AppLinkTarget.parse("ee.schimke.harc=$fp, ee.schimke.harc=$other,bad=nothex,=$fp")
    assertEquals(
      listOf(AppLinkTarget("ee.schimke.harc", listOf(fp.uppercase(), other))),
      targets,
    )
    val json =
      Json.parseToJsonElement(PreviewLinks.assetLinks(targets)).jsonArray.single().jsonObject
    assertEquals(
      "delegate_permission/common.handle_all_urls",
      json["relation"]!!.jsonArray.single().jsonPrimitive.content,
    )
    val target = json["target"]!!.jsonObject
    assertEquals("ee.schimke.harc", target["package_name"]!!.jsonPrimitive.content)
    assertEquals(2, target["sha256_cert_fingerprints"]!!.jsonArray.size)
  }

  test("only the token publishes and main is never deleted") {
    val channels = LibraryChannels(store(), library())
    serve(channels) {
      val bundle = zip(library())
      assertEquals(
        HttpStatusCode.Unauthorized,
        client
          .put("$LIBRARY_CHANNELS_PATH/main") {
            header(HttpHeaders.Authorization, "Bearer wrong")
            setBody(bundle)
          }
          .status,
      )
      assertEquals(
        HttpStatusCode.BadRequest,
        client
          .put("$LIBRARY_CHANNELS_PATH/feature-x") {
            header(HttpHeaders.Authorization, "Bearer ci-token")
            setBody(bundle)
          }
          .status,
        "only main and pr-<n>",
      )
      assertEquals(
        HttpStatusCode.BadRequest,
        client
          .delete("$LIBRARY_CHANNELS_PATH/main") {
            header(HttpHeaders.Authorization, "Bearer ci-token")
          }
          .status,
      )
    }
    serve(channels, token = null) {
      assertEquals(
        HttpStatusCode.NotFound,
        client.put("$LIBRARY_CHANNELS_PATH/main") { setBody(zip(library())) }.status,
        "no token: no publishing",
      )
    }
  }

  test("a mirror follows the upstreams newer library downloading only what it lacks") {
    // Upstream published a library built at 5 000 with a new source; the mirror's image is older.
    val upstream = LibraryChannels(store(), library(generatedAt = 1_000))
    val next = library(generatedAt = 5_000)
    File(next, "${DesignLibrary.SOURCES}/gauge.uid").writeText("""{"id":"gauge"}""")
    upstream.install(
      LibraryPaths.MAIN,
      upstream.stagingDir().also { next.copyRecursively(it) },
      "ci",
    )
    val local = LibraryChannels(store(), library(generatedAt = 1_000))
    serve(upstream) {
      val fetched = mutableListOf<String>()
      val http = createClient {
        install(
          io.ktor.client.plugins.api.createClientPlugin("record") {
            onRequest { request, _ -> fetched += request.url.build().encodedPath }
          },
        )
      }
      val mirror = LibraryMirror(local, "", http)

      assertTrue(mirror.sync(), "a newer library is installed")
      assertNotNull(local.main.current().sources["gauge"])
      assertEquals("mirror", local.list().single().published?.origin)
      assertEquals(5_000, local.builtAt(LibraryPaths.MAIN))
      val files = fetched.filter { "/files/" in it }.map { it.substringAfter("/files/") }
      assertTrue("sources/gauge.uid" in files)
      assertTrue(files.none { it.startsWith("blobs/") }, "blobs it held stay: $files")

      fetched.clear()
      assertFalse(mirror.sync(), "nothing newer")
      assertEquals(listOf("$LIBRARY_CHANNELS_PATH/main/files.json"), fetched)
    }
  }

  test("a channels files are read by path and nothing else") {
    serve(LibraryChannels(store(), library())) {
      assertEquals(
        HttpStatusCode.OK,
        client.get("$LIBRARY_CHANNELS_PATH/main/files/manifest.json").status,
      )
      for (path in listOf("published.json", "../published.json", "files.json", "blobs/x.rc")) {
        assertEquals(
          HttpStatusCode.NotFound,
          client.get("$LIBRARY_CHANNELS_PATH/main/files/$path").status,
          path,
        )
      }
      assertEquals(
        HttpStatusCode.NotFound,
        client.get("$LIBRARY_CHANNELS_PATH/pr-4/files.json").status,
      )
    }
  }

  test("a publish sends only what the server lacks") {
    val channels = LibraryChannels(store(), library())
    serve(channels) {
      // The same designs plus a source the server hasn't seen.
      val next = library(generatedAt = 3_000)
      File(next, "${DesignLibrary.SOURCES}/gauge.uid").writeText("""{"id":"gauge"}""")
      val index = indexOf(next)
      val missing =
        Json.decodeFromString(
          ListSerializer(String.serializer()),
          client
            .post("$LIBRARY_CHANNELS_PATH/missing") {
              header(HttpHeaders.Authorization, "Bearer ci-token")
              setBody(
                Json.encodeToString(ListSerializer(String.serializer()), index.values.toList()),
              )
            }
            .bodyAsText(),
        )
      val upload = index.filterValues { it in missing }.keys
      assertTrue(
        "blobs/${DesignLibrary.load(next).manifest.designs.first().sha256}.rc" !in upload,
        "blobs it holds stay",
      )
      assertTrue("sources/gauge.uid" in upload)
      assertTrue("manifest.json" in upload, "stamped per install, so always sent")

      val published =
        client.put("$LIBRARY_CHANNELS_PATH/pr-9") {
          header(HttpHeaders.Authorization, "Bearer ci-token")
          setBody(zip(next, only = upload, index = index))
        }
      assertEquals(HttpStatusCode.OK, published.status, published.bodyAsText())
      assertNotNull(channels.holder("pr-9")?.current()?.sources?.get("gauge"))
      assertEquals(2, channels.holder("pr-9")!!.current().designs.size)
    }
  }

  test("what it said it holds is kept through the upload") {
    var now = 10_000L
    val channels = LibraryChannels(store(), library(), clock = { now })
    val first = library(generatedAt = 3_000)
    File(first, "${DesignLibrary.SOURCES}/gauge.uid").writeText("""{"id":"gauge"}""")
    channels.install("pr-9", channels.unpack(ByteArrayInputStream(zip(first))), "ci")

    // A second publish is told the gauge source is held, then the only channel holding it goes.
    val next = library(generatedAt = 4_000)
    File(next, "${DesignLibrary.SOURCES}/gauge.uid").writeText("""{"id":"gauge"}""")
    val index = indexOf(next)
    val missing = channels.missing(index.values)
    assertTrue(index.getValue("sources/gauge.uid") !in missing)
    assertTrue(channels.delete("pr-9"))

    val upload = index.filterValues { it in missing }.keys
    channels.install(
      "pr-10",
      channels.unpack(ByteArrayInputStream(zip(next, only = upload, index = index))),
      "ci",
    )
    assertNotNull(channels.holder("pr-10")?.current()?.sources?.get("gauge"))

    // A promise lapses: once nothing holds it, it's collected.
    now += LibraryChannels.PROMISE_MS + 1
    assertTrue(channels.delete("pr-10"))
    assertTrue(index.getValue("sources/gauge.uid") in channels.missing(index.values))
  }

  test("refuses a bundle that leaves the library or names files it lacks") {
    val channels = LibraryChannels(store(), library())
    val escape =
      ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
          zip.putNextEntry(ZipEntry("../evil.txt"))
          zip.write(1)
          zip.closeEntry()
        }
      }
    assertFailsWith<IllegalArgumentException> {
      channels.unpack(ByteArrayInputStream(escape.toByteArray()))
    }
    val next = library(generatedAt = 3_000)
    val index = indexOf(next) + ("blobs/${"0".repeat(64)}.rc" to "1".repeat(64))
    assertFailsWith<IllegalArgumentException> {
      channels.unpack(ByteArrayInputStream(zip(next, index = index)))
    }
  }

  test("only the most recently used pull request channels stay loaded") {
    val channels = LibraryChannels(store(), library(), maxLoadedChannels = 2)
    for (n in 1..3) {
      channels.install(
        "pr-$n",
        channels.stagingDir().also { library(withDark = n != 2).copyRecursively(it, true) },
        "ci",
      )
    }
    assertEquals(listOf("pr-2", "pr-3"), channels.loadedChannels())

    // Listing reads each manifest, and loads nothing.
    val listed = channels.list()
    assertEquals(listOf("main", "pr-1", "pr-2", "pr-3"), listed.map { it.channel })
    assertEquals(listOf(2, 2, 1, 2), listed.map { it.designs })
    assertEquals("/designs/v1/channels/pr-1", listed[1].api)
    assertEquals(listOf("pr-2", "pr-3"), channels.loadedChannels())
    assertNotNull(channels.index("pr-1"))
    assertNotNull(channels.libraryFile("pr-1", DesignLibrary.MANIFEST))
    assertEquals(listOf("pr-2", "pr-3"), channels.loadedChannels())

    // A channel let go of loads again when asked for, and the least recently used goes.
    assertEquals(2, channels.holder("pr-1")!!.current().designs.size)
    assertEquals(listOf("pr-3", "pr-1"), channels.loadedChannels())
    assertEquals(1, channels.holder("pr-2")!!.current().designs.size)
    assertEquals(listOf("pr-1", "pr-2"), channels.loadedChannels())

    assertTrue(channels.delete("pr-2"))
    assertEquals(listOf("pr-1"), channels.loadedChannels())
    assertEquals(listOf("main", "pr-1", "pr-3"), channels.list().map { it.channel })
  }

  test("a library derived from an older main is not installed") {
    val channels = LibraryChannels(store(), library())
    val served = channels.main.current().manifest.serial
    channels.install(
      LibraryPaths.MAIN,
      channels.stagingDir().also { library(5_000).copyRecursively(it, true) },
      "ci",
    )
    assertFailsWith<LibraryChannels.StaleLibrary> {
      channels.install(
        LibraryPaths.MAIN,
        channels.stagingDir().also { library(6_000).copyRecursively(it, true) },
        "edit:tile",
        expectSerial = served,
      )
    }
  }

  test("an edit in ui builder is published to main once and copied into its source") {
    testApplication {
      val channels = LibraryChannels(store(), library())
      val stored = mutableMapOf<String, JsonObject>()
      externalServices {
        hosts("http://uib") {
          routing {
            get("/api/ui-builder/v1/designs/{id}") {
              val document =
                stored[call.parameters["id"]!!]
                  ?: return@get call.respondText("", status = HttpStatusCode.NotFound)
              call.respondText(Json.encodeToString(JsonObject.serializer(), document))
            }
            put("/api/ui-builder/v1/designs/{id}") {
              stored[call.parameters["id"]!!] =
                Json.parseToJsonElement(call.receiveText()).jsonObject
              call.respondText("created", status = HttpStatusCode.Created)
            }
          }
        }
      }
      val config =
        UiBuilderConfig(apiUrl = "http://uib", browserUrl = "https://builder.example", "secret")
      val integration = UiBuilderIntegration(config, UiBuilderClient(config, createClient {}))
      val sources = LibrarySources(channels.main, integration)
      val rebuilt = mutableListOf<String>()
      val publisher =
        LibraryEditPublisher(channels, sources) { source, target, cardType, document, previews ->
          // Stands in for the capture: the same designs, the edited source.
          rebuilt += "$cardType:$previews"
          source.copyRecursively(target)
          File(target, LibraryChannels.PUBLISHED).delete()
          File(target, "${DesignLibrary.SOURCES}/tile.uid").writeText(document.toString())
          2
        }
      application {}
      startApplication()
      runBlocking {
        assertEquals(emptyList(), publisher.syncOnce(), "nothing edited yet")

        stored["library-tile"] =
          Json.parseToJsonElement("""{"id":"library-tile","revision":3,"nodes":{"x":{}}}""")
            .jsonObject
        assertEquals(listOf("tile"), publisher.syncOnce())
        val main = channels.main.current()
        assertEquals("3", main.sources["tile"]!!["revision"]!!.jsonPrimitive.content)
        assertEquals("edit:tile", channels.list().first().published?.origin)

        // Published: the library now says it was drawn from that edit, so there's nothing to do.
        assertEquals(emptyList(), publisher.syncOnce())
        assertEquals(listOf("tile:false", "tile:true"), rebuilt, "designs first, then previews")
      }
      assertNull(channels.holder("pr-1"))
    }
  }
}

private val template = object {}.javaClass.getResource("/tile-light.rc")!!.readBytes()

private val light = key("baked:Material3:light")

private val dark = key("baked:Material3:dark")

private fun key(theme: String) =
  DesignKey(
    cardType = "tile",
    surface = DesignSurface.MobileApp,
    rcApiLevel = 8,
    shape = "domain=light",
    theme = theme,
  )

/** A library directory, generated at [generatedAt], optionally with a second design. */
private fun library(generatedAt: Long = 1_000, withDark: Boolean = true): File {
  val dir = Files.createTempDirectory("library").toFile()
  val designs =
    listOfNotNull(
      BuiltDesign(light, 1, template),
      BuiltDesign(dark, 1, template).takeIf { withDark },
    )
  val output = DesignPublisher.publish(designs, serial = generatedAt, nowEpochMs = generatedAt)
  for ((path, bytes) in output.files) File(dir, path)
    .also { it.parentFile.mkdirs() }
    .writeBytes(bytes)
  File(dir, "${DesignLibrary.SOURCES}/tile.uid")
    .also { it.parentFile.mkdirs() }
    .writeText("""{"id":"tile","revision":0,"nodes":{}}""")
  return dir
}

private fun store() = Files.createTempDirectory("store").toFile()

/** [dir] as a zip, with only [only] (paths) when given, and [index] as `files.json`. */
private fun zip(
  dir: File,
  only: Set<String>? = null,
  index: Map<String, String>? = null,
): ByteArray {
  val out = ByteArrayOutputStream()
  ZipOutputStream(out).use { zip ->
    dir
      .walkTopDown()
      .filter { it.isFile }
      .forEach { file ->
        val path = file.relativeTo(dir).path
        if (only != null && path !in only) return@forEach
        zip.putNextEntry(ZipEntry(path))
        file.inputStream().use { it.copyTo(zip) }
        zip.closeEntry()
      }
    if (index != null) {
      zip.putNextEntry(ZipEntry(LibraryChannels.INDEX))
      zip.write(
        Json.encodeToString(
            JsonObject.serializer(),
            JsonObject(mapOf("files" to JsonObject(index.mapValues { JsonPrimitive(it.value) }))),
          )
          .encodeToByteArray(),
      )
      zip.closeEntry()
    }
  }
  return out.toByteArray()
}

private fun indexOf(dir: File): Map<String, String> =
  dir
    .walkTopDown()
    .filter { it.isFile }
    .associate { it.relativeTo(dir).path to LibraryChannels.sha256(it) }

private fun serve(
  channels: LibraryChannels,
  token: String? = "ci-token",
  block: suspend ApplicationTestBuilder.() -> Unit,
) = testApplication {
  application { designServer(channels.main, channels = channels, publishToken = token) }
  block()
}
