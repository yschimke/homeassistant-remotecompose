package ee.schimke.terrazzo

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import ee.schimke.ha.client.DashboardSummary
import ee.schimke.ha.client.HaInstanceConfig
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.terrazzo.core.network.RemoteUrlStore
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.SessionConnectionStatus
import ee.schimke.terrazzo.core.session.keepPublicUrl
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

@ExtendWith(RobolectricExtension::class)
@Config(sdk = [35], application = Application::class)
class PublicAddressTest {
  /** Answers each question for its public address with the next of [answers], then the last. */
  private class FakeSession(private vararg val answers: String?) : HaSession {
    private var asked = 0

    override val baseUrl = "http://homeassistant:8123"
    override val connectionStatus = MutableStateFlow(SessionConnectionStatus.Connected)

    override suspend fun fetchInstanceConfig() =
      HaInstanceConfig(publicUrl = answers[minOf(asked++, answers.lastIndex)])

    override suspend fun connect() = Unit

    override suspend fun listDashboards(): List<DashboardSummary> = emptyList()

    override suspend fun loadDashboard(urlPath: String?): Pair<Dashboard, HaSnapshot> =
      error("unused")

    override suspend fun close() = Unit
  }

  private val store = RemoteUrlStore(ApplicationProvider.getApplicationContext())

  @Test
  fun theAddressFoundIsKeptAndRoutesRequests() = runTest {
    val session = FakeSession("https://home.example.org")
    backgroundScope.launch { keepPublicUrl(session, store) }
    store.externalUrl(session.baseUrl).first { it == "https://home.example.org" }
    assertEquals("home.example.org", store.externalHostFor("homeassistant")?.host)
  }

  @Test
  fun noneJustAfterARestartKeepsTheKnownAddress() = runTest {
    val session = FakeSession(null, "https://new.example.org")
    store.setExternalUrl(session.baseUrl, "https://home.example.org")
    backgroundScope.launch { keepPublicUrl(session, store) }
    assertEquals(
      listOf<String?>("https://home.example.org", "https://new.example.org"),
      store.externalUrl(session.baseUrl).distinctUntilChanged().take(2).toList(),
    )
  }

  @Test
  fun anAddressHomeAssistantNoLongerHasIsForgotten() = runTest {
    val session = FakeSession(null, null)
    store.setExternalUrl(session.baseUrl, "https://home.example.org")
    backgroundScope.launch { keepPublicUrl(session, store) }
    assertNull(store.externalUrl(session.baseUrl).first { it == null })
  }

  @Test
  fun signingOutForgetsWhatWasAnnounced() = runTest {
    store.setAnnouncedUrl("http://homeassistant:8123", "https://home.example.org")
    assertEquals("https://home.example.org", store.announcedUrl("http://homeassistant:8123"))
    store.clear("http://homeassistant:8123")
    assertNull(store.announcedUrl("http://homeassistant:8123"))
  }

  @Test
  fun onlyAPublicAddressForAHomeNetworkSignInIsAnotherWayIn() {
    assertTrue(isAwayAddress("http://homeassistant:8123", "https://home.example.org"))
    assertTrue(isAwayAddress("http://192.168.1.5:8123", "https://abc.ui.nabu.casa"))
    assertFalse(isAwayAddress("https://home.example.org", "https://home.example.org"))
    assertFalse(isAwayAddress("http://homeassistant:8123", "https://homeassistant.local:8123"))
  }
}
