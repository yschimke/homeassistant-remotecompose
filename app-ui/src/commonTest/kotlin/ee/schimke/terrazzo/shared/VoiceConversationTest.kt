@file:OptIn(ExperimentalCoroutinesApi::class)

package ee.schimke.terrazzo.shared

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runCurrent

/** Listen, ask, speak, listen again; and every way out of it. */
val VoiceConversationTest by testSuite {
  test("it goes on until nothing is said") {
    testScope.run {
      val speech = FakeSpeech("lights off", "and the fan", null)
      val asked = mutableListOf<String>()
      val voice =
        VoiceConversation(this, speech) {
          asked += it
          "**Done**: $it"
        }
      voice.talk()
      runCurrent()
      assertEquals(listOf("lights off", "and the fan"), asked)
      assertEquals(listOf("Done: lights off.", "Done: and the fan."), speech.spoke)
      assertEquals(VoicePhase.Off, voice.phase)
      assertNull(voice.problem)
    }
  }

  test("hearing nothing at all is told from an ending") {
    testScope.run {
      val voice = VoiceConversation(this, FakeSpeech(null)) { "ok" }
      voice.talk()
      runCurrent()
      assertEquals(true, voice.heardNothing)
      val after = VoiceConversation(this, FakeSpeech("status", null)) { "ok" }
      after.talk()
      runCurrent()
      assertEquals(false, after.heardNothing)
    }
  }

  test("without a voice it stops after the reply") {
    testScope.run {
      val speech = FakeSpeech("status", "more")
      speech.speaks = false
      val voice = VoiceConversation(this, speech) { "ok" }
      voice.talk()
      runCurrent()
      assertEquals(VoicePhase.Off, voice.phase)
      assertEquals(emptyList(), speech.spoke)
      assertEquals(1, speech.hears.size)
    }
  }

  test("talking over a reply cuts it short") {
    testScope.run {
      val speech = FakeSpeech("status")
      speech.speaking = CompletableDeferred()
      val voice = VoiceConversation(this, speech) { "A long reply" }
      voice.talk()
      runCurrent()
      assertEquals(VoicePhase.Speaking, voice.phase)
      voice.talk()
      runCurrent()
      assertEquals(VoicePhase.Listening, voice.phase)
      voice.stop()
      runCurrent()
      assertEquals(VoicePhase.Off, voice.phase)
    }
  }

  test("a microphone that cant be used says why") {
    testScope.run {
      val broken =
        object : SpeechEngine {
          override suspend fun listen(onPartial: (String) -> Unit): String? =
            throw SpeechUnavailable("No microphone")

          override suspend fun speak(text: String) = Unit
        }
      val voice = VoiceConversation(this, broken) { null }
      voice.talk()
      runCurrent()
      assertEquals(VoicePhase.Off, voice.phase)
      assertEquals("No microphone", voice.problem)
    }
  }

  test("a reply is said without its markdown") {
    assertEquals(
      "Two are on: Kitchen, full. Hall.",
      spokenText("Two are on:\n\n- **Kitchen**, full\n- Hall"),
    )
  }
}

private class FakeSpeech(vararg said: String?) : SpeechEngine {
  val hears = ArrayDeque(said.toList())
  val spoke = mutableListOf<String>()
  var speaking: CompletableDeferred<Unit>? = null
  override var speaks = true

  override suspend fun listen(onPartial: (String) -> Unit): String? {
    if (hears.isEmpty()) awaitCancellation()
    return hears.removeFirst()?.also(onPartial)
  }

  override suspend fun speak(text: String) {
    spoke += text
    speaking?.await()
  }
}
