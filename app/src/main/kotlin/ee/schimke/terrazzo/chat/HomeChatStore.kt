package ee.schimke.terrazzo.chat

import android.content.Context
import androidx.core.util.AtomicFile
import dev.zacsweers.metro.Inject
import ee.schimke.ha.client.dashboard.DashboardChatLine
import java.io.File
import java.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * The home chat's words on this phone, so its one chat is still there after Android has closed the
 * app. Only the words: the cards under a reply showed what was live then. Kept out of backups, and
 * for one home at a time.
 */
@Inject
class HomeChatStore(context: Context) {
  private val file = AtomicFile(File(context.noBackupFilesDir, "home-chat.json"))

  @Serializable private data class Kept(val baseUrl: String, val lines: List<Line>)

  @Serializable private data class Line(val person: Boolean, val text: String)

  /** What was kept for the home at [baseUrl], oldest first. */
  fun read(baseUrl: String): List<DashboardChatLine> =
    try {
      Json.decodeFromString<Kept>(file.readFully().decodeToString())
        .takeIf { it.baseUrl == baseUrl }
        ?.lines
        .orEmpty()
        .map { DashboardChatLine(fromPerson = it.person, text = it.text) }
    } catch (_: IOException) {
      emptyList() // Nothing kept yet.
    } catch (_: SerializationException) {
      emptyList()
    }

  /** Keeps the newest [MAX_LINES] of [lines]; none removes the file. Failures aren't kept. */
  fun write(baseUrl: String, lines: List<DashboardChatLine>) {
    val kept =
      lines
        .filter { !it.error && it.text.isNotBlank() }
        .takeLast(MAX_LINES)
        .map { Line(it.fromPerson, it.text) }
    if (kept.isEmpty()) return file.delete()
    try {
      val out = file.startWrite()
      try {
        out.write(Json.encodeToString(Kept(baseUrl, kept)).encodeToByteArray())
        file.finishWrite(out)
      } catch (e: IOException) {
        file.failWrite(out)
        throw e
      }
    } catch (_: IOException) {
      // A full disk: the chat goes on, and is gone when the app is.
    }
  }

  companion object {
    const val MAX_LINES = 100
  }
}
