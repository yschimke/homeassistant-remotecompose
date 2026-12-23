package ee.schimke.terrazzo.dashboard

import androidx.compose.runtime.mutableStateMapOf
import ee.schimke.ha.client.HaCommandException
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.components.HaAction
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull

/**
 * The set points the user has asked for and Home Assistant hasn't reported yet: a thermostat's
 * target temperature, a humidifier's target humidity.
 *
 * A thermostat behind a cloud service reports a new target seconds after it takes it. Until then a
 * card would show the old one, so a tap looks ignored, and a second tap would step from the old one
 * again. A screen draws its cards from [applyTo], which holds the asked-for value, so the card
 * moves on the tap and the next tap steps on from there. The value goes when Home Assistant reports
 * it ([observe]), refuses it, or says nothing for [UNCONFIRMED_AFTER_MS].
 *
 * Calls for one set point go one at a time and only the newest waits its turn, so quick taps don't
 * flood a rate-limited service or land out of order.
 */
class PendingSetPoints {
  /**
   * [from]: what Home Assistant reported when the user started changing it. [moved]: whether it has
   * reported anything else since. [step]: the smallest change asked for on the way.
   */
  private class Pending(
    val value: JsonPrimitive,
    val from: Double?,
    val step: Double?,
    var moved: Boolean,
  )

  private data class Key(val entityId: String, val attribute: String)

  private val pending = mutableStateMapOf<Key, Pending>()
  private val waiting = mutableMapOf<Key, HaAction.CallService>()
  private val sending = mutableSetOf<Key>()
  private var reported: HaSnapshot? = null

  /** [snapshot] with every asked-for set point in place of the one reported. */
  fun applyTo(snapshot: HaSnapshot): HaSnapshot {
    if (pending.isEmpty()) return snapshot
    val states = snapshot.states.toMutableMap()
    for ((key, asked) in pending) {
      val state = states[key.entityId] ?: continue
      states[key.entityId] =
        state.copy(attributes = JsonObject(state.attributes + (key.attribute to asked.value)))
    }
    return snapshot.copy(states = states)
  }

  /** Home Assistant's own [snapshot], before [applyTo]: drops each set point it now reports. */
  fun observe(snapshot: HaSnapshot) {
    reported = snapshot
    pending.keys.toList().forEach(::settle)
  }

  /** Drops [key]'s set point if Home Assistant has reported it, and not merely not moved yet. */
  private fun settle(key: Key) {
    val asked = pending[key] ?: return
    val now = reported?.number(key)
    if (now != asked.from) asked.moved = true
    // While a call is on its way, a matching report may be from before it.
    if (key in sending || !asked.isReportedAs(now)) return
    // Back where it started (+ then −): the value between may still be on its way.
    if (asked.value.doubleOrNull == asked.from && !asked.moved) return
    pending.remove(key)
  }

  /**
   * Shows and sends [call] when it moves a set point, and returns true; false, having done nothing,
   * for any other call. [onFailed] hears of a call that failed, with null for one Home Assistant
   * took but never reported.
   */
  fun submit(
    call: HaAction.CallService,
    scope: CoroutineScope,
    send: suspend (HaAction.CallService) -> Unit,
    onFailed: (Throwable?) -> Unit,
  ): Boolean {
    val (key, value) = setPointOf(call) ?: return false
    val earlier = pending[key]
    val from = earlier?.from ?: reported?.number(key)
    val previous = earlier?.value?.doubleOrNull ?: from
    val change = previous?.let { abs(value.double - it) }?.takeIf { it > 1e-6 }
    pending[key] =
      Pending(
        value,
        from,
        listOfNotNull(earlier?.step, change).minOrNull(),
        earlier?.moved ?: false,
      )
    waiting[key] = call
    if (!sending.add(key)) return true
    scope.launch {
      try {
        // Leaving the screen mustn't drop the last of several taps.
        withContext(NonCancellable) { while (true) send(waiting.remove(key) ?: break) }
      } catch (e: Exception) {
        waiting.remove(key)
        pending.remove(key)
        onFailed(e)
        return@launch
      } finally {
        sending.remove(key)
      }
      settle(key)
      val sent = pending[key] ?: return@launch
      delay(UNCONFIRMED_AFTER_MS)
      if (pending[key] === sent) {
        pending.remove(key)
        if (!sent.isReportedAs(reported?.number(key))) onFailed(null)
      }
    }
    return true
  }

  private fun Pending.isReportedAs(now: Double?): Boolean {
    val asked = value.doubleOrNull ?: return true
    if (now == null) return false
    // A device may round what it was asked for, but one step short of it is not there yet.
    val slack = minOf(MAX_ROUNDING, (step ?: 0.0) / 4)
    return abs(now - asked) <= slack + 1e-6
  }

  private fun HaSnapshot.number(key: Key): Double? =
    (states[key.entityId]?.attributes?.get(key.attribute) as? JsonPrimitive)?.doubleOrNull

  private fun setPointOf(call: HaAction.CallService): Pair<Key, JsonPrimitive>? {
    val entityId = call.entityId ?: return null
    val attribute = SET_POINTS["${call.domain}.${call.service}"] ?: return null
    // With anything else in the call (a mode, a range) more than the set point changes.
    val value = call.serviceData.entries.singleOrNull()?.takeIf { it.key == attribute }?.value
    val number = (value as? JsonPrimitive)?.takeIf { it.doubleOrNull != null } ?: return null
    return Key(entityId, attribute) to number
  }

  companion object {
    /** How long an accepted set point is shown without Home Assistant reporting it. */
    const val UNCONFIRMED_AFTER_MS: Long = 30_000

    private const val MAX_ROUNDING = 0.25

    /** Each set point service, with the field it sends, which is the attribute that reports it. */
    private val SET_POINTS =
      mapOf("climate.set_temperature" to "temperature", "humidifier.set_humidity" to "humidity")
  }
}

/**
 * What to tell the user about a call on [entityId] that didn't take: Home Assistant's own reason
 * when it gave one. A null [failure] is a call it took but never reported a change for.
 */
internal fun callFailureMessage(
  entityId: String?,
  failure: Throwable?,
  snapshot: HaSnapshot?,
): String {
  val name = entityId?.let { id ->
    (snapshot?.states?.get(id)?.attributes?.get("friendly_name") as? JsonPrimitive)?.content ?: id
  }
  val reason =
    when (failure) {
      null -> "Home Assistant hasn't confirmed the change"
      is HaCommandException -> failure.reason
      else -> "couldn't reach Home Assistant"
    }
  return if (name == null) reason.replaceFirstChar { it.uppercaseChar() } else "$name: $reason"
}
