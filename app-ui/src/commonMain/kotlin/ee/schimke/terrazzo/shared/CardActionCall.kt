package ee.schimke.terrazzo.shared

import ee.schimke.ha.client.DashboardSummary
import ee.schimke.ha.model.LovelacePath
import kotlinx.serialization.json.*

/** A Home Assistant `call_service` command decoded from a card's `HaAction` payload. */
internal data class CardActionCall(
  val domain: String,
  val service: String,
  val entityId: String?,
  val serviceData: JsonObject = JsonObject(emptyMap()),
  val target: JsonObject? = null,
)

/**
 * Decodes an `HaAction` payload into the service call a live Home Assistant session should send, or
 * `null` for `None`. Unsupported action types throw.
 *
 * `Toggle` sends `homeassistant.toggle` targeting the entity, exactly as Android's
 * `DashboardActionDispatcher` and the iOS host do: it flips every toggleable domain, so the entity
 * prefix is never used as the service domain.
 */
internal fun cardActionCall(payload: String): CardActionCall? {
  val obj = Json.parseToJsonElement(payload).jsonObject
  return when (obj["type"]?.jsonPrimitive?.content?.substringAfterLast('.')) {
    "Toggle" ->
      CardActionCall(
        domain = "homeassistant",
        service = "toggle",
        entityId = requireNotNull(obj["entityId"]?.jsonPrimitive?.content),
      )
    "CallService" ->
      CardActionCall(
        domain = requireNotNull(obj["domain"]?.jsonPrimitive?.content),
        service = requireNotNull(obj["service"]?.jsonPrimitive?.content),
        entityId = obj["entityId"]?.jsonPrimitive?.contentOrNull,
        serviceData = obj["serviceData"] as? JsonObject ?: JsonObject(emptyMap()),
        target = (obj["target"] as? JsonObject)?.takeIf { it.isNotEmpty() },
      )
    "None" -> null
    else -> error("This action is not supported on this platform yet.")
  }
}

/** A dashboard to show in this app, and the view on it a card's link names ("" is the first). */
internal class DashboardLink(val dashboard: String?, val view: String)

/**
 * Where a card's `navigate` [payload] leads among [dashboards], or null for another action and for
 * a page that isn't one of them (`/history`): the host opens that in Home Assistant.
 */
internal fun dashboardLink(payload: String, dashboards: List<DashboardSummary>): DashboardLink? {
  val obj = runCatching { Json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return null
  if (obj["type"]?.jsonPrimitive?.content?.substringAfterLast('.') != "Navigate") return null
  val path = obj["path"]?.jsonPrimitive?.contentOrNull?.trim() ?: return null
  val target = LovelacePath.parse(path) ?: return null
  val dashboard =
    dashboards.firstOrNull { target.isIn(it.urlPath) || it.urlPath == target.dashboard }
      ?: return null
  return DashboardLink(dashboard.urlPath, target.view.orEmpty())
}

/**
 * Resolves a standalone desktop/Wasm URI to open for `Navigate` or `Url` `HaAction` payloads (when
 * no parent Home Assistant host handled them), or `null` for other action kinds. A path
 * (`/config/areas`) opens on the home at [homeBaseUrl], as it does in Home Assistant's frontend.
 */
internal fun standaloneNavigationUri(payload: String, homeBaseUrl: String): String? {
  val obj = runCatching { Json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return null
  return when (obj["type"]?.jsonPrimitive?.content?.substringAfterLast('.')) {
    "Url" -> {
      val url = obj["url"]?.jsonPrimitive?.contentOrNull?.trim() ?: return null
      homePageUri(url, homeBaseUrl)
        ?: url.takeIf {
          it.startsWith("https://", ignoreCase = true) ||
            it.startsWith("http://", ignoreCase = true)
        }
    }
    "Navigate" -> {
      val path = obj["path"]?.jsonPrimitive?.contentOrNull?.trim() ?: return null
      homePageUri(path, homeBaseUrl)
    }
    else -> null
  }
}

/** A Home Assistant [path] (`/config/areas`) at [homeBaseUrl]; null for anything else. */
private fun homePageUri(path: String, homeBaseUrl: String): String? {
  if (!path.startsWith("/") || path.startsWith("//")) return null
  val base = homeBaseUrl.trim().trimEnd('/').takeIf { it.isNotEmpty() } ?: return null
  return base + path
}
