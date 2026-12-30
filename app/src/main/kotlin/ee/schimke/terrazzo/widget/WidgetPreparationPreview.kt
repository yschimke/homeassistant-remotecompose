@file:Suppress("RestrictedApi")

package ee.schimke.terrazzo.widget

import android.os.Looper
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.primitiveOrNull
import ee.schimke.ha.rc.formatState
import ee.schimke.terrazzo.core.widget.WidgetStore
import ee.schimke.terrazzo.dashboard.LauncherGrid
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.contentOrNull

/** What a [WidgetPreviewCapture] says about the widget it made, besides the widget itself. */
internal class WidgetPreviewReport {
  /** Why it drew its plain card in place of the design it names, or null. */
  var designProblem: WidgetStore.DesignProblem? = null

  fun onDesign(result: WidgetNamedDesigns.Result) {
    designProblem = (result as? WidgetNamedDesigns.Result.Fallback)?.problem
  }
}

internal typealias WidgetPreviewCapture =
  WidgetPreviewReport.(
    android.content.Context,
    String,
    CardConfig,
    HaSnapshot,
    WidgetSizeDp,
  ) -> RemoteViews?

internal val LocalWidgetPreviewCapture =
  staticCompositionLocalOf<WidgetPreviewCapture> {
    { context, baseUrl, card, snapshot, size ->
      TerrazzoWidgetProvider()
        .renderPreview(context, baseUrl, card, snapshot, size, onDesign = ::onDesign)
    }
  }

/**
 * Renders the actual launcher document, recaptured at each selected size. With [fixedSize] (an
 * installed widget's slot, from the launcher's own options) it renders at exactly that size, with
 * no size picker: the launcher, not this screen, owns a placed widget's size. Says so when it drew
 * the plain card because its design can't be, and [onRetryDesign] offers to fetch a missing one.
 */
