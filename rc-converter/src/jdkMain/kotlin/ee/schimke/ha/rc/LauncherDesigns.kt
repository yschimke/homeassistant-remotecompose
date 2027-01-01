@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rcplayer.edit.RcHardcodedValue
import ee.schimke.composeai.rcplayer.edit.bitmapUrls
import ee.schimke.composeai.rcplayer.edit.collapseConstantStateLayouts
import ee.schimke.composeai.rcplayer.edit.embedBitmapUrls
import ee.schimke.composeai.rcplayer.edit.hardcodeNamedValues
import ee.schimke.composeai.rcplayer.edit.optimize
import ee.schimke.composeai.rcplayer.edit.withoutExpressionAnimations
import ee.schimke.composeai.rcplayer.protocol.RcBitmapFontData
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcDrawBitmapFontTextRun
import ee.schimke.composeai.rcplayer.protocol.RcOpcodes
import ee.schimke.composeai.rcplayer.protocol.RcTextData
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignSurface
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaCellSize
import ee.schimke.ha.rc.components.HaControlLockMode
import ee.schimke.ha.rc.components.HaTheme
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.LocalTemplateBindings
import ee.schimke.ha.rc.components.ProvideCardChrome
import ee.schimke.ha.rc.components.ProvideCardStyle
import ee.schimke.ha.rc.components.ProvideExpressionNames
import ee.schimke.ha.rc.components.ProvideHaControlLockMode
import ee.schimke.ha.rc.components.ProvideHaUberStyle
import ee.schimke.ha.rc.components.ProvideSystemHaTheme
import ee.schimke.ha.rc.components.ProvideWidgetActionRegistry
import ee.schimke.ha.rc.components.RemoteHaControlLockFrame
import ee.schimke.ha.rc.components.RemoteHaWidgetSurface
import ee.schimke.ha.rc.components.TemplateBindings
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.components.WidgetActionRegistry
import ee.schimke.ha.rc.components.WidgetOpenApp
import ee.schimke.ha.rc.components.cardPalette
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.runBlocking

/**
 * How a launcher widget draws its card: in [cardStyle], on the launcher's own colours, or with
 * [appPalette] on the app's.
 * - **System colours** ([appPalette] null, the default): the style's instruments, type, shapes and
 *   ink on the colours the launcher resolves ([ProvideHaUberStyle]). Classic is the cards' own look
 *   on them, as widgets always were. An inked style (LCD, Nixie) still prints in its ink.
 * - **App style**: the style with its palette, as on the dashboard. Classic draws in the app's
 *   palette ([appPalette]); every other style brings its own.
 */
data class LauncherLook(
  val cardStyle: HaUberTheme = HaUberTheme.Classic,
  val appPalette: ThemeStyle? = null,
) {
  /** What this look adds to a launcher key's theme; empty for the classic system look. */
  internal val keySuffix: String
    get() =
      if (cardStyle.id == HaUberTheme.Classic.id && appPalette == null) ""
      else ":${cardStyle.id}" + (appPalette?.let { ":$APP_PREFIX${it.name}" } ?: "")

  /** [content] in this look, inside the launcher's theme. */
  @Composable
  internal fun Provide(dark: Boolean, content: @Composable () -> Unit) {
    when {
      appPalette != null ->
        ProvideCardStyle(
          cardStyle,
          cardStyle.cardPalette(appPalette, dark),
          dark,
          content = content,
        )
      cardStyle.id == HaUberTheme.Classic.id -> content()
      else -> ProvideHaUberStyle(cardStyle, dark, content)
    }
  }

  companion object {
    private const val APP_PREFIX = "app-"

    /** The look a launcher key's theme parts after the mode name ([keySuffix], split). */
    internal fun parse(parts: List<String>): LauncherLook {
      val style = parts.getOrNull(0)?.let(HaUberTheme::byId) ?: HaUberTheme.Classic
      val palette =
        parts.getOrNull(1)?.removePrefix(APP_PREFIX)?.let { name ->
          ThemeStyle.entries.firstOrNull { it.name == name }
        }
      return LauncherLook(style, palette)
    }
  }
}

