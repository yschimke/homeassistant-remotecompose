@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc.components

import ee.schimke.composeai.rccreation.compose.layout.RemoteDrawScope
import ee.schimke.composeai.rccreation.compose.layout.RemoteOffset
import ee.schimke.composeai.rccreation.compose.layout.RemoteSize
import ee.schimke.composeai.rccreation.compose.state.RemoteFloat
import ee.schimke.composeai.rccreation.compose.state.rf

/**
 * HA's built-in gauge: a flat-ended half annulus, with the 12:40 stroke/radius proportion of
 * ha-gauge. The stroke is a share of the live radius, so it stays in proportion at any size, and
 * the centre is left undrawn, so a translucent card (a theme's) shows nothing through it.
 */
internal fun RemoteDrawScope.homeAssistantArc(
  look: MeterLook,
  fraction: RemoteFloat,
  baseline: Float,
) {
  val arc = ArcBox(width, height, 0f, baseline)
  val stroke = arc.radius * (12f / 46f).rf
  val middle = arc.radius * (40f / 46f).rf
  val topLeft = RemoteOffset(arc.cx - middle, arc.baseY - middle)
  val size = RemoteSize(middle * 2f.rf, middle * 2f.rf)
  drawArc(strokePaint(stroke, look.track, round = false), 180f.rf, 180f.rf, false, topLeft, size)
  drawArc(
    strokePaint(stroke, look.value, round = false),
    180f.rf,
    fraction * 180f.rf,
    false,
    topLeft,
    size,
  )
}
