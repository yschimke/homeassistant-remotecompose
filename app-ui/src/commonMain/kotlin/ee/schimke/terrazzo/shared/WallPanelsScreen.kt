package ee.schimke.terrazzo.shared

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import ee.schimke.ha.client.HiddenCard
import ee.schimke.ha.client.WallCard
import ee.schimke.ha.client.WallDashboard
import ee.schimke.ha.client.WallFrame
import ee.schimke.ha.client.WallLayout
import ee.schimke.ha.client.WallPage
import ee.schimke.ha.client.WallPanel
import ee.schimke.ha.client.WallPanelChange
import ee.schimke.ha.client.WallPanelSettings
import ee.schimke.ha.client.WallPanels
import ee.schimke.ha.client.WallView
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val RETRY_MS = 3_000L
private const val PICTURE_WAIT_MS = 10_000L

/**
 * The wall panels of a home: what each one shows right now, and the views, cards and sizes chosen
 * for it. The picture only shows; nothing here taps the panel. [api] is null until it is known.
 * Opens on [initialPanel]. Without an [onBack], as a page of its own in Home Assistant, it has the
 * host's menu ([onOpenHostMenu]) instead, where the host hides its sidebar behind one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WallPanelsScreen(
  api: WallPanels?,
  onBack: (() -> Unit)?,
  initialPanel: String? = null,
  onOpenHostMenu: (() -> Unit)? = null,
) {
  var panels by remember(api) { mutableStateOf<List<WallPanel>?>(null) }
  var chosen by rememberSaveable { mutableStateOf(initialPanel) }
  val snackbars = remember { SnackbarHostState() }
  if (api != null) WhileShown(api) { api.panels().collect { panels = it } }
  val panel = panels?.let { all -> all.firstOrNull { it.id == chosen } ?: all.firstOrNull() }
  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text("Wall panels") },
        navigationIcon = {
          if (onBack != null)
            IconButton(onClick = onBack) {
              Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
          else if (onOpenHostMenu != null)
            IconButton(onClick = onOpenHostMenu) {
              Icon(Icons.Filled.Menu, contentDescription = "Home Assistant menu")
            }
        },
      )
    },
    snackbarHost = { SnackbarHost(snackbars) },
  ) { padding ->
    Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
      panels
        ?.takeIf { it.size > 1 }
        ?.let { all ->
          Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            all.forEach {
              FilterChip(
                selected = it.id == panel?.id,
                onClick = { chosen = it.id },
                label = { Text(it.name) },
              )
            }
          }
        }
      when {
        api == null || panels == null ->
          Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
          }
        panel == null ->
          Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            SettingsNote(
              "No wall panel has reported to this Home Assistant yet. One appears here once it " +
                "is on and has recent software.",
            )
          }
        else -> key(panel.id) { PanelPage(api, panel, snackbars) }
      }
    }
  }
}

/**
 * Runs [collect] while the screen is seen, and again when it fails, as when the connection goes.
 */
@Composable
private fun WhileShown(vararg keys: Any, collect: suspend () -> Unit) {
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  LaunchedEffect(lifecycle, *keys) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      while (true) {
        try {
          collect()
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {}
        delay(RETRY_MS)
      }
    }
  }
}

/** One panel: its picture stays in sight beside or above the settings that change it. */
@Composable
private fun PanelPage(api: WallPanels, panel: WallPanel, snackbars: SnackbarHostState) {
  val scope = rememberCoroutineScope()
  // What was just chosen, until Home Assistant has answered: a second tap builds on the first.
  var draft by remember { mutableStateOf<WallPanelSettings?>(null) }
  var sending by remember { mutableStateOf(0) }
  val settings = draft ?: panel.settings
  LaunchedEffect(panel.settings, sending) { if (sending == 0) draft = null }
  val change: (WallPanelChange) -> Unit = { change ->
    draft = settings.with(change)
    sending++
    scope.launch {
      var refused = false
      try {
        api.change(panel.id, change)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        launch {
          snackbars.showSnackbar("Couldn't change ${panel.name}: ${e.message ?: "no answer"}")
        }
        refused = true
      } finally {
        sending--
        if (refused && sending == 0) draft = null
      }
    }
  }
  var content by remember { mutableStateOf<List<WallDashboard>?>(null) }
  var contentFailed by remember { mutableStateOf(false) }
  var asked by remember { mutableStateOf(0) }
  LaunchedEffect(panel.settings, asked) {
    try {
      content = api.content(panel.id)
      contentFailed = false
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      contentFailed = true
    }
  }
  val choices: @Composable (Modifier) -> Unit = { modifier ->
    Box(modifier.verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
      Column(
        Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
      ) {
        SizeSettings(panel, settings, change)
        val dashboards = content
        if (dashboards != null) ViewSettings(panel, settings, dashboards, change)
        else if (contentFailed)
          SettingsGroup("Views") {
            SettingsNote("Home Assistant didn't say what this panel can show.")
            TextButton(onClick = { asked++ }) { Text("Try again") }
          }
      }
    }
  }
  BoxWithConstraints(Modifier.fillMaxSize()) {
    if (maxWidth >= 840.dp)
      Row(Modifier.fillMaxSize()) {
        LivePicture(api, panel, Modifier.weight(1.2f).fillMaxHeight().padding(16.dp))
        choices(Modifier.weight(1f).fillMaxHeight())
      }
    else
      Column(Modifier.fillMaxSize()) {
        LivePicture(
          api,
          panel,
          Modifier.fillMaxWidth()
            .heightIn(max = this@BoxWithConstraints.maxHeight * 0.45f)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        )
        HorizontalDivider()
        choices(Modifier.weight(1f).fillMaxWidth())
      }
  }
}

