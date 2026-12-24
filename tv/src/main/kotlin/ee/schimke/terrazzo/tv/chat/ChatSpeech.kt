package ee.schimke.terrazzo.tv.chat

import android.content.Context
import ee.schimke.terrazzo.core.speech.DeviceSpeech
import ee.schimke.terrazzo.core.speech.DeviceSpeechException
import ee.schimke.terrazzo.shared.SpeechEngine
import ee.schimke.terrazzo.shared.SpeechUnavailable

/** [DeviceSpeech] on the TV's or its remote's microphone, for talking to the agent. */
internal class ChatSpeech(context: Context) : SpeechEngine, AutoCloseable {
  private val speech = DeviceSpeech(context)

  override suspend fun listen(onPartial: (String) -> Unit): String? = orUnavailable {
    speech.listen(onPartial = onPartial)
  }

  override suspend fun speak(text: String) = orUnavailable { speech.speak(text) }

  override fun close() = speech.close()

  private inline fun <T> orUnavailable(block: () -> T): T =
    try {
      block()
    } catch (e: DeviceSpeechException) {
      throw SpeechUnavailable(e.message.orEmpty())
    }
}
