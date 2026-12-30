package ee.schimke.terrazzo.desktop.preview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import ee.schimke.composeai.rcplayer.runtime.RcPlayerEvent
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.remoteComposeDesignId
import ee.schimke.ha.model.remoteComposeInnerCard
import ee.schimke.ha.model.visibilityShows
import ee.schimke.ha.model.withLiveHistoryTail
import ee.schimke.ha.rc.HaClock
import ee.schimke.ha.rc.cardEntityIds
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.terrazzo.dashboard.ViewLayout
import ee.schimke.terrazzo.dashboard.buildDashboardLayout
import java.io.File
import java.util.IdentityHashMap
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.system.exitProcess
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jetbrains.skia.EncodedImageFormat

/** The desktop app's argument that draws a dashboard draft instead of opening the app. */
internal const val PREVIEW_COMMAND = "preview"

private const val USAGE =
  """Draws a dashboard draft as the phone app does. No phone, no sign-in; it never contacts Home Assistant.

  preview --from <file> --out <folder>
      Draws the answer of Terrazzo's get_preview_data tool: the dashboard with the home's current
      values, graphs and forecasts, all in one file. Its pictures are written as below.

  preview --dashboard <file> --states-template
      Prints the Home Assistant templates, one a line, that read every state the draft uses.
      Render each, and save its answer as it comes to a file for --states.

  preview --dashboard <file> [--states <file>] [--history <file>] --out <folder>
      Writes, for each view, <view>-opened.png (the first screen as the phone opens it)
      and <view>-1.png, <view>-2.png ... (the whole view, a screen at a time), with
      report.json saying what drew each card, where it landed and what it lacks.

  Each card is also drawn where else it can be put, as <card>-widgets-1.png: launcher widgets, the
  watch's small and large widgets, and the app beside them, by the phone's and the watch's own code.
  What is wrong with one (empty space, text cut off or too small, a design the launcher refuses) is
  marked on the picture, printed, and in report.json.

  With no --states or --from, every entity gets a made-up state, so a card can be tried with no home.

  --from       What get_preview_data's link gives, or its whole answer when called inline.
               --dashboard draws another draft with the same values; --states and --history add to them.
  --dashboard  Dashboard config JSON: `views` at the top, or under `config`.
               One view or one card will do.
  --states     An answer to --states-template (give the option once for each), or a list of Home
               Assistant state objects.
  --batch      Entities a template asks for (default 20): fewer if Home Assistant says an answer
               is too long.
  --history    The answer of the get_history tool, for history graphs and statistics cards.
  --view       One view only, by its number (from 0) or path.
  --width      Width in dp (default 412, a phone; 600 and 840 are the wider layouts).
  --height     Screen height in dp under the app's bars (default 755). A taller view is split into pages;
               a larger height puts it on one.
  --density    Pixels per dp (default 2).
  --font-scale The phone's font size setting (default 1).
  --dark       Dark theme.
  --style      Card style id (default classic).
  --design     A design from a file, as id=design.rc: a private design the server won't give, or one
               not published yet. Give the option once for each.
  --no-designs Draw cards that name a design with the app's own cards; nothing is fetched, so
               text is in Roboto rather than the card style's font.
  --situations The states to draw each card's widgets in, besides those given. auto: what its kind of
               entity goes through (heating, idle, off, unavailable, a very long name ...), the
               default when the draft is one card. none: the default for more. Or a file of your own:
               {"Heating": {"climate.hall": {"state": "heat", "attributes": {...}}}, "Off": {...}}.
               A state in it goes over the one given; attributes it doesn't name are kept.
  --widget-sizes Launcher sizes to draw, as 1x1,2x2 (columns x rows), or all. Default 1x1, 2x1, 2x2,
               4x1, 4x2 and 4x3.
  --no-widgets Draw only the dashboard.
  --window     Open a window instead, which draws again when a file changes. Taps are printed.
"""

/** [preview] options, read by [parsePreviewOptions]. */
internal data class PreviewOptions(
  /** What `get_preview_data` gave; [dashboard], [states] and [history] go on top. */
  val from: File? = null,
  val dashboard: File? = null,
  val states: List<File> = emptyList(),
  val history: File? = null,
  val out: File? = null,
  val statesTemplate: Boolean = false,
  val batch: Int = 20,
  val window: Boolean = false,
  val view: String? = null,
  val width: Int = PHONE_WIDTH_DP,
  val height: Int = 755,
  val look: PreviewLook = PreviewLook(),
  /** Where each card is drawn besides the dashboard; none with `--no-widgets`. */
  val places: List<PreviewPlace> = PreviewPlace.DEFAULT_LAUNCHER + PreviewPlace.WATCH,
  val situations: Situations = Situations.Default,
) {
  /** No state was given, so each is made up. */
  val madeUp: Boolean
    get() = from == null && states.isEmpty()
}

