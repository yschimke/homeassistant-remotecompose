package ee.schimke.terrazzo.capture

import android.Manifest
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import ee.schimke.terrazzo.terrazzoGraph
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * Session captures for an adb shell, so an agent whose harness lets it run adb can start, mark,
 * stop and fetch one (`scripts/session-capture.py`), release builds included:
 * ```
 * adb shell content insert --uri content://ee.schimke.harc.capture --bind label:s:garage
 * adb shell content delete --uri content://ee.schimke.harc.capture/running
 * adb exec-out content read --uri content://ee.schimke.harc.capture/latest > session.hacapture.zip
 * ```
 *
 * Android lets only holders of `android.permission.DUMP` in, which the shell is and which an app
 * can't be granted by its user. The one exception is a capture the person shares, read under the
 * grant on its address that sharing gives. It records only: nothing here acts on Home Assistant.
 *
 * It has no `call` method, whose callers the framework doesn't check.
 */
class SessionCaptureProvider : ContentProvider() {
  private val app: Context
    get() = checkNotNull(context).applicationContext

  override fun onCreate(): Boolean = true

  override fun attachInfo(context: Context, info: ProviderInfo) {
    super.attachInfo(context, info)
    check(
      info.exported && info.readPermission == PERMISSION && info.writePermission == PERMISSION,
    ) {
      "SessionCaptureProvider must be behind $PERMISSION"
    }
  }

  /**
   * Starts a capture, with the `label` and whether to keep `images` given, and returns its address.
   */
  override fun insert(uri: Uri, values: ContentValues?): Uri {
    require(uri.pathSegments.isEmpty()) { "A capture is started at the root, not $uri" }
    val id =
      startHere(
        app,
        label = values?.getAsString(LABEL).orEmpty(),
        images = values?.getAsBoolean(IMAGES) ?: true,
      )
    return uri.buildUpon().appendPath(id).build()
  }

  /** Marks the running capture with `note`. */
  override fun update(
    uri: Uri,
    values: ContentValues?,
    selection: String?,
    selectionArgs: Array<out String>?,
  ): Int {
    requireRunning(uri)
    val note = requireNotNull(values?.getAsString(NOTE)) { "Bind $NOTE:s:<text>" }
    val recorder = SessionCaptures.active.value ?: return 0
    recorder.note(note)
    return 1
  }

  /** Ends the running capture, which is then the latest saved one. No saved one can be deleted. */
  override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
    requireRunning(uri)
    return if (SessionCaptures.stop(app) == null) 0 else 1
  }

  private fun requireRunning(uri: Uri) =
    require(uri.pathSegments == listOf(RUNNING)) { "Only /$RUNNING can be changed, not $uri" }

  override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
    if (mode != "r") throw SecurityException("Captures are read-only")
    return ParcelFileDescriptor.open(fileOf(uri), ParcelFileDescriptor.MODE_READ_ONLY)
  }

  /** The capture [uri] names, chosen from the ones there are, so no path can reach another file. */
  private fun fileOf(uri: Uri): File {
    val name = uri.pathSegments.singleOrNull()
    val captures = SessionCaptures.list(app)
    return (if (name == LATEST) captures.firstOrNull()
    else captures.firstOrNull { SessionCaptures.idOf(it) == name || it.name == name })
      ?: throw FileNotFoundException("No capture $uri")
  }

  override fun getType(uri: Uri): String = "application/zip"

  /** The saved captures, one of them, or the `running` one if there is one. */
  override fun query(
    uri: Uri,
    projection: Array<out String>?,
    selection: String?,
    selectionArgs: Array<out String>?,
    sortOrder: String?,
  ): Cursor {
    if (uri.pathSegments == listOf(RUNNING)) {
      return MatrixCursor(arrayOf("elapsed_ms", "events")).apply {
        SessionCaptures.active.value?.let { addRow(arrayOf<Any>(it.elapsedMs, it.recorded)) }
      }
    }
    val files = if (uri.pathSegments.isEmpty()) SessionCaptures.list(app) else listOf(fileOf(uri))
    return MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
      files.forEach { addRow(arrayOf<Any>(it.name, it.length())) }
    }
  }

  companion object {
    private const val PERMISSION = Manifest.permission.DUMP
    private const val LATEST = "latest"
    private const val RUNNING = "running"
    private const val LABEL = "label"
    private const val IMAGES = "images"
    private const val NOTE = "note"

    fun uriOf(context: Context, capture: File): Uri =
      Uri.parse("content://${context.packageName}.capture/${capture.name}")

    /** Starts a capture that leaves out the addresses of every home this app knows. */
    fun startHere(context: Context, label: String = "", images: Boolean = true): String {
      val graph = context.terrazzoGraph()
      val origins = runBlocking {
        val bases =
          (listOfNotNull(graph.offlineCache.lastInstance()) +
              graph.widgetStore.installed.first().map { it.baseUrl })
            .distinct()
        bases + bases.mapNotNull { graph.remoteUrlStore.externalUrl(it).first() }
      }
      return SessionCaptures.start(context, label, images, origins)
    }
  }
}
