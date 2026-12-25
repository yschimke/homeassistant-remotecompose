package ee.schimke.ha.client

import de.infix.testBalloon.framework.core.testSuite
import io.ktor.client.engine.mock.MockEngine
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

val HaClientHostedAuthTest by testSuite {
  test("failed session refresh does not fall back to the configured token") {
    var requests = 0
    val client =
      HaClient(
        HaConfig("https://ha.test", "stale-fixture-token"),
        MockEngine {
          requests++
          error("A failed session refresh must not open a socket")
        },
        accessTokenProvider = { error("Home Assistant session expired") },
      )
    try {
      val error = assertFailsWith<IllegalStateException> { client.connect() }
      assertEquals("Home Assistant session expired", error.message)
      assertEquals(0, requests)
    } finally {
      client.close()
    }
  }
}
