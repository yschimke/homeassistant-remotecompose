package ee.schimke.ha.client

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Home Assistant's side of a camera's WebRTC stream: it carries the offer and answer between the
 * app and the camera (`camera/webrtc/…`), and the video then flows between those two directly. For
 * a camera whose only live view is WebRTC (Google's Nest cameras) there is no other way to its
 * picture: Home Assistant's still image and MJPEG stream for it are a placeholder.
 */
interface CameraWebRtc {
  /** How to set up a connection to [entityId], or null when the camera has no WebRTC stream. */
  suspend fun clientConfig(entityId: String): WebRtcClientConfig?

  /**
   * Offers [sdp] to [entityId]'s camera and follows what comes back. The stream belongs to the
   * collection: Home Assistant keeps extending it while collected, and ends it at the camera once
   * the collection is cancelled. Fails when the connection to Home Assistant goes.
   */
  fun offer(entityId: String, sdp: String): Flow<WebRtcSignal>

  /** Gives the camera one of the app's own network [candidate]s for [sessionId]'s stream. */
  suspend fun addCandidate(entityId: String, sessionId: String, candidate: WebRtcCandidate)
}

/**
 * What a camera's connection needs: the servers that help it through NAT, and the label of the data
 * channel the camera insists on, if any (Nest refuses an offer without one).
 */
data class WebRtcClientConfig(
  val iceServers: List<IceServer> = emptyList(),
  val dataChannel: String? = null,
) {
  data class IceServer(
    val urls: List<String>,
    val username: String? = null,
    val credential: String? = null,
  )

  companion object {
    /** `camera/webrtc/get_client_config`'s answer. */
    fun parse(result: JsonObject): WebRtcClientConfig {
      val servers = (result["configuration"] as? JsonObject)?.get("iceServers") as? JsonArray
      return WebRtcClientConfig(
        iceServers =
          servers.orEmpty().mapNotNull { entry ->
            val server = entry as? JsonObject ?: return@mapNotNull null
            // One URL or a list of them, as in the browser's RTCIceServer.
            val urls =
              when (val value = server["urls"]) {
                is JsonArray -> value.mapNotNull { it.text() }
                else -> listOfNotNull(value.text())
              }
            if (urls.isEmpty()) null
            else IceServer(urls, server["username"].text(), server["credential"].text())
          },
        dataChannel = result["dataChannel"].text(),
      )
    }
  }
}

/** A network path one side of a connection can be reached on. */
data class WebRtcCandidate(
  val candidate: String,
  val sdpMid: String? = null,
  val sdpMLineIndex: Int? = null,
)

/** What Home Assistant sends back for a [CameraWebRtc.offer]. */
sealed interface WebRtcSignal {
  /** The stream's id, which the app's candidates name. Always first. */
  data class Session(val id: String) : WebRtcSignal

  data class Answer(val sdp: String) : WebRtcSignal

  data class Candidate(val candidate: WebRtcCandidate) : WebRtcSignal

  /** The camera refused the offer, or couldn't be reached. */
  data class Error(val code: String, val message: String) : WebRtcSignal

  companion object {
    /** One of the offer's events; null for a kind this client doesn't know. */
    fun parse(event: JsonObject): WebRtcSignal? =
      when (event["type"].text()) {
        "session" -> event["session_id"].text()?.let(::Session)
        "answer" -> event["answer"].text()?.let(::Answer)
        "candidate" -> {
          // An object since 2024.12; the bare candidate line before.
          val value = event["candidate"]
          val line = (value as? JsonObject)?.get("candidate").text() ?: value.text()
          line?.let {
            Candidate(
              WebRtcCandidate(
                candidate = it,
                sdpMid = (value as? JsonObject)?.get("sdpMid").text(),
                sdpMLineIndex =
                  ((value as? JsonObject)?.get("sdpMLineIndex") as? JsonPrimitive)?.intOrNull,
              ),
            )
          }
        }
        "error" -> Error(event["code"].text().orEmpty(), event["message"].text().orEmpty())
        else -> null
      }
  }
}

private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull
