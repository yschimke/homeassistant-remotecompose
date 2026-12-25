package ee.schimke.terrazzo.core.network

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val LanConnectionPolicyTest by testSuite {
  test("loopback and emulator are lan") {
    assertTrue(LanConnectionPolicy.isLanHost("127.0.0.1"))
    assertTrue(LanConnectionPolicy.isLanHost("localhost"))
    assertTrue(LanConnectionPolicy.isLanHost("10.0.2.2"))
    assertTrue(LanConnectionPolicy.isLanHost("::1"))
  }

  test("only loopback hosts are loopback") {
    assertTrue(LanConnectionPolicy.isLoopbackHost("127.0.0.1"))
    assertTrue(LanConnectionPolicy.isLoopbackHost("localhost"))
    assertTrue(LanConnectionPolicy.isLoopbackHost("[::1]"))
    assertFalse(LanConnectionPolicy.isLoopbackHost("10.0.2.2"))
    assertFalse(LanConnectionPolicy.isLoopbackHost("192.168.1.50"))
    assertFalse(LanConnectionPolicy.isLoopbackHost("homeassistant.local"))
  }

  test("rfc1918 addresses are lan") {
    assertTrue(LanConnectionPolicy.isLanHost("192.168.1.50"))
    assertTrue(LanConnectionPolicy.isLanHost("10.0.0.1"))
    assertTrue(LanConnectionPolicy.isLanHost("172.16.0.1"))
    assertTrue(LanConnectionPolicy.isLanHost("172.31.255.254"))
  }

  test("public ipv4 addresses are not lan") {
    assertFalse(LanConnectionPolicy.isLanHost("8.8.8.8"))
    assertFalse(LanConnectionPolicy.isLanHost("172.32.0.1")) // just outside RFC1918
    assertFalse(LanConnectionPolicy.isLanHost("11.0.0.1"))
  }

  test("mdns and router suffixes are lan") {
    assertTrue(LanConnectionPolicy.isLanHost("homeassistant.local"))
    assertTrue(LanConnectionPolicy.isLanHost("hassio.home.arpa"))
    assertTrue(LanConnectionPolicy.isLanHost("ha.lan"))
    assertTrue(LanConnectionPolicy.isLanHost("ha.home"))
    assertTrue(LanConnectionPolicy.isLanHost("ha.internal"))
    // Trailing dot (fully-qualified mDNS form) should still match.
    assertTrue(LanConnectionPolicy.isLanHost("homeassistant.local."))
  }

  test("single label hostname is lan") {
    // "homeassistant" / "hassio" — won't resolve on public DNS.
    assertTrue(LanConnectionPolicy.isLanHost("homeassistant"))
    assertTrue(LanConnectionPolicy.isLanHost("hassio"))
  }

  test("public hostnames are not lan") {
    assertFalse(LanConnectionPolicy.isLanHost("example.com"))
    assertFalse(LanConnectionPolicy.isLanHost("home-assistant.io"))
    assertFalse(LanConnectionPolicy.isLanHost("nabu.casa"))
  }

  test("ipv6 link local and ula are lan") {
    assertTrue(LanConnectionPolicy.isLanHost("fe80::1"))
    assertTrue(LanConnectionPolicy.isLanHost("fc00::1"))
    assertTrue(LanConnectionPolicy.isLanHost("fd12:3456:789a::1"))
  }
}
