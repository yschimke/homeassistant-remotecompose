package ee.schimke.ha.embed

import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.components.HaAction
import kotlin.time.Clock
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * A made-up home that needs no Home Assistant: for a person to try an app before connecting it, and
 * for previews, screenshots and tests. It answers the everyday controls (a light, a lock, a player)
 * by changing its own [snapshot], and nothing leaves the device.
 */
class PreviewHome(
  override val scope: HomeScope,
  snapshot: HaSnapshot,
  deviceNames: Map<String, String> = emptyMap(),
  terrazzo: TerrazzoCustomisation? = null,
  private val pictures: suspend (url: String) -> ByteArray? = { null },
) : Home {
  private val current =
    MutableStateFlow(
      HomeState(
        HomeConnection.Connected,
        scope.filter(snapshot),
        deviceNames,
        loaded = true,
        terrazzo = terrazzo,
      ),
    )
  override val state: StateFlow<HomeState> = current.asStateFlow()

  override suspend fun run() = awaitCancellation()

  override suspend fun picture(url: String): HomePicture? =
    pictures(url)?.let { HomePicture(null, bytes = it) }

  override suspend fun customise(plan: HomePlan) {
    throw HomeCallException("Connect your home first.")
  }

  override suspend fun call(call: HaAction.CallService) {
    val tap = scope.judge(call, state.value.snapshot)
    if (tap !is CardTap.Call) {
      throw HomeCallException((tap as? CardTap.Refused)?.reason ?: "nothing to run")
    }
    val ids =
      listOfNotNull(call.entityId) +
        (call.serviceData["entity_id"] as? JsonPrimitive)?.contentOrNull?.split(',').orEmpty()
    current.update { state ->
      val now = Clock.System.now()
      val changed =
        ids
          .mapNotNull { state.snapshot.states[it] }
          .map { entity ->
            val next = entity.after(call.service, call.serviceData)
            if (next.state == entity.state) next.copy(lastUpdated = now)
            else next.copy(lastChanged = now, lastUpdated = now)
          }
      state.copy(
        snapshot =
          state.snapshot.copy(
            states = state.snapshot.states + changed.associateBy { it.entityId },
          ),
      )
    }
  }
}

/** The entity as [service] would leave it: its obvious effect, or none for one not known here. */
private fun EntityState.after(service: String, data: JsonObject): EntityState {
  fun with(state: String, vararg more: Pair<String, JsonElement?>) =
    copy(
      state = state,
      attributes = JsonObject(attributes + more.mapNotNull { (k, v) -> v?.let { k to it } }),
    )
  fun text(name: String) = (data[name] as? JsonPrimitive)?.contentOrNull
  return when (service) {
    "turn_on" -> {
      val percent =
        text("brightness_pct")?.toDoubleOrNull()?.let { JsonPrimitive((it * 2.55).toInt()) }
      val brightness = data["brightness"] ?: percent ?: attributes["brightness"].orWhenLight(this)
      with(
        "on",
        "brightness" to brightness,
        "effect" to data["effect"],
        "rgb_color" to data["rgb_color"],
      )
    }
    "turn_off" -> with("off", "brightness" to JsonNull.takeIf { "brightness" in attributes })
    "toggle" -> after(if (state == "on") "turn_off" else "turn_on", data)
    "lock" -> with("locked")
    "unlock" -> with("unlocked")
    "media_play" -> with("playing")
    "media_pause" -> with("paused")
    "media_play_pause" -> with(if (state == "playing") "paused" else "playing")
    "volume_set" -> with(state, "volume_level" to data["volume_level"])
    "select_option" -> with(text("option") ?: state)
    "set_value" -> with(text("value") ?: state)
    else -> this
  }
}

/** A light that was off comes back at full. */
private fun JsonElement?.orWhenLight(entity: EntityState): JsonElement? =
  if (entity.domain == "light" && (this == null || this == JsonNull)) JsonPrimitive(255) else this
