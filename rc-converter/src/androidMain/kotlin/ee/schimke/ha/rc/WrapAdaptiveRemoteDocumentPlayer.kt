@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.os.Build
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.remote.core.CoreDocument
import androidx.compose.remote.core.RemoteComposeBuffer
import androidx.compose.remote.core.operations.layout.Component
import androidx.compose.remote.core.operations.layout.LayoutComponent
import androidx.compose.remote.core.operations.layout.modifiers.OffsetModifierOperation
import androidx.compose.remote.player.core.RemoteDocument
import androidx.compose.remote.player.core.platform.BitmapLoader
import androidx.compose.remote.player.view.RemoteComposePlayer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.viewinterop.AndroidView
import ee.schimke.composeai.rcplayer.edit.RcComponentSize
import ee.schimke.composeai.rcplayer.edit.RcLayerImage
import ee.schimke.composeai.rcplayer.edit.RcLayerPicture
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.ha.rc.components.enableRemoteImageUrls
import ee.schimke.terrazzo.shared.RcErrorBoundary
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Wrap-content-friendly drop-in for [androidx.compose.remote.player.compose.RemoteDocumentPlayer].
 *
 * Works around an `androidx.compose.remote:remote-player-compose:1.0.0-alpha010` bug where pinning
 * width but leaving height unbounded fails to size the host slot to the document's intrinsic
 * content height. See https://github.com/yschimke/homeassistant-remotecompose/issues/153.
 *
 * Root cause: `RemoteComposeView.onMeasure` only invokes `CoreDocument.measure(...)` when its
 * `AndroidPaintContext` is non-null, and the paint context is constructed lazily on the first
 * `dispatchDraw` (`AndroidRemoteContext.useCanvas(canvas)`). The Compose-side
 * `RemoteDocumentPlayer` wraps the view in an `AndroidView` whose first `onMeasure` runs before the
 * first draw, so the View skips the document measure pass and reports the authored canvas size
 * instead of the intrinsic content size — the host slot ends up sized to the captured canvas.
 *
 * The fix here:
 * 1. Read the parent's max constraints via [BoxWithConstraints].
 * 2. Build a single [RemoteComposePlayer] view, warm it up with one off-screen `measure → layout →
 *    draw` cycle at the parent's max constraints. The draw populates the paint context.
 * 3. Re-measure the warmed-up view with the same specs; this time `onMeasure` runs the document's
 *    measure pass and reports the intrinsic content size.
 * 4. Pin a Compose `Box` to the resulting `(measuredWidth, measuredHeight)` and embed the same view
 *    via [AndroidView] inside. The view runs at EXACTLY constraints from the pinned `Box`, so the
 *    cached intrinsic measurement carries through.
 *
 * Single-View, no throwaway measurer — the same view we warm up is the one Compose displays. [seed]
 * writes the host's live values into the View before that warm-up draw, so its first frame shows
 * current data (docs/architecture/live-card-updates.md § First frame). Re-warms only when
 * [documentBytes] or the parent's constraints change.
 *
 * **Pinned (EXACTLY) slots.** When the parent fixes *both* axes (`Modifier.size(...)`, or a
 * `fillMaxSize()` inside an already-sized box — the card-history resize preview), the intrinsic
 * measurement above is the wrong model: a full-bleed `fillMaxSize()` document (the launcher widget
 * surface, [ee.schimke.ha.rc.components.RemoteHaWidgetSurface]) has *no* intrinsic size, so steps
 * 2–4 would collapse the slot to ~1px and render blank. Instead we play the document at the
 * parent's EXACT size — exactly as the launcher widget does — so it fills the slot and its runtime
 * size-breakpoints (see `RemoteSizeBreakpoint`) read the real canvas. The View is rebuilt (and
 * re-primed) whenever that size changes: a `RemoteComposePlayer` re-measured at a new size after
 * its first draw paints blank or only fills up to its first size, so re-using one View across a
 * resize is exactly the "widget goes blank once resized" bug. Decoded bytes are cached by the
 * caller, so a resize only rebuilds the View + prime, not the document.
 */
