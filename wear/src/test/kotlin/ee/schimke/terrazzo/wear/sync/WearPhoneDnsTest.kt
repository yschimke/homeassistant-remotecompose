package ee.schimke.terrazzo.wear.sync

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.terrazzo.wearsync.proto.WearDnsAnswer
import ee.schimke.terrazzo.wearsync.proto.encodeProto
import java.net.InetAddress
import java.net.UnknownHostException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import okhttp3.Dns

/** The watch's DNS: its own, then its phone's ([WearPhoneDns]). */
val WearPhoneDnsTest by testSuite {
  robolectricTestSuite<WearPhoneDnsTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class WearPhoneDnsTestContent :
  RobolectricTestSuiteContent({
    test("a name the watch resolves never asks the phone") {
      val asked = mutableListOf<String>()
      val dns =
        WearPhoneDns(
          askPhone = {
            asked += it
            listOf(ha)
          },
          system = watchDns,
        )
      assertEquals(listOf(public), dns.lookup("example.com"))
      assertEquals(emptyList(), asked)
    }

    test("a home network name is resolved by the phone and kept") {
      var nowMs = 0L
      val asked = mutableListOf<String>()
      val dns =
        WearPhoneDns(
          askPhone = {
            asked += it
            listOf(ha)
          },
          system = watchDns,
          now = { nowMs },
        )
      assertEquals(listOf(ha), dns.lookup("homeassistant.local"))
      nowMs += WearPhoneDns.CACHE_MS - 1
      assertEquals(listOf(ha), dns.lookup("HomeAssistant.local"))
      assertEquals(listOf("homeassistant.local"), asked)
      nowMs += 1
      dns.lookup("homeassistant.local")
      assertEquals(2, asked.size)
    }

    test("a name neither resolves fails with the watchs own error and is not asked again at once") {
      var asked = 0
      val dns =
        WearPhoneDns(
          askPhone = {
            asked++
            null
          },
          system = watchDns,
        )
      val first = assertFailsWith<UnknownHostException> { dns.lookup("nas.lan") }
      assertEquals("Unable to resolve host \"nas.lan\"", first.message)
      assertFailsWith<UnknownHostException> { dns.lookup("nas.lan") }
      assertEquals(1, asked)
    }

    test("no phone in reach is asked again next time") {
      var phone = false
      val dns =
        WearPhoneDns(
          askPhone = { if (phone) listOf(ha) else throw UnknownHostException("no phone") },
          system = watchDns,
        )
      assertFailsWith<UnknownHostException> { dns.lookup("homeassistant.local") }
      phone = true
      assertEquals(listOf(ha), dns.lookup("homeassistant.local"))
    }

    test("no phone or a failing one is the watchs own error") {
      val own = UnknownHostException("own")
      val dns =
        WearPhoneDns(
          askPhone = { throw java.util.concurrent.TimeoutException("no phone") },
          system =
            object : Dns {
              override fun lookup(hostname: String): List<InetAddress> = throw own
            },
        )
      assertSame(own, assertFailsWith<UnknownHostException> { dns.lookup("homeassistant.local") })
    }

    test("the phones answer is read as addresses named for the host") {
      val addresses =
        WearPhoneDns.decodeAnswer(
          "homeassistant.local",
          encodeProto(WearDnsAnswer(listOf("192.168.1.40", "fd00::40", "not-an-address"))),
        )!!
      assertEquals(listOf("192.168.1.40", "fd00:0:0:0:0:0:0:40"), addresses.map { it.hostAddress })
      assertEquals(
        listOf("homeassistant.local", "homeassistant.local"),
        addresses.map { it.hostName },
      )
      assertNull(WearPhoneDns.decodeAnswer("nas.lan", encodeProto(WearDnsAnswer())))
    }
  })

private val ha by lazy {
  InetAddress.getByAddress("homeassistant.local", byteArrayOf(192.toByte(), 168.toByte(), 1, 40))
}

private val public by lazy {
  InetAddress.getByAddress("example.com", byteArrayOf(93, 184.toByte(), 215.toByte(), 14))
}

/** Resolves only public names, as a watch's DNS over Bluetooth does. */
private val watchDns by lazy {
  object : Dns {
    override fun lookup(hostname: String): List<InetAddress> =
      if (hostname == "example.com") listOf(public)
      else throw UnknownHostException("Unable to resolve host \"$hostname\"")
  }
}
