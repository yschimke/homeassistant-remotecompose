package ee.schimke.terrazzo.chat

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import ee.schimke.terrazzo.core.speech.DeviceSpeech
import ee.schimke.terrazzo.core.speech.DeviceSpeechException
import ee.schimke.terrazzo.shared.SpeechEngine
import ee.schimke.terrazzo.shared.SpeechUnavailable

/** [DeviceSpeech] on the phone's own microphone, for talking in the home chat. */
internal class ChatSpeech(context: Context) : SpeechEngine, AutoCloseable {
  private val speech = DeviceSpeech(context)

  override var level by mutableFloatStateOf(0f)
    private set

  override suspend fun listen(onPartial: (String) -> Unit): String? = orUnavailable {
    try {
      speech.listen(onLevel = { level = it }, onPartial = onPartial)
    } finally {
      level = 0f
    }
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
