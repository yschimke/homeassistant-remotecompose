package ee.schimke.terrazzo.core.network

import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class LanReachabilityTest {
  @Test
  fun the_answer_is_kept_until_the_network_changes_or_it_is_old() {
    var network = 0
    var atHome = true
    var checks = 0
    val clock = TestTimeSource()
    val lan =
      LanReachability(
        networkVersion = { network },
        clock = clock,
        connects = { _, _ ->
          checks++
          atHome
        },
      )
    assertTrue(lan.isReachable("homeassistant", 8123))
    assertTrue(lan.isReachable("homeassistant", 8123))
    assertEquals(1, checks)

    atHome = false
    network++
    assertFalse(lan.isReachable("homeassistant", 8123))
    assertFalse(lan.isReachable("homeassistant", 8123))
    assertEquals(2, checks)

    // Home Assistant was only restarting: found again without a network change.
    atHome = true
    clock += 61.seconds
    assertTrue(lan.isReachable("homeassistant", 8123))
    assertEquals(3, checks)
  }

  @Test
  fun a_real_port_answers_only_while_something_listens() {
    val server = ServerSocket(0)
    val port = server.localPort
    assertTrue(LanReachability({ 0 }).isReachable("127.0.0.1", port))
    server.close()
    assertFalse(LanReachability({ 0 }).isReachable("127.0.0.1", port))
  }
}
