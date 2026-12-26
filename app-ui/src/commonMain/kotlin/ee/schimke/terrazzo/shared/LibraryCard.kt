package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ee.schimke.composeai.rcplayer.runtime.RcHostActionValue
import ee.schimke.composeai.rcplayer.runtime.RcNamedValue
import ee.schimke.composeai.rcplayer.runtime.RcPlayerEvent
import ee.schimke.ha.client.DESIGN_ACCOUNT_PATH
import ee.schimke.ha.client.design.DesignRepository
import ee.schimke.ha.client.design.DesignServerConfig
import ee.schimke.ha.client.design.RefreshResult
import ee.schimke.ha.client.design.UsageSource
import ee.schimke.ha.client.isDesignAccountServer
import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.design.DesignEntry
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignQuery
import ee.schimke.ha.design.DeviceInfo
import ee.schimke.ha.design.GeneratedDesign
import ee.schimke.ha.design.HaSharedValues
import ee.schimke.ha.design.InMemoryDesignStore
import ee.schimke.ha.design.Sha256
import ee.schimke.ha.design.cardDevice
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.primitiveOrNull
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.CardSnapshotBindings
import ee.schimke.ha.rc.CardTemplatePlayback
import ee.schimke.ha.rc.SystemHaClock
import ee.schimke.ha.rc.cards.tileStateContentText
import ee.schimke.ha.rc.components.HA_ACTION_NAME
import ee.schimke.ha.rc.components.HA_ENTITY_ACTION_NAME
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.decodeHaAction
import ee.schimke.ha.rc.isRelativeTimeState
import io.ktor.client.HttpClient
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

/**
 * Values stay in the host. A card with a template shape is asked for by its exact [DesignKey]
 * ([exactDesignKey], computed here as the phone app does), and draws with its converter's own
 * bindings; any other sends only its card type and anonymous domain slots to `/api/cards/resolve`.
 */