internal fun WallPanelSettings.with(change: WallPanelChange): WallPanelSettings =
  when (change) {
    is WallPanelChange.Scale -> copy(scale = change.scale)
    is WallPanelChange.FontScale -> copy(fontScale = change.fontScale)
    is WallPanelChange.Layout -> copy(layout = change.layout)
    is WallPanelChange.Pages -> copy(pages = change.pages)
    is WallPanelChange.Hidden -> copy(hidden = change.hidden)
  }

/** The panel's glass as its frames make it, each over the ones before. */
@Stable
internal class WallGlass {
  var picture: ImageBitmap? by mutableStateOf(null)
    private set

  var finger: Offset? by mutableStateOf(null)
    private set

  /** Counts the changes to [picture], which is drawn on in place. */
  var drawn by mutableStateOf(0)
    private set

  private val paint = Paint()

  fun take(frame: WallFrame) {
    finger = frame.finger?.takeIf { it.size == 2 }?.let { (x, y) -> Offset(x + 0.5f, y + 0.5f) }
    val rows = frame.picture()?.let(::decodeEntityPicture) ?: return
    val glass =
      picture?.takeIf { it.width == frame.width && it.height == frame.height }
        ?: ImageBitmap(frame.width, frame.height).also {
          // Skia starts a new bitmap clear; a panel's glass is black.
          Canvas(it)
            .drawRect(
              0f,
              0f,
              it.width.toFloat(),
              it.height.toFloat(),
              Paint().apply { color = Color.Black },
            )
        }
    Canvas(glass).drawImage(rows, Offset(0f, frame.top.toFloat()), paint)
    picture = glass
    drawn++
  }
}

