package ee.schimke.terrazzo.core.capture

import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** A session capture read back: from the zip the app writes, or the directory an agent edits. */
class CaptureArchive(
  val manifest: CaptureManifest,
  val events: List<CaptureEvent>,
  private val files: Map<String, ByteArray>,
) {
  /** The file an event names; an edit that names a missing one fails here, by its name. */
  fun file(name: String): ByteArray =
    requireNotNull(files[name]) { "The capture has no $name; it has ${files.keys.sorted()}" }

  companion object {
    const val MANIFEST = "manifest.json"
    const val EVENTS = "events.jsonl"
    const val FILES = "files/"

    /** Reads [source]; events are put in time order, so an edited line can stand anywhere. */
    fun read(source: File): CaptureArchive {
      val entries = if (source.isDirectory) readDirectory(source) else readZip(source)
      fun text(name: String) =
        requireNotNull(entries[name]) { "$source isn't a session capture: it has no $name" }
          .decodeToString()
      val manifest = CaptureJson.decodeFromString(CaptureManifest.serializer(), text(MANIFEST))
      require(manifest.format <= CaptureManifest.FORMAT) {
        "$source is in capture format ${manifest.format}; this build reads ${CaptureManifest.FORMAT}"
      }
      val events =
        text(EVENTS)
          .lineSequence()
          .withIndex()
          .filter { it.value.isNotBlank() }
          .map { (i, line) ->
            runCatching { CaptureJson.decodeFromString(CaptureEvent.serializer(), line) }
              .getOrElse {
                throw IllegalArgumentException("$EVENTS line ${i + 1}: ${it.message}", it)
              }
          }
      return CaptureArchive(manifest, events.sortedBy { it.t }.toList(), entries)
    }

    private fun readDirectory(dir: File): Map<String, ByteArray> =
      dir
        .walkTopDown()
        .filter { it.isFile }
        .associate { it.relativeTo(dir).invariantSeparatorsPath to it.readBytes() }

    // Names are only ever looked up in the map, never written to disk, so none can escape it.
    private fun readZip(zip: File): Map<String, ByteArray> =
      ZipFile(zip).use { file ->
        file
          .entries()
          .asSequence()
          .filterNot { it.isDirectory }
          .associate { entry -> entry.name to file.getInputStream(entry).use { it.readBytes() } }
      }

    fun zip(dir: File, out: OutputStream) {
      ZipOutputStream(out).use { zip ->
        dir
          .walkTopDown()
          .filter { it.isFile }
          .sortedBy { it.path }
          .forEach { file ->
            zip.putNextEntry(ZipEntry(file.relativeTo(dir).invariantSeparatorsPath))
            file.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
          }
      }
    }
  }
}
