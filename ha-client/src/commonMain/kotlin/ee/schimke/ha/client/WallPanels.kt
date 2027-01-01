package ee.schimke.ha.client

import kotlin.io.encoding.Base64
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * A wall panel that Home Assistant knows (`custom_components/terrazzo/wall_manage.py`): what it is
 * set to, and what it last said that it shows.
 */
@Serializable
data class WallPanel(
  val id: String,
  val name: String,
  /** Whether it has asked Home Assistant for anything lately. */
  val online: Boolean = false,
  val model: String? = null,
  val version: String? = null,
  /** The screen, in pixels. */
  val width: Int = 0,
  val height: Int = 0,
  val settings: WallPanelSettings = WallPanelSettings(),
  val now: WallPanelNow = WallPanelNow(),
)

/** What someone chose for a panel. Null is the panel's own, as it was built. */
@Serializable
data class WallPanelSettings(
  val scale: Float? = null,
  @SerialName("font_scale") val fontScale: Float? = null,
  /** The views it turns through, in order. Null or empty: every view of the dashboard it has. */
  val pages: List<WallPage>? = null,
  val hidden: List<HiddenCard>? = null,
)

/** What a panel has in use, whether it was chosen or is its own. */
@Serializable
data class WallPanelNow(
  val scale: Float? = null,
  @SerialName("font_scale") val fontScale: Float? = null,
  val dashboard: String? = null,
)

/** A dashboard's view, by its path or its index. */
@Serializable data class WallPage(val dashboard: String, val view: String)

/** A card that a panel doesn't show. The dashboard it is on keeps it. */
@Serializable
data class HiddenCard(
  val dashboard: String,
  val view: String,
  val card: String,
  val type: String,
  val entities: List<String> = emptyList(),
)

/** A dashboard that a panel can show views of. */
@Serializable
data class WallDashboard(
  val dashboard: String,
  val title: String,
  val views: List<WallView> = emptyList(),
)

@Serializable
data class WallView(val view: String, val title: String, val cards: List<WallCard> = emptyList())

@Serializable
data class WallCard(
  val card: String,
  val type: String,
  val title: String? = null,
  val entities: List<String> = emptyList(),
  /** Whether the panel asked about leaves it out. */
  val hidden: Boolean = false,
)

/**
 * What is on a panel's glass: the panel's own pixels, so exactly what hangs on the wall. The first
 * one has all of it, and the next ones only the rows [top] to [top] + [rows].
 */
@Serializable
data class WallFrame(
  val width: Int,
  val height: Int,
  val top: Int = 0,
  val rows: Int = 0,
  /** Those rows as a PNG, in base64. None when only the finger moved. */
  val png: String? = null,
  /** Where the finger is on the glass, in pixels: x and y. */
  val finger: List<Int>? = null,
) {
  fun picture(): ByteArray? = png?.let { Base64.decode(it) }
}

@Serializable internal data class WallPanelList(val panels: List<WallPanel> = emptyList())

@Serializable internal data class WallContent(val dashboards: List<WallDashboard> = emptyList())

internal val wallJson = Json {
  ignoreUnknownKeys = true
  coerceInputValues = true
}

internal inline fun <reified T> wallAnswer(answer: JsonObject): T =
  wallJson.decodeFromString(answer.toString())

/** One setting to change, and what to. Null gives it back to the panel. */
sealed interface WallPanelChange {
  data class Scale(val scale: Float?) : WallPanelChange

  data class FontScale(val fontScale: Float?) : WallPanelChange

  data class Pages(val pages: List<WallPage>?) : WallPanelChange

  data class Hidden(val hidden: List<HiddenCard>?) : WallPanelChange
}
