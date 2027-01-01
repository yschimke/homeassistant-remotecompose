package ee.schimke.ha.client

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull

/**
 * One thing the Terrazzo integration asks this phone to do for a Home Assistant agent
 * (`terrazzo/phone/subscribe`'s events, `custom_components/terrazzo/phone_tools.py`): run another
 * app's function, or search what apps share with the assistant.
 */
sealed interface PhoneCall {
  /** Names the call in its answer ([HaClient.answerPhoneCall]). */
  val callId: String

  data class Function(
    override val callId: String,
    val packageName: String,
    val function: String,
    val arguments: JsonObject,
  ) : PhoneCall

  data class Search(override val callId: String, val query: String) : PhoneCall

  companion object {
    /** [event] as a call; null for an event this client doesn't know, which it leaves alone. */
    fun parse(event: JsonObject): PhoneCall? {
      fun text(key: String) =
        (event[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
      if (text("type") != "call") return null
      val callId = text("call_id") ?: return null
      return when (text("kind")) {
        "function" ->
          Function(
            callId,
            text("package") ?: return null,
            text("function") ?: return null,
            event["arguments"] as? JsonObject ?: JsonObject(emptyMap()),
          )
        "search" -> Search(callId, text("query") ?: return null)
        else -> null
      }
    }
  }
}

/**
 * The phone's answer to a [PhoneCall]: its result, or why it didn't run, in words for the agent.
 */
sealed interface PhoneAnswer {
  data class Result(val value: JsonElement) : PhoneAnswer

  data class Refused(val reason: String) : PhoneAnswer
}
