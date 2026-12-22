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
import ee.schimke.ha.model.visibilityShows
import ee.schimke.ha.model.withLiveHistoryTail
import ee.schimke.ha.rc.HaClock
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
      Writes, for each view, <view>-opened.png (the first screen as the phone opens it, only the
      first section expanded) and <view>-1.png, <view>-2.png ... (every section expanded), with
      report.json saying what drew each card, where it landed and what it lacks.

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
  --no-designs Draw cards that name a design with the app's own cards; nothing is fetched.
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
)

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
      "--no-designs" -> flags += name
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
      "--style" -> {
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
  val snapshot =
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
  return LoadedPreview(shown, paths, cards, snapshot, states.clock)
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
  /** The first screen with only the first section open, as the phone opens the view. */
  val opened: String?,
  /** Every section open, a screen a picture. */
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
)

private val PreviewLimits =
  listOf(
    "Pictures (cameras, covers, picture cards) are not loaded.",
    "A weather card has its forecast only with --from, and a graph plots the points it was given.",
    "A garage door's animated shutter is the phone's own; here the card is the app's plain one.",
    "The app's bars are not drawn, and wallpaper colours are not the phone's.",
  )

/** A summary for a terminal: the pictures, then only the cards with something to say. */
internal fun PreviewReport.summary(out: File): String = buildString {
  for (view in views) {
    appendLine("${view.title ?: view.path}: ${view.cards.size} cards, ${view.heightDp} dp tall")
    (listOfNotNull(view.opened) + view.pages).forEach { appendLine("  ${out.resolve(it).path}") }
    view.cards
      .filter { it.notes.isNotEmpty() }
      .forEach { appendLine("  ${it.path} ${it.type}: ${it.notes.joinToString("; ")}") }
  }
  append("Details: ${out.resolve("report.json").path}")
}

private val reportJson = Json {
  prettyPrint = true
  encodeDefaults = true
}

internal suspend fun drawPreview(options: PreviewOptions, out: File): PreviewReport {
  val loaded = loadPreview(options)
  if (!out.isDirectory && !out.mkdirs()) throw PreviewInputException("Can't create ${out.path}.")
  val views = loaded.views.map { (index, view) -> drawView(index, view, loaded, options, out) }
  val report = PreviewReport(options.width, loaded.clock.now().toString(), views)
  out
    .resolve("report.json")
    .writeText(reportJson.encodeToString(PreviewReport.serializer(), report))
  return report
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
  val first = opened?.let { file ->
    drawPages(view, ShownSections.First, loaded, options, onlyFirst = true) { _, png ->
      out.resolve(file).writeBytes(png)
    }
  }
  val pages = mutableListOf<String>()
  val all =
    drawPages(view, ShownSections.All, loaded, options, onlyFirst = false) { page, png ->
      val file = "$name-${page + 1}.png"
      out.resolve(file).writeBytes(png)
      pages += file
    }
  // A card with nothing to show is placed too, at no size.
  val onFirstScreen =
    (first ?: all)
      .placed
      .filterValues { it.width > 0 && it.height > 0 && it.y < options.height }
      .keys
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

/** Whether the phone stacks [view]'s sections in one column at [width], and so collapses them. */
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
  shown: ShownSections,
  loaded: LoadedPreview,
  options: PreviewOptions,
  onlyFirst: Boolean,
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
        PreviewDashboardView(view, options.width.dp, shown, scene)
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
      val pages = if (onlyFirst) 1 else ceil(contentHeight / pageHeight.toFloat()).toInt()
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
            PreviewDashboardView(view, state.size.width, ShownSections.All, scene)
          }
        }
      }
    }
  }
}
