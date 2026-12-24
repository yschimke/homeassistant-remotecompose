package ee.schimke.terrazzo.tv.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.DrawerValue
import androidx.tv.material3.ModalNavigationDrawer
import androidx.tv.material3.NavigationDrawerItem
import androidx.tv.material3.NavigationDrawerItemDefaults
import androidx.tv.material3.NavigationDrawerScope
import androidx.tv.material3.rememberDrawerState
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.rc.icons.HaIconMap
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.OpenDashboard
import ee.schimke.terrazzo.dashboard.DEFAULT_DASHBOARD_SENTINEL
import ee.schimke.terrazzo.dashboard.preferredDashboardPath
import ee.schimke.terrazzo.shared.ChatScreen
import ee.schimke.terrazzo.tv.chat.AgentPanel
import ee.schimke.terrazzo.tv.dashboard.CardDetails
import ee.schimke.terrazzo.tv.dashboard.DashboardPane
import ee.schimke.terrazzo.tv.dashboard.LiveBoard
import ee.schimke.terrazzo.tv.dashboard.Message
import ee.schimke.terrazzo.tv.dashboard.Slideshow
import ee.schimke.terrazzo.tv.dashboard.cardDestination
import ee.schimke.terrazzo.tv.dashboard.rememberLiveBoard
import ee.schimke.terrazzo.tv.data.TvPrefs
import ee.schimke.terrazzo.tv.settings.SettingsScreen
import ee.schimke.terrazzo.tv.ui.MdiIcon
import ee.schimke.terrazzo.tv.ui.OnTvSurface
import ee.schimke.terrazzo.tv.ui.TV_EDGE_Y
import ee.schimke.terrazzo.tv.ui.TvButton
import java.util.Date
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What fills the TV beside the menu. */
private enum class Page {
  Dashboard,
  Slideshow,
  Settings,
}

/** The dashboard chosen: null means none yet, where a chosen one's own path may be null too. */
private data class Chosen(val path: String?)

