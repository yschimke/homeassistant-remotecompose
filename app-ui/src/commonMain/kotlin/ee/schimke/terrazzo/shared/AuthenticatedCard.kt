package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import ee.schimke.ha.client.HaClient
import ee.schimke.ha.client.customcards.CustomCards
import ee.schimke.ha.client.design.UsageSource
import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.design.cardFingerprint
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.MESSAGE_CARD_TYPE
import ee.schimke.ha.model.remoteComposeActions
import ee.schimke.ha.model.remoteComposeBindings
import ee.schimke.ha.model.remoteComposeCardStyle
import ee.schimke.ha.model.remoteComposeDesignId
import ee.schimke.ha.model.remoteComposeDeviceId
import ee.schimke.ha.model.remoteComposeInnerCard
import ee.schimke.ha.model.remoteComposeTemplateUrl
import ee.schimke.ha.rc.CardDetails
import ee.schimke.ha.rc.CardRegistry
import ee.schimke.ha.rc.cardEntityIds
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.liveCameraOf
import ee.schimke.ha.rc.liveViewCameras
import ee.schimke.terrazzo.dashboard.rememberCardTap
import kotlinx.serialization.json.*

@Composable
internal fun AuthenticatedCard(
  card: CardConfig,
  snapshot: HaSnapshot,
  client: HaClient,
  designCache: DashboardLoadCache<LibraryDesignKey, ByteArray?>,
  pictureCache: DashboardLoadCache<EntityPictureKey, ImageBitmap>,
  style: String,
  dark: Boolean,
  onMoreInfo: (String) -> Unit,
  onAction: (String) -> Unit,
  onToggle: (String) -> Unit,
  onService: (String, String, JsonObject) -> Unit,
  // A preview (an agent's draft): no control may reach Home Assistant, not even ones that call the
  // client themselves.
  readOnly: Boolean = false,
  designSelections: Map<String, String> = emptyMap(),
  /** This home's own designs of custom cards no converter draws; null draws none. */
  customCards: CustomCards? = null,
  /** Whether such a card offers a design that isn't approved yet. */
  offerCustomCards: Boolean = false,
  /** The dashboard is being customized: an approved one offers the way back. */
  customizing: Boolean = false,
  /**
   * Opens the details of a card of several entities; null where a card is only shown, and then only
   * what it draws to press hears a tap ([rememberCardTap]).
   */
  onDetails: ((CardDetails) -> Unit)? = null,
) {
  DashboardCardTheme(style, dark) {
    CardCluster(card, snapshot) { outer ->
      // A Remote Compose card is its inner card, drawn from its chosen design/template and style.
      val leaf = remoteComposeInnerCard(outer) ?: outer
      val leafStyle = remoteComposeCardStyle(outer) ?: style
      val explicitDesignId = remoteComposeDesignId(outer)
      val explicitTemplateUrl = remoteComposeTemplateUrl(outer)
      val explicitBindings = remoteComposeBindings(outer)
      val explicitActions = remoteComposeActions(outer)
      val explicitDeviceId = remoteComposeDeviceId(outer)
      val hasExplicitDesign = explicitDesignId != null || explicitTemplateUrl != null
      // A history graph plots only its own window of the dashboard's shared history.
      val leafSnapshot = remember(leaf, snapshot) { withCardHistoryWindow(leaf, snapshot) }
      // Taps with a `confirmation:` ask here, on this card. A preview's reach nothing, so ask
      // nothing.
      val hostAction by rememberUpdatedState(onAction)
      val hostToggle by rememberUpdatedState(onToggle)
      val hostService by rememberUpdatedState(onService)
      val writes =
        remember(leaf) {
          ConfirmedWrites(
            leaf,
            onAction = { hostAction(it) },
            onToggle = { hostToggle(it) },
            onService = { domain, service, data -> hostService(domain, service, data) },
          )
        }
      if (!readOnly) writes.Prompt()
      val drawLeaf: @Composable () -> Unit = {
        // Template usage (opt-in, AppCardUsage): a design-backed card reports once its lookup
        // settles; everything else is drawn by the app's own code.
        val drawnByApp: @Composable () -> Unit = {
          LaunchedEffect(leaf, leafStyle) {
            AppCardUsage.record(leaf, leafStyle, UsageSource.Converter)
          }
        }
        val conversation = conversationEntity(leaf)
        if (leaf.type == MESSAGE_CARD_TYPE) {
          drawnByApp()
          MessageComposeCard(leaf, leafSnapshot, editable = !readOnly, onAction = writes::action)
        } else if (conversation != null) {
          drawnByApp()
          ConversationCard(leaf, conversation, leafSnapshot, client, onMoreInfo, readOnly)
        } else if (isEntityPictureCard(leaf)) {
          drawnByApp()
          val video = rememberCameraVideo(remember(leaf) { liveCameraOf(leaf.raw) })
          // No stills are asked for while the video plays.
          val cameras =
            remember(leaf, video is CameraVideo.Playing) {
              if (video is CameraVideo.Playing) emptySet() else cardCameras(leaf)
            }
          EntityPictureCard(
            leaf,
            rememberCameraFrames(leafSnapshot, cameras, pictureCache),
            pictureCache,
            onMoreInfo,
            video,
          )
        } else {
          val fallback: @Composable () -> Unit = {
            if (isBambuStatus(leaf)) BambuStatusFallback(leaf, leafSnapshot, onMoreInfo)
            else
              NativeCard(
                leaf,
                leafSnapshot,
                readOnly = readOnly,
                onMoreInfo = onMoreInfo,
                onService = if (readOnly) onService else writes::service,
                onAction = if (readOnly) null else writes::action,
                toggle = if (readOnly) onToggle else writes::toggle,
              )
          }
          val editors = remember(leaf) { editedEntityIds(leaf) }
          val tap =
            ((leaf.raw["tap_action"] as? JsonObject)?.get("action") as? JsonPrimitive)
              ?.contentOrNull
          if (
            hasExplicitDesign ||
              ((leaf.type in DESIGNED_CARD_TYPES || hasCustomCardDesign(leaf)) &&
                editors.isEmpty() &&
                // An entity Home Assistant no longer has: the built-in card says so, with no
                // lookup.
                !namesMissingEntity(leaf, leafSnapshot) &&
                cardServiceAction(leaf) == null &&
                tap in setOf(null, "toggle", "more-info", "none") &&
                (leaf.raw["features"] as? JsonArray).orEmpty().isEmpty())
          )
            LibraryCard(
              leaf,
              leafSnapshot,
              leafStyle,
              dark,
              if (readOnly) onToggle else writes::toggle,
              onMoreInfo,
              // A design's entity actions (a garage door's Open, Stop and Close) run through the
              // same dispatch as the card's other writes; a preview runs none.
              onAction = if (readOnly) null else writes::action,
              designCache = designCache,
              // The person's own choice for the card (Card Studio publishes it under the card's
              // fingerprint, a Remote Compose card's own) wins over the `design_id:` it names, as
              // on the phone (NamedDesigns.designId).
              designId =
                designSelections[cardFingerprint(outer)]
                  ?: explicitDesignId
                  ?: designSelections[cardFingerprint(leaf)],
              templateUrl = explicitTemplateUrl,
              semanticBindings = explicitBindings,
              semanticActions = explicitActions,
              deviceId = explicitDeviceId,
              requireExactDesign = !hasExplicitDesign,
              onSource = { AppCardUsage.record(leaf, leafStyle, it) },
              fallback = fallback,
            )
          else if (!namesMissingEntity(leaf, leafSnapshot) && drawsConverted(leaf)) {
            drawnByApp()
            val cameras = remember(leaf) { cardCameras(leaf) }
            // A document carries pictures, not video: its next one is taken from the video.
            PlayCameraVideos(remember(leaf) { liveViewCameras(leaf) })
            // The same dispatch, confirmations included, as a design's actions.
            ConvertedCard(
              leaf,
              rememberCameraFrames(leafSnapshot, cameras, pictureCache),
              leafStyle,
              dark,
              onMoreInfo,
              if (readOnly) null else writes::action,
              pictureCache = pictureCache,
              controls = {
                // What the drawn card has no part for.
                CardHostControls(
                  leaf,
                  leafSnapshot,
                  if (readOnly) null else writes::action,
                  designed = true,
                )
                UndrawnServiceButton(leaf, enabled = !readOnly, onService = writes::service)
                EntityEditors(
                  editors,
                  leafSnapshot,
                  enabled = !readOnly,
                  onService = if (readOnly) onService else writes::service,
                )
              },
              fallback = fallback,
            )
          } else if (customCards != null && isUnknownCustomCard(leaf, sharedConverters)) {
            drawnByApp()
            CustomCard(
              leaf,
              dark,
              customCards,
              offers = offerCustomCards && !readOnly,
              customizing = customizing,
              draw = {
                CustomCardDrawing(
                  it,
                  leafSnapshot,
                  onMoreInfo,
                  if (readOnly) null else writes::action,
                  fallback,
                )
              },
              sample = { CustomCardDrawing(it, leafSnapshot, onMoreInfo = {}, onAction = null) },
              plain = fallback,
            )
          } else {
            drawnByApp()
            fallback()
          }
        }
      }
      // The style a Remote Compose card names applies however it is drawn, not only to its design.
      val draw: @Composable () -> Unit = {
        // These two are whole screens of their own controls.
        val hosted = leaf.type == MESSAGE_CARD_TYPE || conversationEntity(leaf) != null
        val tap =
          rememberCardTap(
            outer,
            snapshot,
            onRun =
              if (onDetails == null || hosted) null
              else ({ action -> runCardTap(action, onMoreInfo, writes.takeUnless { readOnly }) }),
            onShow =
              if (onDetails == null || hosted) null
              else
                ({ details ->
                  details.series.singleOrNull()?.let { onMoreInfo(it.entityId) }
                    ?: onDetails(details)
                }),
          )
        Box(tap.modifier) {
          // A card can have host controls below its drawing.
          Column { drawLeaf() }
          with(tap) { Ripple() }
        }
      }
      if (leafStyle == style) draw() else DashboardCardTheme(leafStyle, dark) { draw() }
    }
  }
}

