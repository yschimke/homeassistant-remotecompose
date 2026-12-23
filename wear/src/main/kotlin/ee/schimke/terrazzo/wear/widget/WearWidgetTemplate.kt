@file:Suppress("RestrictedApi")

package ee.schimke.terrazzo.wear.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.glance.wear.WearWidgetBrush
import androidx.glance.wear.WearWidgetDocument
import androidx.glance.wear.core.WearWidgetParams
import androidx.glance.wear.core.WearWidgetRawContent
import ee.schimke.composeai.rcplayer.edit.RcDisplay
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.rc.CaptureProfile
import ee.schimke.ha.rc.androidXExperimentalWrap
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.HaWearLevel
import ee.schimke.ha.rc.wear.WearContainerTemplate
import ee.schimke.ha.rc.wear.WearWidgetFrame

/**
 * [WearContainerTemplate] on this watch: its frame from Glance Wear's [WearWidgetParams], its
 * header and extras from Glance Wear's own capture, its display the watch's.
 */
internal object WearWidgetTemplate {
  const val HORIZONTAL_PADDING = WearContainerTemplate.HORIZONTAL_PADDING
  const val VERTICAL_PADDING = WearContainerTemplate.VERTICAL_PADDING
  const val CORNER_RADIUS = WearContainerTemplate.CORNER_RADIUS
  const val CONTAINER_COLOR = WearContainerTemplate.CONTAINER_COLOR

  /** [WearContainerTemplate.clipFrame] to the shape this host gave [params]. */
  fun clipFrame(context: Context, bytes: ByteArray, params: WearWidgetParams): ByteArray? =
    WearContainerTemplate.clipFrame(
      bytes,
      params.cornerRadiusDp * context.resources.displayMetrics.density,
    )

  suspend fun capture(
    context: Context,
    cardStyle: HaUberTheme = HaUberTheme.Classic,
    level: HaWearLevel? = null,
    profile: CaptureProfile = androidXExperimentalWrap,
    content: @Composable () -> Unit,
  ): ByteArray = WearContainerTemplate.capture(context, cardStyle, level, profile, content)

  fun namesFrame(document: ByteArray): Boolean = WearContainerTemplate.namesFrame(document)

  fun forApp(template: ByteArray, frame: WearWidgetFrame, containerArgb: Int? = null): ByteArray? =
    WearContainerTemplate.forApp(template, frame, containerArgb)

  /**
   * [template] as the document for a widget with [params] on this watch, or null when it can't be
   * made playable as a Wear widget (the caller then captures through Glance Wear itself).
   * [containerArgb] fills the container, the card's state tint
   * ([ContainerTint][ee.schimke.ha.rc.ContainerTint]); null keeps the default surface.
   */
  suspend fun instantiate(
    context: Context,
    template: ByteArray,
    params: WearWidgetParams,
    isPreview: Boolean = false,
    containerArgb: Int? = null,
  ): WearWidgetRawContent? {
    // Glance Wear's own capture of an empty container: its header (canvas, density, profile) and
    // extras are exactly what this widget's document carries.
    val empty =
      WearWidgetDocument(WearWidgetBrush.Companion) {}.captureRawContent(context, params, isPreview)
    val resources = context.resources
    val header =
      runCatching { RcDocumentCodec.decode(empty.rcDocument, RcWireLimits()).header }.getOrNull()
        ?: return null
    val bytes =
      WearContainerTemplate.instantiate(
        template,
        params.frame(),
        header,
        RcDisplay(resources.displayMetrics.density, resources.configuration.fontScale),
        containerArgb,
      ) ?: return null
    return WearWidgetRawContent(bytes, empty.extras, empty.widgetTitle)
  }
}

/** The frame a widget with these params draws in. */
internal fun WearWidgetParams.frame(): WearWidgetFrame =
  WearWidgetFrame(
    containerOf(containerType) ?: DesignKey.WEAR_LARGE,
    widthDp,
    heightDp,
    horizontalPaddingDp,
    verticalPaddingDp,
    cornerRadiusDp,
  )
