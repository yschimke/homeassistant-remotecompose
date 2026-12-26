package ee.schimke.ha.embed

import ee.schimke.ha.design.DeviceInfo
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * What of a person's Home Assistant an app may show and control: the entities any of [rules]
 * allows. An app states it in its own code, where a reader of the app can check it.
 *
 * Signing in to Home Assistant gives an app everything its user can do, because Home Assistant has
 * no narrower permission to ask for. The scope is the library holding itself to less: an entity
 * outside it never reaches the app's screen, a card that names one isn't drawn, and an action on
 * one isn't sent. A template from a server, or a dashboard in the home, can't widen it.
 */
class HomeScope(
  val rules: List<EntityRule>,
  /**
   * Whether cards may act on high-risk entities: locks, alarm panels, and doors and gates. Each
   * such action still asks the person first. Off, they show their state and nothing else.
   */
  val allowHighRisk: Boolean = false,
  /** Whether cards may act at all. */
  val readOnly: Boolean = false,
) {
  constructor(vararg rules: EntityRule) : this(rules.toList())

  /** Whether [entity], on the device [device] describes, is one this app may show. */
  fun includes(entity: EntityState, device: DeviceInfo?): Boolean =
    device?.hidden != true && rules.any { it.matches(entity, device) }

  /**
   * [snapshot] with only the entities in scope, and the sun, which card designs shade by: it says
   * nothing of the home that its time zone doesn't.
   */
  fun filter(snapshot: HaSnapshot): HaSnapshot {
    val states =
      snapshot.states.filter { (id, state) -> id == SUN || includes(state, snapshot.devices[id]) }
    return snapshot.copy(
      states = states,
      devices = snapshot.devices.filterKeys { it in states },
      history = snapshot.history.filterKeys { it in states },
    )
  }

  internal companion object {
    const val SUN = "sun.sun"
  }
}

/**
 * Entities by what they are: one matches when every field that is set fits. [integration] is the
 * integration that made it (`wled`), [domain] its kind (`light`), [deviceClass] its class
 * (`battery`).
 */
data class EntityRule(
  val integration: String? = null,
  val domain: String? = null,
  val deviceClass: String? = null,
) {
  init {
    require(integration != null || domain != null || deviceClass != null) {
      "a rule that names nothing would match every entity"
    }
  }

  internal fun matches(entity: EntityState, device: DeviceInfo?): Boolean =
    (integration == null || device?.integration == integration) &&
      (domain == null || entity.domain == domain) &&
      (deviceClass == null || entity.deviceClass == deviceClass)
}

internal val EntityState.domain: String
  get() = entityId.substringBefore('.')

internal val EntityState.deviceClass: String?
  get() = attribute("device_class")

internal fun EntityState.attribute(name: String): String? =
  (attributes[name] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

/** What the entity is called, as Home Assistant shows it. */
internal val EntityState.name: String
  get() = attribute("friendly_name") ?: entityId
