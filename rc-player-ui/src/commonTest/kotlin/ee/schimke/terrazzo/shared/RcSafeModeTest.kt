package ee.schimke.terrazzo.shared

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.composeai.rcplayer.protocol.RcDocument
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcHeader
import ee.schimke.composeai.rcplayer.protocol.RcNamedVariable
import ee.schimke.composeai.rcplayer.protocol.RcVersion
import ee.schimke.composeai.rcplayer.runtime.RcNamedValue
import kotlin.test.assertNotNull
import kotlin.test.assertNull

val RcSafeModeTest by testSuite {
  test("a document the player can run passes") {
    val bytes =
      RcDocumentCodec.encode(
        RcDocument(
          RcHeader(RcVersion(1, 0, 0)),
          listOf(RcNamedVariable(42, RcNamedVariable.STRING_TYPE, "USER:light.s0.state")),
        ),
      )
    assertNull(RcSafeMode.check(bytes))
    // Checked with the live values the host will play it with.
    assertNull(RcSafeMode.check(bytes, mapOf("light.s0.state" to RcNamedValue.Text("On"))))
  }

  test("bytes that are not a document fail") {
    assertNotNull(RcSafeMode.check(byteArrayOf(1, 2, 3)))
  }
}