@Composable
internal fun LibraryCard(
  card: CardConfig,
  snapshot: HaSnapshot,
  style: String,
  dark: Boolean,
  onToggle: ((String) -> Unit)? = null,
  onMoreInfo: ((String) -> Unit)? = null,
  onTemperatureChange: ((Double) -> Unit)? = null,
  /**
   * Runs a card action's JSON payload (an [HaAction], as [cardActionCall] reads it) the way the
   * host runs its other writes: what a design's entity action resolves to ([libraryEntityAction]).
   * Null runs none.
   */
  onAction: ((String) -> Unit)? = null,
  showFallbackNotice: Boolean = true,
  requireExactDesign: Boolean = false,
  designCache: DashboardLoadCache<LibraryDesignKey, ByteArray?>? = null,
  designId: String? = null,
  templateUrl: String? = null,
  semanticBindings: JsonObject? = null,
  semanticActions: JsonObject? = null,
  deviceId: String? = null,
  /** Hears, once the design lookup settles, whether the card drew from a design or [fallback]. */
  onSource: ((UsageSource) -> Unit)? = null,
  fallback: @Composable () -> Unit,
) {
  val scope = rememberCoroutineScope()
  val cache =
    designCache
      ?: remember(scope) {
        DashboardLoadCache(scope) { key: LibraryDesignKey -> loadLibraryDesign(key) }
      }
  val exact =
    remember(card, snapshot, style, dark, designId, templateUrl) {
      if (templateUrl != null) null
      else if (designId == null) exactDesignKey(card, snapshot, style, dark)
      else selectedDesignKey(card, snapshot, style, dark)
    }
  val hint = remember(card, snapshot, exact) { cacheShapeHint(exact, card, snapshot) }
  val designKey =
    remember(
      card,
      hint,
      style,
      dark,
      requireExactDesign,
      exact,
      designId,
      templateUrl,
      snapshot.devices,
    ) {
      LibraryDesignKey(
        anonymousTemplateCard(card),
        style,
        dark,
        requireExactDesign,
        exact,
        hint,
        designId,
        cardDevice(card, snapshot),
        templateUrl,
      )
    }
  // An exact or direct-URL design binds as the phone app plays it: by the recipe its own bytes
  // carry, when they carry one (a device pack's thermostat: its unit, range and labels), else its
  // converter, plus any explicit or device-discovered semantic bindings.
  val usesPlaybackBindings = exact != null || templateUrl != null
  // The library's own tile has one secondary line; a chosen design decides for itself what it
  // shows.
  val drawsLibraryDesign = designId == null && templateUrl == null
  fun bindings(template: ByteArray): Map<String, RcNamedValue> {
    val base =
      if (usesPlaybackBindings) exactTemplateBindings(card, snapshot, template)
      else templateBindings(card, snapshot)
    val extra =
      semanticDeviceBindings(
        card,
        snapshot,
        template,
        semanticBindings,
        deviceId,
        base,
        semanticActions,
      )
    val label = if (drawsLibraryDesign) stateContentBindings(card, snapshot) else emptyMap()
    return base + label + extra
  }
  var bytes by
    remember(card, designKey, cache) {
      mutableStateOf(cache.peek(designKey)?.takeIf { canBindWithCmp(it, bindings(it)) })
    }
  var settled by
    remember(designKey, cache) {
      mutableStateOf(drawsLibraryDesign && requireExactDesign && exact == null)
    }
  val hasRelativeTime =
    CardDesignSlots.slotEntries(card).orEmpty().any {
      isRelativeTimeState(snapshot.states[it.entityId])
    }
  // Same 20-second contract as the mobile host. Only relative-time cards run this timer.
  val tick by
    produceState(0L, hasRelativeTime) {
      if (hasRelativeTime)
        while (true) {
          delay(20_000)
          value++
        }
    }
  // The playing design, read once per document: its recipe binds it, and its entity actions resolve
  // against the card's own slots.
  val design = remember(card, snapshot) { CardDesignTemplates.designCard(card, snapshot) }
  val playback = remember(design, bytes) { bytes?.let { CardDesignTemplates.playback(design, it) } }
  // Computed in the same composition that first shows [bytes], so the player's first frame already
  // has the current values (docs/architecture/live-card-updates.md).
  val values =
    remember(
      card,
      snapshot,
      tick,
      usesPlaybackBindings,
      playback,
      bytes,
      semanticBindings,
      semanticActions,
      deviceId,
      drawsLibraryDesign,
    ) {
      val base =
        if (usesPlaybackBindings && playback != null) playback.namedBindings(snapshot)
        else if (usesPlaybackBindings) exactTemplateBindings(card, snapshot, bytes ?: ByteArray(0))
        else templateBindings(card, snapshot)
      val extra =
        semanticDeviceBindings(
          card,
          snapshot,
          bytes,
          semanticBindings,
          deviceId,
          base,
          semanticActions,
        )
      val label = if (drawsLibraryDesign) stateContentBindings(card, snapshot) else emptyMap()
      base + label + extra
    }
  LaunchedEffect(designKey, cache) {
    try {
      // No key means no design draws this card, so there is nothing to ask the server for.
      val loaded =
        if (drawsLibraryDesign && requireExactDesign && exact == null) null
        else cache.get(designKey)
      if (loaded != null && canBindWithCmp(loaded, bindings(loaded))) bytes = loaded
    } catch (e: CancellationException) {
      throw e
    } catch (_: Throwable) {
      // Network failure follows the same explicit fallback as a missing/incompatible design.
    }
    settled = true
    onSource?.invoke(if (bytes != null) UsageSource.Remote else UsageSource.Converter)
  }
  val current = bytes
  val missReasons by LibraryDesignMisses.reasons.collectAsState()
  Column {
    if (current == null) {
      val notice: @Composable () -> Unit = {
        if (settled && showFallbackNotice)
          Text(
            designId?.let { missReasons[it] }?.let { "Design unavailable · $it" }
              ?: "Design unavailable · showing built-in card",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
      }
      Column {
        // As the Android app: a card no design draws is drawn by its converter. Only a design the
        // card names is worth a notice then.
        if (settled)
          ConvertedCard(
            card,
            snapshot,
            style,
            dark,
            onMoreInfo,
            onAction,
            onToggle = onToggle,
            onUnavailable = { if (drawsLibraryDesign) notice() },
            controls = {
              // As beneath a design: what the drawn card has no part for.
              CardHostControls(card, snapshot, onAction, designed = true)
              if (!requireExactDesign) EntitySwitches(card, snapshot, onMoreInfo, onToggle)
            },
          ) {
            DashboardCardTheme(style, dark) { key(tick) { fallback() } }
          }
        else DashboardCardTheme(style, dark) { key(tick) { fallback() } }
        if (!drawsLibraryDesign) notice()
      }
    } else {
      Column(
        Modifier.entityDetails(
          CardDesignSlots.slotEntries(card).orEmpty().map { it.entityId }.distinct().singleOrNull(),
          onMoreInfo,
        ),
      ) {
        // Theme swaps and responsive resizes should not animate text through clipped widths.
        RemoteComposeCard(current, Modifier.fillMaxWidth(), values, animateLayoutChanges = false) {
          event ->
          if (event is RcPlayerEvent.HostNamedAction && event.name == HA_ACTION_NAME) {
            val payload = (event.value as? RcHostActionValue.TextValue)?.value
            // A thermostat's steppers, a humidifier's, a media player's transport: the template's
            // tap only picks which of the card's own calls runs, rebuilt for the live entity.
            val control =
              if (onAction != null && playback != null)
                libraryControlTap(card, playback, payload, snapshot)
              else null
            if (control != null) {
              when (control) {
                HaAction.None -> Unit
                is HaAction.MoreInfo -> onMoreInfo?.invoke(control.entityId)
                else -> onAction?.invoke(cardActionPayload(control))
              }
              return@RemoteComposeCard
            }
            val toggle = demoToggleEntity(card, payload)
            if (toggle != null) onToggle?.invoke(toggle)
            else demoMoreInfoEntity(card, payload)?.let { onMoreInfo?.invoke(it) }
            demoThermostatTarget(card, snapshot, payload)?.let { onTemperatureChange?.invoke(it) }
          } else if (
            event is RcPlayerEvent.HostNamedAction && event.name == HA_ENTITY_ACTION_NAME
          ) {
            // A named action on the card's own entity (a garage door's Close). Behind the
            // document's control lock, which sends an empty payload while locked: that runs none.
            val payload = (event.value as? RcHostActionValue.TextValue)?.value
            playback
              ?.let { libraryEntityAction(it, payload, snapshot) }
              ?.let { onAction?.invoke(cardActionPayload(it)) }
          } else if (event is RcPlayerEvent.HostNamedAction) {
            val payload = (event.value as? RcHostActionValue.TextValue)?.value
            resolveSemanticAction(
                card,
                event.name,
                payload,
                snapshot,
                semanticActions,
                semanticBindings,
                deviceId,
              )
              ?.let { resolved ->
                when (val action = resolved.action) {
                  is HaAction.MoreInfo -> onMoreInfo?.invoke(action.entityId)
                  else -> onAction?.invoke(semanticActionPayload(resolved))
                }
              }
          }
        }
        // What the design has no part for: a thermostat's HVAC modes, a media player's volume.
        CardHostControls(card, snapshot, onAction, designed = true)
        // An exact design has the card's own taps. A generic template may have none.
        if (drawsLibraryDesign && !requireExactDesign)
          EntitySwitches(card, snapshot, onMoreInfo, onToggle)
      }
    }
    if (
      card.type == "thermostat" &&
        card.raw["entity"]?.primitiveOrNull?.contentOrNull == "climate.demo_thermostat"
    ) {
      val attrs = snapshot.states["climate.demo_thermostat"]?.attributes
      val target = (attrs?.get("temperature") as? JsonPrimitive)?.doubleOrNull
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
          onClick = { target?.let { onTemperatureChange?.invoke((it - 0.5).coerceAtLeast(16.0)) } },
          enabled = onTemperatureChange != null && target != null && target > 16.0,
        ) {
          Text("Cooler")
        }
        Text(target?.let { "$it °C target" } ?: "No target")
        Button(
          onClick = { target?.let { onTemperatureChange?.invoke((it + 0.5).coerceAtMost(28.0)) } },
          enabled = onTemperatureChange != null && target != null && target < 28.0,
        ) {
          Text("Warmer")
        }
      }
    }
  }
}

