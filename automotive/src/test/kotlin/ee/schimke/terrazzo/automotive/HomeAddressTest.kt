package ee.schimke.terrazzo.automotive

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HomeAddressTest {
  @Test
  fun anAddressAsPeopleTypeIt() {
    assertEquals("https://example.ui.nabu.casa", homeAddress(" example.ui.nabu.casa/ "))
    assertEquals("https://ha.example.com:8443", homeAddress("ha.example.com:8443"))
    assertEquals("https://ha.example.com", homeAddress("https://ha.example.com/lovelace/0"))
    assertEquals("http://homeassistant.local:8123", homeAddress("homeassistant.local:8123"))
    assertEquals("http://192.168.1.50:8123", homeAddress("192.168.1.50:8123"))
  }

  @Test
  fun whatIsNoAddress() {
    assertNull(homeAddress(""))
    assertNull(homeAddress("my home"))
    assertNull(homeAddress("ftp://ha.example.com"))
  }
}
