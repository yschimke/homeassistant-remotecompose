package ee.schimke.ha.designserver

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.design.DesignChannelsCapability
import ee.schimke.ha.client.design.DesignLibraryCapabilities
import ee.schimke.ha.client.design.DesignLibraryInfo
import ee.schimke.ha.client.design.DesignPublisher
import ee.schimke.ha.client.design.DesignRepository
import ee.schimke.ha.client.design.DesignServerConfig
import ee.schimke.ha.client.design.RefreshResult
import ee.schimke.ha.design.BuiltDesign
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignSurface
import ee.schimke.ha.design.InMemoryDesignStore
import io.ktor.server.testing.testApplication
import java.io.File
import java.nio.file.Files
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The app's own design client against the server: what a phone pointed at it does. */
val ClientCompatibilityTest by testSuite {
  test("the apps design repository refreshes and resolves from the server") {
    testApplication {
      val template = object {}.javaClass.getResource("/tile-light.rc")!!.readBytes()
      val key =
        DesignKey(
          cardType = "tile",
          surface = DesignSurface.MobileApp,
          rcApiLevel = 8,
          shape = "domain=light",
          theme = "baked:Material3:light",
        )
      val dir = Files.createTempDirectory("designs").toFile()
      val now = System.currentTimeMillis()
      DesignPublisher.publish(listOf(BuiltDesign(key, 1, template)), serial = 1, nowEpochMs = now)
        .files
        .forEach { (path, bytes) ->
          File(dir, path).also { it.parentFile.mkdirs() }.writeBytes(bytes)
        }
      application { designServer(LibraryHolder(dir)) }

      val repository =
        DesignRepository(
          // As the app's design server setting: the server's client protocol base.
          DesignServerConfig(baseUrl = "http://localhost$API_BASE", allowUnsigned = true),
          InMemoryDesignStore(),
          client,
          clock = { now },
        )
      assertEquals(RefreshResult.Updated, repository.refresh(force = true))
      assertContentEquals(template, assertNotNull(repository.resolve(key)).bytes)
      // The second refresh revalidates the manifest by ETag.
      assertEquals(RefreshResult.NotModified, repository.refresh(force = true))
      // What a plain server offers: no publishing, no private designs, no watch faces.
      val info = assertNotNull(repository.info())
      assertEquals(DesignLibraryInfo.PROTOCOL, info.protocol)
      assertEquals(
        DesignLibraryCapabilities(
          manifest = 1,
          generate = 1,
          fonts = 1,
          glyphRanges = 1,
          bitmapFonts = 1,
          channels = DesignChannelsCapability(publish = false),
        ),
        info.capabilities,
      )
    }
  }

  test("a device token brings the persons private designs to the app") {
    testApplication {
      val template = object {}.javaClass.getResource("/tile-light.rc")!!.readBytes()
      val key =
        DesignKey(
          cardType = "tile",
          surface = DesignSurface.MobileApp,
          rcApiLevel = 8,
          shape = "domain=light",
          theme = "baked:Material3:light",
        )
      val dir = Files.createTempDirectory("designs").toFile()
      val now = System.currentTimeMillis()
      DesignPublisher.publish(listOf(BuiltDesign(key, 1, template)), serial = 1, nowEpochMs = now)
        .files
        .forEach { (path, bytes) ->
          File(dir, path).also { it.parentFile.mkdirs() }.writeBytes(bytes)
        }
      val store = UserDesignStore(Files.createTempDirectory("user-designs").toFile())
      val garage = key.copy(variant = "garage")
      store.publish("octocat", garage, template, slots = 1, sourceDesignId = "d", revision = 1)
      val github =
        GithubAuth(
          clientId = "id",
          clientSecret = "secret",
          publicUrl = "https://ha.example",
          sessionSecret = "session-secret",
          http = client,
        )
      application { designServer(LibraryHolder(dir), github = github, userDesigns = store) }

      fun repository(token: String) =
        DesignRepository(
          DesignServerConfig(
            baseUrl = "http://localhost$API_BASE",
            allowUnsigned = true,
            token = { token },
          ),
          InMemoryDesignStore(),
          client,
          clock = { now },
        )
      val anonymous = repository("")
      assertEquals(RefreshResult.Updated, anonymous.refresh(force = true))
      assertNull(anonymous.resolve(garage))

      val own = repository(github.deviceToken("octocat"))
      assertEquals(RefreshResult.Updated, own.refresh(force = true))
      assertContentEquals(template, assertNotNull(own.resolve(garage)).bytes)
      // The same answer for both: it describes the server, not the caller.
      assertEquals(1, assertNotNull(anonymous.info()).capabilities.privateDesigns)
      assertEquals(anonymous.info(), own.info())
    }
  }
}
