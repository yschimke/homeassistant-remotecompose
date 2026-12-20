package ee.schimke.terrazzo.shared

import ee.schimke.ha.design.DesignEntry
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignManifest
import ee.schimke.ha.design.DesignSurface
import ee.schimke.ha.design.Sha256
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * A dashboard card naming a private `user:` design (`design_id: user:…`, published with `POST
 * /api/my/designs`) loads it from the person's design server account with their design token, as
 * the phone's skin install does, and says why when it can't.
 */
class UserDesignLoadTest {
  private val id = "user:garage-door-test"
  private val bytes = byteArrayOf(4, 5, 6)
  private val sha = Sha256.hex(bytes)
  private val key =
    DesignKey(
      cardType = "tile",
      surface = DesignSurface.MobileApp,
      rcApiLevel = 8,
      shape = "device_class=garage;domain=cover;state_icon=garage",
      theme = "baked:Material3:light",
    )
  private val selected =
    LibraryDesignKey(JsonObject(emptyMap()), "classic", false, exact = key, designId = id)

  private fun manifest(vararg designs: DesignEntry) =
    DesignManifest(
      serial = 1,
      generatedAtEpochMs = 1,
      expiresAtEpochMs = Clock.System.now().toEpochMilliseconds() + 60_000,
      designs = designs.toList(),
    )

  /** A fake design server: its manifest lists the private design only for the right token. */
  private fun server(requests: MutableList<String>, blob: ByteArray = bytes) =
    HttpClient(
      MockEngine { request ->
        assertEquals("designs.example", request.url.host)
        val auth = request.headers[HttpHeaders.Authorization]
        requests += "${request.url.encodedPath} ${auth ?: "anonymous"}"
        if (request.url.encodedPath.endsWith("manifest.json")) {
          val private = DesignEntry(key, sha, bytes.size, 1, designId = id)
          val served = if (auth == "Bearer device-token") manifest(private) else manifest()
          respond(
            Json.encodeToString(DesignManifest.serializer(), served),
            headers = headersOf(HttpHeaders.ContentType, "application/json"),
          )
        } else respond(blob)
      },
    )

  @Test
  fun signedInPersonsPrivateDesignLoadsWithTheirTokenAndIsHashChecked() = runTest {
    val requests = mutableListOf<String>()
    assertContentEquals(
      bytes,
      loadUserDesign(selected, "https://designs.example", { "device-token" }, server(requests)),
    )
    assertEquals(
      listOf(
        "/designs/v1/manifest.json Bearer device-token",
        "/designs/v1/blobs/$sha.rc Bearer device-token",
      ),
      requests,
    )
    assertNull(LibraryDesignMisses.reasons.value[id])
    // A blob that doesn't hash to the manifest's entry is never drawn.
    assertNull(
      loadUserDesign(
        selected,
        "https://designs.example",
        { "device-token" },
        server(mutableListOf(), byteArrayOf(9)),
      ),
    )
  }

  @Test
  fun signedOutCardFallsBackAndSaysToSignIn() = runTest {
    val requests = mutableListOf<String>()
    assertNull(loadUserDesign(selected, "https://designs.example", null, server(requests)))
    assertEquals(listOf("/designs/v1/manifest.json anonymous"), requests)
    val reason = LibraryDesignMisses.reasons.value[id].orEmpty()
    assertTrue("sign in" in reason, reason)
    // A token for another account doesn't list it either: not shared with them.
    assertNull(
      loadUserDesign(selected, "https://designs.example", { "other-token" }, server(requests)),
    )
    assertTrue("isn't published to or shared" in LibraryDesignMisses.reasons.value[id].orEmpty())
  }

  @Test
  fun missReasonsNameTheCause() {
    val ok = ee.schimke.ha.client.design.RefreshResult.Updated
    val failed = ee.schimke.ha.client.design.RefreshResult.Failed
    assertNull(userDesignMiss(id, signedIn = true, ok, listed = true, found = true))
    assertTrue("couldn't reach" in userDesignMiss(id, true, failed, false, false)!!)
    assertTrue("no design for this card's shape" in userDesignMiss(id, true, ok, true, false)!!)
    assertTrue(isUserDesignId(id))
    assertFalse(isUserDesignId("library:tile"))
    assertFalse(isUserDesignId(null))
  }
}