@Composable
private fun LivePicture(api: WallPanels, panel: WallPanel, modifier: Modifier) {
  val glass = remember { WallGlass() }
  var isLate by remember { mutableStateOf(false) }
  WhileShown(api, panel.id) { api.watch(panel.id).collect { glass.take(it) } }
  LaunchedEffect(panel.online) {
    isLate = false
    delay(PICTURE_WAIT_MS)
    isLate = true
  }
  val picture = glass.picture
  val width = picture?.width ?: panel.width.takeIf { it > 0 } ?: 800
  val height = picture?.height ?: panel.height.takeIf { it > 0 } ?: 480
  val page = panel.now.page?.let { page -> panel.now.pages?.let { "page $page of $it" } }
  val note =
    when {
      !panel.online && picture != null -> "Off or out of reach. This was its last picture."
      !panel.online -> "Off or out of reach. Changes wait for it."
      picture != null -> listOfNotNull("Live", page).joinToString(", ")
      isLate && page != null -> "On $page. No picture yet."
      isLate -> "No picture yet. This panel's software may be too old to send one."
      else -> "Waiting for its picture…"
    }
  Column(
    modifier,
    verticalArrangement = Arrangement.spacedBy(8.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Box(
      Modifier.weight(1f, fill = false)
        .aspectRatio(width.toFloat() / height)
        .clip(RoundedCornerShape(8.dp))
        .background(Color.Black),
    ) {
      if (picture != null) {
        val finger = MaterialTheme.colorScheme.primary
        Canvas(
          Modifier.fillMaxSize().semantics {
            contentDescription = "What ${panel.name} shows"
            stateDescription = note
          },
        ) {
          glass.drawn
          drawImage(
            picture,
            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
            alpha = if (panel.online) 1f else 0.5f,
            filterQuality = FilterQuality.Medium,
          )
          glass.finger?.let {
            val at = Offset(it.x * size.width / width, it.y * size.height / height)
            drawCircle(finger.copy(alpha = 0.35f), 14.dp.toPx(), at)
            drawCircle(Color.White, 14.dp.toPx(), at, style = Stroke(2.dp.toPx()))
          }
        }
      }
    }
    Row(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(panel.name, style = MaterialTheme.typography.titleSmall)
      SettingsNote(note)
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SizeSettings(
  panel: WallPanel,
  settings: WallPanelSettings,
  change: (WallPanelChange) -> Unit,
) =
  SettingsGroup("Size") {
    SizeSetting(
      "Everything",
      settings.scale,
      panel.now.scale,
      SCALES,
      onChange = { change(WallPanelChange.Scale(it)) },
    )
    SizeSetting(
      "Text, on top of that",
      settings.fontScale,
      panel.now.fontScale,
      FONT_SCALES,
      onChange = { change(WallPanelChange.FontScale(it)) },
    )
    // A panel that doesn't say how it lays cards out has no such setting.
    panel.now.layout?.let { now ->
      val layout = settings.layout ?: now
      Text("Cards", style = MaterialTheme.typography.titleMedium)
      SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        listOf(WallLayout.COMPACT to "Compact", WallLayout.RICH to "Rich").forEachIndexed {
          index,
          (value, name) ->
          SegmentedButton(
            selected = layout == value,
            onClick = { change(WallPanelChange.Layout(value)) },
            shape = SegmentedButtonDefaults.itemShape(index, 2),
          ) {
            Text(name)
          }
        }
      }
      SettingsNote(
        if (layout == WallLayout.RICH)
          "Fewer, larger cards that fill the screen. Text grows by 15% at most, so that it fits."
        else "As many cards as fit, each at its own size.",
      )
    }
  }

private val SCALES = (3..16).map { it / 4f }
private val FONT_SCALES = (15..60).map { it / 20f }

/** The next of [steps] above or below [value], which needn't be one of them. */
internal fun stepped(value: Float, steps: List<Float>, up: Boolean): Float? =
  if (up) steps.firstOrNull { it > value + 0.005f } else steps.lastOrNull { it < value - 0.005f }

@Composable
private fun SizeSetting(
  title: String,
  chosen: Float?,
  now: Float?,
  steps: List<Float>,
  onChange: (Float?) -> Unit,
) {
  val value = chosen ?: now
  Row(verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.titleMedium)
      // As high either way, so that the buttons stay under the finger.
      Box(Modifier.height(32.dp), contentAlignment = Alignment.CenterStart) {
        if (chosen == null) SettingsNote("As the panel was set up")
        else
          TextButton(onClick = { onChange(null) }, contentPadding = PaddingValues(0.dp)) {
            Text("Use the panel's own")
          }
      }
    }
    val from = value ?: 1f
    val smaller = stepped(from, steps, up = false)
    val larger = stepped(from, steps, up = true)
    IconButton(onClick = { onChange(smaller) }, enabled = smaller != null) {
      Icon(Icons.Filled.Remove, contentDescription = "$title smaller")
    }
    Text(
      value?.let { "${(it * 100).roundToInt()}%" } ?: "?",
      style = MaterialTheme.typography.titleMedium,
    )
    IconButton(onClick = { onChange(larger) }, enabled = larger != null) {
      Icon(Icons.Filled.Add, contentDescription = "$title larger")
    }
  }
}

/** The dashboard a panel shows while no views are chosen for it. */
internal fun homeOf(
  settings: WallPanelSettings,
  now: String?,
  dashboards: List<WallDashboard>,
): WallDashboard? =
  dashboards.firstOrNull { it.dashboard == settings.start }
    ?: dashboards.firstOrNull { it.dashboard == now }
    ?: dashboards.firstOrNull { it.default }
    ?: dashboards.firstOrNull()

/** [hidden] with [card] of [page] in it or not. */
internal fun List<HiddenCard>.withCard(
  page: WallPage,
  card: WallCard,
  isHidden: Boolean,
): List<HiddenCard> {
  // One that was edited since goes by what it is and shows.
  val others = filterNot { it.isFor(page, card) }
  return if (isHidden)
    others + HiddenCard(page.dashboard, page.view, card.card, card.type, card.entities)
  else others
}

private fun HiddenCard.isFor(page: WallPage, of: WallCard) =
  dashboard == page.dashboard &&
    view == page.view &&
    (card == of.card || (of.hidden && type == of.type && entities == of.entities))

@Composable
private fun ViewSettings(
  panel: WallPanel,
  settings: WallPanelSettings,
  dashboards: List<WallDashboard>,
  change: (WallPanelChange) -> Unit,
) {
  val home = homeOf(settings, panel.now.dashboard, dashboards)
  val isChosen = !settings.pages.isNullOrEmpty()
  val pages =
    settings.pages?.takeIf { it.isNotEmpty() }
      ?: home?.views.orEmpty().map { WallPage(home!!.dashboard, it.view) }
  val hidden = settings.hidden.orEmpty()
  SettingsGroup("Views, in order") {
    if (isChosen)
      TextButton(
        onClick = { change(WallPanelChange.Pages(null)) },
        contentPadding = PaddingValues(0.dp),
      ) {
        Text("Show every view of ${home?.title ?: "its dashboard"}")
      }
    else
      SettingsNote("Every view of ${home?.title ?: "its dashboard"}. Choose below to change that.")
    pages.forEachIndexed { index, page ->
      val dashboard = dashboards.firstOrNull { it.dashboard == page.dashboard }
      val view = dashboard?.views?.firstOrNull { it.view == page.view }
      val name = view?.title ?: page.view
      Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
          Text(name, style = MaterialTheme.typography.titleMedium)
          SettingsNote(
            if (view == null) "No longer in Home Assistant" else dashboard.title.ifBlank { "Home" },
          )
        }
        fun moved(by: Int) =
          change(
            WallPanelChange.Pages(
              pages.toMutableList().apply { add(index + by, removeAt(index)) },
            ),
          )
        IconButton(onClick = { moved(-1) }, enabled = index > 0) {
          Icon(Icons.Filled.ArrowUpward, contentDescription = "Move $name up")
        }
        IconButton(onClick = { moved(1) }, enabled = index < pages.lastIndex) {
          Icon(Icons.Filled.ArrowDownward, contentDescription = "Move $name down")
        }
      }
    }
  }
  dashboards.forEach { dashboard ->
    SettingsGroup(dashboard.title) {
      dashboard.views.forEach { view ->
        val page = WallPage(dashboard.dashboard, view.view)
        ViewChoice(
          page,
          view,
          isShown = page in pages,
          // A panel always has something to show.
          canChange = page !in pages || pages.size > 1,
          onShow = { show ->
            change(WallPanelChange.Pages(if (show) pages + page else pages - page))
          },
          hidden = hidden,
          onHidden = { change(WallPanelChange.Hidden(it.ifEmpty { null })) },
        )
      }
    }
  }
}

