package ee.schimke.terrazzo.chat

import android.app.Application
import android.os.Bundle
import android.speech.SpeechRecognizer
import ee.schimke.terrazzo.shared.SpeechUnavailable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSpeechRecognizer

/** The phone's recognizer, heard as the voice chat hears it. */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [35], application = Application::class)
class DeviceSpeechTest {
  private val speech = DeviceSpeech(RuntimeEnvironment.getApplication())

  private fun words(text: String) =
    Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text)) }

  private fun hearing(
    partial: MutableList<String> = mutableListOf(),
    happens: (ShadowSpeechRecognizer) -> Unit,
  ): String? = runBlocking {
    ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
    val heard =
      async(start = CoroutineStart.UNDISPATCHED) { runCatching { speech.listen(partial::add) } }
    ShadowLooper.idleMainLooper()
    happens(shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()))
    ShadowLooper.idleMainLooper()
    heard.await().getOrThrow()
  }

  @Test
  fun theWordsSoFarThenAllOfThem() {
    val partial = mutableListOf<String>()
    val heard =
      hearing(partial) {
        it.triggerOnPartialResults(words("turn off"))
        it.triggerOnResults(words("turn off the lights"))
      }
    assertEquals("turn off the lights", heard)
    assertEquals(listOf("turn off"), partial)
  }

  @Test
  fun silenceEndsTheConversationWithoutAProblem() {
    assertNull(hearing { it.triggerOnError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT) })
  }

  @Test
  fun aRefusedMicrophoneSaysSo() {
    val failure =
      assertFailsWith<SpeechUnavailable> {
        hearing { it.triggerOnError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) }
      }
    assertEquals("Allow Terrazzo to use the microphone to talk.", failure.message)
  }
}
