package ee.schimke.ha.rc.components

/**
 * The named values a card that **lays itself out for its cell** reads its size from, in dp, in the
 * `USER` domain. A card with no host to set them (the dashboard) reads them from their defaults:
 * its own width, as the player measures it, and the height its design's proportions give that
 * width. A host whose cell it fills (a launcher widget, which re-bakes its document for every size
 * it is given, or a watch's widget container) writes both in, so the same document fills a 4×1, a
 * 2×2 or a 1×1 cell and lays its parts out for it (`LauncherCardDesigns` reads [HEIGHT_DP] as the
 * sign that a design does this).
 *
 * The UI Builder compiler's photo with controls (docs/architecture/card-design-server.md, "Photo
 * with controls") and the round thermostat card (`HaCardRoundThermostatCard`) are such cards.
 */
object HaCellSize {
  /** The cell's width in dp. */
  const val WIDTH_DP: String = "__cell.width_dp"

  /** The cell's height in dp. */
  const val HEIGHT_DP: String = "__cell.height_dp"
}