/**
 * The card-local action a design's `ha` tap [payload] runs on a [CONTROL_CARD_TYPES] card, as the
 * phone plays it (`CardTemplatePlayback.resolveTap`): a stepper or transport button the template
 * draws is matched against its own placeholder actions and rebuilt for the live entity, so a
 * template never picks the service data, then held to the entity's limits and features
 * ([guardControlCall]): [NO_CONTROL] when that refuses it. Null for another card type, a payload
 * that isn't an action, or one that resolves to nothing.
 */
internal fun libraryControlTap(
  card: CardConfig,
  playback: CardTemplatePlayback,
  payload: String?,
  snapshot: HaSnapshot,
): HaAction? {
  if (card.type !in CONTROL_CARD_TYPES) return null
  val tapped = decodeHaAction(payload) ?: return null
  val resolved = playback.resolveTap(tapped, snapshot).takeUnless { it == HaAction.None }
  // The design's steppers and transport don't know the entity's limits or features: a tap past
  // them, or on a call the player lacks, runs nothing, as the built-in card disables it.
  return resolved?.let { guardControlCall(it, snapshot) } ?: resolved?.let { NO_CONTROL }
}

/** A design control tap that resolved and was refused: handled, so nothing else runs for it. */
internal val NO_CONTROL: HaAction = HaAction.None

/** Remote bytes may select a local entity slot, never an arbitrary service or entity. */
internal fun demoToggleEntity(card: CardConfig, payload: String?): String? {
  if (payload == null) return null
  val action =
    runCatching { Json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return null
  val kind = (action["type"] as? JsonPrimitive)?.contentOrNull?.substringAfterLast('.')
  val configured =
    ((card.raw["tap_action"] as? JsonObject)?.get("action") as? JsonPrimitive)?.contentOrNull
  // A library's generic body action must honor this dashboard's host-owned toggle configuration.
  if (configured != null && configured != "toggle") return null
  if (kind != "Toggle" && !(kind == "MoreInfo" && configured == "toggle")) return null
  val slot = (action["entityId"] as? JsonPrimitive)?.contentOrNull ?: return null
  return CardDesignSlots.slotEntries(card)
    .orEmpty()
    .mapIndexedNotNull { index, entry ->
      val domain = CardDesignSlots.domainOf(entry.entityId)
      entry.entityId.takeIf {
        domain in setOf("light", "switch") && slot == CardDesignSlots.slotId(domain, index)
      }
    }
    .firstOrNull()
}

internal fun anonymousTemplateCard(card: CardConfig): JsonObject {
  val slots =
    CardDesignSlots.slotEntries(card).orEmpty().mapIndexed { index, entry ->
      CardDesignSlots.slotId(CardDesignSlots.domainOf(entry.entityId), index)
    }
  return buildJsonObject {
    put("type", card.type)
    if (card.raw["entity"] != null && slots.isNotEmpty()) put("entity", slots.first())
    else if (slots.isNotEmpty()) put("entities", JsonArray(slots.map(::JsonPrimitive)))
  }
}

/**
 * The observable shape discriminators of a single-slot card: `device_class`, `unit` and `icon` from
 * the slot entity's attributes (the ones a tile/entity converter keys its design on), plus the
 * card's own `icon`. It carries the card's *shape*, never an entity id, name or state value — the
 * same privacy contract as [anonymousTemplateCard] — so the anonymous `/api/cards/resolve` fallback
 * (used only when there is no exact key) can resolve the one design the card's shape names instead
 * of the first of the shapes its slots fit. Empty for a card without exactly one slot (multi-slot
 * shapes key on prefixed properties the server's match skips).
 */
internal fun shapeHint(card: CardConfig, snapshot: HaSnapshot): JsonObject {
  val entry = CardDesignSlots.slotEntries(card).orEmpty().singleOrNull() ?: return EMPTY_SHAPE_HINT
  val state = snapshot.states[entry.entityId] ?: return EMPTY_SHAPE_HINT
  val domain = CardDesignSlots.domainOf(entry.entityId)
  fun attr(name: String) =
    state.attributes[name]?.primitiveOrNull?.contentOrNull?.takeIf { it.isNotBlank() }
  return buildJsonObject {
    // device_class only changes a sensor's / binary_sensor's icon and colour; other domains ignore
    // it, so the converter leaves it out of their shape (see EntityDesign.DEVICE_CLASS_DOMAINS).
    if (domain == "sensor" || domain == "binary_sensor")
      attr("device_class")?.let { put("device_class", it) }
    attr("unit_of_measurement")?.let { put("unit", it) }
    attr("icon")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let { put("icon", it) }
    (card.raw["icon"] as? JsonPrimitive)
      ?.contentOrNull
      ?.trim()
      ?.takeIf { it.isNotEmpty() }
      ?.let { put("card_icon", it) }
  }
}

private val EMPTY_SHAPE_HINT = JsonObject(emptyMap())

/**
 * The hint to fold into the design cache key: the card's observable [shapeHint] only on the
 * anonymous fallback (no [exact] key). With an exact key the server is asked by key, so the hint is
 * unused and must stay out of the key — otherwise two cards that share one exact key but read
 * different observable attributes would land in separate cache entries and resolve the same design
 * twice.
 */
internal fun cacheShapeHint(exact: DesignKey?, card: CardConfig, snapshot: HaSnapshot): JsonObject =
  if (exact == null) shapeHint(card, snapshot) else EMPTY_SHAPE_HINT

internal fun templateBindings(card: CardConfig, snapshot: HaSnapshot): Map<String, RcNamedValue> =
  (HaSharedValues.bindings(snapshot) + CardDesignSlots.slotBindings(card, snapshot))
    .toNamedValues() + instrumentTemplateBindings(card, snapshot)

/**
 * [card]'s exact design key, as the phone app computes it (`CardDesignTemplates.keyFor`): its
 * converter's generation properties for [snapshot], never values. Null when the card has no
 * template shape. [style] is the card style's id; a classic card draws in the first app palette, as
 * `/api/cards/resolve` assumes for a request without one.
 *
 * A tile whose only extra config is what this host plays itself ([HOST_PLAYED_TILE_KEYS]) is asked
 * for as the plain tile: the phone's converter bakes those, and the plain design saves drawing it
 * here ([ConvertedCard]).
 */
internal fun exactDesignKey(
  card: CardConfig,
  snapshot: HaSnapshot,
  style: String,
  dark: Boolean,
): DesignKey? = runCatching {
  fun keyOf(card: CardConfig) =
    CardDesignTemplates.keyFor(
      card,
      snapshot,
      ThemeStyle.entries.first(),
      dark,
      cardStyle = HaUberTheme.byId(style),
    )
  keyOf(card) ?: plainTile(card)?.let(::keyOf)
}
  .getOrNull()

/**
 * Tile config that changes no part of its design: this host runs the taps from the card's own
 * config, and pushes the `state_content` line as the tile's state ([stateContentBindings]).
 */
private val HOST_PLAYED_TILE_KEYS =
  setOf(
    "state_content",
    "tap_action",
    "hold_action",
    "double_tap_action",
    "icon_tap_action",
    "icon_hold_action",
    "icon_double_tap_action",
  )

/**
 * [card] without its [HOST_PLAYED_TILE_KEYS], or null when it isn't a tile that has any. A cover's
 * design writes its position after the state itself, so a cover keeps its own `state_content`.
 */
private fun plainTile(card: CardConfig): CardConfig? {
  if (card.type != CardTypes.TILE || card.raw.keys.none { it in HOST_PLAYED_TILE_KEYS }) return null
  if ("state_content" in card.raw && !bindsStateContent(card)) return null
  return card.copy(raw = JsonObject(card.raw.filterKeys { it !in HOST_PLAYED_TILE_KEYS }))
}

private fun bindsStateContent(card: CardConfig): Boolean =
  card.type == CardTypes.TILE &&
    "state_content" in card.raw &&
    CardDesignSlots.slotEntries(card)?.singleOrNull()?.let {
      CardDesignSlots.domainOf(it.entityId) != "cover"
    } == true

/**
 * A tile's `state_content` line ("41 min ago · Person"), under the state its design draws, so it
 * follows the entity and the clock with no new design. Empty for any other card.
 */
internal fun stateContentBindings(
  card: CardConfig,
  snapshot: HaSnapshot,
): Map<String, RcNamedValue> {
  if (!bindsStateContent(card)) return emptyMap()
  val text = tileStateContentText(card, snapshot) ?: return emptyMap()
  val slot = CardDesignSlots.slotMap(card).values.single()
  return mapOf("$slot.state" to RcNamedValue.Text(text))
}

/** Key for a design explicitly chosen for this card, including single-entity custom cards. */
internal fun selectedDesignKey(
  card: CardConfig,
  snapshot: HaSnapshot,
  style: String,
  dark: Boolean,
): DesignKey? = runCatching {
  CardDesignTemplates.selectedDesignKeyFor(
    card,
    snapshot,
    ThemeStyle.entries.first(),
    dark,
    cardStyle = HaUberTheme.byId(style),
  )
}
  .getOrNull()

/**
 * The values an exact design [bytes] binds, as the phone app plays it: by the binding recipe the
 * document carries (a device pack's design, which reads attributes its card type's converter
 * doesn't push), else its converter's own.
 */
internal fun exactTemplateBindings(
  card: CardConfig,
  snapshot: HaSnapshot,
  bytes: ByteArray,
): Map<String, RcNamedValue> = exactTemplatePlayback(card, snapshot, bytes).namedBindings(snapshot)

/**
 * A switch beneath a drawn card for each light and switch on it, which assistive tech can reach.
 */
@Composable
private fun EntitySwitches(
  card: CardConfig,
  snapshot: HaSnapshot,
  onMoreInfo: ((String) -> Unit)?,
  onToggle: ((String) -> Unit)?,
) {
  CardDesignSlots.slotEntries(card)
    .orEmpty()
    .map { it.entityId }
    .distinct()
    .filter { it.substringBefore('.') in setOf("light", "switch") }
    .forEach { id ->
      val entity = snapshot.states[id]
      val label = entity?.attributes?.get("friendly_name")?.primitiveOrNull?.contentOrNull ?: id
      ListItem(
        modifier = Modifier.entityDetails(id, onMoreInfo),
        headlineContent = { Text(label) },
        trailingContent = {
          Switch(
            modifier = Modifier.semantics { contentDescription = label },
            checked = entity?.state == "on",
            enabled = onToggle != null && entity?.state in setOf("on", "off"),
            onCheckedChange = { onToggle?.invoke(id) },
          )
        },
      )
    }
}

/** [bytes] played for [card], as the phone app plays them (`CardDesignTemplates.playback`). */
internal fun exactTemplatePlayback(
  card: CardConfig,
  snapshot: HaSnapshot,
  bytes: ByteArray,
): CardTemplatePlayback =
  CardDesignTemplates.playback(CardDesignTemplates.designCard(card, snapshot), bytes)

private fun CardTemplatePlayback.namedBindings(snapshot: HaSnapshot): Map<String, RcNamedValue> =
  bindings(snapshot, SystemHaClock).toNamedValues()

/**
 * The service call a design's **entity action** ([HA_ENTITY_ACTION_NAME], [payload]) runs, as the
 * phone app resolves it (`CardTemplatePlayback.resolveEntityAction`): only an action the slot
 * entity's domain lists, on the card's own entity. Null for anything else, an empty (locked)
 * payload included.
 */
internal fun libraryEntityAction(
  playback: CardTemplatePlayback,
  payload: String?,
  snapshot: HaSnapshot,
): HaAction.CallService? = playback.resolveEntityAction(payload, snapshot) as? HaAction.CallService

/** [call] as the card action payload the host's dispatch runs ([cardActionCall]). */
internal fun cardActionPayload(call: HaAction): String =
  Json.encodeToString(HaAction.serializer(), call)

internal fun CardSnapshotBindings.toNamedValues(): Map<String, RcNamedValue> = buildMap {
  strings.forEach { (k, v) -> put(k, RcNamedValue.Text(v)) }
  booleans.forEach { (k, v) -> put(k, RcNamedValue.Integer(if (v) 1 else 0)) }
  ints.forEach { (k, v) -> put(k, RcNamedValue.Integer(v)) }
  floats.forEach { (k, v) -> put(k, RcNamedValue.FloatValue(v)) }
}

internal fun demoMoreInfoEntity(card: CardConfig, payload: String?): String? {
  val action =
    payload?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
      ?: return null
  val kind = (action["type"] as? JsonPrimitive)?.contentOrNull?.substringAfterLast('.')
  val configured =
    ((card.raw["tap_action"] as? JsonObject)?.get("action") as? JsonPrimitive)?.contentOrNull
  if (
    !((kind == "MoreInfo" && configured in setOf(null, "more-info", "toggle")) ||
      (kind == "Toggle" && configured == "more-info"))
  )
    return null
  val slot = (action["entityId"] as? JsonPrimitive)?.contentOrNull ?: return null
  return CardDesignSlots.slotEntries(card)
    .orEmpty()
    .mapIndexedNotNull { index, entry ->
      entry.entityId.takeIf { slot == CardDesignSlots.slotId(CardDesignSlots.domainOf(it), index) }
    }
    .firstOrNull()
}

/** Match the default thermostat template's ±0.5° actions, then rebuild from live HA state. */
internal fun demoThermostatTarget(
  card: CardConfig,
  snapshot: HaSnapshot,
  payload: String?,
): Double? {
  if (
    card.type != "thermostat" ||
      card.raw["entity"]?.primitiveOrNull?.contentOrNull != "climate.demo_thermostat"
  )
    return null
  val action =
    payload?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
      ?: return null
  fun text(key: String) = (action[key] as? JsonPrimitive)?.contentOrNull
  if (
    text("type")?.substringAfterLast('.') != "CallService" ||
      text("domain") != "climate" ||
      text("service") != "set_temperature" ||
      text("entityId") != "climate.s0"
  )
    return null
  val data = action["serviceData"] as? JsonObject ?: return null
  if (data.keys != setOf("temperature")) return null
  // DialCard's placeholder is 20°C. These literals identify direction, never the requested
  // setpoint.
  val delta =
    when ((data["temperature"] as? JsonPrimitive)?.doubleOrNull) {
      20.5 -> 0.5
      19.5 -> -0.5
      else -> return null
    }
  val current =
    (snapshot.states["climate.demo_thermostat"]?.attributes?.get("temperature") as? JsonPrimitive)
      ?.doubleOrNull
      ?.takeIf { it.isFinite() && it in 16.0..28.0 } ?: return null
  return (current + delta).coerceIn(16.0, 28.0).takeUnless { it == current }
}

/**
 * Only an exact structural match is playable. Domain-only guesses can bake a thermometer for any
 * sensor, and can bake the wrong availability layout or theme. Never send private state.
 */
internal data class LibraryDesignKey(
  val card: JsonObject,
  val style: String,
  val dark: Boolean,
  val requireExact: Boolean = false,
  /** The card's exact key ([exactDesignKey]): asked for by key when set, so always exact. */
  val exact: DesignKey? = null,
  /** [shapeHint] for the card: the observable shape discriminators, empty when none apply. */
  val shapeHint: JsonObject = EMPTY_SHAPE_HINT,
  val designId: String? = null,
  val device: DeviceInfo? = null,
  val templateUrl: String? = null,
)

/**
 * Load only the selected private design, from the signed-in home, and verify its manifest and
 * blobs.
 */
internal suspend fun loadSelectedDesign(
  key: LibraryDesignKey,
  home: String,
  token: suspend () -> String,
  client: HttpClient? = null,
): ByteArray? {
  val id = key.designId ?: return null
  val exact = key.exact ?: return null
  val http = client ?: HttpClient { followRedirects = false }
  try {
    val repository =
      DesignRepository(
        DesignServerConfig(
          baseUrl = home.trimEnd('/') + "/api/terrazzo/designs/designs/v1",
          allowUnsigned = true,
          choice = listOf(DesignQuery(designId = id)),
          token = token,
        ),
        InMemoryDesignStore(),
        http,
        clock = { Clock.System.now().toEpochMilliseconds() },
      )
    repository.refresh(force = true)
    return repository.byDesign(id, exact, key.device)
  } finally {
    http.close()
  }
}

/** Whether [designId] names a design published to a person's design server account (`user:`). */
internal fun isUserDesignId(designId: String?): Boolean =
  designId?.startsWith(DesignEntry.userDesignId("")) == true

/**
 * The Home Assistant a client is signed in to, for the private designs of the card design account
 * linked to it (`custom_components/terrazzo/design_account.py`): its [baseUrl] and its access
 * [token]. The phone links its design sign-in there, so the web panel and the desktop app need
 * none.
 */
internal class HomeAccountDesigns(val baseUrl: String, val token: suspend () -> String) {
  val apiBase: String
    get() = baseUrl.trimEnd('/') + DESIGN_ACCOUNT_PATH
}

/**
 * A dashboard card's `user:` design, from the person's account on the card design [server], fetched
 * as the phone's skin install fetches it (`Skins.install`): the manifest with their design [token],
 * which adds the designs they published privately, then the blob it names, checked against its
 * hash. Without a design token of the client's own, and with ha.coo.ee as [server], a design the
 * anonymous manifest doesn't list (shared ones are) comes through [home]: the Home Assistant the
 * client is signed in to fetches the design account linked to it ([loadHomeAccountDesign]). Only
 * the design id and the card's [LibraryDesignKey.exact] key are matched, on the device: no card
 * config or state is sent. Null, with the reason recorded in [LibraryDesignMisses], when the design
 * can't be drawn: signed out, not shared with this account, no design for the card's shape, or the
 * server unreachable.
 */
internal suspend fun loadUserDesign(
  key: LibraryDesignKey,
  server: String,
  token: (suspend () -> String)?,
  client: HttpClient? = null,
  home: HomeAccountDesigns? = null,
): ByteArray? {
  val id = key.designId ?: return null
  val exact =
    key.exact
      ?: run {
        LibraryDesignMisses.unavailable(id, "this card has no design shape for $id to draw")
        return null
      }
  val bearer = token?.let { runCatching { it() }.getOrNull() }.orEmpty()
  val http = client ?: HttpClient { followRedirects = false }
  try {
    // The design server first, as before: with the client's own token, or anonymously, which
    // still draws every design its author shared.
    val store = InMemoryDesignStore()
    val repository =
      DesignRepository(
        DesignServerConfig(
          baseUrl = cardDesignApiBase(server),
          allowUnsigned = true,
          choice = listOf(DesignQuery(designId = id)),
          token = { bearer },
        ),
        store,
        http,
        clock = { Clock.System.now().toEpochMilliseconds() },
      )
    val refreshed = repository.refresh(force = true)
    val listed = store.readManifest()?.manifest?.designs.orEmpty().any { it.designId == id }
    val bytes = if (listed) repository.byDesign(id, exact, key.device) else null
    if (bytes != null) {
      LibraryDesignMisses.available(id)
      return bytes
    }
    // Signed out on ha.coo.ee: a private design may be the account's linked to this Home
    // Assistant, which fetches it for the client.
    if (bearer.isBlank() && home != null && isDesignAccountServer(server))
      return loadHomeAccountDesign(key, id, exact, home, http)
    userDesignMiss(id, signedIn = bearer.isNotBlank(), refreshed, listed, found = false)?.let {
      LibraryDesignMisses.unavailable(id, it)
    }
    return null
  } finally {
    http.close()
  }
}

/**
 * [loadUserDesign] through [home]: the linked account's manifest and blobs from
 * `/api/terrazzo/account-designs`, with the client's Home Assistant token, over [http] (which the
 * caller closes). When the manifest can't be read, the integration's `status` says why
 * ([HomeAccountState]); then it records that reason and throws [HomeAccountUnavailable].
 */
internal suspend fun loadHomeAccountDesign(
  key: LibraryDesignKey,
  id: String,
  exact: DesignKey,
  home: HomeAccountDesigns,
  http: HttpClient,
): ByteArray? {
  val store = InMemoryDesignStore()
  val repository =
    DesignRepository(
      DesignServerConfig(
        baseUrl = home.apiBase,
        allowUnsigned = true,
        choice = listOf(DesignQuery(designId = id)),
        token = home.token,
      ),
      store,
      http,
      clock = { Clock.System.now().toEpochMilliseconds() },
    )
  val refreshed = repository.refresh(force = true)
  val listed = store.readManifest()?.manifest?.designs.orEmpty().any { it.designId == id }
  val bytes = if (listed) repository.byDesign(id, exact, key.device) else null
  val state =
    if (refreshed == RefreshResult.Failed || refreshed == RefreshResult.Rejected)
      homeAccountState(http, home)
    else HomeAccountState.Linked
  val miss = homeAccountMiss(id, state, listed, found = bytes != null)
  miss?.let { LibraryDesignMisses.unavailable(id, it) } ?: LibraryDesignMisses.available(id)
  // Not linked yet, refused, an old integration or no answer: thrown rather than answered, so
  // the dashboard's load cache doesn't keep the miss, and the card asks again when it next
  // loads (once the phone has linked, say). A design the account doesn't have stays a null.
  if (state != HomeAccountState.Linked) throw HomeAccountUnavailable(miss.orEmpty())
  return bytes
}

/** [loadHomeAccountDesign] couldn't ask the linked account: [message] says why. */
internal class HomeAccountUnavailable(message: String) : Exception(message)

/** What the Home Assistant integration says about its linked design account. */
internal enum class HomeAccountState {
  /** Linked and working: a miss is the design's own. */
  Linked,
  /** No account linked yet. */
  NotLinked,
  /** Linked, but the design server refused the token. */
  Rejected,
  /** An integration older than the link (no such API). */
  Unsupported,
  /** Home Assistant or the design server couldn't be reached. */
  Unreachable,
}

/** Asks `<home>/api/terrazzo/account-designs/status` why the manifest couldn't be read. */
internal suspend fun homeAccountState(
  http: HttpClient,
  home: HomeAccountDesigns,
): HomeAccountState =
  try {
    val bearer = runCatching { home.token() }.getOrNull().orEmpty()
    val response =
      http.get("${home.apiBase}/status") {
        if (bearer.isNotBlank()) header(HttpHeaders.Authorization, "Bearer $bearer")
      }
    when {
      response.status == HttpStatusCode.NotFound -> HomeAccountState.Unsupported
      !response.status.isSuccess() -> HomeAccountState.Unreachable
      else -> {
        val body = Json.parseToJsonElement(response.bodyAsText()).jsonObject
        fun flag(name: String) = (body[name] as? JsonPrimitive)?.booleanOrNull == true
        when {
          !flag("linked") -> HomeAccountState.NotLinked
          flag("rejected") -> HomeAccountState.Rejected
          // Linked and accepted, yet the manifest failed: the design server didn't answer.
          else -> HomeAccountState.Unreachable
        }
      }
    }
  } catch (e: CancellationException) {
    throw e
  } catch (_: Exception) {
    HomeAccountState.Unreachable
  }

/**
 * Why `user:` design [id] can't be drawn through Home Assistant, in words for the fallback's
 * notice, or null when it was [found].
 */
internal fun homeAccountMiss(
  id: String,
  state: HomeAccountState,
  listed: Boolean,
  found: Boolean,
): String? =
  when {
    found -> null
    state == HomeAccountState.NotLinked ->
      "$id is private: sign in to card designs in the Terrazzo app on your phone to link this " +
        "Home Assistant"
    state == HomeAccountState.Rejected ->
      "$id is private: the design server refused this Home Assistant's link; sign in to card " +
        "designs in the Terrazzo app on your phone again"
    state == HomeAccountState.Unsupported ->
      "$id is private: update the Terrazzo integration in Home Assistant so it can fetch " +
        "private designs"
    state == HomeAccountState.Unreachable -> "couldn't reach the card design server for $id"
    !listed ->
      "$id isn't published to or shared with the design account linked to this Home Assistant"
    else -> "$id has no design for this card's shape"
  }

/**
 * Why `user:` design [id] can't be drawn, in words for the fallback's notice, or null when it was
 * [found]. [listed] says whether the manifest the person's token fetched names it at all.
 */
internal fun userDesignMiss(
  id: String,
  signedIn: Boolean,
  refreshed: RefreshResult,
  listed: Boolean,
  found: Boolean,
): String? =
  when {
    found -> null
    refreshed == RefreshResult.Failed || refreshed == RefreshResult.Rejected ->
      "couldn't reach the card design server for $id"
    !listed && !signedIn -> "$id is private: sign in to the card design server to draw it"
    !listed -> "$id isn't published to or shared with this design server account"
    else -> "$id has no design for this card's shape"
  }

internal fun exactLibraryDesign(response: JsonObject): Boolean =
  (response["exact"] as? JsonPrimitive)?.booleanOrNull == true

internal const val DEFAULT_CARD_DESIGN_SERVER = "https://ha.coo.ee"

/** The configured "Card design server" origin; blank falls back to the hosted library. */
internal fun cardDesignServerBase(server: String): String =
  server.trim().trimEnd('/').ifEmpty { DEFAULT_CARD_DESIGN_SERVER }

internal fun cardDesignResolveUrl(server: String): String =
  "${cardDesignServerBase(server)}/api/cards/resolve"

/** The design server's published-designs API: manifest, blobs and the usage endpoint. */
internal fun cardDesignApiBase(server: String): String =
  "${cardDesignServerBase(server)}/designs/v1"

/**
 * A design blob's URL. [client] is the app's fixed release tag (`UsageUserAgent.header`), sent as a
 * query parameter because a browser page can't set its own User-Agent; the server counts the fetch
 * under it (phase 1 of docs/followups/template-usage-tracking.md).
 */
internal fun cardDesignBlobUrl(server: String, sha: String, client: String? = null): String =
  "${cardDesignApiBase(server)}/blobs/$sha.rc" +
    (client?.let { "?client=" + it.encodeURLParameter() } ?: "")

/** The design server's design-by-key endpoint (`DesignGenerator`). */
internal fun cardDesignGenerateUrl(server: String): String = "${cardDesignApiBase(server)}/generate"

private val designJson = Json { ignoreUnknownKeys = true }

internal fun resolveDirectTemplateUrl(templateUrl: String, homeBaseUrl: String?): String? {
  val trimmed = templateUrl.trim()
  if (trimmed.isEmpty()) return null
  val resolved =
    if (trimmed.startsWith("/") && !trimmed.startsWith("//")) {
      val base = homeBaseUrl?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: return null
      base + trimmed
    } else trimmed
  val parsed = runCatching { Url(resolved) }.getOrNull() ?: return null
  if (parsed.protocol != URLProtocol.HTTP && parsed.protocol != URLProtocol.HTTPS) return null
  if (parsed.user != null || parsed.password != null) return null
  return resolved
}

internal suspend fun loadLibraryDesign(
  key: LibraryDesignKey,
  server: String = DEFAULT_CARD_DESIGN_SERVER,
  client: String? = null,
  homeBaseUrl: String? = null,
): ByteArray? {
  key.templateUrl?.let { rawUrl ->
    val resolvedUrl = resolveDirectTemplateUrl(rawUrl, homeBaseUrl) ?: return null
    val http = HttpClient()
    return try {
      val response = http.get(resolvedUrl)
      if (!response.status.isSuccess()) null else response.bodyAsBytes()
    } finally {
      http.close()
    }
  }
  // The public resolve answers a private design with the card's ordinary one, which would then be
  // drawn as if it were the design asked for.
  key.designId?.takeIf(::isUserDesignId)?.let {
    LibraryDesignMisses.unavailable(it, "$it is private and can't be drawn here")
    return null
  }
  if (key.designId == null) {
    key.exact?.let {
      return loadDesignByKey(key, it, server, client)
    }
  }
  val http = HttpClient()
  try {
    val response =
      http.post(cardDesignResolveUrl(server)) {
        contentType(ContentType.Text.Plain)
        setBody(
          buildJsonObject {
            put("card", key.card)
            put("cardStyle", key.style)
            put("dark", key.dark)
            if (key.shapeHint.isNotEmpty()) put("shapeHint", key.shapeHint)
            key.designId?.let { put("designId", it) }
          }
            .toString(),
        )
      }
    if (response.status == HttpStatusCode.NotFound) {
      LibraryDesignMisses.record(key, null)
      return null
    }
    check(response.status.isSuccess())
    val resolved = Json.parseToJsonElement(response.bodyAsText()).jsonObject
    if (key.requireExact && !exactLibraryDesign(resolved)) {
      LibraryDesignMisses.record(key, resolved)
      return null
    }
    val sha = resolved["sha256"]!!.jsonPrimitive.content
    check(Regex("[0-9a-f]{64}").matches(sha))
    val blob = http.get(cardDesignBlobUrl(server, sha, client))
    check(blob.status.isSuccess())
    return blob.bodyAsBytes().also { check(Sha256.hex(it) == sha) }
  } finally {
    http.close()
  }
}

/**
 * [exact]'s design: the server's library design for the key, or one it captures now. Only the key
 * is sent: generation properties, never a card's config or states. Null (the built-in card) when
 * the server has no design for it.
 */
private suspend fun loadDesignByKey(
  key: LibraryDesignKey,
  exact: DesignKey,
  server: String,
  client: String?,
): ByteArray? {
  val http = HttpClient()
  try {
    val response =
      http.post(cardDesignGenerateUrl(server)) {
        // A simple request, as for resolve: no CORS preflight.
        contentType(ContentType.Text.Plain)
        setBody(designJson.encodeToString(DesignKey.serializer(), exact))
      }
    if (response.status == HttpStatusCode.NotFound) {
      LibraryDesignMisses.record(key, null)
      return null
    }
    check(response.status.isSuccess())
    val design = designJson.decodeFromString(GeneratedDesign.serializer(), response.bodyAsText())
    check(design.key == exact && Regex("[0-9a-f]{64}").matches(design.sha256))
    val blob = http.get(cardDesignBlobUrl(server, design.sha256, client))
    check(blob.status.isSuccess())
    return blob.bodyAsBytes().also { check(Sha256.hex(it) == design.sha256) }
  } finally {
    http.close()
  }
}

/**
 * Cards the design library couldn't draw exactly, so they fell back to the built-in card: the list
 * the library's coverage work enumerates next. Each distinct miss is logged once (the browser
 * console, or stdout on desktop) and counted for the session. Only what was already sent to the
 * design server appears: the anonymous card (type and slot ids), its [shapeHint] (device_class,
 * unit, icon — the card's shape, never an id, name or value), the style and light or dark, and the
 * shape the server answered with. No entity id, name or state value leaves the device.
 */
internal object LibraryDesignMisses {
  private val mutex = Mutex()
  private val counts = linkedMapOf<String, Int>()
  private val _reasons = MutableStateFlow<Map<String, String>>(emptyMap())

  /**
   * Why each chosen design (`design_id:`) that couldn't load drew the fallback instead, by design
   * id: what the fallback's notice says, so a card never falls back silently.
   */
  val reasons: StateFlow<Map<String, String>> = _reasons.asStateFlow()

  /** Records that [designId] can't be drawn, and [reason] why; logged once per reason. */
  fun unavailable(designId: String, reason: String) {
    var changed = false
    _reasons.update {
      changed = it[designId] != reason
      it + (designId to reason)
    }
    if (changed) println("Terrazzo: design $designId unavailable · $reason")
  }

  /** [designId] loaded: it no longer has a reason to fall back. */
  fun available(designId: String) {
    _reasons.update { it - designId }
  }

  /** Each miss, as [describe] words it, with how often it happened this session. */
  suspend fun snapshot(): Map<String, Int> = mutex.withLock { counts.toMap() }

  suspend fun record(key: LibraryDesignKey, resolved: JsonObject?) {
    val miss = describe(key, resolved)
    val first = mutex.withLock {
      val seen = counts[miss] ?: 0
      counts[miss] = seen + 1
      seen == 0
    }
    if (first) println("Terrazzo: no exact card design · $miss")
  }

  /** A [resolved] of null means the server has no design with these slots at all (404). */
  internal fun describe(key: LibraryDesignKey, resolved: JsonObject?): String {
    val mode = if (key.dark) "dark" else "light"
    val answer =
      if (resolved == null)
        "none" + (key.exact?.shape?.takeIf { it.isNotEmpty() }?.let { " (key shape $it)" } ?: "")
      else {
        val shape =
          ((resolved["key"] as? JsonObject)?.get("shape") as? JsonPrimitive)?.contentOrNull
        "inexact" + (shape?.takeIf { it.isNotEmpty() }?.let { " (shape $it)" } ?: "")
      }
    return "${key.card} ${key.style}/$mode → $answer"
  }
}
