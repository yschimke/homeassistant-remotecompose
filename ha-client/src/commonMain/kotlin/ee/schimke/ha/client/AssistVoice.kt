package ee.schimke.ha.client

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One of Home Assistant's voice assistants (Settings → Voice assistants): the engines that hear and
 * speak for it. Either is null when the assistant has none.
 */
@Serializable
data class AssistPipeline(
  val id: String,
  val name: String = "",
  @SerialName("stt_engine") val speechToText: String? = null,
  @SerialName("tts_engine") val textToSpeech: String? = null,
  @SerialName("tts_language") val voiceLanguage: String? = null,
  @SerialName("tts_voice") val voice: String? = null,
)

/** What Home Assistant's speech-to-text says while it listens ([HaClient.transcribe]). */
sealed interface Transcription {
  /**
   * The engine finds the end of speech itself, as Home Assistant Cloud's does: neither [Started]
   * nor a timely [Ended] will come.
   */
  data object EndsItself : Transcription

  /** It heard someone begin to talk. */
  data object Started : Transcription

  /** They stopped: it is working out what they said, and needs no more sound. */
  data object Ended : Transcription

  /** What they said; null when it made out no words. The last one. */
  data class Heard(val text: String?) : Transcription
}