@Composable
fun WrapAdaptiveRemoteDocumentPlayer(
  documentBytes: ByteArray,
  modifier: Modifier = Modifier,
  bitmapLoader: BitmapLoader = BitmapLoader.UNSUPPORTED,
  init: (RemoteComposePlayer) -> Unit = {},
  seed: (RemoteComposePlayer) -> Unit = {},
  onNamedAction: (name: String, value: Any?) -> Unit = { _, _ -> },
  contentDescription: String? = null,
) {
  val context = LocalContext.current
  // A document that throws while it decodes, warms up, measures or draws is disabled, and an
  // atomic-symbol warning takes its place (RcErrorBoundary).
  RcErrorBoundary(documentBytes, modifier) { fail ->
    BoxWithConstraints {
      val density = LocalDensity.current
      val maxWPx = constraints.maxWidth
      val maxHPx = constraints.maxHeight

      if (constraints.hasFixedWidth && constraints.hasFixedHeight) {
        // The parent pins the slot (EXACTLY on both axes) — the launcher
        // widget and the long-press resize preview, whose size is forced
        // from outside. Build the player for this exact size and rebuild
        // it whenever the size changes (key on width/height too).
        //
        // We deliberately do NOT re-use one primed View across resizes: a
        // `RemoteComposePlayer` that has been measured + drawn once paints
        // blank — or only fills up to its first size — when it is later
        // re-measured at a different size (its layout is cached at the
        // first draw and never rebuilt; with `FEATURE_PAINT_MEASURE = 1`
        // it doesn't even re-run the document measure). That is the
        // "widget goes blank / doesn't fill once resized" bug. Re-keying
        // on the size gives each slot a freshly primed View that fills it
        // and reflows its size-breakpoints; the caller caches the decoded
        // bytes, so only the View + prime is rebuilt per (discrete) size.
        val view =
          remember(documentBytes, maxWPx, maxHPx) {
            runCatching {
                RemoteComposePlayer(context).apply {
                  setBitmapLoader(bitmapLoader)
                  installHaFonts()
                  setDocument(
                    RemoteDocument(decode(documentBytes).withNamedActions(onNamedAction, fail)),
                  )
                  // The live values before the first draw, so the View starts settled on them
                  // rather than tweening in from the document's baked ones a frame later.
                  seed(this)
                  // One off-screen draw warms the paint context so the first
                  // on-screen frame isn't blank; EXACTLY constraints size the
                  // View directly, so no intrinsic re-measure is needed.
                  primeFixed(this, maxWPx, maxHPx)
                  init(this)
                  addIdActionListener { id, value ->
                    runCatching { onNamedAction(id.toString(), value) }.onFailure(fail)
                  }
                }
              }
              .onFailure(fail)
              .getOrNull()
          } ?: return@BoxWithConstraints
        view.contentDescription = contentDescription
        // Swap the embedded View when a resize produces a new instance.
        key(view) { AndroidView(factory = { view }, modifier = Modifier.fillMaxSize()) }
      } else {
        val view =
          remember(documentBytes, maxWPx, maxHPx) {
            runCatching {
                RemoteComposePlayer(context).apply {
                  setBitmapLoader(bitmapLoader)
                  installHaFonts()
                  setDocument(
                    RemoteDocument(decode(documentBytes).withNamedActions(onNamedAction, fail)),
                  )
                  // The live values before the first draw, so the View starts settled on them
                  // rather than tweening in from the document's baked ones a frame later.
                  seed(this)
                  primeAndMeasure(this, maxWPx, maxHPx)
                  init(this)
                  // The View only exposes id-keyed action callbacks.
                  // The dashboard's `decodeHaAction` is keyed on the
                  // payload value (it doesn't care about the name),
                  // so we surface the id as the synthetic name and
                  // pass the value through.
                  addIdActionListener { id, value ->
                    runCatching { onNamedAction(id.toString(), value) }.onFailure(fail)
                  }
                }
              }
              .onFailure(fail)
              .getOrNull()
          } ?: return@BoxWithConstraints
        view.contentDescription = contentDescription
        val widthDp = with(density) { clampWarmupDimension(view.measuredWidth, maxWPx).toDp() }
        val heightDp = with(density) { clampWarmupDimension(view.measuredHeight, maxHPx).toDp() }
        Box(modifier = Modifier.size(widthDp, heightDp)) {
          // AndroidView's factory runs once per composition node. A new remembered player must
          // replace that node too, otherwise changed bytes keep painting the previous document.
          // Keep the same lifecycle as the fixed-slot path, including constraint-driven warmup.
          key(view) { AndroidView(factory = { view }, modifier = Modifier.fillMaxSize()) }
        }
      }
    }
  }
}