/** `1x1,2x2`, or `all`, as launcher sizes. */
private fun parseWidgetSizes(text: String): List<PreviewPlace> {
  if (text == "all") return PreviewPlace.ALL_LAUNCHER
  return text.split(',').map { size ->
    PreviewPlace.ALL_LAUNCHER.firstOrNull { it.name == size.trim() }
      ?: throw PreviewInputException(
        "--widget-sizes takes all, or some of ${PreviewPlace.ALL_LAUNCHER.joinToString { it.name }}.",
      )
  }
}

internal fun parsePreviewOptions(args: List<String>): PreviewOptions {
  val values = mutableMapOf<String, String>()
  val states = mutableListOf<File>()
  val designs = mutableMapOf<String, File>()
  val flags = mutableSetOf<String>()
  val rest = args.iterator()
  while (rest.hasNext()) {
    when (val name = rest.next()) {
      "--states-template",
      "--dark",
      "--window",
      "--no-designs",
      "--no-widgets" -> flags += name
      "--from",
      "--dashboard",
      "--states",
      "--batch",
      "--design",
      "--history",
      "--out",
      "--view",
      "--width",
      "--height",
      "--density",
      "--font-scale",
      "--style",
      "--situations",
      "--widget-sizes" -> {
        if (!rest.hasNext()) throw PreviewInputException("$name needs a value.")
        val value = rest.next()
        when (name) {
          "--states" -> states += File(value)
          "--design" -> {
            val file = File(value.substringAfter('=', ""))
            if (!file.isFile)
              throw PreviewInputException("--design needs id=file.rc, and a file that exists.")
            designs[value.substringBefore('=')] = file
          }
          else -> values[name] = value
        }
      }
      else -> throw PreviewInputException("Unknown option $name.")
    }
  }
  fun file(name: String) = values[name]?.let(::File)
  fun number(name: String, range: ClosedFloatingPointRange<Float>, default: Float): Float {
    val text = values[name] ?: return default
    return text.toFloatOrNull()?.takeIf { it in range }
      ?: throw PreviewInputException("$name must be ${range.start} to ${range.endInclusive}.")
  }
  val style = values["--style"] ?: HaUberTheme.Classic.id
  if (HaUberTheme.all.none { it.id.equals(style, ignoreCase = true) })
    throw PreviewInputException(
      "Unknown card style $style. One of: ${HaUberTheme.all.joinToString { it.id }}.",
    )
  val defaults = PreviewLook()
  val options =
    PreviewOptions(
      from = file("--from"),
      dashboard = file("--dashboard"),
      states = states,
      history = file("--history"),
      out = file("--out"),
      statesTemplate = "--states-template" in flags,
      batch = number("--batch", 1f..200f, 20f).roundToInt(),
      window = "--window" in flags,
      view = values["--view"],
      width = number("--width", 200f..2000f, PHONE_WIDTH_DP.toFloat()).roundToInt(),
      height = number("--height", 200f..4000f, 755f).roundToInt(),
      look =
        PreviewLook(
          cardStyle = HaUberTheme.byId(style),
          dark = "--dark" in flags,
          density = number("--density", 0.5f..4f, defaults.density),
          fontScale = number("--font-scale", 0.5f..3f, defaults.fontScale),
          designServer = defaults.designServer.takeUnless { "--no-designs" in flags },
          designs = designs,
        ),
      places =
        if ("--no-widgets" in flags) emptyList()
        else
          (values["--widget-sizes"]?.let(::parseWidgetSizes) ?: PreviewPlace.DEFAULT_LAUNCHER) +
            PreviewPlace.WATCH,
      situations =
        when (val given = values["--situations"]) {
          null -> Situations.Default
          "none" -> Situations.Given
          "auto" -> Situations.Auto
          else -> parseSituations(File(given).contents())
        },
    )
  if (options.dashboard == null && options.from == null)
    throw PreviewInputException("--from or --dashboard is needed.")
  if (options.out == null && !options.statesTemplate && !options.window)
    throw PreviewInputException("--out, --states-template or --window is needed.")
  return options
}

