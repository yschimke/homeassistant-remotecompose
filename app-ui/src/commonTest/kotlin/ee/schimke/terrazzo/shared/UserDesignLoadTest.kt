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
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
  fun thePublicLibraryNeverStandsInForAPrivateDesign() = runTest {
    LibraryDesignMisses.available(id)
    // No request at all: the public resolve would answer with the card's ordinary template.
    assertNull(loadLibraryDesign(selected, "https://designs.example"))
    assertTrue("is private" in LibraryDesignMisses.reasons.value[id].orEmpty())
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

  private val sharedId = "user:shared-by-someone"
  private val sharedBytes = byteArrayOf(7, 8, 9)
  private val sharedSha = Sha256.hex(sharedBytes)
  private val sharedCard = selected.copy(designId = sharedId)

  /**
   * ha.coo.ee as anyone signed out sees it (its anonymous manifest lists the designs their authors
   * shared: [sharedId]), and a fake Home Assistant with the Terrazzo integration, whose
   * `/api/terrazzo/account-designs` answers the linked account's designs for its own token only;
   * [linked] and [rejected] are its `status`.
   */
  private fun home(
    requests: MutableList<String>,
    linked: Boolean = true,
    rejected: Boolean = false,
    integration: Boolean = true,
  ) =
    HttpClient(
      MockEngine { request ->
        val auth = request.headers[HttpHeaders.Authorization]
        val path = request.url.encodedPath
        requests += "$path ${auth ?: "anonymous"}"
        if (request.url.host == "ha.coo.ee") {
          assertNull(auth, "nothing of the client's goes to the design server")
          return@MockEngine when (path) {
            "/designs/v1/manifest.json" ->
              respond(
                Json.encodeToString(
                  DesignManifest.serializer(),
                  manifest(DesignEntry(key, sharedSha, sharedBytes.size, 1, designId = sharedId)),
                ),
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
              )
            "/designs/v1/blobs/$sharedSha.rc" -> respond(sharedBytes)
            else -> respond("", HttpStatusCode.NotFound)
          }
        }
        assertEquals("ha.example", request.url.host)
        when {
          !integration -> respond("404: Not Found", HttpStatusCode.NotFound)
          auth != "Bearer ha-token" -> respond("", HttpStatusCode.Unauthorized)
          path == "/api/terrazzo/account-designs/status" ->
            respond(
              """{"linked": $linked, "rejected": $rejected, "server": "https://ha.coo.ee"}""",
              headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
          !linked || rejected -> respond("""{"code": "not_linked"}""", HttpStatusCode.Conflict)
          path == "/api/terrazzo/account-designs/manifest.json" ->
            respond(
              Json.encodeToString(
                DesignManifest.serializer(),
                manifest(DesignEntry(key, sha, bytes.size, 1, designId = id)),
              ),
              headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
          path == "/api/terrazzo/account-designs/blobs/$sha.rc" -> respond(bytes)
          else -> respond("", HttpStatusCode.NotFound)
        }
      },
    )

  private val ha = HomeAccountDesigns("https://ha.example/") { "ha-token" }

  @Test
  fun withoutADesignTokenTheLinkedAccountsDesignComesThroughHomeAssistant() = runTest {
    val requests = mutableListOf<String>()
    assertContentEquals(
      bytes,
      loadUserDesign(selected, "", null, home(requests), home = ha),
    )
    // The design server anonymously first, then Home Assistant with the client's own Home
    // Assistant token: no design sign-in.
    assertEquals(
      listOf(
        "/designs/v1/manifest.json anonymous",
        "/api/terrazzo/account-designs/manifest.json Bearer ha-token",
        "/api/terrazzo/account-designs/blobs/$sha.rc Bearer ha-token",
      ),
      requests,
    )
    assertNull(LibraryDesignMisses.reasons.value[id])
    // The hosted server spelled out, or its API, is ha.coo.ee too.
    assertContentEquals(
      bytes,
      loadUserDesign(
        selected,
        "https://ha.coo.ee/designs/v1",
        null,
        home(mutableListOf()),
        home = ha,
      ),
    )
  }

  @Test
  fun aClientsOwnDesignTokenStillGoesToItsDesignServer() = runTest {
    val requests = mutableListOf<String>()
    assertContentEquals(
      bytes,
      loadUserDesign(
        selected,
        "https://designs.example",
        { "device-token" },
        server(requests),
        home = ha,
      ),
    )
    assertTrue(requests.all { it.startsWith("/designs/v1/") }, requests.toString())
  }

  @Test
  fun anotherDesignServerIsNeverStoodInForByHomeAssistant() = runTest {
    // Home Assistant links ha.coo.ee only: for another server, signed out reads as signed out.
    val requests = mutableListOf<String>()
    assertNull(
      loadUserDesign(selected, "https://designs.example", null, server(requests), home = ha),
    )
    assertEquals(listOf("/designs/v1/manifest.json anonymous"), requests)
  }

  @Test
  fun homeAssistantWithoutALinkSaysToSignInOnThePhone() = runTest {
    val requests = mutableListOf<String>()
    assertFailsWith<HomeAccountUnavailable> {
      loadUserDesign(selected, "", null, home(requests, linked = false), home = ha)
    }
    assertEquals(
      listOf(
        "/designs/v1/manifest.json anonymous",
        "/api/terrazzo/account-designs/manifest.json Bearer ha-token",
        "/api/terrazzo/account-designs/status Bearer ha-token",
      ),
      requests,
    )
    val reason = LibraryDesignMisses.reasons.value[id].orEmpty()
    assertTrue("Terrazzo app on your phone to link this Home Assistant" in reason, reason)
  }

  @Test
  fun aRefusedLinkAndAnOldIntegrationSaySo() = runTest {
    assertFailsWith<HomeAccountUnavailable> {
      loadUserDesign(selected, "", null, home(mutableListOf(), rejected = true), home = ha)
    }
    assertTrue("refused" in LibraryDesignMisses.reasons.value[id].orEmpty())
    assertFailsWith<HomeAccountUnavailable> {
      loadUserDesign(selected, "", null, home(mutableListOf(), integration = false), home = ha)
    }
    assertTrue("update the Terrazzo integration" in LibraryDesignMisses.reasons.value[id].orEmpty())
  }

  @Test
  fun homeAccountMissReasons() {
    assertNull(homeAccountMiss(id, HomeAccountState.Linked, listed = true, found = true))
    assertTrue(
      "isn't published to or shared" in
        homeAccountMiss(id, HomeAccountState.Linked, listed = false, found = false)!!,
    )
    assertTrue(
      "couldn't reach" in homeAccountMiss(id, HomeAccountState.Unreachable, false, false)!!,
    )
    assertTrue("card's shape" in homeAccountMiss(id, HomeAccountState.Linked, true, false)!!)
  }

  @Test
  fun aMissBeforeLinkingIsNotKeptByTheDashboardsLoadCache() = runTest {
    var linked = false
    val cache =
      DashboardLoadCache<LibraryDesignKey, ByteArray?>(this) { key ->
        loadUserDesign(key, "", null, home(mutableListOf(), linked = linked), home = ha)
      }
    // Thrown, not answered, so the cache drops it: once the phone links, the next load asks again.
    assertFailsWith<HomeAccountUnavailable> { cache.get(selected) }
    linked = true
    assertContentEquals(bytes, cache.get(selected))
  }

  @Test
  fun aSharedDesignStillDrawsFromTheDesignServerWithoutHomeAssistant() = runTest {
    // Shared by its author: the anonymous manifest lists it, linked or not, so the proxy is never
    // asked, and a Home Assistant without a link doesn't stop it drawing.
    for (linked in listOf(true, false)) {
      val requests = mutableListOf<String>()
      assertContentEquals(
        sharedBytes,
        loadUserDesign(sharedCard, "", null, home(requests, linked = linked), home = ha),
      )
      assertEquals(
        listOf("/designs/v1/manifest.json anonymous", "/designs/v1/blobs/$sharedSha.rc anonymous"),
        requests,
      )
      assertNull(LibraryDesignMisses.reasons.value[sharedId])
    }
    // With an older integration too.
    assertContentEquals(
      sharedBytes,
      loadUserDesign(sharedCard, "", null, home(mutableListOf(), integration = false), home = ha),
    )
  }
}