/**
 * Route [this] document's named host actions (the `ha` taps every in-app card sends) to
 * [onNamedAction]. The View player reports only numeric ones through `addIdActionListener`; a named
 * action goes to the document's own action callbacks, which nothing else registers.
 */
private fun CoreDocument.withNamedActions(
  onNamedAction: (String, Any?) -> Unit,
  fail: (Throwable) -> Unit,
): CoreDocument = apply {
  addActionCallback { name, value -> runCatching { onNamedAction(name, value) }.onFailure(fail) }
}

private fun decode(bytes: ByteArray): CoreDocument {
  // alpha14 rejects URL/file image ops at parse time unless opted in — see
  // ee.schimke.ha.rc.components.enableRemoteImageUrls.
  enableRemoteImageUrls()
  return CoreDocument().apply {
    initFromBuffer(RemoteComposeBuffer.fromInputStream(ByteArrayInputStream(bytes)))
  }
}

/**
 * Two-phase warmup:
 * - first `measure → layout → draw` populates the `AndroidPaintContext` (without it the document's
 *   measure pass is silently skipped);
 * - `forceLayout()` clears the cached measure result;
 * - second `measure` re-runs `onMeasure` with the same specs but a populated paint context, so the
 *   View reports the intrinsic content size instead of the authored canvas size.
 */
private const val MAX_WARMUP_DIMENSION_PX = 4096

private fun primeAndMeasure(view: RemoteComposePlayer, maxWPx: Int, maxHPx: Int) {
  val widthSpec = toMeasureSpec(maxWPx)
  val heightSpec = toMeasureSpec(maxHPx)
  view.measure(widthSpec, heightSpec)

  val measuredW = view.measuredWidth
  val measuredH = view.measuredHeight

  val warmupW = clampWarmupDimension(measuredW, maxWPx)
  val warmupH = clampWarmupDimension(measuredH, maxHPx)

  view.layout(0, 0, warmupW, warmupH)
  val warmupBmp = Bitmap.createBitmap(warmupW, warmupH, Bitmap.Config.ARGB_8888)
  view.draw(Canvas(warmupBmp))
  warmupBmp.recycle()
  // The initial draw can cache a partial layout at the full canvas height and leaves
  // `mFirstLayout = false` with animations enabled, which causes alpha26's root layout pass
  // to animate from the warmup canvas height instead of snapping to the intrinsic size.
  view.document.document.rootLayoutComponent?.let { root ->
    root.mFirstLayout = true
    root.mAnimateMeasure = null
  }
  view.document.document.invalidateMeasure()
  forceLayoutTree(view)
  view.measure(widthSpec, heightSpec)
}

private fun forceLayoutTree(view: View) {
  // RemoteComposePlayer is a FrameLayout. Clearing only its measurement cache leaves the inner
  // RemoteComposeView free to reuse its pre-paint measurement for identical MeasureSpecs.
  view.forceLayout()
  if (view is ViewGroup) {
    for (index in 0 until view.childCount) {
      forceLayoutTree(view.getChildAt(index))
    }
  }
}

/**
 * Single off-screen `measure → layout → draw` at an EXACTLY-sized slot, purely to populate the
 * `AndroidPaintContext` (the first on-screen frame would otherwise be blank). Unlike
 * [primeAndMeasure] there's no intrinsic re-measure: an EXACTLY constraint sizes the View directly,
 * and subsequent (e.g. animated) sizes are handled by the View re-measuring in place.
 */
private fun primeFixed(view: RemoteComposePlayer, wPx: Int, hPx: Int) {
  val w = wPx.coerceIn(1, MAX_WARMUP_DIMENSION_PX)
  val h = hPx.coerceIn(1, MAX_WARMUP_DIMENSION_PX)
  val widthSpec = View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY)
  val heightSpec = View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
  view.measure(widthSpec, heightSpec)
  view.layout(0, 0, w, h)
  val warmupBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
  view.draw(Canvas(warmupBmp))
  warmupBmp.recycle()
}

private fun clampWarmupDimension(measuredPx: Int, constraintMaxPx: Int): Int {
  val boundedByConstraint =
    if (constraintMaxPx == Constraints.Infinity) {
      measuredPx
    } else {
      min(measuredPx, constraintMaxPx)
    }
  return boundedByConstraint.coerceIn(1, MAX_WARMUP_DIMENSION_PX)
}

