package ee.schimke.terrazzo.desktop

import ee.schimke.terrazzo.shared.ChatAudio
import ee.schimke.terrazzo.shared.PcmSound
import ee.schimke.terrazzo.shared.SpeechUnavailable
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.LineUnavailableException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/** The computer's own microphone and speakers, as the system's sound settings choose them. */
internal object DesktopAudio : ChatAudio {
  override fun record(): Flow<ByteArray> = flow {
    val line =
      opening("No microphone was found. Connect one, or allow Terrazzo to use it.") {
        AudioSystem.getTargetDataLine(MICROPHONE).apply { open(MICROPHONE) }
      }
    line.use {
      line.start()
      val chunk = ByteArray(CHUNK_BYTES)
      while (true) {
        currentCoroutineContext().ensureActive()
        val read = line.read(chunk, 0, chunk.size)
        if (read > 0) emit(chunk.copyOf(read))
      }
    }
  }
    .flowOn(Dispatchers.IO)

  override suspend fun play(sound: PcmSound) =
    withContext(Dispatchers.IO) {
      // WAV's 8-bit samples are unsigned, its longer ones signed.
      val format =
        AudioFormat(sound.rate.toFloat(), sound.bits, sound.channels, sound.bits > 8, false)
      val line =
        opening("No speaker was found to read the reply with.") {
          AudioSystem.getSourceDataLine(format).apply { open(format) }
        }
      line.use {
        line.start()
        // A fifth of a second at a time, so that interrupting is heard at once.
        val step = (sound.rate / 5) * format.frameSize
        val whole = sound.data.size - sound.data.size % format.frameSize
        for (at in 0 until whole step step) {
          ensureActive()
          line.write(sound.data, at, minOf(step, whole - at))
        }
        line.drain()
      }
    }

  /** Java Sound answers a missing device either way, by its type and the system. */
  private fun <T> opening(problem: String, open: () -> T): T =
    try {
      open()
    } catch (_: LineUnavailableException) {
      throw SpeechUnavailable(problem)
    } catch (_: IllegalArgumentException) {
      throw SpeechUnavailable(problem)
    } catch (_: SecurityException) {
      throw SpeechUnavailable(problem)
    }

  private val MICROPHONE = AudioFormat(16_000f, 16, 1, true, false)

  /** A tenth of a second. */
  private const val CHUNK_BYTES = 3_200
}