/** Runs the preview [args] ask for, then ends the process. */
internal fun runDashboardPreview(args: List<String>): Nothing {
  if (args.isEmpty() || "--help" in args) {
    println(USAGE)
    exitProcess(0)
  }
  val status =
    try {
      val options = parsePreviewOptions(args)
      when {
        options.statesTemplate -> {
          val refs = dashboardRefs(options.readDashboard(options.readBundle()))
          statesTemplates(refs, options.batch).forEach(::println)
        }
        options.window -> openPreviewWindow(options)
        else -> {
          val out = options.out!!
          println(runBlocking { drawPreview(options, out) }.summary(out))
        }
      }
      0
    } catch (e: PreviewInputException) {
      System.err.println(e.message)
      2
    }
  // Compose leaves non-daemon threads behind.
  exitProcess(status)
}

private fun File.contents(): String {
  if (!isFile) throw PreviewInputException("No file at $path.")
  return readText()
}

private fun PreviewOptions.readBundle(): PreviewBundle? =
  from?.contents()?.let(::parsePreviewBundle)

private fun PreviewOptions.readDashboard(bundle: PreviewBundle?): Dashboard =
  dashboard?.contents()?.let(::parsePreviewDashboard) ?: bundle!!.dashboard

/** A draft read and captured: its views in order, each card ready to play. */
internal class LoadedPreview(
  val views: List<IndexedValue<ViewLayout>>,
  /** Each card of the draft with where its config is, by identity: two equal cards are two. */
  val paths: IdentityHashMap<CardConfig, String>,
  val cards: Map<CardConfig, PreviewCard>,
  val snapshot: HaSnapshot,
  val clock: HaClock,
  /** Entities whose state is made up, there being none. */
  val madeUp: Set<String> = emptySet(),
) {
  fun scene(
    look: PreviewLook,
    onCardPlaced: (CardConfig, LayoutCoordinates) -> Unit = { _, _ -> },
    onEvent: (CardConfig, RcPlayerEvent) -> Unit = { _, _ -> },
  ) = PreviewScene(cards, snapshot, clock, PreviewRegistry, look, onCardPlaced, onEvent)
}

private val PreviewRegistry by lazy { defaultRegistry() }

internal suspend fun loadPreview(options: PreviewOptions): LoadedPreview {
  // A capture may draw an ImageBitmap before any scene has set Compose's graphics up.
  @OptIn(InternalComposeUiApi::class) registerSkikoComposeImplementation()
  val bundle = options.readBundle()
  val dashboard = options.readDashboard(bundle)
  val layout = buildDashboardLayout(dashboard)
  val states =
    (listOfNotNull(bundle?.states) + options.states.map { parsePreviewStates(it.contents()) })
      .ifEmpty { listOf(parsePreviewStates("""{"entities": []}""")) }
      .merged()
  val history =
    bundle?.history.orEmpty() +
      options.history?.let { parsePreviewHistory(it.contents(), states.clock.zone()) }.orEmpty()
  val statistics =
    (bundle?.statistics ?: PreviewStatistics()) +
      (options.history?.let { parsePreviewStatistics(it.contents(), states.clock.zone()) }
        ?: PreviewStatistics())
  val given =
    states.snapshot
      .copy(
        history = history,
        cardStatistics = statistics.answers(dashboard, states.clock),
        forecasts = bundle?.forecasts.orEmpty(),
        windowWidthDp = options.width.toFloat(),
      )
      .withLiveHistoryTail()
  val views =
    layout.views.withIndex().filter { (index, view) ->
      options.view == null || options.view == "$index" || options.view == view.viewPath
    }
  if (views.isEmpty())
    throw PreviewInputException(
      if (options.view == null) "The dashboard has no views."
      else "No view ${options.view}. Views: ${layout.views.joinToString { it.viewPath }}.",
    )
  val paths = IdentityHashMap<CardConfig, String>()
  val ordered = mutableListOf<CardConfig>()
  fun add(card: CardConfig, path: String) {
    paths[card] = path
    ordered += card
  }
  for ((index, view) in views) {
    view.header?.card?.let { add(it, "views[$index].header.card") }
    view.orphanCards.forEachIndexed { i, card -> add(card, "views[$index].cards[$i]") }
    view.sections.forEachIndexed { s, section ->
      section.cards.forEachIndexed { i, card -> add(card, "views[$index].sections[$s].cards[$i]") }
    }
  }
  val madeUp = if (options.madeUp) missingStates(ordered, given) else emptySet()
  val snapshot = given.withMadeUpStates(madeUp, states.clock)
  val cards =
    ordered.distinct().associateWith {
      preparePreviewCard(it, snapshot, states.clock, PreviewRegistry, options.look)
    }
  // A hidden card is reported, drawing nothing; a section its `visibility:` hides takes no place.
  val shown = views.map { (index, view) ->
    IndexedValue(
      index,
      view.copy(
        sections = view.sections.filter { visibilityShows(it.visibility, snapshot) },
      ),
    )
  }
  return LoadedPreview(shown, paths, cards, snapshot, states.clock, madeUp)
}