private fun toMeasureSpec(maxPx: Int): Int =
  if (maxPx == Constraints.Infinity) {
    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
  } else {
    View.MeasureSpec.makeMeasureSpec(maxPx, View.MeasureSpec.AT_MOST)
  }

/**
 * The height, in pixels, [bytes] lays out to at [widthPx] wide in the AndroidX View player: the
 * same two-phase warm-up the wrap-content player measures with, off screen. Null when the document
 * can't be played or measured (a View player that can't be made on this thread, say), so a caller
 * can fall back to a size it knows.
 */
fun measureDocumentHeightPx(
  context: android.content.Context,
  bytes: ByteArray,
  widthPx: Int,
): Int? = runCatching {
  val view =
    RemoteComposePlayer(context).apply {
      installHaFonts()
      setDocument(RemoteDocument(decode(bytes)))
    }
  primeAndMeasure(view, widthPx, Constraints.Infinity)
  view.measuredHeight.takeIf { it in 1 until MAX_WARMUP_DIMENSION_PX }
}
  .getOrNull()

/** [bytes] in the AndroidX View player, laid out and ready to draw at [widthPx] × [heightPx]. */
private fun playedAt(
  context: android.content.Context,
  bytes: ByteArray,
  widthPx: Int,
  heightPx: Int,
): RemoteComposePlayer {
  val view =
    RemoteComposePlayer(context).apply {
      installHaFonts()
      setDocument(RemoteDocument(decode(bytes)))
    }
  // The first frame lays out with sizes it is still measuring; the second reads them.
  repeat(2) { primeFixed(view, widthPx, heightPx) }
  return view
}

/** The size, in pixels, of each component of [bytes] played at [widthPx] × [heightPx]. */
internal fun componentSizesPx(
  context: android.content.Context,
  bytes: ByteArray,
  widthPx: Int,
  heightPx: Int,
): Map<Int, RcComponentSize> {
  val sizes = HashMap<Int, RcComponentSize>()
  fun visit(component: Component) {
    sizes[component.componentId] = RcComponentSize(component.width, component.height)
    component.mList.forEach { if (it is Component) visit(it) }
  }
  playedAt(context, bytes, widthPx, heightPx).document.document.rootLayoutComponent?.let(::visit)
  return sizes
}

/**
 * [picture] drawn by the AndroidX View player: a graphics layer as a still image. A canvas takes
 * the layer's perspective, which no document operation can. A photo is sent as WebP, a fraction of
 * its size as PNG; small drawings stay exact.
 */
internal fun layerImage(
  context: android.content.Context,
  picture: RcLayerPicture,
): RcLayerImage {
  val view =
    playedAt(context, RcDocumentCodec.encode(picture.document), picture.width, picture.height)
  val bitmap = Bitmap.createBitmap(picture.imageWidth, picture.imageHeight, Bitmap.Config.ARGB_8888)
  val canvas = Canvas(bitmap)
  canvas.saveLayerAlpha(null, (picture.alpha * 255).roundToInt())
  canvas.concat(Matrix().apply { setValues(picture.matrix.toFloatArray()) })
  view.draw(canvas)
  canvas.restore()
  val png = bitmap.compressed(Bitmap.CompressFormat.PNG, 100)
  val data =
    if (png.size <= SMALL_IMAGE_BYTES || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) png
    else bitmap.compressed(Bitmap.CompressFormat.WEBP_LOSSY, PHOTO_QUALITY)
  bitmap.recycle()
  return RcLayerImage(data, picture.imageWidth, picture.imageHeight)
}

private fun Bitmap.compressed(format: Bitmap.CompressFormat, quality: Int): ByteArray =
  ByteArrayOutputStream().also { compress(format, quality, it) }.toByteArray()

private const val SMALL_IMAGE_BYTES = 16 * 1024
private const val PHOTO_QUALITY = 90