/** Signed in: the menu down the side, and the dashboard, the chat, the slideshow or settings. */
@Composable
fun HomeScreen(home: TvHome, session: HaSession, prefs: TvPrefs) {
  val scope = rememberCoroutineScope()
  var chosen by remember(session) { mutableStateOf<Chosen?>(null) }
  var view by remember(session) { mutableIntStateOf(0) }
  /** A view to open by its path, once its dashboard is here to look it up in. */
  var wanted by remember(session) { mutableStateOf<String?>(null) }
  var page by remember(session) { mutableStateOf(Page.Dashboard) }
  var chatting by remember(session) { mutableStateOf(false) }
  var opened by remember(session) { mutableStateOf<CardConfig?>(null) }

  fun show(path: String?, viewPath: String? = null) {
    if (chosen?.path != path || chosen == null) view = 0
    chosen = Chosen(path)
    wanted = viewPath
    page = Page.Dashboard
    scope.launch { prefs.setLastDashboard(path ?: DEFAULT_DASHBOARD_SENTINEL) }
  }

  // The dashboard shown last, when this home still has it; else its default.
  LaunchedEffect(session, home.dashboards) {
    if (chosen == null && home.dashboards.isNotEmpty())
      chosen = Chosen(preferredDashboardPath(home.dashboards, prefs.lastDashboardNow()))
  }

  if (page == Page.Slideshow) {
    Slideshow(session, home.dashboards) { page = Page.Dashboard }
    return
  }

  val drawer = rememberDrawerState(DrawerValue.Closed)
  val menu = remember { FocusRequester() }
  val content = remember { FocusRequester() }
  // Back walks out: the chat, then the menu, then the app.
  BackHandler(enabled = drawer.currentValue == DrawerValue.Closed && !chatting) {
    runCatching { menu.requestFocus() }
  }
  // Over the dashboard rather than beside it, so opening the menu doesn't lay every card out again.
  ModalNavigationDrawer(
    drawerState = drawer,
    drawerContent = {
      Menu(
        home,
        current = chosen?.path.takeIf { page == Page.Dashboard },
        anyChosen = chosen != null && page == Page.Dashboard,
        settings = page == Page.Settings,
        modifier = Modifier.focusRequester(menu),
        onRight = { runCatching { content.requestFocus() } },
        onDashboard = {
          // The one already open: only close the menu, back to its cards.
          if (page == Page.Dashboard && chosen != null && chosen?.path == it)
            runCatching { content.requestFocus() }
          else show(it)
        },
        onAsk = {
          page = Page.Dashboard
          chatting = true
        },
        onSlideshow = { page = Page.Slideshow },
        onSettings = {
          chatting = false
          page = Page.Settings
        },
      )
    },
  ) {
    val path = chosen
    Box(Modifier.fillMaxSize().padding(start = MENU_WIDTH)) {
      when {
        page == Page.Settings ->
          SettingsScreen(
            home,
            session,
            prefs,
            Modifier.padding(horizontal = 16.dp, vertical = TV_EDGE_Y),
          )
        path == null -> Message(if (home.connected) "Looking for dashboards." else CONNECTING)
        else -> {
          val board = rememberLiveBoard(session, path.path)
          val here = board.dashboard?.views?.getOrNull(view)
          // The chat asks about this view as each message goes.
          SideEffect {
            home.over = {
              ChatScreen.of(here, board.snapshot).let {
                OpenDashboard(board.path, it.viewTitle, it.entityIds)
              }
            }
          }
          LaunchedEffect(board.dashboard, wanted) {
            val views = board.dashboard?.views ?: return@LaunchedEffect
            val path = wanted ?: return@LaunchedEffect
            val found = views.indexOfFirst { it.path == path }
            view =
              if (found >= 0) found else path.toIntOrNull()?.takeIf { it in views.indices } ?: 0
            wanted = null
          }
          // The remote starts on the first card, not on the menu.
          LaunchedEffect(board, board.dashboard != null) {
            if (board.dashboard == null) return@LaunchedEffect
            delay(FIRST_FRAME_MS)
            runCatching { content.requestFocus() }
          }
          Row(
            Modifier.fillMaxSize().padding(end = 24.dp, top = TV_EDGE_Y),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
          ) {
            Column(Modifier.weight(1f)) {
              Header(home, title(home, board), chatting) { chatting = true }
              DashboardPane(
                session,
                board,
                view,
                onView = { view = it },
                onCard = { card ->
                  val to = cardDestination(card, board.path, home.dashboards)
                  if (to == null) opened = card else show(to.dashboard, to.view)
                },
                content = content,
              )
            }
            if (chatting)
              AgentPanel(
                home,
                session.baseUrl,
                onScreen =
                  ChatScreen.of(here, board.snapshot).entityIds.mapNotNull {
                    board.snapshot.states[it]
                  },
                snapshot = board.snapshot,
                onCard = { opened = it },
                onClose = {
                  chatting = false
                  runCatching { content.requestFocus() }
                },
                modifier = Modifier.width(380.dp).padding(bottom = TV_EDGE_Y),
              )
          }
          opened?.let { card ->
            CardDetails(
              session,
              card,
              board.snapshot,
              home.unlocked,
              onUnlock = { home.unlocked = true },
              onClose = { opened = null },
            )
          }
        }
      }
    }
  }
}

private fun title(home: TvHome, board: LiveBoard): String =
  home.dashboards.firstOrNull { it.urlPath == board.path }?.title
    ?: board.dashboard?.title
    ?: "Home"

/** The dashboard's name, how the connection stands when it doesn't, the time, and the agent. */
@Composable
private fun Header(home: TvHome, title: String, chatting: Boolean, onAsk: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(
    Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 10.dp).height(44.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      title,
      style = MaterialTheme.typography.headlineSmall,
      color = colors.onBackground,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    if (!home.connected)
      Text(CONNECTING, style = MaterialTheme.typography.titleSmall, color = colors.tertiary)
    if (!chatting) {
      TvButton("Ask", onAsk, icon = "mdi:creation")
      Text(clock(), style = MaterialTheme.typography.titleLarge, color = colors.onSurfaceVariant)
    }
  }
}

