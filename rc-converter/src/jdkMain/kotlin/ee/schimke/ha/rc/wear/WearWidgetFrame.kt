package ee.schimke.ha.rc.wear

import ee.schimke.ha.design.DesignKey

/**
 * A Wear widget container's frame: its size, padding and corner radius, in dp. The Wear app draws
 * each card in the frame its widget gets, so a card looks the same in the app as it does once added
 * as a widget, and a preview draws it in the same one.
 *
 * On a watch the values come from its own widget host. Until a widget has been added there are
 * none, and the defaults are Glance Wear's own preview values for a round watch.
 */
data class WearWidgetFrame(
  /** [DesignKey.WEAR_SMALL] or [DesignKey.WEAR_LARGE]. */
  val container: String,
  val widthDp: Float,
  val heightDp: Float,
  val horizontalPaddingDp: Float,
  val verticalPaddingDp: Float,
  val cornerRadiusDp: Float,
) {
  companion object {
    val DEFAULT_SMALL = WearWidgetFrame(DesignKey.WEAR_SMALL, 200f, 60f, 8f, 8f, 26f)
    val DEFAULT_LARGE = WearWidgetFrame(DesignKey.WEAR_LARGE, 200f, 112f, 8f, 8f, 26f)
  }
}

/**
 * Card types that only fill a Small widget: a Large one would draw their small tier in a lot of
 * empty space, because what they show (forecasts, history, lists) doesn't travel to the watch. The
 * same list as the watch's picker (`WEAR_SMALL_ONLY_CARD_TYPES`), which a test in `:wear` checks.
 */
val SMALL_WEAR_WIDGET_ONLY_CARD_TYPES: Set<String> =
  setOf(
    "heading",
    "markdown",
    "clock",
    "weather-forecast",
    "logbook",
    "history-graph",
    "statistics-graph",
    "todo-list",
    "calendar",
  )
