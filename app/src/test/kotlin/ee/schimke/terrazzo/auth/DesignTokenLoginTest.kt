package ee.schimke.terrazzo.auth

import de.infix.testBalloon.framework.core.testSuite
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Settings names who a design server token is for, from the token alone. */
val DesignTokenLoginTest by testSuite {
  test("a device token names its login") {
    assertEquals("yschimke", designTokenLogin(token("device|yschimke|1824624381643")))
  }

  test("anything else names nobody") {
    assertNull(designTokenLogin("pasted-from-somewhere"))
    assertNull(designTokenLogin(token("session|yschimke|1")))
    assertNull(designTokenLogin(token("device||1")))
  }
}

private fun token(payload: String) =
  Base64.getUrlEncoder().withoutPadding().encodeToString(payload.toByteArray()) + ".signature"