@Composable
private fun clock(): String {
  val context = LocalContext.current
  val time by
    produceState("", context) {
      val format = android.text.format.DateFormat.getTimeFormat(context)
      while (true) {
        val now = System.currentTimeMillis()
        value = format.format(Date(now))
        delay(MINUTE_MS - now % MINUTE_MS)
      }
    }
  return time
}

@Composable
private fun NavigationDrawerScope.Menu(
  home: TvHome,
  current: String?,
  anyChosen: Boolean,
  settings: Boolean,
  modifier: Modifier,
  onRight: () -> Unit,
  onDashboard: (String?) -> Unit,
  onAsk: () -> Unit,
  onSlideshow: () -> Unit,
  onSettings: () -> Unit,
) {
  // Coming in from the side lands on what is open, not on whatever is level with the last card.
  val here = remember { FocusRequester() }
  Column(
    Modifier.fillMaxHeight()
      .background(MaterialTheme.colorScheme.background)
      .padding(start = 14.dp, end = 10.dp, top = TV_EDGE_Y, bottom = TV_EDGE_Y)
      .then(modifier)
      .focusProperties {
        onEnter = { runCatching { here.requestFocus() } }
        // Back to the card it came from, not to whatever is level with the menu's item.
        onExit = { if (requestedFocusDirection == FocusDirection.Right) onRight() }
      }
      .focusGroup(),
  ) {
    Column(
      Modifier.weight(1f).verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      home.dashboards.forEach { dashboard ->
        val open = anyChosen && dashboard.urlPath == current
        Item(
          dashboard.title,
          dashboard.icon,
          if (open) Modifier.focusRequester(here) else Modifier,
          selected = open,
        ) {
          onDashboard(dashboard.urlPath)
        }
      }
    }
    Spacer(Modifier.height(12.dp))
    Item("Ask", "mdi:creation", onClick = onAsk)
    if (home.dashboards.isNotEmpty())
      Item("Slideshow", "mdi:television-ambient-light", onClick = onSlideshow)
    Item(
      if (home.unlocked) "Lock controls" else "Unlock controls",
      if (home.unlocked) "mdi:lock-open-variant" else "mdi:lock",
    ) {
      home.unlocked = !home.unlocked
    }
    Item(
      "Settings",
      "mdi:cog",
      if (settings) Modifier.focusRequester(here) else Modifier,
      selected = settings,
      onClick = onSettings,
    )
  }
}

@Composable
private fun NavigationDrawerScope.Item(
  label: String,
  icon: String?,
  modifier: Modifier = Modifier,
  selected: Boolean = false,
  onClick: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  NavigationDrawerItem(
    selected = selected,
    onClick = onClick,
    // Closed, the menu draws no labels, so an item needs its name for a screen reader.
    modifier = modifier.semantics { contentDescription = label },
    colors =
      NavigationDrawerItemDefaults.colors(
        contentColor = colors.onSurfaceVariant,
        inactiveContentColor = colors.onSurfaceVariant,
        selectedContainerColor = colors.surfaceContainerHighest,
        selectedContentColor = colors.onSurface,
        focusedContainerColor = colors.primary,
        focusedContentColor = colors.onPrimary,
        focusedSelectedContainerColor = colors.primary,
        focusedSelectedContentColor = colors.onPrimary,
      ),
    leadingContent = {
      OnTvSurface {
        // Closed, the menu is only this: a dashboard without an icon goes by its first letter.
        if (HaIconMap.mdi(icon) != null) MdiIcon(icon.orEmpty())
        else
          Text(
            label.trim().take(1).uppercase(),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
          )
      }
    },
  ) {
    OnTvSurface { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
  }
}

private const val CONNECTING = "Connecting to Home Assistant"
/** The menu while it is closed. */
private val MENU_WIDTH = 80.dp
private const val MINUTE_MS = 60_000L
/** Long enough for the cards to be there to focus. */
private const val FIRST_FRAME_MS = 150L
