@file:OptIn(
  ExperimentalRcReactiveData::class,
  ExperimentalRcStructuredData::class,
  ExperimentalRcTimeSeries::class,
)

package ee.schimke.terrazzo.shared

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.runtime.Composable
import ee.schimke.composeai.rccreation.common.RcPlatformProfiles
import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import ee.schimke.composeai.rccreation.compose.capture.RemoteDensityBehavior
import ee.schimke.composeai.rccreation.compose.capture.captureCommonRemoteDocument
import ee.schimke.composeai.rccreation.compose.capture.toRemoteImageVector
import ee.schimke.composeai.rccreation.compose.layout.RemoteAlignment
import ee.schimke.composeai.rccreation.compose.layout.RemoteArrangement
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.layout.RemoteCanvas
import ee.schimke.composeai.rccreation.compose.layout.RemoteColumn
import ee.schimke.composeai.rccreation.compose.layout.RemoteComposable
import ee.schimke.composeai.rccreation.compose.layout.RemoteRow
import ee.schimke.composeai.rccreation.compose.layout.RemoteText
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.clickable
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rccreation.compose.modifier.height
import ee.schimke.composeai.rccreation.compose.modifier.padding
import ee.schimke.composeai.rccreation.compose.modifier.size
import ee.schimke.composeai.rccreation.compose.modifier.width
import ee.schimke.composeai.rccreation.compose.state.RemotePaint
import ee.schimke.composeai.rccreation.compose.state.rc
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rccreation.compose.state.rs
import ee.schimke.composeai.rccreation.compose.state.rsp
import ee.schimke.composeai.rccreation.compose.text.RemoteFontWeight
import ee.schimke.composeai.rccreation.foundation.icon.RemoteBasicIcon
import ee.schimke.composeai.rcdata.ExperimentalRcStructuredData
import ee.schimke.composeai.rcdata.RcDataChange
import ee.schimke.composeai.rcdata.RcDataEvent
import ee.schimke.composeai.rcdata.RcDataScalar
import ee.schimke.composeai.rcdata.RcDataStep
import ee.schimke.composeai.rcdata.RcDataType
import ee.schimke.composeai.rcdata.RcJson
import ee.schimke.composeai.rcdata.creation.RemoteForEach
import ee.schimke.composeai.rcdata.creation.get
import ee.schimke.composeai.rcdata.creation.hostAction
import ee.schimke.composeai.rcdata.creation.rememberDataSource
import ee.schimke.composeai.rcdata.creation.value
import ee.schimke.composeai.rcdata.rcDataPath
import ee.schimke.composeai.rcreactive.ExperimentalRcReactiveData
import ee.schimke.composeai.rcreactive.rcJsonChanges
import ee.schimke.composeai.rctimeseries.ExperimentalRcTimeSeries
import ee.schimke.composeai.rctimeseries.creation.drawTimeLine
import ee.schimke.composeai.rctimeseries.creation.rememberTimeScale
import ee.schimke.composeai.rctimeseries.creation.rememberTimeSeries
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ProvideCardStyle
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.components.cardChrome
import ee.schimke.ha.rc.components.cardPalette
import kotlin.time.Duration.Companion.hours
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

// A to-do list and a history graph written once over the host's data, with the player's
// experimental extensions: what CardExtensionsTest and CardExtensionsMeasureTest try against the
// converters' own. See docs/architecture/card-player-extensions.md.

internal val EXTENSION_DISPLAY =
  RemoteCreationDisplayInfo(400, 800, 160, densityBehavior = RemoteDensityBehavior.Dp)
internal val EXTENSION_PROFILE = RcPlatformProfiles.ANDROIDX.withVendorExtensions()

/** The source a to-do card reads: [todoData]'s JSON. */
internal const val TODO = "todo"

/** The named action a tap on a row makes, with the row. */
internal const val TOGGLE_ITEM = "toggle_item"

internal class TodoList(val title: String, val active: List<TodoItem>, val done: List<TodoItem>)

/** As Home Assistant's `todo.get_items` has it. */
internal class TodoItem(val uid: String, val summary: String)

/**
 * What the card reads of `todo.get_items`' [items]. A document can't compare texts or filter a
 * list, so the host splits the items by their `status`.
 */
internal fun todoData(title: String, items: JsonArray): JsonObject = buildJsonObject {
  put("title", title)
  for ((list, status) in listOf("active" to "needs_action", "done" to "completed")) {
    putJsonArray(list) {
      for (item in items.map { it as JsonObject }) {
        if (item["status"]?.jsonPrimitive?.content != status) continue
        addJsonObject {
          for (field in listOf("uid", "summary")) item[field]?.let { put(field, it) }
        }
      }
    }
  }
}

