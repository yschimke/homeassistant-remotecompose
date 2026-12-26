package ee.schimke.terrazzo.wearsync

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.terrazzo.wearsync.proto.WearDnsAnswer
import ee.schimke.terrazzo.wearsync.proto.WearDnsLookup
import ee.schimke.terrazzo.wearsync.proto.decodeProto
import ee.schimke.terrazzo.wearsync.proto.encodeProto
import java.net.InetAddress
import java.net.UnknownHostException
import kotlin.test.assertEquals

/** The phone answering the watch's DNS lookups ([PhoneDnsService]). */
val PhoneDnsServiceTest by testSuite {
  robolectricTestSuite<PhoneDnsServiceTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class PhoneDnsServiceTestContent :
  RobolectricTestSuiteContent({
    test("the home networks name resolves to its addresses") {
      val addresses =
        answer("homeassistant.local") {
          listOf(InetAddress.getByAddress(it, byteArrayOf(192.toByte(), 168.toByte(), 1, 40)))
        }
      assertEquals(listOf("192.168.1.40"), addresses)
    }

    test("a name the phone cant resolve either answers none") {
      assertEquals(emptyList(), answer("nas.lan") { throw UnknownHostException(it) })
    }

    test("an unreadable or empty request answers none") {
      var asked = false
      val bytes =
        PhoneDnsService.answer(byteArrayOf()) {
          asked = true
          emptyList()
        }
      assertEquals(emptyList(), decodeProto<WearDnsAnswer>(bytes)!!.addresses)
      assertEquals(false, asked)
    }
  })

private fun answer(hostname: String, resolve: (String) -> List<InetAddress>): List<String> =
  decodeProto<WearDnsAnswer>(
      PhoneDnsService.answer(encodeProto(WearDnsLookup(hostname)), resolve),
    )!!
    .addresses
