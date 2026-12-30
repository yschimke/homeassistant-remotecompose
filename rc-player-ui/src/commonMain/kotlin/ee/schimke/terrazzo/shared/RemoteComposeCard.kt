package ee.schimke.terrazzo.shared

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import ee.schimke.composeai.rcplayer.compose.LocalRcLayoutAnimations
import ee.schimke.composeai.rcplayer.compose.RcComposePlayer
import ee.schimke.composeai.rcplayer.compose.composeSupportReport
import ee.schimke.composeai.rcplayer.compose.rcDownloadableFontRequests
import ee.schimke.composeai.rcplayer.protocol.RcDocument
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcNamedVariable
import ee.schimke.composeai.rcplayer.runtime.RcNamedValue
import ee.schimke.composeai.rcplayer.runtime.RcPlayerEvent

/** External images need a host resolver; keep that capability check at the player boundary. */
fun canPlayWithCmp(bytes: ByteArray, hostPictures: Boolean = false): Boolean =
  decodePlayableDocument(bytes, hostPictures).isSuccess

/**
 * A values-free template is safe only when the host can populate every data declaration. `meta.*`
 * names are the template's own metadata (a card design's binding recipe, `meta.binding_recipe`),
 * carried in the document for hosts that read it, never bound. `host.*` names are the display's
 * state (`host.ambient`, docs/architecture/ambient-mode.md), not the card's data: a host writes
 * them when it knows them, and the document's own value stands otherwise. So with `__cell.*`, the
 * size of a widget's cell (`HaCellSize`): a dashboard sets none, and the card measures its own.
 */
fun canBindWithCmp(
  bytes: ByteArray,
  bindings: Map<String, RcNamedValue>,
  hostPictures: Boolean = false,
): Boolean =
  decodePlayableDocument(bytes, hostPictures)
    .getOrNull()
    ?.operations
    ?.filterIsInstance<RcNamedVariable>()
    ?.all {
      val name = it.name.removePrefix("USER:")
      it.type == RcNamedVariable.COLOR_TYPE ||
        '.' !in name ||
        name.startsWith("meta.") ||
        name.startsWith("host.") ||
        name.startsWith("__cell.") ||
        acceptsBinding(it.type, bindings[name])
    } == true

private fun acceptsBinding(type: Int?, value: RcNamedValue?): Boolean =
  when (value) {
    is RcNamedValue.Text -> type == RcNamedVariable.STRING_TYPE
    is RcNamedValue.Integer -> type == RcNamedVariable.INT_TYPE
    is RcNamedValue.FloatValue -> type == RcNamedVariable.FLOAT_TYPE
    // A host's own palette, for a document that names its colours (`WearM3.onSurface`).
    is RcNamedValue.Color -> type == RcNamedVariable.COLOR_TYPE
    else -> false
  }

/**
 * With [hostPictures] the host's `LocalRcImageLoader` fetches the pictures a document only names;
 * without, such a document is refused, since its pictures would stay blank.
 */
private fun decodePlayableDocument(
  bytes: ByteArray,
  hostPictures: Boolean,
): Result<RcDocument> = runCatching {
  RcDocumentCodec.decode(bytes).also { document ->
    check(
      document
        .composeSupportReport(
          availableCustomComponents = ee.schimke.composeai.rcplayer.protocol.RcInput.configs,
          allowExternalImagePlaceholders = hostPictures,
          // A Google font is downloaded, and its text drawn in the default face until it arrives.
          availableFontFamilies =
            rcDownloadableFontRequests(document).mapTo(mutableSetOf()) { it.family },
        )
        .fullyRenderable,
    ) {
      "Document needs unsupported playback capabilities"
    }
  }
}

/**
 * The fonts a card may name that the host ships (a bundled face the device doesn't have); the
 * player's default resolves the device's own. The app provides its bundled fonts at its root.
 */
val LocalRcTypefaceLoader =
  androidx.compose.runtime.staticCompositionLocalOf {
    ee.schimke.composeai.rcplayer.compose.RcTypefaceLoader.Default
  }

/** Common playback boundary. Live values update without recreating document animations. */
@Composable
fun RemoteComposeCard(
  bytes: ByteArray,
  modifier: Modifier = Modifier,
  bindings: Map<String, RcNamedValue> = emptyMap(),
  animateLayoutChanges: Boolean = true,
  inputDrafts: ee.schimke.composeai.rcplayer.runtime.RcInputDrafts = remember {
    ee.schimke.composeai.rcplayer.runtime.RcInputDrafts()
  },
  inputEditing: Boolean = false,
  onInputSubmit: (String, Map<String, String>) -> Unit = { _, _ -> },
  hostPictures: Boolean = false,
  onEvent: (RcPlayerEvent) -> Unit = {},
) {
  val decoded = remember(bytes, hostPictures) { decodePlayableDocument(bytes, hostPictures) }
  val declared =
    remember(decoded) {
      decoded
        .getOrNull()
        ?.operations
        ?.filterIsInstance<RcNamedVariable>()
        ?.associate { it.name to it.type }
        .orEmpty()
    }
  val accepted = bindings.filter { (name, value) ->
    val type = declared[name] ?: declared["USER:$name"]
    acceptsBinding(type, value)
  }
  // The player's first layout must already see the real labels and readings. Applying them
  // only after composition animates template placeholder widths into the live text on each swap.
  val values =
    remember(decoded) { mutableStateMapOf<String, RcNamedValue>().apply { putAll(accepted) } }
  SideEffect {
    values.keys.toList().filter { it !in accepted }.forEach(values::remove)
    values.putAll(accepted)
  }
  val document = decoded.getOrNull()
  if (document == null) {
    BasicText("This card needs playback capabilities unavailable on this platform.", modifier)
  } else {
    // A document that throws while it plays is disabled, not the screen it is on.
    RcErrorBoundary(bytes, modifier, namedValues = { values.toMap() }) { fail ->
      CompositionLocalProvider(LocalRcLayoutAnimations provides animateLayoutChanges) {
        RcComposePlayer(
          document = document,
          modifier = Modifier,
          namedValues = values,
          onEvent = { event -> runCatching { onEvent(event) }.onFailure(fail) },
          typefaces = LocalRcTypefaceLoader.current,
          customComponents =
            ee.schimke.composeai.rcplayer.compose.rcInputComponents(
              inputDrafts,
              inputEditing,
              onSubmit = { action, values ->
                runCatching { onInputSubmit(action, values) }.onFailure(fail)
              },
            ),
        )
      }
    }
  }
}