/** What a preview drew, as `report.json` holds it. */
@Serializable
internal data class PreviewReport(
  val width: Int,
  /** When the states were read: what "now" is on every card. */
  val statesAt: String,
  val views: List<ViewReport>,
  /** How the preview can differ from the phone, whatever the draft. */
  val limits: List<String> = PreviewLimits,
)

@Serializable
internal data class ViewReport(
  val title: String?,
  val path: String,
  /** The first screen, as the phone opens the view: the same picture as the first of [pages]. */
  val opened: String?,
  /** The whole view, a screen a picture. */
  val pages: List<String>,
  val heightDp: Int,
  val cards: List<CardReport>,
)

@Serializable
internal data class CardReport(
  val path: String,
  val type: String,
  val drawnBy: String,
  /** On the first screen the phone opens the view to. */
  val onFirstScreen: Boolean,
  /** Where it is with every section open, in dp from the top left of the view. */
  val x: Int,
  val y: Int,
  val width: Int,
  val height: Int,
  val notes: List<String> = emptyList(),
  /** The card as widgets, on the launcher and the watch: the pictures, then each one. */
  val widgetPictures: List<String> = emptyList(),
  val widgets: List<PlacedReport> = emptyList(),
  /** What is wrong with [widgets], a line for each kind of problem. */
  val widgetFindings: List<String> = emptyList(),
)

private val PreviewLimits =
  listOf(
    "Pictures (cameras, covers, picture cards) are not loaded.",
    "A weather card has its forecast only with --from, and a graph plots the points it was given.",
    "A garage door's animated shutter is the phone's own; here the card is the app's plain one.",
    "The app's bars are not drawn, and wallpaper colours are not the phone's.",
    "Widgets are drawn for Android 16's launcher at a Pixel's cell size; other launchers' cells differ.",
    "The watch is sent only some of an entity's attributes; here its widgets read them all.",
  )

/** A summary for a terminal: the pictures, then only the cards with something to say. */
internal fun PreviewReport.summary(out: File): String = buildString {
  for (view in views) {
    appendLine("${view.title ?: view.path}: ${view.cards.size} cards, ${view.heightDp} dp tall")
    (listOfNotNull(view.opened) + view.pages).forEach { appendLine("  ${out.resolve(it).path}") }
    view.cards
      .filter { it.notes.isNotEmpty() }
      .forEach { appendLine("  ${it.path} ${it.type}: ${it.notes.joinToString("; ")}") }
    val widgets = view.cards.filter { it.widgetPictures.isNotEmpty() }
    if (widgets.isNotEmpty()) appendLine("  As widgets, on the launcher and the watch:")
    for (card in widgets) {
      appendLine("  ${card.path} ${card.type}")
      card.widgetPictures.forEach { appendLine("    ${out.resolve(it).path}") }
      card.widgetFindings.forEach { appendLine("    - $it") }
    }
  }
  val bad =
    views.flatMap { it.cards }.count { card -> card.widgets.any { it.problems.isNotEmpty() } }
  if (bad > 0)
    appendLine("$bad card(s) have a problem as a widget: fix it, or say so, before showing them.")
  append("Details: ${out.resolve("report.json").path}")
}

private val reportJson = Json {
  prettyPrint = true
  encodeDefaults = true
}