/**
 * The narrowest [bytes] can be laid out without squeezing a part drawn at a fixed width, in pixels.
 *
 * It is laid out at two widths far wider than any card ([NARROW_PROBE_PX], [WIDE_PROBE_PX]) and
 * compared. For every container, the parts inside it drawn at a fixed width form a group, from the
 * leftmost one's left edge to the rightmost one's right edge, measured from the container's own
 * left edge. Where that span is the same at both widths the group is rigid (columns side by side,
 * the gaps between them, a part placed by an offset), however the container aligns it, and it needs
 * that span; where the room before or after it is the same too (a padding, an offset), it needs
 * that as well. Every fixed part needs at least its own width. What fills, wraps (text) or is
 * pushed apart by a part that fills changes between the two widths and needs nothing: 0 when that
 * is all there is. Null when it can't be measured.
 */
fun measureDocumentMinWidthPx(context: android.content.Context, bytes: ByteArray): Int? =
  runCatching {
    val narrow = laidOutParts(context, bytes, NARROW_PROBE_PX)
    val wide = laidOutParts(context, bytes, WIDE_PROBE_PX)
    if (narrow == null || wide == null || narrow.size != wide.size) return@runCatching null
    (minWidthOf(narrow, wide) ?: 0f).toInt().takeIf { it < NARROW_PROBE_PX }
  }
  .getOrNull()

/** Probe widths for [measureDocumentMinWidthPx]: far wider than a card is ever drawn. */
private const val NARROW_PROBE_PX = 8192
private const val WIDE_PROBE_PX = 12288

/**
 * One component as laid out: its left edge and width in document pixels, whether its width is
 * fixed, and [end], the index after its last descendant (its subtree is `index until end`).
 */
internal class LaidOutPart(val fixed: Boolean, val left: Float, val width: Float, var end: Int) {
  val right: Float
    get() = left + width
}

/** [measureDocumentMinWidthPx] over the same tree laid out at two widths, depth first. */
internal fun minWidthOf(narrow: List<LaidOutPart>, wide: List<LaidOutPart>): Float? {
  fun same(a: Float, b: Float) = kotlin.math.abs(a - b) < 0.5f
  var need = 0f
  for (c in narrow.indices) {
    val a = narrow[c]
    val b = wide[c]
    if (a.fixed) need = maxOf(need, a.width)
    val group = (c + 1 until a.end).filter { narrow[it].fixed }
    if (group.isEmpty()) continue
    // The group's span, and the room before and after it, from this container's edges.
    fun bounds(parts: List<LaidOutPart>, container: LaidOutPart): Triple<Float, Float, Float> {
      val start = group.minOf { parts[it].left } - container.left
      val stop = group.maxOf { parts[it].right } - container.left
      return Triple(start, stop - start, container.width - stop)
    }
    val (beforeA, spanA, afterA) = bounds(narrow, a)
    val (beforeB, spanB, afterB) = bounds(wide, b)
    if (!same(spanA, spanB)) continue
    var groupNeed = spanA
    if (same(beforeA, beforeB)) groupNeed += beforeA
    if (same(afterA, afterB)) groupNeed += afterA
    need = maxOf(need, groupNeed)
  }
  return need.takeIf { it > 0f }
}

/** Every component of [bytes] laid out at most [widthPx] wide, depth first, where it lands. */
private fun laidOutParts(
  context: android.content.Context,
  bytes: ByteArray,
  widthPx: Int,
): List<LaidOutPart>? {
  val view =
    RemoteComposePlayer(context).apply {
      installHaFonts()
      setDocument(RemoteDocument(decode(bytes)))
    }
  primeAndMeasure(view, widthPx, Constraints.Infinity)
  view.layout(0, 0, minOf(view.measuredWidth, widthPx), view.measuredHeight)
  val root = view.document.document.rootLayoutComponent ?: return null
  val parts = mutableListOf<LaidOutPart>()
  fun visit(component: Component, parentLeft: Float) {
    // Where it is drawn: where it was laid out (translateX), moved by any offset it carries,
    // which the player applies as it paints; its children move with it.
    val offset =
      (component as? LayoutComponent)
        ?.componentModifiers
        ?.modifiersList
        ?.filterIsInstance<OffsetModifierOperation>()
        ?.sumOf { it.x.toDouble() }
        ?.toFloat()
        ?.takeIf { it.isFinite() } ?: 0f
    val left = parentLeft + component.translateX + offset
    val fixed = (component as? LayoutComponent)?.widthModifier?.isExact == true
    val part = LaidOutPart(fixed, left, component.width, end = 0)
    parts += part
    component.mList.forEach { if (it is Component) visit(it, left) }
    part.end = parts.size
  }
  visit(root, 0f)
  return parts
}
