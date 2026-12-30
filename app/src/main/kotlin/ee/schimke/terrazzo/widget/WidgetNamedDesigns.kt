package ee.schimke.terrazzo.widget

import android.content.Context
import android.util.Log
import ee.schimke.ha.design.CardDesignOverride
import ee.schimke.ha.design.cardDevice
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CaptureProfile
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.CardRegistry
import ee.schimke.ha.rc.LauncherCardDesigns
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.terrazzo.core.logs.referencedEntities
import ee.schimke.terrazzo.core.widget.WidgetStore
import ee.schimke.terrazzo.core.widget.WidgetStore.DesignProblem.Kind
import ee.schimke.terrazzo.dashboard.CardDesignPreload
import ee.schimke.terrazzo.dashboard.CardDesignSync
import ee.schimke.terrazzo.dashboard.CardDesigns
import ee.schimke.terrazzo.dashboard.NamedDesigns
import ee.schimke.terrazzo.dashboard.loadCardDesigns
import ee.schimke.terrazzo.terrazzoGraph
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * A launcher widget for a card that names a design (`design_id:`, or one it was switched to on this
 * phone, [NamedDesigns.designId]) draws that design, as its dashboard does: the same cached design
 * ([CardDesignPreload], else read from the cache as the dashboard reads it), bound to the card's
 * own values and taps, made playable by the launcher with [LauncherCardDesigns]. A design that
 * isn't installed, or that the launcher can't draw, is logged with the reason and the card draws
 * its built-in widget ([NamedDesigns.logSink], the in-app logs, and logcat under [TAG]).
 */
internal object WidgetNamedDesigns {
  private const val TAG = "WidgetNamedDesigns"

  /** What [render] decided for a card. */
  sealed interface Result {
    /** The card names no design: its launcher design or converter draws it. */
    data object NotNamed : Result

    class Drawn(val designId: String, val baked: LauncherCardDesigns.Outcome.Baked) : Result

    /**
     * The card draws its built-in widget. [kind] is what a person is told ([WidgetDesignNotice]);
     * null when nothing is wrong with the design, which is back once its device is.
     */
    class Fallback(
      val designId: String,
      val reason: String,
      val kind: WidgetStore.DesignProblem.Kind?,
    ) : Result {
      val problem: WidgetStore.DesignProblem?
        get() = kind?.let { WidgetStore.DesignProblem(it, reason) }
    }
  }

  /**
   * [card]'s named design as a launcher widget [widthDp] × [heightDp], or why it isn't. [styleCard]
   * is the card whose design override applies (see `TerrazzoWidgetProvider.renderPreview`).
   * [onLookup] hears the designs it was looked up among, for a session capture.
   */
  fun render(
    context: Context,
    card: CardConfig,
    styleCard: CardConfig,
    snapshot: HaSnapshot,
    widthDp: Int,
    heightDp: Int,
    dark: Boolean,
    cardStyle: HaUberTheme,
    captureProfile: CaptureProfile,
    systemTheme: Boolean,
    registry: CardRegistry,
    fetchImage: (String) -> ByteArray?,
    designs: () -> CardDesigns? = { cachedDesigns(context) },
    override: CardDesignOverride? = overrideFor(context, styleCard),
    onLookup: (CardDesigns?) -> Unit = {},
    layoutWidthDp: Int = dashboardCardWidthDp(context),
  ): Result {
    val designId = NamedDesigns.designId(styleCard, override) ?: return Result.NotNamed
    var looked: CardDesigns? = null
    val result = runCatching {
      resolve(
        context,
        designId,
        card,
        snapshot,
        widthDp,
        heightDp,
        dark,
        cardStyle,
        captureProfile,
        systemTheme,
        registry,
        fetchImage,
        { designs().also { looked = it } },
        override,
        layoutWidthDp,
      )
    }
      .getOrElse { Result.Fallback(designId, "it failed to draw: ${it.message}", Kind.NotDrawable) }
    onLookup(looked)
    when (result) {
      is Result.Fallback -> {
        val reason = "launcher widget draws its built-in card: $designId ${result.reason}"
        Log.w(TAG, reason)
        NamedDesigns.logSink(designId, reason)
      }
      is Result.Drawn ->
        Log.i(TAG, "launcher widget draws $designId at scale ${result.baked.scale}")
      Result.NotNamed -> Unit
    }
    return result
  }

