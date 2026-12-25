package ee.schimke.terrazzo.shared

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals

val CardDesignServerTest by testSuite {
  test("default server is hosted library") {
    assertEquals("https://ha.coo.ee/api/cards/resolve", cardDesignResolveUrl("https://ha.coo.ee"))
    assertEquals(
      "https://ha.coo.ee/designs/v1/blobs/$sha.rc",
      cardDesignBlobUrl(DEFAULT_CARD_DESIGN_SERVER, sha),
    )
  }

  test("configured server is used for resolve and blob") {
    assertEquals(
      "http://localhost:8080/api/cards/resolve",
      cardDesignResolveUrl(" http://localhost:8080/ "),
    )
    assertEquals(
      "https://designs.example/designs/v1/blobs/$sha.rc",
      cardDesignBlobUrl("https://designs.example//", sha),
    )
  }

  test("blank server falls back to default") {
    assertEquals("https://ha.coo.ee/api/cards/resolve", cardDesignResolveUrl("  "))
  }
}

private val sha = "a".repeat(64)
