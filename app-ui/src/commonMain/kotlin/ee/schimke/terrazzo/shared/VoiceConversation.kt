package ee.schimke.terrazzo.shared

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** What a voice chat is doing now. */
enum class VoicePhase {
  /** Not talking: the chat is typed. */
  Off,
  /** Hearing the person. */
  Listening,
  /** The agent is working on what they said. */
  Thinking,
  /** Reading the reply aloud. */
  Speaking,
}

/** A host's microphone and voice, for [VoiceConversation]. */
interface SpeechEngine {
  /**
   * Hears one thing said, telling [onPartial] the words so far, and returns it; null when nothing
   * was said for a while. Throws [SpeechUnavailable] when it can't listen.
   */
  suspend fun listen(onPartial: (String) -> Unit): String?

  /** Says [text], returning once it has been heard to the end. */
  suspend fun speak(text: String)

  /** How loud the person is while [listen] hears them, 0 to 1, as Compose state. */
  val level: Float
    get() = 0f

  /** The person has stopped talking, and [listen] is working out what they said. */
  val transcribing: Boolean
    get() = false

  /** False when there is no voice to [speak] with: replies are only read. */
  val speaks: Boolean
    get() = true
}

/**
 * The microphone or its recognizer can't be used; [message] tells the person why, and
 * [settingsPath] is the Home Assistant page that puts it right, where one does.
 */
class SpeechUnavailable(message: String, val settingsPath: String? = null) : Exception(message)

/**
 * A hands-free chat: listen, [ask] the agent, say its reply, and listen again, until the person
 * stops it or says nothing. [ask] sends the words as an ordinary chat message, so the thread keeps
 * them with the reply and its cards, and returns the reply's words (null when there is none).
 */
@Stable
class VoiceConversation(
  private val scope: CoroutineScope,
  private val engine: SpeechEngine,
  private val ask: suspend (said: String) -> String?,
) {
  var phase by mutableStateOf(VoicePhase.Off)
    private set

  /** The words heard so far while [VoicePhase.Listening]. */
  var heard by mutableStateOf("")
    private set

  /** Why the last conversation stopped by itself, to show; null when the person stopped it. */
  var problem by mutableStateOf<String?>(null)
    private set

  /** The Home Assistant page that puts [problem] right, when there is one. */
  var problemSettings by mutableStateOf<String?>(null)
    private set

  /** The person tapped the mic and nothing was heard at all: worth a word, not a [problem]. */
  var heardNothing by mutableStateOf(false)
    private set

  /** [SpeechEngine.level] while listening. */
  val level: Float
    get() = if (phase == VoicePhase.Listening) engine.level else 0f

  /** [SpeechEngine.transcribing]. */
  val transcribing: Boolean
    get() = phase == VoicePhase.Listening && engine.transcribing

  private var job: Job? = null

  /** Starts listening. While a reply is being read, cuts it short and listens instead. */
  fun talk() {
    if (phase == VoicePhase.Listening || phase == VoicePhase.Thinking) return
    job?.cancel()
    problem = null
    problemSettings = null
    heardNothing = false
    lateinit var mine: Job
    mine =
      scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
        try {
          converse()
        } catch (e: SpeechUnavailable) {
          problem = e.message
          problemSettings = e.settingsPath
        } finally {
          // A newer conversation has taken over the state when this one was cut short for it.
          if (job === mine) {
            phase = VoicePhase.Off
            heard = ""
          }
        }
      }
    job = mine
    mine.start()
  }

  /** Stops listening and speaking. A question already sent still gets its reply in the thread. */
  fun stop() {
    job?.cancel()
    job = null
    phase = VoicePhase.Off
    heard = ""
  }

  private suspend fun converse() {
    var asked = false
    while (true) {
      heard = ""
      phase = VoicePhase.Listening
      val said = engine.listen { heard = it }?.takeIf { it.isNotBlank() }
      if (said == null) {
        heardNothing = !asked
        return
      }
      asked = true
      heard = said
      phase = VoicePhase.Thinking
      val reply = ask(said) ?: return
      // Listening again at once would hurry someone who is still reading.
      if (!engine.speaks) return
      phase = VoicePhase.Speaking
      engine.speak(spokenText(reply))
    }
  }
}

/**
 * [reply] as it is said: its markdown read as plain words, a list as one sentence after another.
 */
internal fun spokenText(reply: String): String =
  chatMarkdown(reply, Color.Unspecified, Color.Unspecified)
    .text
    .lines()
    .map { it.trim().removePrefix("•").trim() }
    .filter { it.isNotEmpty() }
    .joinToString(" ") { if (it.last() in ".!?:;,") it else "$it." }