/** The fewest changes from one [todoData] to the next, with each item known by its `uid`. */
internal fun todoChanges(before: JsonElement, after: JsonElement): List<RcDataChange> =
  rcJsonChanges(before, after, TodoKeys)

private val TodoKeys =
  listOf(".active", ".done").associate { rcDataPath(it) to RcDataStep.Field("uid") }

/** The service call a tap on a row of [entityId]'s list is; null for any other event. */
internal fun todoAction(entityId: String, event: RcDataEvent): HaAction.CallService? {
  if (event !is RcDataEvent.Action || event.name != TOGGLE_ITEM) return null
  val list = (event.path.firstOrNull() as? RcDataStep.Field)?.name ?: return null
  val uid = event.data?.child(RcDataStep.Field("uid"))?.scalar(RcDataType.Text)
  return HaAction.CallService(
    domain = "todo",
    service = "update_item",
    entityId = entityId,
    serviceData =
      buildJsonObject {
        put("item", (uid as? RcDataScalar.Text)?.value ?: return null)
        put("status", if (list == "active") "completed" else "needs_action")
      },
  )
}

@Composable
@RemoteComposable
private fun Styled(content: @Composable @RemoteComposable () -> Unit) {
  ProvideCardStyle(HaUberTheme.Classic, Palette, darkTheme = false) {
    RemoteBox(
      RemoteModifier.fillMaxWidth()
        .then(cardChrome(Palette.cardBackground.rc, Palette.divider.rc))
        .padding(horizontal = 14.rdp, vertical = 12.rdp),
    ) {
      content()
    }
  }
}

private val Palette = HaUberTheme.Classic.cardPalette(ThemeStyle.entries.first(), darkTheme = false)

/** The to-do card, for a list of any length. */
@Composable
@RemoteComposable
internal fun TodoCard() {
  val list = rememberDataSource<TodoList>(TODO, RcJson)
  Styled {
    RemoteColumn(verticalArrangement = RemoteArrangement.spacedBy(8.rdp)) {
      RemoteText(
        list[TodoList::title].value,
        color = Palette.primaryText.rc,
        fontSize = 17.rsp,
        fontWeight = RemoteFontWeight.Medium,
      )
      for ((items, completed) in
        listOf(list[TodoList::active] to false, list[TodoList::done] to true)) {
        RemoteColumn {
          RemoteForEach(items, key = TodoItem::uid) { item ->
            val summary = item[TodoItem::summary].value
            RemoteRow(
              RemoteModifier.clickable(hostAction(TOGGLE_ITEM, item)).fillMaxWidth(),
              verticalAlignment = RemoteAlignment.CenterVertically,
            ) {
              RemoteBox(RemoteModifier.width(0.rdp).height(48.rdp))
              RemoteBasicIcon(
                (if (completed) Icons.Filled.CheckBox else Icons.Outlined.CheckBoxOutlineBlank)
                  .toRemoteImageVector(),
                contentDescription = summary,
                modifier = RemoteModifier.size(18.rdp),
                tint = (if (completed) Palette.placeholderAccent else Palette.secondaryText).rc,
              )
              RemoteBox(RemoteModifier.padding(start = 10.rdp)) {
                RemoteText(
                  summary,
                  color = (if (completed) Palette.secondaryText else Palette.primaryText).rc,
                  fontSize = 14.rsp,
                )
              }
            }
          }
        }
      }
    }
  }
}

/** A day of [entityId], whose readings the host adds one at a time. */
@Composable
@RemoteComposable
internal fun HistoryCard(name: String, entityId: String) {
  val series = rememberTimeSeries(entityId)
  val scale = rememberTimeScale(series, length = 24.hours)
  Styled {
    RemoteColumn(verticalArrangement = RemoteArrangement.spacedBy(6.rdp)) {
      RemoteText(name.rs, color = Palette.primaryText.rc, fontSize = 13.rsp)
      RemoteCanvas(RemoteModifier.fillMaxWidth().height(40.rdp)) {
        drawTimeLine(scale, series, 2.rdp.toPx(), RemotePaint { color = Palette.linkText.rc })
      }
    }
  }
}

internal suspend fun captureExtensionCard(
  content: @Composable @RemoteComposable () -> Unit,
): ByteArray =
  captureCommonRemoteDocument(EXTENSION_DISPLAY, profile = EXTENSION_PROFILE, content = content)