/** A card's `tap_action`: its details open anywhere, the rest only where the card [writes]. */
private fun runCardTap(
  action: HaAction,
  onMoreInfo: (String) -> Unit,
  writes: ConfirmedWrites?,
) {
  if (action is HaAction.MoreInfo) onMoreInfo(action.entityId)
  else writes?.action(cardActionPayload(action))
}

/**
 * A custom card the shared converters draw (the `custom:ha-bambulab-*` cards, for one): its design
 * is fetched like a built-in card's, rather than showing this host's placeholder.
 */
internal fun hasCustomCardDesign(card: CardConfig): Boolean =
  card.type.startsWith("custom:") && sharedConverters.get(card.type) != null

/** A custom card no converter draws, which this home may have a design of its own for. */
fun isUnknownCustomCard(card: CardConfig, registry: CardRegistry): Boolean =
  card.type.startsWith("custom:") && registry.get(card.type) == null

/**
 * Whether [card], which no library design is asked for, is drawn by its converter: any type the
 * converters know, whatever its taps, except the few this host draws itself.
 */
internal fun drawsConverted(card: CardConfig): Boolean =
  card.type !in HOST_DRAWN_CARD_TYPES && sharedConverters.get(card.type) != null

/**
 * The entities on [card] whose value an [EntityEditor] changes: no drawn card has a part for it.
 */