  private fun resolve(
    context: Context,
    designId: String,
    card: CardConfig,
    snapshot: HaSnapshot,
    widthDp: Int,
    heightDp: Int,
    dark: Boolean,
    cardStyle: HaUberTheme,
    captureProfile: CaptureProfile,
    systemTheme: Boolean,
    registry: CardRegistry,
    fetchImage: (String) -> ByteArray?,
    designs: () -> CardDesigns?,
    override: CardDesignOverride?,
    layoutWidthDp: Int,
  ): Result {
    val loaded =
      designs()
        ?: return Result.Fallback(
          designId,
          "can't be read: no card design server is set",
          Kind.DesignsOff,
        )
    val style = loaded.loadedFor?.style ?: ee.schimke.ha.rc.components.ThemeStyle.entries.first()
    // The same key the dashboard finds the design under (cardTemplateFor): the card's own, else the
    // tile its one entity would draw as.
    val key =
      CardDesignTemplates.selectedDesignKeyFor(
        NamedDesigns.selectedCard(card),
        snapshot,
        style,
        dark,
        cardStyle = cardStyle,
      )
        ?: return Result.Fallback(
          designId,
          "has no key for this card (its entity isn't loaded)",
          kind = null,
        )
    val found =
      loaded.byDesign.find(
        designId,
        key.copy(variant = override?.variant ?: loaded.variant),
        cardDevice(card, snapshot),
        palette = loaded.palette,
      )
        ?: return if (designId in loaded.byDesign.ids)
          Result.Fallback(
            designId,
            "has no entry for this card's key $key",
            // A device that is away has a look of its own, which says so.
            Kind.NoMatch.takeUnless { isAway(card, snapshot) },
          )
        else
          Result.Fallback(
            designId,
            NamedDesigns.misses.value[designId]
              ?: "isn't installed on this phone yet (open the card's dashboard to install it)",
            Kind.Missing,
          )
    val designCard = CardDesignTemplates.designCard(card, snapshot, registry)
    val playback = CardDesignTemplates.playback(designCard, found.second, registry)
    val configuration = context.resources.configuration
    return when (
      val outcome =
        LauncherCardDesigns.render(
          context = context,
          template = found.second,
          playback = playback,
          snapshot = snapshot,
          widthDp = widthDp,
          heightDp = heightDp,
          densityDpi = configuration.densityDpi,
          fontScale = configuration.fontScale,
          layoutWidthDp = layoutWidthDp,
          captureProfile = captureProfile,
          target = LauncherCardDesigns.targetFor(systemTheme),
          fetchImage = fetchImage,
        )
    ) {
      is LauncherCardDesigns.Outcome.Baked -> Result.Drawn(designId, outcome)
      is LauncherCardDesigns.Outcome.Refused ->
        Result.Fallback(designId, outcome.reason, Kind.NotDrawable)
    }
  }

  /** Whether an entity [card] shows is unavailable, unknown or gone from Home Assistant. */
  private fun isAway(card: CardConfig, snapshot: HaSnapshot): Boolean =
    referencedEntities(card).any { snapshot.states[it]?.state in AWAY }

  private val AWAY = setOf(null, "unavailable", "unknown")

  /**
   * The width a full-width dashboard card has on this phone, in portrait: what a design is laid out
   * at before it is scaled into a cell.
   */
  internal fun dashboardCardWidthDp(context: Context): Int {
    val configuration = context.resources.configuration
    val portrait = minOf(configuration.screenWidthDp, configuration.screenHeightDp)
    return (portrait - DASHBOARD_MARGINS_DP).coerceAtLeast(MIN_LAYOUT_WIDTH_DP)
  }

  private const val DASHBOARD_MARGINS_DP = 24
  private const val MIN_LAYOUT_WIDTH_DP = 240

  /** The variant of its design [card] is drawn in: its own choice, else that of [designs]. */
  internal fun variantFor(context: Context, card: CardConfig, designs: CardDesigns?): String? =
    overrideFor(context, card)?.variant ?: designs?.variant

  private fun overrideFor(context: Context, card: CardConfig): CardDesignOverride? = runCatching {
    context.terrazzoGraph().cardDesignOverrideStore.overrides.value.forCard(card)
  }
    .getOrNull()

  /**
   * The dashboard's designs: those [CardDesignPreload] holds for the current choice, else read from
   * the cache for it (a widget update in a process that hasn't read them yet).
   */
  private fun cachedDesigns(context: Context): CardDesigns? = runBlocking {
    val choice = CardDesignSync.choice(context, context.terrazzoGraph().preferencesStore).first()
    if (!choice.enabled) return@runBlocking null
    CardDesignPreload.designs.value?.takeIf { it.loadedFor == choice }
      ?: loadCardDesigns(context, choice)
  }
}
