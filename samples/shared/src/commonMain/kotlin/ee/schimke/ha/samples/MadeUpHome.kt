package ee.schimke.ha.samples

import ee.schimke.ha.design.DeviceInfo
import ee.schimke.ha.embed.HomeScope
import ee.schimke.ha.embed.PreviewHome
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import kotlin.time.Clock
import kotlin.time.Duration
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Builds a [PreviewHome] a device at a time. A picture is one of the `pictures/` by its name. */
internal class MadeUpHome(private val integration: String) {
  private val states = mutableMapOf<String, EntityState>()
  private val devices = mutableMapOf<String, DeviceInfo>()
  private val names = mutableMapOf<String, String>()

  inner class Device(private val id: String, private val name: String, private val model: String?) {
    fun entity(
      entityId: String,
      state: String,
      label: String? = null,
      key: String? = null,
      ago: Duration = Duration.ZERO,
      attributes: JsonObjectBuilder.() -> Unit = {},
    ) {
      val since = Clock.System.now() - ago
      states[entityId] =
        EntityState(
          entityId,
          state,
          JsonObject(
            buildJsonObject {
              put("friendly_name", if (label == null) name else "$name $label")
              attributes()
            },
          ),
          since,
          since,
        )
      devices[entityId] =
        DeviceInfo(integration, model = model, translationKey = key, deviceId = id)
    }
  }

  fun device(name: String, model: String? = null, build: Device.() -> Unit) {
    val id = "device-${names.size + 1}"
    names[id] = name
    Device(id, name, model).build()
  }

  fun build(scope: HomeScope): PreviewHome =
    PreviewHome(
      scope,
      HaSnapshot(states = states, devices = devices),
      names,
      pictures = SampleFiles::picture,
    )
}

internal fun madeUpHome(
  scope: HomeScope,
  integration: String,
  build: MadeUpHome.() -> Unit,
): PreviewHome = MadeUpHome(integration).apply(build).build(scope)