/** A view that a panel can have, with its cards once it is opened. */
@Composable
private fun ViewChoice(
  page: WallPage,
  view: WallView,
  isShown: Boolean,
  canChange: Boolean,
  onShow: (Boolean) -> Unit,
  hidden: List<HiddenCard>,
  onHidden: (List<HiddenCard>) -> Unit,
) {
  var isOpen by rememberSaveable(page.dashboard, page.view) { mutableStateOf(false) }
  val gone = view.cards.filter { card -> hidden.any { it.isFor(page, card) } }
  Column {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Row(
        Modifier.weight(1f)
          .toggleable(isShown, enabled = canChange, role = Role.Checkbox, onValueChange = onShow)
          .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Checkbox(isShown, onCheckedChange = null, enabled = canChange)
        Column {
          Text(view.title, style = MaterialTheme.typography.titleMedium)
          if (gone.isNotEmpty())
            SettingsNote(if (gone.size == 1) "1 card hidden" else "${gone.size} cards hidden")
        }
      }
      if (isShown && view.cards.isNotEmpty())
        IconButton(onClick = { isOpen = !isOpen }) {
          Icon(
            if (isOpen) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
            contentDescription = "${if (isOpen) "Close" else "Choose"} the cards of ${view.title}",
          )
        }
    }
    if (isOpen && isShown)
      Surface(
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        color = MaterialTheme.colorScheme.surface,
      ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
          view.cards.forEach { card ->
            val isCardShown = card !in gone
            Row(
              Modifier.fillMaxWidth()
                .toggleable(isCardShown, role = Role.Switch) {
                  onHidden(hidden.withCard(page, card, isHidden = !it))
                }
                .heightIn(min = 56.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              Column(Modifier.weight(1f)) {
                Text(
                  cardName(card),
                  style = MaterialTheme.typography.bodyLarge,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                cardKind(card).takeIf { it != cardName(card) }?.let { SettingsNote(it) }
              }
              Switch(isCardShown, onCheckedChange = null)
            }
          }
        }
      }
  }
}

internal fun cardName(card: WallCard): String =
  card.title
    ?: card.entities.firstOrNull()?.substringAfter('.')?.let(::spaced)?.let {
      if (card.entities.size > 1) "$it and ${card.entities.size - 1} more" else it
    }
    ?: cardKind(card)

private fun cardKind(card: WallCard): String = spaced(card.type.removePrefix("custom:"))

private fun spaced(name: String): String =
  name.replace('_', ' ').replace('-', ' ').trim().replaceFirstChar { it.uppercaseChar() }
