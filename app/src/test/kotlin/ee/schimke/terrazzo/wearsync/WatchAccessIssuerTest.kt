package ee.schimke.terrazzo.wearsync

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.DashboardSummary
import ee.schimke.ha.client.HaInstanceConfig
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.SessionConnectionStatus
import ee.schimke.terrazzo.wearsync.proto.WearAccess
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Each watch gets a token of its own, named for it; a watch that asks before the phone is connected
 * is answered when it connects; signing out deletes only the watches' tokens.
 */
val WatchAccessIssuerTest by testSuite {
  testFixture {
    object {
      var clock = 1_000_000L

      val sent = mutableListOf<Pair<String, WearAccess>>()

      val issuer =
        WatchAccessIssuer(
          send = { node, access -> sent += node to access },
          nodeName = { node ->
            mapOf("w1" to "Pixel Watch 3", "w2" to "Galaxy Watch", "w3" to "Pixel Watch 3")[node]
          },
          now = { clock },
        )
    }
  } asContextForEach
    {
      test("a watch gets its own named token and where to reach home assistant") { execution ->
        execution.testScope.run {
          val session = FakeSession()
          issuer.request("w1", session)
          issuer.request("w2", session)
          assertEquals(listOf("w1", "w2"), sent.map { it.first })
          val access = sent.first().second
          assertEquals("http://homeassistant.local:8123", access.baseUrl)
          assertEquals("https://home.example.org", access.externalUrl)
          assertEquals(session.tokens.getValue("Terrazzo Watch · Pixel Watch 3 · w1"), access.token)
          assertEquals(
            setOf(
              "Grafana",
              "Terrazzo Watch · Pixel Watch 3 · w1",
              "Terrazzo Watch · Galaxy Watch · w2",
            ),
            session.tokens.keys,
          )
        }
      }

      test("asking again soon gets nothing new and later replaces its token") { execution ->
        execution.testScope.run {
          val session = FakeSession()
          issuer.request("w1", session)
          issuer.request("w1", session)
          assertEquals(1, sent.size, "a watch asking in a loop isn't sent a token each time")
          clock += WatchAccessIssuer.REISSUE_AFTER_MS
          issuer.request("w1", session)
          assertEquals(listOf("token-1", "token-2"), sent.map { it.second.token })
          assertEquals("token-2", session.tokens.getValue("Terrazzo Watch · Pixel Watch 3 · w1"))
        }
      }

      test("a watch that asks before the phone connects is answered when it does") { execution ->
        execution.testScope.run {
          issuer.request("w1", null)
          val session = FakeSession(SessionConnectionStatus.Connecting)
          issuer.request("w2", session)
          assertTrue(sent.isEmpty())
          session.connectionStatus.value = SessionConnectionStatus.Connected
          issuer.onConnected(session)
          assertEquals(listOf("w1", "w2"), sent.map { it.first })
          issuer.onConnected(session)
          assertEquals(2, sent.size, "answered once")
        }
      }

      test("a session that cant issue keeps the watch waiting") { execution ->
        execution.testScope.run {
          issuer.request("w1", FakeSession(canIssue = false))
          assertTrue(sent.isEmpty())
          issuer.onConnected(FakeSession())
          assertEquals(listOf("w1"), sent.map { it.first })
        }
      }

      test("signing out deletes only the watches tokens") { execution ->
        execution.testScope.run {
          val session = FakeSession()
          issuer.request("w1", session)
          issuer.request("w2", session)
          session.tokens["Terrazzo Watchtower"] = "someone-elses"
          issuer.revokeAll(session)
          assertEquals(setOf("Grafana", "Terrazzo Watchtower"), session.tokens.keys)
        }
      }

      test("two watches of the same model keep their own tokens") { execution ->
        execution.testScope.run {
          val session = FakeSession()
          issuer.request("w1", session)
          issuer.request("w3", session)
          assertEquals(listOf("token-1", "token-2"), sent.map { it.second.token })
          assertEquals("token-1", session.tokens.getValue("Terrazzo Watch · Pixel Watch 3 · w1"))
          assertEquals("token-2", session.tokens.getValue("Terrazzo Watch · Pixel Watch 3 · w3"))
        }
      }

      test("a watchs token name ends with its node id") {
        assertEquals("Terrazzo Watch · 4c3d", WatchAccessIssuer.tokenName(null, "9a1f-4c3d"))
        assertEquals(
          "Terrazzo Watch · Pixel · 4c3d",
          WatchAccessIssuer.tokenName(" Pixel ", "9a1f4c3d"),
        )
        assertEquals("Terrazzo Watch", WatchAccessIssuer.tokenName("  ", ""))
        assertTrue(WatchAccessIssuer.isWatchToken(WatchAccessIssuer.tokenName(null, "")))
        assertTrue(WatchAccessIssuer.isWatchToken(WatchAccessIssuer.tokenName("Pixel", "ab12")))
      }
    }
}

private class FakeSession(
  status: SessionConnectionStatus = SessionConnectionStatus.Connected,
  private val canIssue: Boolean = true,
) : HaSession {
  override val baseUrl = "http://homeassistant.local:8123"
  override val connectionStatus = MutableStateFlow(status)

  /** The user's long-lived tokens, by name. */
  val tokens = linkedMapOf("Grafana" to "grafana-token")
  private var minted = 0

  override suspend fun createLongLivedToken(clientName: String, lifespanDays: Int): String? {
    if (!canIssue) return null
    check(clientName !in tokens) { "$clientName already exists" }
    return "token-${++minted}".also { tokens[clientName] = it }
  }

  override suspend fun deleteLongLivedTokens(matches: (String) -> Boolean): Int {
    val gone = tokens.keys.filter(matches)
    gone.forEach(tokens::remove)
    return gone.size
  }

  override suspend fun fetchInstanceConfig() =
    HaInstanceConfig(publicUrl = "https://home.example.org/")

  override suspend fun connect() = Unit

  override suspend fun listDashboards(): List<DashboardSummary> = emptyList()

  override suspend fun loadDashboard(urlPath: String?): Pair<Dashboard, HaSnapshot> =
    error("unused")

  override suspend fun close() = Unit
}
