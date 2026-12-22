package ee.schimke.terrazzo.capture

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings → Developer: record a session, and share the last one recorded. */
@Composable
internal fun SessionCaptureSetting() {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val active by SessionCaptures.active.collectAsStateWithLifecycle()
  var failure by remember { mutableStateOf<String?>(null) }
  val saved by SessionCaptures.saved.collectAsStateWithLifecycle()
  val last by
    produceState<File?>(null, saved) {
      value = withContext(Dispatchers.IO) { SessionCaptures.list(context).firstOrNull() }
    }
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text("Record a session", style = MaterialTheme.typography.bodyLarge)
    Text(
      "Saves what your cards and widgets show, their states and pictures, and what you tap, to " +
        "replay a problem later. Sign-in tokens, codes and your home's address are left out; " +
        "names, states and pictures are not. It stays on this phone until you share it.",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      OutlinedButton(
        onClick = {
          val stopping = active != null
          scope.launch {
            failure =
              withContext(Dispatchers.IO) {
                runCatching {
                  if (stopping) SessionCaptures.stop(context)
                  else SessionCaptureProvider.startHere(context)
                }
                  .exceptionOrNull()
                  ?.let { it.message ?: it.javaClass.simpleName }
              }
          }
        },
      ) {
        Text(if (active != null) "Stop recording" else "Start recording")
      }
      last?.let { file ->
        TextButton(onClick = { share(context, file) }) {
          Text("Share last (${Formatter.formatShortFileSize(context, file.length())})")
        }
      }
    }
    failure?.let {
      Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
  }
}

private fun share(context: Context, capture: File) {
  val uri = SessionCaptureProvider.uriOf(context, capture)
  val send =
    Intent(Intent.ACTION_SEND)
      .setType("application/zip")
      .putExtra(Intent.EXTRA_STREAM, uri)
      .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
      .apply { clipData = ClipData.newRawUri(capture.name, uri) }
  context.startActivity(
    Intent.createChooser(send, "Share session").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
  )
}
