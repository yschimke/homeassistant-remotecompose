package ee.schimke.terrazzo.wasmo

import de.infix.testBalloon.framework.core.testSuite
import java.net.URLDecoder
import kotlin.test.assertEquals
import kotlin.test.assertFalse

val FormEncodingTest by testSuite {
  test("a form decodes to what was put in") {
    val token = "a+b/c==&x=1 %20 é\uD83D\uDE00~._-"
    val body = form(mapOf("grant_type" to "refresh_token", "refresh_token" to token))
    assertFalse('+' in body || ' ' in body)
    assertEquals(
      listOf("grant_type" to "refresh_token", "refresh_token" to token),
      body.split('&').map {
        URLDecoder.decode(it.substringBefore('='), "UTF-8") to
          URLDecoder.decode(it.substringAfter('='), "UTF-8")
      },
    )
  }
}
