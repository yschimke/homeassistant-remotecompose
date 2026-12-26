package ee.schimke.ha.embed

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.composeai.rcplayer.protocol.RcBitmapData
import ee.schimke.composeai.rcplayer.protocol.RcDocument
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcHeader
import ee.schimke.composeai.rcplayer.protocol.RcVersion
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.respond
import kotlin.test.assertContentEquals
import kotlinx.coroutines.flow.toList

/** A design with a picture that it only names, for the app to fetch. */
private val pictured =
  RcDocumentCodec.encode(
    RcDocument(
      RcHeader(RcVersion(1, 0, 0)),
      listOf(RcBitmapData(42, 1, 1, RcBitmapData.TYPE_RAW8888, 1, byteArrayOf(0, 0, 0, -1))),
    ),
  )

private val request =
  DesignRequest(
    key = null,
    url = "https://example.com/design.rc",
    card = json("""{"type":"picture-entity"}"""),
    style = "home-assistant",
    dark = false,
  )

val HomeDesignsTest by testSuite {
  test("a design whose pictures the app fetches is used, and kept") {
    val storage = InMemoryHomeStorage()
    val http = HttpClient(mockHome { respond(pictured) })
    val home = PreviewHome(HomeScope(EntityRule(domain = "camera")), testHome)
    val first = HomeDesigns(null, http, storage).design(request, home).toList()
    assertContentEquals(pictured, first.single())
    val again = HomeDesigns(null, http, storage).design(request, home).toList()
    assertContentEquals(pictured, again.first())
  }
}