/**
 * The launcher-widget content of [card]: the same tree for a live capture and a design template.
 * The widget surface paints the themed card background across the whole canvas and suppresses the
 * card's own chrome; taps are numeric host actions collected in [widgetActions].
 *
 * A card with a slider starts with its controls locked ([HaControlLockMode.Locked], by default when
 * [cardHasDragControls]): a home screen is brushed by every swipe across it, and a slider makes the
 * player claim the swipes that start on the widget, so its toggles and sliders act only once its
 * "Slide to unlock" strip has been slid ([RemoteHaControlLockFrame]). Taps that only show something
 * (more-info, open the app) are never locked.
 */
@Composable
fun LauncherWidgetContent(
  registry: CardRegistry,
  profile: CaptureProfile,
  dark: Boolean,
  widgetActions: WidgetActionRegistry,
  card: CardConfig,
  snapshot: HaSnapshot,
  captureSizeDp: WidgetCaptureSizeDp? = null,
  look: LauncherLook = LauncherLook(),
  /** Keep the card fonts, for a [LauncherFontFilter] to draw from bitmap fonts. */
  cardFonts: Boolean = false,
  controlLock: HaControlLockMode =
    if (cardHasDragControls(card, snapshot)) HaControlLockMode.Locked else HaControlLockMode.Off,
  content: @Composable (RemoteModifier) -> Unit = { RenderChild(card, snapshot, it) },
) {
  CompositionLocalProvider(
    LocalWidgetCaptureSizeDp provides captureSizeDp,
    // The launcher's renderer never writes the ambient flag, and its colours must fold to
    // constants: no ambient crossing on the theme provided below.
    ee.schimke.rc.m3.LocalRcAmbientAware provides false,
    ee.schimke.ha.rc.components.LocalSupportsFlowLayout provides
      (RcOpcodes.LAYOUT_FLOW in profile.supportedOperations),
    ee.schimke.ha.rc.components.LocalWidgetCardFonts provides cardFonts,
    // The launcher plays with the device's own faces.
    ee.schimke.ha.rc.components.LocalHostDownloadsFonts provides false,
  ) {
    ProvideCardRegistry(registry) {
      ProvideSystemHaTheme(
        supportsColorTheme = RcOpcodes.COLOR_THEME in profile.supportedOperations,
        fallbackTheme = if (dark) HaTheme.Dark else HaTheme.Light,
      ) {
        look.Provide(dark) {
          ProvideCardSizeMode(CardSizeMode.Fixed) {
            ProvideCardChrome(enabled = false) {
              ProvideWidgetActionRegistry(widgetActions) {
                // A card that doesn't fill the cell is centred in it rather than left against
                // the top edge (docs/architecture/adaptive-card-layouts.md, "No dead space"); one
                // that fills it measures first and leaves the spacers nothing.
                RemoteHaWidgetSurface {
                  ProvideHaControlLockMode(controlLock) {
                    RemoteHaControlLockFrame {
                      ee.schimke.ha.rc.cards.CenteredCell { content(RemoteModifier.fillMaxWidth()) }
                    }
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}

/**
 * Draws the card fonts in a launcher document from bitmap fonts embedded in it, since the launcher
 * can't load them ([WidgetBitmapFonts], run by the design server for `launcher-widgets`): the
 * document filtered, or null when it can't be (offline, no server), and the widget is then captured
 * without the card fonts, as it would be with no filter. [densityDpi] is the display the document
 * was captured for, which its glyphs are drawn at.
 *
 * It is handed a design template, captured from placeholder input
 * ([CardDesignTemplates.designInput]). A direct capture holds the card's own names, states and
 * text, so it is handed one only where [readsContents] says the filter keeps them on the device
 * ([OnDeviceWidgetFonts]); a filter that may send its input to a server never sees one.
 */
fun interface LauncherFontFilter {
  fun filter(bytes: ByteArray, densityDpi: Int): ByteArray?

  /** Whether this filter runs on the device, so may be handed a widget's own contents. */
  val readsContents: Boolean
    get() = false
}

/**
 * Card designs for launcher widgets. A launcher can't receive pushed bindings, so a widget is
 * baked: its design template — captured once per key, from the same tree as a live widget — gets
 * the card's values written in ([bake], with `rc-player-edit`'s `hardcodeNamedValues`), then its
 * now-constant state layouts collapsed and the document optimised. The template stays values-free;
 * only the baked copy, made on the device, holds values.
 *
 * Keys add the widget's size (the canvas the template is laid out on) and its theme (system colours
 * on hosts that resolve them, else the light / dark fallback, then the [LauncherLook]) to the
 * card's own shape.
 */
object LauncherDesigns {

  /** A captured launcher template: its bytes and the host actions it registered, by id. */
  class Template(val bytes: ByteArray, val actions: Map<Int, String>)

  /** A widget ready for `RemoteViews`: baked bytes and each host action's card-local action. */
  class Baked(val bytes: ByteArray, val actions: Map<Int, HaAction>)

  /**
   * The launcher [DesignKey] for [card] at [widthDp] × [heightDp], or null when it has no design
   * (it then captures directly).
   */
  fun keyFor(
    card: CardConfig,
    snapshot: HaSnapshot,
    widthDp: Int,
    heightDp: Int,
    dark: Boolean,
    systemTheme: Boolean,
    registry: CardRegistry = CardDesignTemplates.defaultTemplateRegistry,
    look: LauncherLook = LauncherLook(),
  ): DesignKey? {
    val design = CardDesignTemplates.designCard(card, snapshot, registry)
    val shape =
      registry.converterFor(design.type)?.framedDesignProperties(design, snapshot)?.shape
        ?: return null
    return DesignKey(
      cardType = design.type,
      variant = "${widthDp}x$heightDp",
      surface = DesignSurface.Launcher,
      rcApiLevel = WIDGETS_DESIGN_API_LEVEL,
      shape = shape,
      theme =
        "widget:${if (systemTheme) "system" else "fallback"}:${if (dark) "dark" else "light"}" +
          look.keySuffix,
    )
  }

  /** Capture the template for [key] at [densityDpi], from the card converter's own template. */
  fun capture(
    context: CaptureHost,
    key: DesignKey,
    densityDpi: Int,
    registry: CardRegistry = CardDesignTemplates.defaultTemplateRegistry,
    cardFonts: Boolean = false,
  ): Template =
    captureWith(context, key, densityDpi, registry, cardFonts) { card, snapshot, modifier ->
      RenderChild(card, snapshot, modifier)
    }

  /**
   * The launcher capture around any [content]: the key's design card and placeholder snapshot, the
   * widget's profile, theme, look and cell size, card chrome off on the widget surface, and taps as
   * numeric host actions. A card design authored in UI Builder is captured through this too
   * (server-owned-card-designs.md, "One source, every surface"), so the launcher surface is a
   * rewrite of the card's design, not a source of its own.
   */
  fun captureWith(
    context: CaptureHost,
    key: DesignKey,
    densityDpi: Int,
    registry: CardRegistry = CardDesignTemplates.defaultTemplateRegistry,
    cardFonts: Boolean = false,
    content: @Composable (card: CardConfig, snapshot: HaSnapshot, modifier: RemoteModifier) -> Unit,
  ): Template {
    require(key.surface == DesignSurface.Launcher) { "not a launcher key: $key" }
    val (widthDp, heightDp) = key.variant.split('x').map { it.toInt() }
    val parts = key.theme.split(':')
    val profile = if (parts.getOrNull(1) == "system") systemThemedWidgetsProfile else widgetsProfile
    val dark = parts.getOrNull(2) == "dark"
    val look = LauncherLook.parse(parts.drop(3))
    val (card, snapshot) = CardDesignTemplates.designInput(key, registry)
    val actions = WidgetActionRegistry(emptyMap())
    val widthPx = dpToPx(widthDp, densityDpi)
    val heightPx = dpToPx(heightDp, densityDpi)
    val bytes = runBlocking {
      captureSingleRemoteDocument(
          context = context,
          creationDisplayInfo = RemoteCreationDisplayInfo(widthPx, heightPx, densityDpi),
          profile = profile,
        ) {
          CompositionLocalProvider(
            LocalTemplateBindings provides TemplateBindings(),
            // The same bytes whenever it is captured; the client binds the real time.
            LocalHaClock provides TemplateHaClock,
          ) {
            ProvideExpressionNames {
              LauncherWidgetContent(
                registry,
                profile,
                dark,
                actions,
                card,
                snapshot,
                WidgetCaptureSizeDp(widthDp, heightDp),
                look,
                cardFonts,
              ) {
                content(card, snapshot, it)
              }
            }
          }
        }
        .bytes
    }
    return Template(bytes, actions.entries.toMap())
  }

  /**
   * [template] with [card]'s values on [snapshot] written in, or null when it can't be baked (an
   * image to fetch, or a binding the document can't hold as a constant) — the caller then captures
   * directly. [card] is the design card ([CardDesignTemplates.designCard]).
   */
  fun bake(
    template: Template,
    card: CardConfig,
    snapshot: HaSnapshot,
    registry: CardRegistry = CardDesignTemplates.defaultTemplateRegistry,
    fetchImage: (url: String) -> ByteArray? = { null },
    clock: HaClock = SystemHaClock,
  ): Baked? {
    val playback = CardDesignTemplates.playback(card, template.bytes, registry)
    val bytes = bakeValues(template.bytes, playback, snapshot, fetchImage, clock) ?: return null
    val templateActions = template.actions.mapValues { (_, payload) -> decodeHaAction(payload) }
    // Each host action the template registered runs the card's own action for it. A PIN typed into
    // the widget resolves to an empty AlarmPin on the real entity; the receiver takes the digits
    // from the tap's metadata.
    // The surface's open-app tap is the host's own, not one of the card's.
    val actions = templateActions.mapValues { (_, action) ->
      if (action == WidgetOpenApp) action else playback.resolveTap(action, snapshot)
    }
    return Baked(bytes, actions)
  }

  /**
   * The baked launcher document for [card], or null when it has no design or can't be baked. The
   * template comes from the process-wide [library], captured on first use.
   *
   * With [fontFilter] the template keeps the card fonts and is filtered before its values go in, so
   * they are drawn from its embedded glyphs; the filter sees the values-free template, which it can
   * cache by its bytes. A template the filter can't take is the plain one.
   */
  fun render(
    context: CaptureHost,
    card: CardConfig,
    snapshot: HaSnapshot,
    widthDp: Int,
    heightDp: Int,
    densityDpi: Int,
    dark: Boolean,
    systemTheme: Boolean,
    registry: CardRegistry = CardDesignTemplates.defaultTemplateRegistry,
    fetchImage: (url: String) -> ByteArray? = { null },
    look: LauncherLook = LauncherLook(),
    fontFilter: LauncherFontFilter? = null,
    clock: HaClock = SystemHaClock,
  ): Baked? {
    val key =
      keyFor(card, snapshot, widthDp, heightDp, dark, systemTheme, registry, look) ?: return null
    fun template(cardFonts: Boolean) =
      library.getOrPut(Triple(key, densityDpi, cardFonts)) {
        capture(context, key, densityDpi, registry, cardFonts)
      }
    val designCard = CardDesignTemplates.designCard(card, snapshot, registry)
    fun bake(template: Template) = bake(template, designCard, snapshot, registry, fetchImage, clock)
    val filtered = fontFilter?.let { filter ->
      val withFonts = template(cardFonts = true)
      filter.filter(withFonts.bytes, densityDpi)?.let { Template(it, withFonts.actions) }
    }
    // The filter saw the template's placeholders, not the card's values: a value with a character
    // its glyphs don't have (an accent the locale lacks, a curly apostrophe) bakes the plain
    // template, in the theme's own face, rather than a text with letters missing.
    val baked =
      filtered?.let(::bake)?.takeIf { coveredByItsBitmapFonts(it.bytes) }
        ?: bake(template(cardFonts = false))
        ?: return null
    val playable =
      LauncherCardDesigns.playableBy(
        context,
        LauncherCardDesigns.targetFor(systemTheme),
        baked.bytes,
        dpToPx(widthDp, densityDpi),
        dpToPx(heightDp, densityDpi),
        densityDpi,
        context.captureFontScale,
      )
    return Baked(playable, baked.actions)
  }

  /**
   * Whether every text [bytes] draws from a bitmap font has each of its characters in that font. A
   * text computed at playback (a time) isn't known here and passes: its glyphs are the filter's.
   */
  internal fun coveredByItsBitmapFonts(bytes: ByteArray): Boolean {
    val document =
      runCatching { RcDocumentCodec.decode(bytes, RcWireLimits()) }.getOrNull() ?: return false
    val texts = document.operations.filterIsInstance<RcTextData>().associate { it.id to it.text }
    val glyphs =
      document.operations.filterIsInstance<RcBitmapFontData>().associate { font ->
        font.fontId to font.glyphs.map { it.chars }.filter { it.length == 1 }.map { it[0] }.toSet()
      }
    return document.operations.filterIsInstance<RcDrawBitmapFontTextRun>().all { run ->
      val text = texts[run.textId] ?: return@all true
      val chars = glyphs[run.bitmapFontId] ?: return@all false
      text.all { it in chars }
    }
  }

  /**
   * [templateBytes] with [playback]'s bindings for [snapshot] written in, its slot pictures fetched
   * and embedded, its now-constant state layouts collapsed and the document optimised; null when it
   * can't be (a picture that can't be resolved or fetched, a binding the document can't hold as a
   * constant). For any host that can't receive bindings: launcher widgets, Wear widgets. A
   * time-derived binding is read from [clock]. [floats] are written in too: a host's own values,
   * such as the cell a design that fills it is drawn in ([HaCellSize]).
   */
  fun bakeValues(
    templateBytes: ByteArray,
    playback: CardTemplatePlayback,
    snapshot: HaSnapshot,
    fetchImage: (url: String) -> ByteArray? = { null },
    clock: HaClock = SystemHaClock,
    floats: Map<String, Float> = emptyMap(),
  ): ByteArray? {
    val bindings = playback.bindings(snapshot, clock)
    val values = buildMap {
      for ((name, v) in floats) put(name, RcHardcodedValue.FloatValue(v))
      for ((name, v) in bindings.strings) put(name, RcHardcodedValue.Text(v))
      for ((name, v) in bindings.booleans) put(name, RcHardcodedValue.BooleanValue(v))
      for ((name, v) in bindings.ints) put(name, RcHardcodedValue.Integer(v))
      for ((name, v) in bindings.floats) put(name, RcHardcodedValue.FloatValue(v))
    }
    return runCatching {
      val document = RcDocumentCodec.decode(templateBytes, RcWireLimits())
      // Such a host can't load an image URL, so each one is fetched and embedded. A template's
      // URLs are slot pictures (`rc-slot://…`), resolved through the card's own entities.
      val images =
        document.bitmapUrls.associateWith { url ->
          val real = playback.bitmapUrl(url, snapshot) ?: return null
          fetchImage(real) ?: return null
        }
      val embedded = if (images.isEmpty()) document else document.embedBitmapUrls(images)
      RcDocumentCodec.encode(
        embedded
          .hardcodeNamedValues(values)
          .withoutExpressionAnimations()
          .collapseConstantStateLayouts()
          .optimize(),
      )
    }
      .getOrNull()
  }

  private val library = ConcurrentHashMap<Triple<DesignKey, Int, Boolean>, Template>()

  /** Forgets the captured templates, for [CardMemory]: the next widget update captures again. */
  fun releaseMemory() {
    library.clear()
  }

  private fun dpToPx(dp: Int, densityDpi: Int): Int = (dp * densityDpi / 160f).toInt()

  /** The widget profile's document API level: what a launcher template targets. */
  const val WIDGETS_DESIGN_API_LEVEL: Int = 7
}
