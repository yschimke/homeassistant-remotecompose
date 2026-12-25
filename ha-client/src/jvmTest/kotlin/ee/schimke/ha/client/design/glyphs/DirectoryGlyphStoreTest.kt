package ee.schimke.ha.client.design.glyphs

import de.infix.testBalloon.framework.core.testSuite
import java.nio.file.Files
import kotlin.test.assertContentEquals
import kotlin.test.assertNull

val DirectoryGlyphStoreTest by testSuite {
  test("a pack written is read back by its key across stores") {
    val directory = Files.createTempDirectory("glyphs").toFile()
    val key = "google:lobster two 14 @2 w400 italic"
    DirectoryGlyphStore(directory).write(key, byteArrayOf(1, 2, 3))
    assertContentEquals(byteArrayOf(1, 2, 3), DirectoryGlyphStore(directory).read(key))
    assertNull(DirectoryGlyphStore(directory).read("roboto 14 @2 w400"))
    directory.deleteRecursively()
  }
}
