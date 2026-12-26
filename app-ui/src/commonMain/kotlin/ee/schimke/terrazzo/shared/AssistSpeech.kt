package ee.schimke.terrazzo.shared

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ee.schimke.ha.client.AssistPipeline
import ee.schimke.ha.client.HaClient
import ee.schimke.ha.client.Transcription
import kotlin.math.log10
import kotlin.math.sqrt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A computer's microphone and speakers, for a voice chat whose words Home Assistant works out. */
interface ChatAudio {
  /**
   * The microphone while collected: 16 kHz, 16-bit, little-endian, mono, a fraction of a second at
   * a time. Fails with [SpeechUnavailable] when there is none, or it may not be used.
   */
  fun record(): Flow<ByteArray>

  /** Plays [sound], returning at its end; cancelling cuts it short. */
  suspend fun play(sound: PcmSound)
}

/**
 * Talking through Home Assistant: its preferred voice assistant's speech-to-text hears the person
 * and its voice reads the reply, over this computer's [audio]. A computer has no speech service of
 * its own that an app can count on, as a phone does.
 */
internal class AssistSpeech(private val client: HaClient, private val audio: ChatAudio) :
  SpeechEngine {
  override var level by mutableFloatStateOf(0f)
    private set

  override var transcribing by mutableStateOf(false)
    private set

  override val speaks: Boolean
    get() = pipeline?.textToSpeech != null

  private var pipeline: AssistPipeline? = null

  override suspend fun listen(onPartial: (String) -> Unit): String? {
    try {
      val assistant = client.assistPipeline()
      pipeline = assistant
      if (assistant?.speechToText == null)
        throw SpeechUnavailable(
          "To talk here, choose a speech-to-text engine for your voice assistant in Home Assistant.",
          settingsPath = VOICE_SETTINGS,
        )
      return hear(assistant)?.also(onPartial)
    } catch (e: CancellationException) {
      throw e
    } catch (e: SpeechUnavailable) {
      throw e
    } catch (_: Exception) {
      throw SpeechUnavailable("Home Assistant couldn't work out what you said. Try again.")
    } finally {
      level = 0f
      transcribing = false
    }
  }

  private suspend fun hear(assistant: AssistPipeline): String? = coroutineScope {
    val began = CompletableDeferred<Unit>()
    val heard = CompletableDeferred<String?>()
    var patience: Job? = null
    fun giveUpAfter(time: Duration) {
      patience?.cancel()
      patience = launch {
        if (withTimeoutOrNull(time) { began.await() } == null) heard.complete(null)
      }
    }
    val listening = launch {
      client.transcribe(assistant, audio.record().onEach { level = loudness(it) }).collect {
        when (it) {
          // It never says that someone began, so silence can't be told from a long sentence.
          Transcription.EndsItself -> giveUpAfter(LONGEST)
          Transcription.Started -> began.complete(Unit)
          Transcription.Ended -> {
            level = 0f
            transcribing = true
          }
          is Transcription.Heard -> heard.complete(it.text)
        }
      }
      heard.complete(null)
    }
    // Home Assistant waits longer for a first word than a person expects to be listened to.
    if (patience == null) giveUpAfter(PATIENCE)
    try {
      heard.await()
    } finally {
      listening.cancel()
      patience?.cancel()
    }
  }

  override suspend fun speak(text: String) {
    val assistant = pipeline ?: return
    if (text.isBlank() || !speaks) return
    try {
      val wav = client.speech(assistant, text) ?: return
      audio.play(PcmSound.ofWav(wav))
    } catch (e: CancellationException) {
      throw e
    } catch (e: SpeechUnavailable) {
      throw e
    } catch (_: Exception) {
      throw SpeechUnavailable("Home Assistant couldn't read the reply aloud. It is in the chat.")
    }
  }

  private companion object {
    val PATIENCE = 8.seconds
    val LONGEST = 60.seconds
    const val VOICE_SETTINGS = "/config/voice-assistants/assistants"
  }
}

/**
 * How loud [pcm] (16-bit little-endian) is to the ear: 0 for a quiet room, 1 for a raised voice.
 */
internal fun loudness(pcm: ByteArray): Float {
  val samples = pcm.size / 2
  if (samples == 0) return 0f
  var sum = 0.0
  for (i in 0 until samples) {
    val sample = ((pcm[2 * i + 1].toInt() shl 8) or (pcm[2 * i].toInt() and 0xff)).toDouble()
    sum += sample * sample
  }
  val rms = sqrt(sum / samples) / 32768
  if (rms <= 0) return 0f
  return ((20 * log10(rms) + 50) / 35).toFloat().coerceIn(0f, 1f)
}

/** Uncompressed little-endian sound: [data] in [bits]-bit samples. */
class PcmSound(val rate: Int, val channels: Int, val bits: Int, val data: ByteArray) {
  companion object {
    /**
     * The sound in a WAV file. One written while it was still being spoken doesn't know its length
     * and says zero or the largest number there is: then it is all that follows.
     */
    fun ofWav(wav: ByteArray): PcmSound {
      fun tag(at: Int) = wav.decodeToString(at, at + 4)
      fun short(at: Int) = (wav[at].toInt() and 0xff) or ((wav[at + 1].toInt() and 0xff) shl 8)
      fun int(at: Int) = short(at) or (short(at + 2) shl 16)
      require(wav.size > 12 && tag(0) == "RIFF" && tag(8) == "WAVE") { "not a WAV file" }
      var at = 12
      var format: Int? = null
      while (at + 8 <= wav.size) {
        val size = int(at + 4)
        val body = at + 8
        when (tag(at)) {
          "fmt " -> {
            require(body + 16 <= wav.size) { "a WAV file cut short" }
            format = body
          }
          "data" -> {
            val f = requireNotNull(format) { "a WAV file with no format" }
            val rest = wav.size - body
            val length = if (size in 1..rest) size else rest
            return PcmSound(
              rate = int(f + 4),
              channels = short(f + 2),
              bits = short(f + 14),
              data = wav.copyOfRange(body, body + length),
            )
          }
        }
        require(size >= 0 && size <= wav.size - body) { "a WAV file cut short" }
        at = body + size + (size and 1)
      }
      error("a WAV file with no sound")
    }
  }
}
