package ee.schimke.terrazzo.wearsync

import ee.schimke.terrazzo.wearsync.proto.WearDnsAnswer
import ee.schimke.terrazzo.wearsync.proto.WearDnsLookup
import ee.schimke.terrazzo.wearsync.proto.decodeProto
import ee.schimke.terrazzo.wearsync.proto.encodeProto
import java.net.InetAddress
import java.net.UnknownHostException
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The phone answering the watch's DNS lookups ([PhoneDnsService]). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PhoneDnsServiceTest {
  private fun answer(hostname: String, resolve: (String) -> List<InetAddress>): List<String> =
    decodeProto<WearDnsAnswer>(
        PhoneDnsService.answer(encodeProto(WearDnsLookup(hostname)), resolve),
      )!!
      .addresses

  @Test
  fun theHomeNetworksNameResolvesToItsAddresses() {
    val addresses =
      answer("homeassistant.local") {
        listOf(InetAddress.getByAddress(it, byteArrayOf(192.toByte(), 168.toByte(), 1, 40)))
      }
    assertEquals(listOf("192.168.1.40"), addresses)
  }

  @Test
  fun aNameThePhoneCantResolveEitherAnswersNone() {
    assertEquals(emptyList(), answer("nas.lan") { throw UnknownHostException(it) })
  }

  @Test
  fun anUnreadableOrEmptyRequestAnswersNone() {
    var asked = false
    val bytes =
      PhoneDnsService.answer(byteArrayOf()) {
        asked = true
        emptyList()
      }
    assertEquals(emptyList(), decodeProto<WearDnsAnswer>(bytes)!!.addresses)
    assertEquals(false, asked)
  }
}
