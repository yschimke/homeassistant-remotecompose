package ee.schimke.terrazzo.shared

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.composeai.rcplayer.protocol.*
import ee.schimke.composeai.rcplayer.runtime.RcNamedValue
import kotlin.test.assertFalse
import kotlin.test.assertTrue

val RemoteComposeCompatibilityTest by testSuite {
  test("inline bitmaps use cmp while external bitmaps retain the host loader") {
    assertTrue(canPlayWithCmp(bytes(RcBitmapData.ENCODING_INLINE)))
    assertFalse(canPlayWithCmp(bytes(1)))
    assertTrue(canPlayWithCmp(bytes(1), hostPictures = true))
  }

  test("invalid documents do not enter the player") {
    assertFalse(canPlayWithCmp(byteArrayOf(1, 2, 3)))
  }

  test("converter only values cannot leak from the library fixture") {
    fun template(name: String) =
      RcDocumentCodec.encode(
        RcDocument(
          RcHeader(RcVersion(1, 0, 0)),
          listOf(RcNamedVariable(42, RcNamedVariable.STRING_TYPE, "USER:$name")),
        ),
      )
    val bindings = mapOf("light.s0.state" to RcNamedValue.Text("Off"))
    assertTrue(canBindWithCmp(template("light.s0.state"), bindings))
    assertTrue(canBindWithCmp(template("active_tab"), bindings))
    assertFalse(canBindWithCmp(template("card.md.content"), bindings))
    assertFalse(
      canBindWithCmp(
        template("light.s0.state"),
        mapOf("light.s0.state" to RcNamedValue.Integer(1)),
      ),
    )
  }
}

private fun bytes(encoding: Int): ByteArray =
  RcDocumentCodec.encode(
    RcDocument(
      RcHeader(RcVersion(1, 0, 0)),
      listOf(
        RcBitmapData(42, 1, 1, RcBitmapData.TYPE_RAW8888, encoding, byteArrayOf(0, 0, 0, -1)),
      ),
    ),
  )
