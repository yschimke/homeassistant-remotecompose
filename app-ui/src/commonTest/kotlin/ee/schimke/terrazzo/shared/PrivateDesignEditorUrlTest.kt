package ee.schimke.terrazzo.shared

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNull

val PrivateDesignEditorUrlTest by testSuite {
  test("opens only the one time link on the signed in home") {
    assertEquals(
      "https://home.example/api/terrazzo/designs-open/abc_123-X",
      privateDesignEditorUrl("https://home.example/", "/api/terrazzo/designs-open/abc_123-X"),
    )
    for (path in
      listOf(
        "//elsewhere.test/x",
        "https://elsewhere.test/x",
        "/api/terrazzo/designs-open/../x",
        "/api/terrazzo/designs-open/x?y=z",
        "/api/terrazzo/designs-open/",
      )) {
      assertNull(privateDesignEditorUrl("https://home.example", path))
    }
  }
}
