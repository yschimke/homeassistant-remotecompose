package ee.schimke.ha.rc

/** Probe widths for [measureDocumentMinWidthPx]: far wider than a card is ever drawn. */
internal const val NARROW_PROBE_PX = 8192
internal const val WIDE_PROBE_PX = 12288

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
