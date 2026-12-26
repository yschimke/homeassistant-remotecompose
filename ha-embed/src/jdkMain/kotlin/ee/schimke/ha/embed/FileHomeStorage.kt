package ee.schimke.ha.embed

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Files in [directory], which is this library's alone. */
class FileHomeStorage(private val directory: File) : HomeStorage {
  override suspend fun read(name: String): ByteArray? =
    withContext(Dispatchers.IO) {
      try {
        file(name).takeIf { it.isFile }?.readBytes()
      } catch (_: IOException) {
        null
      }
    }

  /** Written beside the file first, so one the system stops halfway leaves the last whole one. */
  override suspend fun write(name: String, bytes: ByteArray) {
    withContext(Dispatchers.IO) {
      try {
        directory.mkdirs()
        val next = File.createTempFile(name, ".tmp", directory)
        next.writeBytes(bytes)
        Files.move(next.toPath(), file(name).toPath(), StandardCopyOption.REPLACE_EXISTING)
      } catch (_: IOException) {
        // A full disk costs the next start a download, and nothing more.
      }
    }
  }

  private fun file(name: String): File {
    require(NAME.matches(name)) { "not a file name: $name" }
    return File(directory, name)
  }

  private companion object {
    val NAME = Regex("[A-Za-z0-9-]+(\\.[a-z]+)?")
  }
}