internal suspend fun drawPreview(options: PreviewOptions, out: File): PreviewReport {
  val loaded = loadPreview(options)
  if (!out.isDirectory && !out.mkdirs()) throw PreviewInputException("Can't create ${out.path}.")
  // An earlier run's widgets: a card since removed would leave its pictures behind.
  out
    .listFiles { file -> Regex(".*-widgets-\\d+\\.png").matches(file.name) }
    ?.forEach { it.delete() }
  val widgets = drawWidgets(loaded, options, out)
  val views =
    loaded.views.map { (index, view) ->
      drawView(index, view, loaded, options, out).let { drawn ->
        drawn.copy(cards = drawn.cards.map { widgets[it.path]?.invoke(it) ?: it })
      }
    }
  val report = PreviewReport(options.width, loaded.clock.now().toString(), views)
  out
    .resolve("report.json")
    .writeText(reportJson.encodeToString(PreviewReport.serializer(), report))
  return report
}

/**
 * Each card as widgets, by its path: its pictures written to [out], and what to add to its report.
 * Equal cards are drawn once.
 */
private suspend fun drawWidgets(
  loaded: LoadedPreview,
  options: PreviewOptions,
  out: File,
): Map<String, (CardReport) -> CardReport> {
  if (options.places.isEmpty()) return emptyMap()
  // Only a card somewhere on a view that is drawn has a place in the report.
  val paths = loaded.paths.entries.groupBy({ it.key }, { it.value }).filterKeys(::canBePlaced)
  val situations =
    if (options.situations != Situations.Default) options.situations
    else if (paths.size == 1) Situations.Auto else Situations.Given
  val filled =
    if (options.situations != Situations.Auto) loaded.madeUp
    else loaded.madeUp + missingStates(loaded.cards.keys, loaded.snapshot)
  val snapshot = loaded.snapshot.withMadeUpStates(filled, loaded.clock)
  return buildMap {
    for ((card, at) in paths) {
      val name = at.min().replace(Regex("[^A-Za-z0-9]+"), "-").trim('-')
      val drawn =
        drawPlaces(
          card,
          listOfNotNull(
              (remoteComposeInnerCard(card) ?: card).type,
              remoteComposeDesignId(card),
              cardEntityIds(card).take(3).joinToString().ifEmpty { null },
            )
            .joinToString("  ·  "),
          situationsFor(card, snapshot, situations),
          options.places,
          loaded.clock,
          PreviewRegistry,
          options.look,
        )
      val files =
        drawn.sheets.mapIndexed { index, png ->
          "$name-widgets-${index + 1}.png".also { out.resolve(it).writeBytes(png) }
        }
      val made = cardEntityIds(card).filter { it in filled }
      for (path in at) put(path) { report ->
        report.copy(
          notes =
            report.notes +
              if (made.isEmpty()) emptyList()
              else listOf("made-up state for ${made.joinToString()}"),
          widgetPictures = files,
          widgets = drawn.reports,
          widgetFindings = drawn.summary,
        )
      }
    }
  }
}

private class Placed(val x: Int, val y: Int, val width: Int, val height: Int)

private fun drawView(
  index: Int,
  view: ViewLayout,
  loaded: LoadedPreview,
  options: PreviewOptions,
  out: File,
): ViewReport {
  val name = "view$index-" + view.viewPath.replace(Regex("[^A-Za-z0-9_-]+"), "-")
  // An earlier run's pictures of this view: a shorter draft would leave its last pages behind.
  out
    .listFiles { file -> Regex(Regex.escape(name) + "-(opened|\\d+)\\.png").matches(file.name) }
    ?.forEach { it.delete() }
  val opened =
    "$name-opened.png".takeIf { view.sections.isNotEmpty() && stacks(view, options.width) }
  val pages = mutableListOf<String>()
  val all =
    drawPages(view, loaded, options) { page, png ->
      val file = "$name-${page + 1}.png"
      out.resolve(file).writeBytes(png)
      if (page == 0) opened?.let { out.resolve(it).writeBytes(png) }
      pages += file
    }
  // A card with nothing to show is placed too, at no size.
  val onFirstScreen =
    all.placed.filterValues { it.width > 0 && it.height > 0 && it.y < options.height }.keys
  return ViewReport(
    title = view.title,
    path = view.viewPath,
    opened = opened,
    pages = pages,
    heightDp = all.heightDp,
    cards =
      all.placed.map { (card, at) ->
        val drawn = loaded.cards.getValue(card.config)
        CardReport(
          path = loaded.paths.getValue(card.config),
          type = card.config.type,
          drawnBy = drawn.drawnBy.name.lowercase(),
          onFirstScreen = card in onFirstScreen,
          x = at.x,
          y = at.y,
          width = at.width,
          height = at.height,
          notes = drawn.notes,
        )
      },
  )
}

