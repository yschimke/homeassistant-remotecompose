package ee.schimke.terrazzo.core.network

import de.infix.testBalloon.framework.core.testSuite
import java.net.ServerSocket
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

val LanReachabilityTest by testSuite {
  test("the answer is kept until the network changes or it is old") {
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

  test("a real port answers only while something listens") {
    val server = ServerSocket(0)
    val port = server.localPort
    assertTrue(LanReachability({ 0 }).isReachable("127.0.0.1", port))
    server.close()
    assertFalse(LanReachability({ 0 }).isReachable("127.0.0.1", port))
  }
}
