package ee.schimke.terrazzo.dashboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.LayersClear
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ee.schimke.ha.design.CardDesignOverrides
import ee.schimke.ha.design.CardDesignScope
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.displayName
import ee.schimke.ha.rc.cardDetails
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.formatState
import ee.schimke.terrazzo.LocalTerrazzoGraph
import ee.schimke.terrazzo.core.pin.MobilePinnedCard
import ee.schimke.terrazzo.core.pin.PinStore
import ee.schimke.terrazzo.core.session.DemoData
import ee.schimke.terrazzo.core.widget.WidgetStore
import ee.schimke.terrazzo.core.widget.WidgetStore.Companion.pinned
import ee.schimke.terrazzo.ui.LocalCardStyle
import ee.schimke.terrazzo.widget.WidgetSync
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/**
 * Everything a long-press on a dashboard card can do, in one place. The header says what the card
 * is and where it already lives (home screen, watch, its own style), so each action reads in
 * context: "Add to home screen" when it isn't there yet, a switch for the watch rather than a
 * button that may pin or unpin, the style it is drawn in now. Navigating actions close the sheet;
 * the watch switch flips in place.
 *
 * The sheet is skinned in the card's own style ([ProvideScreenSkin]): an LCD card's actions open on
 * LCD glass, in its type, even on a dashboard of another style.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardActionsSheet(
  baseUrl: String,
  dashboardUrlPath: String,
  card: CardConfig,
  snapshot: HaSnapshot,
  onAddToHomeScreen: () -> Unit,
  onChangeStyle: () -> Unit,
  onShowHistory: (() -> Unit)?,
  /**
   * Card Studio for this card: offered as "Ask your agent" while an agent is connected, as "Card
   * Studio" when Settings → Designers turns it on; null (not offered) otherwise.
   */
  onOpenInStudio: (() -> Unit)?,
  onDismiss: () -> Unit,
  onMonitor: (() -> Unit)? = null,
  /** What [onOpenInStudio]'s action is called. */
  studioLabel: String = "Ask your agent",
  /** For a custom card drawn with a design the person approved: stops drawing it so. */
  onStopCustomDesign: (() -> Unit)? = null,
) {
  val context = LocalContext.current
  val graph = LocalTerrazzoGraph.current
  val pinStore = graph.pinStore
  val scope = rememberCoroutineScope()
  val cardData = remember(card) { card.toPinnedData() }
  val pinKey =
    remember(baseUrl, dashboardUrlPath, cardData.rawJson) {
      PinStore.cardKey(baseUrl, dashboardUrlPath, cardData.rawJson)
    }
  val onWatch by pinStore.isCardPinned(pinKey).collectAsStateWithLifecycle(initialValue = false)
  val installed by
    graph.widgetStore.installed.collectAsStateWithLifecycle(initialValue = emptyList())
  // Drop rows for widgets removed from the launcher before the count can disable "Add".
  LaunchedEffect(Unit) { WidgetSync.reconcile(context.applicationContext) }
  val overrides by graph.cardDesignOverrideStore.overrides.collectAsStateWithLifecycle()
  val details = remember(card, snapshot) { cardDetails(card, snapshot) }
  val cameras = remember(card) { cameraEntities(card) }
  val liveCameras by LiveCameras.live.collectAsStateWithLifecycle()
  val state =
    CardActionsState(
      title = card.historyTitle(),
      stateLabel = card.stateLabel(snapshot),
      homeScreenCount =
        installed.count { it.baseUrl == baseUrl && it.card.withoutName() == card.withoutName() },
      widgetsInUse = installed.pinned().size,
      onWatch = onWatch,
      style = cardStyleLabel(card, overrides, LocalCardStyle.current),
      hasHistory = onShowHistory != null && details != null,
      homeAssistantUrl =
        details
          ?.takeUnless { DemoData.isDemo(baseUrl) }
          ?.let { baseUrl.trimEnd('/') + it.historyPath },
      canMonitor = onMonitor != null,
      liveCamera = cameras.takeIf { it.isNotEmpty() }?.let { ids -> ids.any { it in liveCameras } },
    )
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val cardTheme = cardStyleTheme(card, overrides, LocalCardStyle.current)
  ProvideScreenSkin(cardTheme) {
    val skin = currentScreenSkin()
    ModalBottomSheet(
      onDismissRequest = onDismiss,
      sheetState = sheetState,
      shape = skin.sheetShape,
      containerColor = skin.background,
      contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
      fun closeThen(action: () -> Unit): () -> Unit = {
        onDismiss()
        action()
      }
      CardActions(
        state = state,
        onAddToHomeScreen = closeThen(onAddToHomeScreen),
        onWatchChange = { show ->
          scope.launch {
            if (show)
              pinStore.pinCard(
                MobilePinnedCard(
                  key = pinKey,
                  baseUrl = baseUrl,
                  dashboardUrlPath = dashboardUrlPath,
                  card = cardData,
                ),
              )
            else pinStore.unpinCard(pinKey)
          }
        },
        onChangeStyle = closeThen(onChangeStyle),
        onShowHistory = closeThen { onShowHistory?.invoke() },
        onOpenInHomeAssistant =
          closeThen {
            state.homeAssistantUrl?.let { url ->
              runCatching {
                context.startActivity(
                  android.content
                    .Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                )
              }
            }
          },
        onOpenInStudio = onOpenInStudio?.let(::closeThen),
        studioLabel = studioLabel,
        onMonitor = closeThen { onMonitor?.invoke() },
        onLiveCameraChange = { on -> LiveCameras.setLive(cameras, on) },
        onStopCustomDesign = onStopCustomDesign?.let(::closeThen),
      )
    }
  }
}

