package ee.schimke.terrazzo.chat

import android.app.Application
import android.os.Bundle
import android.speech.SpeechRecognizer
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.terrazzo.shared.SpeechUnavailable
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSpeechRecognizer

/** The phone's recognizer, heard as the voice chat hears it. */
val ChatSpeechTest by testSuite {
  robolectricTestSuite<ChatSpeechTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        application = Application::class
      },
  )
}

internal class ChatSpeechTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object {
        val speech = ChatSpeech(RuntimeEnvironment.getApplication())

        fun hearing(
          partial: MutableList<String> = mutableListOf(),
          happens: (ShadowSpeechRecognizer) -> Unit,
        ): String? = runBlocking {
          ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
          val heard =
            async(start = CoroutineStart.UNDISPATCHED) {
              runCatching { speech.listen(partial::add) }
            }
          ShadowLooper.idleMainLooper()
          happens(shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()))
          ShadowLooper.idleMainLooper()
          heard.await().getOrThrow()
        }
      }
    } asContextForEach
      {
        test("the words so far then all of them") {
          val partial = mutableListOf<String>()
          val heard =
            hearing(partial) {
              it.triggerOnPartialResults(words("turn off"))
              it.triggerOnResults(words("turn off the lights"))
            }
          assertEquals("turn off the lights", heard)
          assertEquals(listOf("turn off"), partial)
        }

        test("silence ends the conversation without a problem") {
          assertNull(hearing { it.triggerOnError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT) })
        }

        test("a refused microphone says so") {
          val failure =
            assertFailsWith<SpeechUnavailable> {
              hearing { it.triggerOnError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) }
            }
          assertEquals("Allow Terrazzo to use the microphone to talk.", failure.message)
        }
      }
  })

private fun words(text: String) =
  Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text)) }
