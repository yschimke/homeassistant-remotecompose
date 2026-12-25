package ee.schimke.ha.model

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNull

val ClientProfileTest by testSuite {
  test("wire form is lowercase name") {
    assertEquals("phone", ClientProfile.Phone.wire)
    assertEquals("wear", ClientProfile.Wear.wire)
    assertEquals("mono", ClientProfile.Mono.wire)
  }

  testSuite("every profile round trips through its wire form") {
    for (profile in ClientProfile.entries) {
      test("$profile") {
        assertEquals(profile, ClientProfile.parse(profile.wire), "round-trip for $profile")
      }
    }
  }

  test("parse is case insensitive") {
    assertEquals(ClientProfile.Tv, ClientProfile.parse("TV"))
    assertEquals(ClientProfile.Glance, ClientProfile.parse("Glance"))
  }

  test("parse returns null for null or unknown") {
    assertNull(ClientProfile.parse(null))
    assertNull(ClientProfile.parse(""))
    assertNull(ClientProfile.parse("desktop"))
  }
}