/** Whether the phone stacks [view]'s sections in one column at [width]. */
private fun stacks(view: ViewLayout, width: Int): Boolean =
  view.sectionsGrid(width.toFloat()).singleTrack

/** A card by identity, so equal cards keep a place each. */
private class CardRef(val config: CardConfig) {
  override fun equals(other: Any?) = other is CardRef && other.config === config

  override fun hashCode() = System.identityHashCode(config)
}

private class DrawnView(val heightDp: Int, val placed: Map<CardRef, Placed>)

/** Draws [view] a screen at a time, handing each picture to [onPage]. */
private fun drawPages(
  view: ViewLayout,
  loaded: LoadedPreview,
  options: PreviewOptions,
  onPage: (Int, ByteArray) -> Unit,
): DrawnView {
  val density = options.look.density
  val pageHeight = (options.height * density).toInt()
  var page by mutableIntStateOf(0)
  var contentHeight = 0
  val placed = linkedMapOf<CardRef, Placed>()
  fun dp(px: Float) = (px / density).roundToInt()
  val scene =
    loaded.scene(
      options.look,
      onCardPlaced = { card, at ->
        // Read on the first page, before any scrolling.
        if (page == 0) {
          val position = at.positionInRoot()
          placed[CardRef(card)] =
            Placed(
              dp(position.x),
              dp(position.y),
              dp(at.size.width.toFloat()),
              dp(at.size.height.toFloat()),
            )
        }
      },
    )
  ImageComposeScene(
      (options.width * density).toInt(),
      pageHeight,
      Density(density, options.look.fontScale),
    ) {
      Box(
        Modifier.layout { measurable, constraints ->
          val content =
            measurable.measure(
              constraints.copy(minHeight = pageHeight, maxHeight = Constraints.Infinity),
            )
          contentHeight = content.height
          layout(constraints.maxWidth, pageHeight) { content.place(0, -page * pageHeight) }
        },
        propagateMinConstraints = true,
      ) {
        PreviewDashboardView(view, options.width.dp, scene)
      }
    }
    .use { composed ->
      var time = 0L
      fun settle() {
        composed.render(time)
        // Past any entrance animation.
        time += SETTLED_NANOS
      }
      settle()
      val pages = ceil(contentHeight / pageHeight.toFloat()).toInt()
      for (index in 0 until pages.coerceAtLeast(1)) {
        page = index
        settle()
        val image = composed.render(time)
        onPage(index, requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes)
      }
    }
  return DrawnView(dp(contentHeight.toFloat()), placed)
}

private const val SETTLED_NANOS = 2_000_000_000L

/** The draft in a window, drawn again whenever one of its files changes. Returns when closed. */
private fun openPreviewWindow(options: PreviewOptions) {
  val files =
    listOfNotNull(options.from, options.dashboard, options.history) +
      options.states +
      options.look.designs.values
  fun stamp() = files.map { it.lastModified() to it.length() }
  application(exitProcessOnExit = false) {
    val state = rememberWindowState(width = options.width.dp, height = options.height.dp)
    var loaded by remember { mutableStateOf<LoadedPreview?>(null) }
    LaunchedEffect(Unit) {
      var last: Any? = null
      while (true) {
        val current = stamp()
        if (current != last) {
          last = current
          try {
            loaded = loadPreview(options)
          } catch (e: PreviewInputException) {
            // Mid-edit: the last good draft stays up until the file reads again.
            System.err.println(e.message)
          }
        }
        delay(500)
      }
    }
    Window(
      ::exitApplication,
      state,
      title = "Terrazzo preview: ${(options.dashboard ?: options.from)!!.name}",
    ) {
      val current = loaded ?: return@Window
      val scene =
        remember(current) {
          current.scene(
            options.look,
            onEvent = { card, event ->
              if (event is RcPlayerEvent.HostNamedAction)
                println("${current.paths[card]} ${event.name}: ${event.value} (not sent)")
            },
          )
        }
      Box(Modifier.verticalScroll(rememberScrollState())) {
        Column {
          current.views.forEach { (_, view) ->
            PreviewDashboardView(view, state.size.width, scene)
          }
        }
      }
    }
  }
}
