@file:Suppress("RestrictedApi", "INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package ee.schimke.ha.rc.components

import androidx.annotation.RestrictTo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import ee.schimke.composeai.rccreation.compose.action.RemoteAction
import ee.schimke.composeai.rccreation.compose.action.combinedAction
import ee.schimke.composeai.rccreation.compose.action.hostAction
import ee.schimke.composeai.rccreation.compose.layout.RemoteDrawScope
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.visibility
import ee.schimke.composeai.rccreation.compose.state.RemoteBoolean
import ee.schimke.composeai.rccreation.compose.state.RemoteFloat
import ee.schimke.composeai.rccreation.compose.state.RemoteString
import ee.schimke.composeai.rccreation.compose.state.rs
import ee.schimke.rc.m3.LocalRcAmbientAware
import ee.schimke.rc.m3.LocalRcInteractivePlayer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * User-intent abstractions mirroring Home Assistant's Lovelace tap/hold/ double-tap action model
 * (see `home-assistant/frontend` `src/data/lovelace/config/action.ts`).
 *
 * At render time these get serialized into a single RemoteCompose [HostAction] carrying a JSON
 * payload; the host intercepts the action via `RemoteDocumentPlayer(onNamedAction = …)` and calls
 * the corresponding HA service / navigates / fires a URL. In `:rc-converter` the playback path
 * (`CachedCardPreview`, `CardPlayer`) wires that callback to a composition-local
 * `HaActionDispatcher`, so cards themselves only need to emit actions and the host app supplies one
 * dispatcher for the whole dashboard.
 *
 * The action name on the wire is always [HA_ACTION_NAME]; the payload is the discriminated-union
 * JSON of the sealed subtype.
 *
 * [Immutable] is needed as well as true. Without it a composable that takes an action asks at
 * runtime whether the type is stable, and on Kotlin/Wasm that answer changes when this file's
 * top-level functions are first called: a card composed before and recomposed after then reads the
 * wrong remembered values and stops the page.
 */
@Immutable
@Serializable
sealed interface HaAction {
  /**
   * What the dashboard wants the person asked before this runs (Lovelace's `confirmation:`), or
   * null. Asking is the host's choice: nothing here holds an action back, so a host that doesn't
   * look runs it at once. Terrazzo's own surfaces (phone, widgets, watch, web) ask.
   */
  val confirmation: ActionConfirmation?
    get() = null

  @Serializable
  data class CallService(
    val domain: String,
    val service: String,
    val entityId: String? = null,
    val serviceData: JsonObject = JsonObject(emptyMap()),
    override val confirmation: ActionConfirmation? = null,
  ) : HaAction

  /** Convenience: HA service `<domain>.toggle` on a single entity. */
  @Serializable
  data class Toggle(
    val entityId: String,
    override val confirmation: ActionConfirmation? = null,
  ) : HaAction

  @Serializable
  data class MoreInfo(
    val entityId: String,
    override val confirmation: ActionConfirmation? = null,
  ) : HaAction

  @Serializable
  data class Navigate(
    val path: String,
    override val confirmation: ActionConfirmation? = null,
  ) : HaAction

  @Serializable
  data class Url(
    val url: String,
    override val confirmation: ActionConfirmation? = null,
  ) : HaAction

  /**
   * One press on an alarm-panel keypad. Each digit / `backspace` / `clear` tap fires its own
   * [AlarmKey] action; the host (typically via `AlarmKeypadCoordinator`) buffers the keys per
   * [entityId] and combines them with the most-recent [AlarmIntent] to call
   * `alarm_control_panel.alarm_*` with `code:` once it decides the user has finished entering an
   * attempt.
   *
   * [key] is one of "0".."9", `"backspace"`, or `"clear"`. The .rc document carries a separate host
   * action per key — there is no accumulated buffer in the document itself.
   */
  @Serializable data class AlarmKey(val entityId: String, val key: String) : HaAction

  /** A complete PIN accumulated by a launcher widget's Remote Compose document. */
  @Serializable data class AlarmPin(val entityId: String, val pin: String) : HaAction

  /**
   * User intent to arm or disarm an alarm panel. Carries the bare service suffix ("arm_away",
   * "arm_home", "disarm", …); the dispatcher decides when to actually call
   * `alarm_control_panel.alarm_<service>`, attaching the buffered keypad code from any in-flight
   * [AlarmKey]s.
   *
   * [codeLength] = 0 signals the entity does not require a code (e.g. `code_arm_required: false`)
   * so the dispatcher should fire immediately. A positive value lets the dispatcher auto-flush as
   * soon as the buffer fills. `null` means "length unknown — flush by idle-timeout heuristic".
   */
  @Serializable
  data class AlarmIntent(val entityId: String, val service: String, val codeLength: Int? = null) :
    HaAction

  /**
   * A slider's release: set [field] of [entityId] through `<domain>.<service>` to the value the
   * slider was dragged to. The slider moves in whole [step]s from [min], so the document carries
   * the position as an integer [ticks] (`0..maxTicks`): no decimal separator to localise, and a
   * host can check it against the range the app drew. [from] is where the slider rested when the
   * card was drawn; a release that didn't move it ([isUnchanged]) is a tap, not a change.
   *
   * The service gets `(min + ticks × step) × scale`: a volume slider shows 0–100 % and sends
   * `volume_level` 0–1 with [scale] 0.01. [extra] rides along unchanged (a light's `turn_on` has
   * none; a cover's `set_cover_position` has none either; kept for services that need a fixed field
   * beside the value).
   */
  @Serializable
  data class SetValue(
    val domain: String,
    val service: String,
    val entityId: String,
    val field: String,
    val min: Double,
    val step: Double,
    val maxTicks: Int,
    val from: Int,
    val ticks: Int,
    val scale: Double = 1.0,
    val extra: JsonObject = JsonObject(emptyMap()),
  ) : HaAction {
    /** Whether the release left the slider where it was drawn. */
    val isUnchanged: Boolean
      get() = ticks == from

    /** Whether [ticks] lies on the slider the app drew. */
    val inRange: Boolean
      get() = ticks in 0..maxTicks

    /** The value the service receives. */
    val serviceValue: Double
      get() = (min + ticks.coerceIn(0, maxTicks) * step) * scale

    /** The Home Assistant call this release makes; null for an unchanged or out-of-range one. */
    fun toCallService(): CallService? {
      if (isUnchanged || !inRange) return null
      val value = serviceValue
      // A whole number goes as an integer: `brightness_pct` and `position` are ints in HA.
      val number =
        if (value == kotlin.math.round(value) && kotlin.math.abs(value) < 1e9)
          kotlinx.serialization.json.JsonPrimitive(value.toLong())
        else kotlinx.serialization.json.JsonPrimitive(kotlin.math.round(value * 1e6) / 1e6)
      return CallService(domain, service, entityId, JsonObject(extra + (field to number)))
    }
  }

  @Serializable data object None : HaAction
}

/**
 * A Lovelace action's `confirmation:`: ask [question] and run the action only on a yes. [text] is
 * the dashboard's own wording, when it gives one.
 */
@Serializable
data class ActionConfirmation(val text: String? = null) {
  val question: String
    get() = text ?: DEFAULT_QUESTION

  companion object {
    /** The web card's own wording for a confirmation without `text:`. */
    const val DEFAULT_QUESTION: String = "Run this action?"
  }
}

/** This action asking [confirmation] first; one that carries no confirmation is unchanged. */
fun HaAction.withConfirmation(confirmation: ActionConfirmation?): HaAction =
  when (this) {
    is HaAction.CallService -> copy(confirmation = confirmation)
    is HaAction.Toggle -> copy(confirmation = confirmation)
    is HaAction.MoreInfo -> copy(confirmation = confirmation)
    is HaAction.Navigate -> copy(confirmation = confirmation)
    is HaAction.Url -> copy(confirmation = confirmation)
    is HaAction.AlarmKey,
    is HaAction.AlarmPin,
    is HaAction.AlarmIntent,
    is HaAction.SetValue,
    HaAction.None -> this
  }

/**
 * [HaAction.CallService.serviceData] from its JSON text, e.g. `{"brightness_pct": 40}`. Throws
 * [IllegalArgumentException] for malformed JSON or anything but an object; used where service data
 * is authored as text, such as the UI-builder catalog.
 */
fun haServiceData(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

/**
 * Host-side action name. The playback path in `:rc-converter` listens for `HostAction`s under this
 * name and decodes the JSON payload into an [HaAction] before forwarding to
 * `LocalHaActionDispatcher`.
 */
public const val HA_ACTION_NAME: String = "ha"

private val json = Json { ignoreUnknownKeys = true }

/**
 * The host action name a design's **entity action** travels under: a named action on the card's own
 * entity ([HaEntityAction]), resolved by the host (`CardEntityActions` in `ha-model`). Not
 * [HA_ACTION_NAME], so a host that predates entity actions ignores it rather than run the card's
 * tap in its place.
 */
public const val HA_ENTITY_ACTION_NAME: String = "ha.entity_action"

/**
 * A named action ([action], `close_cover`) a design's control sends on [entityId], the card's own
 * entity as the design names it (its slot, `cover.s0`). The host decides what it runs: only an
 * action `CardEntityActions` lists for that entity's domain, on that entity alone.
 */
@Serializable data class HaEntityAction(val entityId: String, val action: String)

/** [HaEntityAction]'s JSON payload, as [HA_ENTITY_ACTION_NAME] carries it. */
fun encodeHaEntityAction(action: HaEntityAction): String =
  json.encodeToString(HaEntityAction.serializer(), action)

/** [encodeHaEntityAction]'s payload back, or null when [value] isn't one. */
fun decodeHaEntityAction(value: Any?): HaEntityAction? {
  val text = value as? String ?: return null
  return runCatching { json.decodeFromString(HaEntityAction.serializer(), text) }
    .getOrNull()
    ?.takeIf { it.entityId.isNotBlank() && it.action.isNotBlank() }
}

/**
 * [action] as the RemoteCompose action a control sends: the [HA_ENTITY_ACTION_NAME] host action.
 * Locked behind the card's control lock as a write is ([toRemoteAction]): while locked it sends an
 * empty payload, which no host runs. A launcher widget's numeric actions can't carry it, so a
 * widget capture gets none: the control does nothing there rather than something else.
 */
@Composable
@Suppress("RestrictedApi")
fun HaEntityAction.toRemoteAction(): RemoteAction? {
  if (LocalWidgetActionRegistry.current != null) return null
  val payload = encodeHaEntityAction(this).rs
  val lock = haControlLock()?.takeIf { it.canUnlock }
  if (lock == null) return hostAction(HA_ENTITY_ACTION_NAME.rs, payload)
  val host = hostAction(HA_ENTITY_ACTION_NAME.rs, lock.select(payload, "".rs))
  return lock.touched?.let { combinedAction(host, it) } ?: host
}

/**
 * Actions discovered while capturing one launcher-widget document, keyed by the numeric host-action
 * id that Android's `RemoteViews.DrawInstructions` player understands.
 *
 * RemoteCompose carries the payload as dynamic metadata too. Supporting platform builds forward it
 * as the `remotecompose_metadata` fill-in Intent extra. The widget provider also mirrors the
 * capture-time payload into the matching [android.app.PendingIntent], both as a compatibility
 * fallback and to make forwarded-vs-static metadata observable in the receiver.
 */
class WidgetActionRegistry(private val initialEntityStates: Map<String, String> = emptyMap()) {
  private val actions = linkedMapOf<Int, String>()
  private val locked = linkedSetOf<Int>()

  val entries: Map<Int, String>
    get() = actions.toMap()

  /**
   * The ids of [entries] a locked card holds back ([HaControlLock]): their real action travels only
   * in the tap's metadata, `None` while the card is locked. A host must refuse such a tap when the
   * platform didn't forward the metadata, rather than fall back to the static payload: that would
   * run a locked control.
   */
  val lockedEntries: Set<Int>
    get() = locked.toSet()

  internal fun markLocked(id: Int) {
    locked += id
  }

  internal fun register(payload: String): Int {
    // Host action 0 means "named action" in the AndroidX authoring API, so reserve it.
    var id = (payload.hashCode() and Int.MAX_VALUE).takeUnless { it == 0 } ?: 1
    while (true) {
      val previous = actions[id]
      if (previous == null || previous == payload) {
        actions[id] = payload
        return id
      }
      id = if (id == Int.MAX_VALUE) 1 else id + 1
    }
  }

  /**
   * Build metadata that is resolved by the launcher-side RemoteCompose player at interaction time.
   * The action JSON remains the first field so older receivers can still identify the action; the
   * current entity state and HH:mm:ss timestamp are dynamic RemoteCompose strings.
   */
  internal fun metadata(action: HaAction, payload: String): RemoteString {
    return metadata(action, payload.rs)
  }

  internal fun metadata(action: HaAction, payload: RemoteString): RemoteString {
    val entityId = action.entityIdForWidgetMetadata()
    val currentValue =
      if (entityId == null) {
        "".rs
      } else {
        LiveValues.state(entityId, initialEntityStates[entityId] ?: "Unavailable")
      }
    return payload +
      WIDGET_METADATA_MARKER +
      (entityId ?: "") +
      WIDGET_VALUE_MARKER +
      currentValue +
      WIDGET_TIME_MARKER +
      currentDocumentTime()
  }
}

/** Parsed view of the dynamic string delivered in `remotecompose_metadata`. */
data class WidgetActionMetadata(
  val actionPayload: String,
  val entityId: String? = null,
  val currentValue: String? = null,
  val documentTime: String? = null,
)

/** Decode both the enriched metadata envelope and the original raw-action payload. */
fun decodeWidgetActionMetadata(metadata: String?): WidgetActionMetadata? {
  if (metadata == null) return null
  if (!metadata.contains(WIDGET_METADATA_MARKER)) return WidgetActionMetadata(metadata)

  val actionPayload = metadata.substringBefore(WIDGET_METADATA_MARKER)
  val context = metadata.substringAfter(WIDGET_METADATA_MARKER)
  if (!context.contains(WIDGET_VALUE_MARKER) || !context.contains(WIDGET_TIME_MARKER)) {
    return WidgetActionMetadata(actionPayload)
  }

  val entityId = context.substringBefore(WIDGET_VALUE_MARKER).ifEmpty { null }
  val valueAndTime = context.substringAfter(WIDGET_VALUE_MARKER)
  return WidgetActionMetadata(
    actionPayload = actionPayload,
    entityId = entityId,
    currentValue = valueAndTime.substringBeforeLast(WIDGET_TIME_MARKER),
    documentTime = valueAndTime.substringAfterLast(WIDGET_TIME_MARKER),
  )
}

private const val WIDGET_METADATA_MARKER = "\n--RC-METADATA-V1--\n"
private const val WIDGET_VALUE_MARKER = "\n--RC-VALUE--\n"
private const val WIDGET_TIME_MARKER = "\n--RC-TIME--\n"

private fun HaAction.entityIdForWidgetMetadata(): String? =
  when (this) {
    is HaAction.CallService -> entityId
    is HaAction.Toggle -> entityId
    is HaAction.MoreInfo -> entityId
    is HaAction.AlarmKey -> entityId
    is HaAction.AlarmPin -> entityId
    is HaAction.AlarmIntent -> entityId
    is HaAction.SetValue -> entityId
    is HaAction.Navigate,
    is HaAction.Url,
    HaAction.None -> null
  }

/** Local player time rounded down to a whole second. */
private fun currentDocumentTime(): RemoteString {
  val hour = RemoteFloat(RcProtocol.FLOAT_TIME_IN_HR)
  val minute = RemoteFloat(RcProtocol.FLOAT_TIME_IN_MIN).rem(60f)
  val second = RemoteFloat(RcProtocol.FLOAT_TIME_IN_SEC).rem(60f)
  return hour.toPaddedRemoteString(2) +
    ":" +
    minute.toPaddedRemoteString(2) +
    ":" +
    second.toPaddedRemoteString(2)
}

private val LocalWidgetActionRegistry = staticCompositionLocalOf<WidgetActionRegistry?> { null }

@Composable
internal fun isWidgetActionCapture(): Boolean = LocalWidgetActionRegistry.current != null

/**
 * Whether a widget capture keeps the card fonts a widget host can't load (the heading font,
 * [HaUberTheme.headingFont], and the LCD clock's [HaDigital7Font]): true when its caller draws them
 * from embedded bitmap fonts afterwards (a widget bitmap-font filter). Otherwise a widget capture
 * sets that text in the theme's own face.
 */
val LocalWidgetCardFonts = staticCompositionLocalOf { false }

/** Whether this capture is played by a host that can't load the card fonts, and keeps none. */
@Composable
internal fun widgetDropsCardFonts(): Boolean =
  isWidgetActionCapture() && !LocalWidgetCardFonts.current

/** Switch action encoding to numeric host actions for a launcher-widget capture. */
@Composable
fun ProvideWidgetActionRegistry(registry: WidgetActionRegistry, content: @Composable () -> Unit) {
  // The launcher's system renderer plays the capture: no press feedback, no loops on its clock,
  // and no ambient flag, which it never writes.
  CompositionLocalProvider(
    LocalWidgetActionRegistry provides registry,
    LocalRcInteractivePlayer provides false,
    LocalRcAmbientAware provides false,
    content = content,
  )
}

/**
 * A tap on a launcher widget outside any of its card's own controls: opens the app. Its own action,
 * so a host can tell it from the card's taps (it runs no Home Assistant action).
 */
val WidgetOpenApp: HaAction = HaAction.Navigate("terrazzo://open-app")

/**
 * Wrap an [HaAction] as a RemoteCompose [RemoteAction] ready to be plugged into
 * `Modifier.clickable(action)`. Returns null for [HaAction.None] so callers can treat "no action"
 * as "no interaction handler".
 */
@OptIn(ExperimentalStdlibApi::class)
@Suppress("RestrictedApi")
@RestrictTo(RestrictTo.Scope.LIBRARY)
fun HaAction.toNamedRemoteAction(): RemoteAction? {
  if (this is HaAction.None) return null
  val payload = json.encodeToString(HaAction.serializer(), this)
  return hostAction(HA_ACTION_NAME.rs, payload.rs)
}

/**
 * Encode an action for the current playback host.
 *
 * Normal in-app players keep using the named `ha` action. A launcher-widget capture uses a numeric
 * host action plus string metadata because the platform `RemoteViews` player only exposes numeric
 * actions to its PendingIntent bridge.
 */
@Composable
@OptIn(ExperimentalStdlibApi::class)
@Suppress("RestrictedApi")
@RestrictTo(RestrictTo.Scope.LIBRARY)
fun HaAction.toRemoteAction(): RemoteAction? {
  if (this is HaAction.None) return null
  val lock = haControlLock()?.takeIf { it.canUnlock && locksBehindControls() }
  val registry = LocalWidgetActionRegistry.current
  val payload = json.encodeToString(HaAction.serializer(), this)
  if (lock == null) {
    registry ?: return toNamedRemoteAction()
    return hostAction(registry.register(payload), registry.metadata(this, payload))
  }
  // Locked: the tap sends `None` (which no host runs) and shows the unlock strip; once the card is
  // unlocked it sends the action.
  val host =
    if (registry == null) {
      hostAction(HA_ACTION_NAME.rs, lock.select(payload.rs, NonePayload.rs))
    } else {
      hostAction(
        registry.register(payload).also(registry::markLocked),
        lock.select(
          registry.metadata(this, payload.rs),
          registry.metadata(HaAction.None, NonePayload.rs),
        ),
      )
    }
  return lock.touched?.let { combinedAction(host, it) } ?: host
}

/**
 * [toRemoteAction] for a control the card's live state can grey out (a closed door's close button):
 * while [enabled] is false the tap sends `None`, which no host runs. [enabled] follows the card's
 * bindings, so the control re-enables without a re-encode.
 *
 * A launcher widget's numeric action can't follow a binding (its platform may drop the metadata),
 * so a widget capture, which is re-made for each change, decides once from [enabledNow]. A launcher
 * *template* is captured from placeholder values, so it keeps the action and the card's
 * `designAction` drops it at tap time if the live state greys the control.
 */
@Composable
@Suppress("RestrictedApi")
fun HaAction.toRemoteAction(enabled: RemoteBoolean, enabledNow: Boolean): RemoteAction? {
  if (this is HaAction.None) return null
  val registry = LocalWidgetActionRegistry.current
  if (registry != null) {
    val template = LocalTemplateBindings.current != null
    return if (enabledNow || template) toRemoteAction() else null
  }
  val lock = haControlLock()?.takeIf { it.canUnlock && locksBehindControls() }
  val payload = json.encodeToString(HaAction.serializer(), this)
  val gate = if (lock == null) enabled else enabled.and(lock.isUnlocked)
  val host = hostAction(HA_ACTION_NAME.rs, gate.select(payload.rs, NonePayload.rs))
  return lock?.touched?.let { combinedAction(host, it) } ?: host
}

/** Whether a locked card holds this action back: the writes. An alarm panel has its own code. */
private fun HaAction.locksBehindControls(): Boolean =
  this is HaAction.Toggle || this is HaAction.CallService || this is HaAction.SetValue

private val NonePayload: String = json.encodeToString(HaAction.serializer(), HaAction.None)

/**
 * The action a slider sends on release, [template] with the position the finger left it at: [ticks]
 * is resolved by the player at release. For a launcher widget it is a numeric host action whose
 * static payload is the unchanged [template] (a release that moved nothing, which no host runs), so
 * a platform that drops the metadata can't send a value the user didn't pick.
 *
 * [define] writes the payload where it follows [ticks]: the slider calls it from its canvas.
 */
@Composable
internal fun sliderRemoteAction(
  template: HaAction.SetValue,
  ticks: RemoteString,
  payloadSlot: ReservedId,
): Pair<RemoteAction, RemoteDrawScope.() -> Unit> {
  val marker = Int.MIN_VALUE
  val encoded = json.encodeToString(HaAction.serializer(), template.copy(ticks = marker))
  val before = encoded.substringBefore(marker.toString())
  val after = encoded.substringAfter(marker.toString())
  val dynamic = before.rs + ticks + after
  val registry = LocalWidgetActionRegistry.current
  val payload = reservedString(payloadSlot)
  val action =
    if (registry == null) {
      hostAction(HA_ACTION_NAME.rs, payload)
    } else {
      val fallback = template.copy(ticks = template.from)
      hostAction(registry.register(json.encodeToString(HaAction.serializer(), fallback)), payload)
    }
  val value = registry?.metadata(template, dynamic) ?: dynamic
  return action to { defineString(payloadSlot, value) }
}

/**
 * Return a numeric host action only while capturing a launcher widget. [pin] is resolved by the
 * Remote Compose player when the final keypad digit is tapped, so the PendingIntent receives the
 * PIN accumulated inside the document rather than a capture-time value.
 */
@Composable
@Suppress("RestrictedApi")
internal fun widgetAlarmPinAction(entityId: String, pin: RemoteString): RemoteAction? {
  val registry = LocalWidgetActionRegistry.current ?: return null
  val placeholder = "__REMOTE_PIN__"
  // The actual PIN exists only in dynamic metadata. The empty static payload is a recognizable
  // placeholder that WidgetActionReceiver rejects rather than treating as a usable alarm code.
  val fallbackAction = HaAction.AlarmPin(entityId, "")
  val template =
    json.encodeToString(HaAction.serializer(), HaAction.AlarmPin(entityId, placeholder))
  val before = template.substringBefore(placeholder)
  val after = template.substringAfter(placeholder)
  val fallbackPayload = json.encodeToString(HaAction.serializer(), fallbackAction)
  val actionId = registry.register(fallbackPayload)
  val dynamicPayload = before.rs + pin + after
  return hostAction(
    actionId,
    registry.metadata(fallbackAction, dynamicPayload),
  )
}

/**
 * Collapses a semantic action button (`0 = GONE`) whenever the host reports that [actionName] is
 * unmapped, via the `USER:action_<actionName>_visible` `RemoteInt` variable (default `1 = VISIBLE`
 * for standalone previews and older hosts).
 */
fun RemoteModifier.semanticActionVisibility(
  actionName: String,
  initialVisible: Boolean = true,
): RemoteModifier = visibility(LiveValues.actionVisibility(actionName, initialVisible))
