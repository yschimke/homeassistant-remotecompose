package ee.schimke.terrazzo.core.capture

import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DeviceInfo
import ee.schimke.ha.design.DeviceMatch
import ee.schimke.ha.model.CardConfig
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * What a session capture holds (docs/testing/session-capture.md): `manifest.json`, one
 * [CaptureEvent] a line in `events.jsonl`, and the documents, designs and pictures the events name
 * under `files/`. Plain files, so an agent can edit any of them and replay the result.
 */
@Serializable
data class CaptureManifest(
  val format: Int = FORMAT,
  val label: String = "",
  val appVersion: String = "",
  val androidSdk: Int = 0,
  /** Wall-clock time of `t = 0`, in epoch milliseconds: what a replayed card's clock shows. */
  val startedAtMs: Long = 0,
  val timeZone: String? = null,
  val durationMs: Long = 0,
  /** Why the recording ended by itself (its time or size limit), when it did. */
  val stoppedBy: String? = null,
  val images: Boolean = true,
) {
  companion object {
    const val FORMAT = 1
  }
}

/** One thing that happened, [t] milliseconds after the capture started. */
@Serializable
sealed interface CaptureEvent {
  val t: Long

  /** A session with a Home Assistant moved to [status]. Which Home Assistant isn't recorded. */
  @Serializable
  @SerialName("connection")
  data class Connection(override val t: Long, val status: String) : CaptureEvent

  /**
   * [entity]'s state as it reached the app. [via] is `socket` when Home Assistant pushed it, and
   * `screen` when the app first showed it without a push (a card's first state, demo mode, a
   * widget's stored state). [updatedAtMs] is Home Assistant's own time for it. A null [state] is an
   * entity Home Assistant removed.
   */
  @Serializable
  @SerialName("state")
  data class State(
    override val t: Long,
    val entity: String,
    val state: String?,
    val attributes: JsonObject = JsonObject(emptyMap()),
    val via: String = VIA_SOCKET,
    val updatedAtMs: Long? = null,
    val changedAtMs: Long? = null,
    val device: DeviceInfo? = null,
  ) : CaptureEvent {
    companion object {
      const val VIA_SOCKET = "socket"
      const val VIA_SCREEN = "screen"
    }
  }

  /**
   * What [slot]'s card draws besides states: its entities' history, statistics and forecasts, and
   * the home's temperature unit. [file] is a `HaSnapshot` holding only those, and takes the place
   * of the one before.
   */
  @Serializable
  @SerialName("data")
  data class Data(override val t: Long, val slot: String, val file: String) : CaptureEvent

  /** A dashboard was loaded; its config is in [file]. */
  @Serializable
  @SerialName("dashboard")
  data class DashboardLoaded(override val t: Long, val path: String?, val file: String) :
    CaptureEvent

  /**
   * A card on screen, or a widget on the launcher, was given a document to play. [slot] names the
   * place it is drawn, the same for every document it plays.
   */
  @Serializable
  @SerialName("card")
  data class Card(
    override val t: Long,
    val slot: String,
    val surface: String,
    val card: CardConfig,
    /** The document as the player got it. */
    val document: String,
    /** `design`, `launcher-design` or `converter`: what made the document. */
    val source: String,
    val look: CardLook,
    /** Whether live values reach the document as bindings; else each change is a new document. */
    val bindings: Boolean = true,
    /** The design the card names, with every entry of it the app had, to be looked up afresh. */
    val designId: String? = null,
    val designs: List<CapturedDesign> = emptyList(),
    /** The variant of it chosen for this card. */
    val designVariant: String? = null,
    /** Why the card's own design wasn't the one drawn. */
    val fallback: String? = null,
    /** A widget document's action ids and what each does. */
    val actions: Map<Int, JsonElement> = emptyMap(),
  ) : CaptureEvent

  /** A card's composition got these states, so its player draws them next frame. */
  @Serializable
  @SerialName("shown")
  data class Shown(override val t: Long, val slot: String, val states: Map<String, String>) :
    CaptureEvent

  /** A picture a card loaded, again when it changed. [url] has no host or token. */
  @Serializable
  @SerialName("image")
  data class Image(override val t: Long, val url: String, val file: String) : CaptureEvent

  /**
   * A finger on a dashboard card, in dp from its top left. Launchers don't report touches, so a
   * widget has only its [Action]s. Never recorded for a card with a lock or an alarm panel, where
   * the places touched would give a code away.
   */
  @Serializable
  @SerialName("touch")
  data class Touch(
    override val t: Long,
    val slot: String,
    val phase: String,
    val x: Float,
    val y: Float,
  ) : CaptureEvent {
    companion object {
      const val DOWN = "down"
      const val UP = "up"
      /** Down and up in one: what an agent adds to ask what is at a place. */
      const val TAP = "tap"
    }
  }

  /**
   * What a tap asked for. [outcome] is `sent` to be run, `locked` when locked controls dropped it,
   * `asked` when it waits for a confirmation, or `shown` for one that only navigates.
   */
  @Serializable
  @SerialName("action")
  data class Action(
    override val t: Long,
    val surface: String,
    val action: JsonElement,
    val outcome: String,
    val slot: String? = null,
  ) : CaptureEvent

  /** A service call sent to Home Assistant; [CallResult] with the same [id] is its answer. */
  @Serializable
  @SerialName("call")
  data class Call(
    override val t: Long,
    val id: Int,
    val domain: String,
    val service: String,
    val entity: String? = null,
    val data: JsonObject = JsonObject(emptyMap()),
  ) : CaptureEvent

  @Serializable
  @SerialName("result")
  data class CallResult(override val t: Long, val id: Int, val error: String? = null) : CaptureEvent

  /** A mark the person or the agent made: "the door is really half open here". */
  @Serializable
  @SerialName("note")
  data class Note(override val t: Long, val text: String) : CaptureEvent
}

/** How and where a card was drawn, so a replay can draw it the same. */
@Serializable
data class CardLook(
  val widthDp: Int = 0,
  val heightDp: Int = 0,
  val densityDpi: Int = 160,
  val fontScale: Float = 1f,
  val dark: Boolean = false,
  val style: String = "",
  val cardStyle: String = "",
  /** The palette a widget's own design is looked up under; [style] is what it is drawn in. */
  val designStyle: String = "",
  /** How wide a widget's design is laid out before it is scaled into the cell: the phone's own. */
  val designWidthDp: Int = 0,
)

/** One entry of a named design: the key and device it is for, and its document. */
@Serializable
data class CapturedDesign(val key: DesignKey, val device: DeviceMatch? = null, val file: String)

object CaptureSurfaces {
  const val DASHBOARD = "dashboard"
  const val WIDGET = "widget"
}

object CaptureSources {
  const val DESIGN = "design"
  const val LAUNCHER_DESIGN = "launcher-design"
  const val CONVERTER = "converter"
}

/** One event a line: `type` first, defaults left out, unknown fields and events kept readable. */
val CaptureJson: Json = Json {
  ignoreUnknownKeys = true
  encodeDefaults = false
  explicitNulls = false
  classDiscriminator = "type"
}
