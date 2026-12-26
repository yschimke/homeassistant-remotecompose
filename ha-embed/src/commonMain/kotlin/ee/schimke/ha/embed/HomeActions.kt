package ee.schimke.ha.embed

import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.HighRiskActions
import ee.schimke.ha.rc.components.HaAction
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What a tap on a card comes to, once [HomeScope.judge] has looked at it. */
sealed interface CardTap {
  /** Call Home Assistant, after asking [question] when there is one. */
  data class Call(val call: HaAction.CallService, val question: String? = null) : CardTap

  /** Show more about an entity: the app's to do, and nothing happens in an app that doesn't. */
  data class Details(val entityId: String) : CardTap

  /** Open a web page. Always https. */
  data class Open(val url: String) : CardTap

  /** Nothing runs: [reason] says why, for a log. */
  data class Refused(val reason: String) : CardTap

  data object Nothing : CardTap
}

/**
 * What [action] may do in this scope. [snapshot] is the scoped one, so an entity it lacks is one
 * the app may not touch. A service that names no entity (`script.good_night`, `homeassistant.stop`)
 * or names a room or device is refused: what it would reach can't be checked.
 */
fun HomeScope.judge(action: HaAction, snapshot: HaSnapshot): CardTap =
  when (action) {
    HaAction.None -> CardTap.Nothing
    is HaAction.MoreInfo ->
      if (action.entityId in snapshot.states) CardTap.Details(action.entityId)
      else CardTap.Refused("${action.entityId} is outside this app's scope")
    is HaAction.Url ->
      if (action.url.startsWith("https://")) CardTap.Open(action.url)
      else CardTap.Refused("only https pages open")
    // A path in Home Assistant's own frontend, which this app has no page for.
    is HaAction.Navigate -> CardTap.Nothing
    is HaAction.Toggle ->
      judgeCall(
        HaAction.CallService(
          action.entityId.substringBefore('.'),
          "toggle",
          action.entityId,
          confirmation = action.confirmation,
        ),
        snapshot,
      )
    is HaAction.SetValue ->
      action.toCallService()?.let { judgeCall(it, snapshot) } ?: CardTap.Nothing
    is HaAction.CallService -> judgeCall(action, snapshot)
    is HaAction.AlarmKey,
    is HaAction.AlarmPin,
    is HaAction.AlarmIntent -> CardTap.Refused("alarm keypads aren't supported")
  }

private fun HomeScope.judgeCall(call: HaAction.CallService, snapshot: HaSnapshot): CardTap {
  if (readOnly) return CardTap.Refused("this app only shows")
  val group = call.serviceData.keys.firstOrNull { it in GROUP_TARGETS }
  if (group != null) return CardTap.Refused("a $group target can't be checked")
  val targets = listOfNotNull(call.entityId) + call.serviceData["entity_id"].entityIds()
  if (targets.isEmpty()) return CardTap.Refused("${call.domain}.${call.service} names no entity")
  targets
    .firstOrNull { it !in snapshot.states }
    ?.let {
      return CardTap.Refused("$it is outside this app's scope")
    }
  // A service acts on its own domain's entities; Home Assistant's general ones on any.
  val general = call.domain == "homeassistant" && call.service in GENERAL_SERVICES
  if (!general && targets.any { it.substringBefore('.') != call.domain }) {
    return CardTap.Refused("${call.domain}.${call.service} isn't a service of its entity")
  }
  val risky = HighRiskActions.isHighRisk(call, snapshot)
  if (risky && !allowHighRisk) {
    return CardTap.Refused("this app doesn't control locks, alarms or doors")
  }
  val question =
    call.confirmation?.question
      ?: if (risky) "${call.service.asWords()} ${snapshot.names(targets)}?" else null
  return CardTap.Call(call, question)
}

private fun HaSnapshot.names(ids: List<String>): String =
  ids.distinct().joinToString(", ") { states[it]?.name ?: it }

/** `open_cover` as "Open cover", which reads before a name. */
private fun String.asWords(): String = replace('_', ' ').replaceFirstChar { it.uppercaseChar() }

private fun JsonElement?.entityIds(): List<String> =
  when (this) {
    is JsonPrimitive ->
      contentOrNull.orEmpty().split(',').map { it.trim() }.filter(String::isNotEmpty)
    is JsonArray -> mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
    // Something else a card wrote there: an entity nothing matches, so the call is refused.
    is JsonObject -> listOf("")
    null -> emptyList()
  }

private val GROUP_TARGETS = setOf("area_id", "device_id", "floor_id", "label_id")
private val GENERAL_SERVICES = setOf("turn_on", "turn_off", "toggle")