internal fun editedEntityIds(card: CardConfig): List<String> =
  if (drawsItsOptions(card)) emptyList()
  else cardEntityIds(card).distinct().filter { it.substringBefore('.') in EDITED_DOMAINS }

/** A tile with HA's `select-options` feature: the choice is on the tile itself. */
private fun drawsItsOptions(card: CardConfig): Boolean =
  (card.raw["features"] as? JsonArray).orEmpty().any {
    ((it as? JsonObject)?.get("type") as? JsonPrimitive)?.contentOrNull == "select-options"
  }

/** Whether [card] names an entity [snapshot]'s states lack, once states have arrived. */
internal fun namesMissingEntity(card: CardConfig, snapshot: HaSnapshot): Boolean =
  snapshot.states.isNotEmpty() &&
    CardDesignSlots.slotEntries(card).orEmpty().any { it.entityId !in snapshot.states }

/**
 * Card types this host draws with its own widgets: text it can select and link, layouts whose
 * children are cards of their own ([CardCluster]), and a condition it can't evaluate.
 */
private val HOST_DRAWN_CARD_TYPES =
  setOf(
    CardTypes.MARKDOWN,
    CardTypes.HEADING,
    CardTypes.CONDITIONAL,
    CardTypes.GRID,
    CardTypes.HORIZONTAL_STACK,
    CardTypes.VERTICAL_STACK,
  )

/**
 * Built-in card types the panel asks the design library for. The data cards (history graph, map,
 * weather, logbook) bind what the dashboard's snapshot carries, history included
 * ([rememberDashboardHistory]).
 */
private val DESIGNED_CARD_TYPES =
  setOf(
    "tile",
    "entity",
    "sensor",
    "gauge",
    "button",
    "entities",
    CardTypes.HISTORY_GRAPH,
    CardTypes.MAP,
    CardTypes.WEATHER_FORECAST,
    CardTypes.LOGBOOK,
    // Their designs' steppers and transport resolve to the card's own calls (LibraryCard), with
    // what a design lacks (HVAC mode, volume) as host controls beneath (CardHostControls).
    CardTypes.THERMOSTAT,
    CardTypes.HUMIDIFIER,
    CardTypes.MEDIA_CONTROL,
  )