/** What the sheet shows about a card; split from the stores so a preview can draw any state. */
data class CardActionsState(
  val title: String,
  val stateLabel: String? = null,
  /** Launcher widgets already showing this card. */
  val homeScreenCount: Int = 0,
  /** Launcher widgets in use across every card, against [WidgetStore.MAX_WIDGETS]. */
  val widgetsInUse: Int = 0,
  val onWatch: Boolean = false,
  /** The card style this card draws in, and whether that is its own choice. */
  val style: CardStyleLabel = CardStyleLabel(HaUberTheme.Classic.displayName, custom = false),
  val hasHistory: Boolean = true,
  val homeAssistantUrl: String? = null,
  val canMonitor: Boolean = false,
  /** Whether the card's camera refreshes every couple of seconds; null for a card with none. */
  val liveCamera: Boolean? = null,
)

data class CardStyleLabel(val name: String, val custom: Boolean)

/**
 * The sheet's content, apart from the sheet so a preview can draw it. It draws in the
 * [currentScreenSkin]: the main actions in one panel, the occasional ones in a second.
 */
@Composable
fun CardActions(
  state: CardActionsState,
  onAddToHomeScreen: () -> Unit,
  onWatchChange: (Boolean) -> Unit,
  onChangeStyle: () -> Unit,
  onShowHistory: () -> Unit,
  onOpenInHomeAssistant: () -> Unit,
  onOpenInStudio: (() -> Unit)?,
  onMonitor: () -> Unit,
  modifier: Modifier = Modifier,
  onLiveCameraChange: (Boolean) -> Unit = {},
  studioLabel: String = "Ask your agent",
  /** Goes back to how a custom card looked before the person approved its design; null if none. */
  onStopCustomDesign: (() -> Unit)? = null,
) {
  val skin = currentScreenSkin()
  // Scrolls so the last actions stay reachable in landscape, split screen or with large text.
  Column(
    modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(
      Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Text(
        state.title,
        style = MaterialTheme.typography.titleLarge,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      state.stateLabel?.let {
        Text(
          it,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    PlacementChips(state, onAddToHomeScreen, onWatchChange)

    SkinPanel(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
      Column(Modifier.padding(vertical = 4.dp)) {
        val widgetsFull = state.widgetsInUse >= WidgetStore.MAX_WIDGETS
        Action(
          Icons.Outlined.Widgets,
          if (state.homeScreenCount > 0) "Add another to home screen" else "Add to home screen",
          when {
            widgetsFull ->
              "All ${WidgetStore.MAX_WIDGETS} widgets in use · remove one from your launcher"
            else ->
              "A live widget · ${WidgetStore.MAX_WIDGETS - state.widgetsInUse} of " +
                "${WidgetStore.MAX_WIDGETS} left"
          },
          onAddToHomeScreen,
          enabled = !widgetsFull,
        )
        ListItem(
          colors = actionColors(),
          headlineContent = { Text("Show on watch") },
          supportingContent = { Text("Pinned cards open from the watch app's home") },
          leadingContent = { Icon(Icons.Outlined.PushPin, contentDescription = null) },
          trailingContent = { Switch(checked = state.onWatch, onCheckedChange = null) },
          modifier =
            Modifier.fillMaxWidth()
              .toggleable(value = state.onWatch, role = Role.Switch, onValueChange = onWatchChange),
        )
        state.liveCamera?.let { live ->
          ListItem(
            colors = actionColors(),
            headlineContent = { Text("Live camera") },
            supportingContent = {
              Text(
                "A new frame every ${LiveCameras.FRAME_INTERVAL_MS / 1000} s, not " +
                  "${LiveCameras.DASHBOARD_FRAME_INTERVAL_MS / 1000} s, for 10 min",
              )
            },
            leadingContent = { Icon(Icons.Outlined.Videocam, contentDescription = null) },
            trailingContent = { Switch(checked = live, onCheckedChange = null) },
            modifier =
              Modifier.fillMaxWidth()
                .toggleable(value = live, role = Role.Switch, onValueChange = onLiveCameraChange),
          )
        }
        Action(
          Icons.Outlined.Palette,
          "Card style",
          if (state.style.custom) state.style.name
          else "${state.style.name} · same as your dashboard",
          onChangeStyle,
        )
        if (state.hasHistory) {
          Action(Icons.Outlined.History, "History", "How this card's values changed", onShowHistory)
        }
      }
    }

    SkinPanel(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
      Column(Modifier.padding(vertical = 4.dp)) {
        Text(
          skin.label("More"),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(start = 16.dp, top = 8.dp),
        )
        if (state.homeAssistantUrl != null) {
          SecondaryAction(
            Icons.AutoMirrored.Outlined.OpenInNew,
            "Open in Home Assistant",
            onOpenInHomeAssistant,
          )
        }
        if (state.canMonitor) {
          SecondaryAction(Icons.Outlined.Timer, "Watch live for 15 minutes", onMonitor)
        }
        if (onOpenInStudio != null) {
          SecondaryAction(Icons.Outlined.Brush, studioLabel, onOpenInStudio)
        }
        if (onStopCustomDesign != null) {
          SecondaryAction(
            Icons.Outlined.LayersClear,
            "Stop using this card's design",
            onStopCustomDesign,
          )
        }
      }
    }
  }
}

/**
 * List rows on a skin panel: transparent so the panel shows, icons in the skin's accent (the
 * style's ink on an LCD).
 */
@Composable
private fun actionColors(alpha: Float = 1f) =
  ListItemDefaults.colors(
    containerColor = Color.Transparent,
    headlineColor = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
    supportingColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
    leadingIconColor = MaterialTheme.colorScheme.primary.copy(alpha = alpha),
  )

/**
 * Where the card already shows, as chips under the title; each opens the matching action. Only the
 * places it actually is: a card on no home screen, no watch and in the dashboard's style shows
 * none.
 */
@Composable
private fun PlacementChips(
  state: CardActionsState,
  onAddToHomeScreen: () -> Unit,
  onWatchChange: (Boolean) -> Unit,
) {
  val chips = buildList {
    if (state.homeScreenCount > 0) {
      add(
        Triple(
          Icons.Outlined.Widgets,
          if (state.homeScreenCount == 1) "On home screen"
          else "On home screen ×${state.homeScreenCount}",
          onAddToHomeScreen,
        ),
      )
    }
    if (state.onWatch) add(Triple(Icons.Outlined.PushPin, "On watch", { onWatchChange(false) }))
  }
  if (chips.isEmpty()) return
  FlowRow(
    Modifier.padding(horizontal = 24.dp).padding(bottom = 4.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    chips.forEach { (icon, label, onClick) ->
      AssistChip(
        onClick = onClick,
        shape = currentScreenSkin().badgeShape,
        label = { Text(label, maxLines = 1) },
        leadingIcon = { Icon(icon, contentDescription = null) },
        colors =
          AssistChipDefaults.assistChipColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            labelColor = MaterialTheme.colorScheme.onSecondaryContainer,
            leadingIconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
          ),
        border = null,
      )
    }
  }
}

@Composable
private fun Action(
  icon: ImageVector,
  label: String,
  supporting: String,
  onClick: () -> Unit,
  enabled: Boolean = true,
) {
  val alpha = if (enabled) 1f else 0.38f
  ListItem(
    headlineContent = { Text(label) },
    supportingContent = { Text(supporting) },
    leadingContent = { Icon(icon, contentDescription = null) },
    colors = actionColors(alpha),
    modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick),
  )
}

/** A less frequent action: one line, no explanation, so the main four stay the focus. */
@Composable
private fun SecondaryAction(icon: ImageVector, label: String, onClick: () -> Unit) {
  ListItem(
    headlineContent = { Text(label, style = MaterialTheme.typography.bodyLarge) },
    leadingContent = { Icon(icon, contentDescription = null) },
    colors =
      ListItemDefaults.colors(
        containerColor = Color.Transparent,
        headlineColor = MaterialTheme.colorScheme.onSurfaceVariant,
        leadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
      ),
    modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
  )
}

/**
 * The card without its `name`: the install sheet's optional label is written into the widget's copy
 * as `name`, so a labelled widget still counts as this card's.
 */
private fun CardConfig.withoutName(): CardConfig = copy(raw = JsonObject(raw - "name"))

/** The card's primary entity and its formatted state, e.g. "Front door · Closed". */
private fun CardConfig.stateLabel(snapshot: HaSnapshot): String? {
  val entityId = historyEntityIds().firstOrNull() ?: return null
  val entity = snapshot.states[entityId] ?: return null
  val name = entity.displayName
  val state = formatState(entity, snapshot)
  return if (name == historyTitle()) state else "$name · $state"
}

/**
 * The card style [card] draws in: its own override, its type's, or the user's [dashboard] style.
 */
internal fun cardStyleTheme(
  card: CardConfig,
  overrides: CardDesignOverrides,
  dashboard: HaUberTheme,
): HaUberTheme =
  (overrides.at(CardDesignScope.Card, card)?.cardStyle
      ?: overrides.at(CardDesignScope.CardType, card)?.cardStyle)
    ?.let(HaUberTheme::byId) ?: dashboard

/** The style [card] draws in: its own override, its type's, or the user's [dashboard] style. */
internal fun cardStyleLabel(
  card: CardConfig,
  overrides: CardDesignOverrides,
  dashboard: HaUberTheme,
): CardStyleLabel {
  val own = overrides.at(CardDesignScope.Card, card)?.cardStyle
  val byType = overrides.at(CardDesignScope.CardType, card)?.cardStyle
  return when {
    own != null -> CardStyleLabel(HaUberTheme.byId(own).displayName, custom = true)
    byType != null -> CardStyleLabel(HaUberTheme.byId(byType).displayName, custom = true)
    else -> CardStyleLabel(dashboard.displayName, custom = false)
  }
}