@Composable
internal fun WidgetPreparationPreview(
  baseUrl: String,
  card: CardConfig,
  snapshot: HaSnapshot,
  fixedSize: WidgetSizeDp? = null,
  onRetryDesign: (suspend () -> Unit)? = null,
  onPreview: (RemoteViews?) -> Unit,
) {
  val context = LocalContext.current
  val capture = LocalWidgetPreviewCapture.current
  val focusManager = LocalFocusManager.current
  val keyboard = LocalSoftwareKeyboardController.current
  val entityId = card.raw["entity"]?.primitiveOrNull?.contentOrNull
  val entity = snapshot.states[entityId]
  val label =
    card.raw["name"]?.primitiveOrNull?.contentOrNull
      ?: entity?.attributes?.get("friendly_name")?.primitiveOrNull?.contentOrNull
      ?: "${card.type} widget"
  val stateLabel = entity?.let { formatState(it, snapshot) }.orEmpty()
  if (android.os.Build.VERSION.SDK_INT < WidgetInstaller.MIN_HOST_API) {
    Text("$label · $stateLabel", style = MaterialTheme.typography.titleMedium)
    return
  }
  val cornerRadius =
    with(LocalDensity.current) {
      context.resources.getDimension(android.R.dimen.system_app_widget_background_radius).toDp()
    }
  val bounds = remember(context) { LauncherWidgetSpec.gridBounds(context) }
  var width by rememberSaveable(bounds) { mutableIntStateOf(bounds.defaultCellsW) }
  var height by rememberSaveable(bounds) { mutableIntStateOf(bounds.defaultCellsH) }
  var prepared by remember { mutableStateOf<PreparedWidgetPreview?>(null) }

  var failed by remember { mutableStateOf(false) }
  var attempt by remember { mutableIntStateOf(0) }
  // Keep the last inflated view on screen during refresh/resize, but never install an older edit.
  val latestOnPreview by rememberUpdatedState(onPreview)
  LaunchedEffect(baseUrl, card, snapshot, width, height, attempt, capture, fixedSize) {
    if (prepared?.baseUrl != baseUrl || prepared?.card != card) latestOnPreview(null)
    failed = false
    // Coalesce typing/drag steps and keep capture/image loading off the UI thread.
    delay(100)
    val report = WidgetPreviewReport()
    val views =
      try {
        withContext(Dispatchers.Default) {
          capture(
            report,
            context,
            baseUrl,
            card,
            snapshot,
            fixedSize
              ?: WidgetSizeDp(width * LAUNCHER_CELL_WIDTH_DP, height * LAUNCHER_CELL_HEIGHT_DP),
          )
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (failure: Exception) {
        android.util.Log.e(
          "WidgetPreparationPreview",
          "Could not capture launcher preview",
          failure,
        )
        null
      }
    // Inflation and the state writes that publish the preview are UI work. Under the Compose UI
    // test clock the continuation can resume on the capture's worker thread, which attached the
    // native views and applied composition changes off the main thread: hop back only then, so
    // hosts that already resume on the main looper (the preview renderer among them) are
    // untouched.
    val ui =
      if (Looper.myLooper() == Looper.getMainLooper()) EmptyCoroutineContext else Dispatchers.Main
    withContext(ui) {
      val replacement =
        try {
          // Inflate on the UI thread before publishing. A failed capture or bitmap/layout
          // inflation must not tear down the last working native view.
          views?.let {
            PreparedWidgetPreview(
              baseUrl,
              card,
              it,
              inflateWidgetPreview(context, it),
              if (fixedSize != null) {
                "$label preview, $stateLabel, at its home screen size"
              } else "$label preview, $stateLabel, $width by $height cells",
              report.designProblem,
            )
          }
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (failure: Exception) {
          android.util.Log.e(
            "WidgetPreparationPreview",
            "Could not inflate launcher preview",
            failure,
          )
          null
        }
      failed = replacement == null
      if (replacement != null) prepared = replacement
      latestOnPreview(replacement?.views)
    }
  }
  if (failed) {
    OutlinedCard(Modifier.fillMaxWidth().testTag("widget-preview-error")) {
      Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Couldn't prepare the widget preview", style = MaterialTheme.typography.titleMedium)
        Text("Try again or use a smaller size. You can still design this card in Card Studio.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(onClick = { attempt++ }) { Text("Retry preview") }
          if (fixedSize == null && (width != bounds.minCellsW || height != bounds.minCellsH)) {
            OutlinedButton(
              onClick = {
                width = bounds.minCellsW
                height = bounds.minCellsH
              },
            ) {
              Text("Try compact")
            }
          }
        }
      }
    }
    if (prepared == null) return
  }
  prepared?.designProblem?.let { problem ->
    WidgetDesignNotice(
      problem,
      onRetry =
        onRetryDesign?.let { retry ->
          {
            retry()
            attempt++
          }
        },
    )
  }
  if (fixedSize != null) {
    Text(
      "As it is on your home screen: ${fixedSize.widthDp} × ${fixedSize.heightDp} dp. Resize it " +
        "there and it adapts.",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    // At the slot's own size; a slot wider than this screen scrolls rather than shrinks.
    Box(Modifier.horizontalScroll(rememberScrollState())) {
      Box(
        Modifier.size(fixedSize.widthDp.dp, fixedSize.heightDp.dp).testTag("widget-fixed-size"),
        contentAlignment = androidx.compose.ui.Alignment.Center,
      ) {
        PreparedPreview(prepared, cornerRadius)
      }
    }
    return
  }
  // One line of guidance: the widget adapts, so sizing here is a look, not a setting.
  Text(
    "Preview at $width × $height · drag the corner or pick a size. It adapts when you resize " +
      "it on your home screen.",
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    listOf(
        Triple("Compact", bounds.minCellsW, bounds.minCellsH),
        Triple(
          "Medium",
          2.coerceAtMost(bounds.maxCellsW),
          (if (bounds.maxCellsH > 2) 2 else 1).coerceAtMost(bounds.maxCellsH),
        ),
        Triple("Roomy", bounds.maxCellsW, bounds.maxCellsH),
      )
      .forEach { (label, w, h) ->
        FilterChip(
          selected = width == w && height == h,
          onClick = {
            focusManager.clearFocus()
            keyboard?.hide()
            width = w
            height = h
          },
          label = { Text(label) },
        )
      }
  }
  LauncherGrid(
    bounds,
    width,
    height,
    { w, h ->
      width = w
      height = h
    },
    MaterialTheme.colorScheme.outlineVariant,
    MaterialTheme.colorScheme.tertiary,
    MaterialTheme.colorScheme.secondary,
    MaterialTheme.colorScheme.primary,
  ) {
    PreparedPreview(prepared, cornerRadius)
  }
}

/**
 * The inflated launcher document, clipped to the launcher's widget corner; a spinner until then.
 */
@Composable
private fun PreparedPreview(
  prepared: PreparedWidgetPreview?,
  cornerRadius: androidx.compose.ui.unit.Dp,
) {
  val current = prepared
  if (current != null) {
    Box(
      modifier =
        Modifier.fillMaxSize()
          .clip(RoundedCornerShape(cornerRadius))
          .testTag("widget-render")
          .semantics { contentDescription = current.description },
    ) {
      AndroidView(
        factory = { ctx ->
          FrameLayout(ctx).apply {
            importantForAccessibility =
              android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
          }
        },
        update = { host ->
          if (host.getChildAt(0) !== current.frame) {
            // Both operations happen before the next draw; the host itself stays attached.
            host.removeAllViews()
            host.addView(current.frame, FrameLayout.LayoutParams(-1, -1))
          }
        },
        modifier = Modifier.fillMaxSize(),
      )
    }
  } else CircularProgressIndicator(modifier = Modifier.padding(12.dp))
}

private data class PreparedWidgetPreview(
  val baseUrl: String,
  val card: CardConfig,
  val views: RemoteViews,
  val frame: FrameLayout,
  val description: String,
  val designProblem: WidgetStore.DesignProblem? = null,
)

/** Native RemoteViews inflation, shared by both in-app previews and the launcher-parity test. */
internal fun inflateWidgetPreview(
  context: android.content.Context,
  views: RemoteViews,
): FrameLayout =
  FrameLayout(context).apply {
    addView(views.apply(context, this), FrameLayout.LayoutParams(-1, -1))
  }
