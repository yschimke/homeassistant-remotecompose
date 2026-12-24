package ee.schimke.terrazzo.car

import android.Manifest.permission.RECORD_AUDIO
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.speech.RecognizerIntent
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.annotation.RequiresPermission
import androidx.car.app.CarContext
import androidx.car.app.media.CarAudioRecord
import androidx.core.content.ContextCompat
import ee.schimke.terrazzo.core.speech.DeviceSpeech
import ee.schimke.terrazzo.core.speech.DeviceSpeechException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Talking to the home in a car: the car's microphone, and the device's recognizer and voice. */
interface CarVoice : AutoCloseable {
  /** Whether questions can be spoken here; without it the car offers the prepared ones. */
  val canListen: Boolean

  val allowed: Boolean

  /** What the person says, or null when they say nothing. */
  suspend fun listen(): String?

  suspend fun speak(text: String)
}

/**
 * [CarVoice] with the car's own microphone, which the car opens only while its driver can see that
 * it listens. Android's recognizer can hear anything but the device's microphone only since 13.
 */
class CarContextVoice(private val carContext: CarContext) : CarVoice {
  private val speech = DeviceSpeech(carContext)

  override val canListen: Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && DeviceSpeech.available(carContext)

  override val allowed: Boolean
    get() = ContextCompat.checkSelfPermission(carContext, RECORD_AUDIO) == PERMISSION_GRANTED

  @RequiresPermission(RECORD_AUDIO)
  override suspend fun listen(): String? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    val audio = carContext.getSystemService(AudioManager::class.java)
    val focus =
      AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
        .setAudioAttributes(
          AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build(),
        )
        .build()
    if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
      throw DeviceSpeechException("The car is using its microphone. Try again.")
    val (heard, spoken) = ParcelFileDescriptor.createPipe()
    // A recognizer that stops reading must not hold the microphone: a full pipe is waited for.
    Os.fcntlInt(spoken.fileDescriptor, OsConstants.F_SETFL, OsConstants.O_NONBLOCK)
    val microphone = CarAudioRecord.create(carContext)
    try {
      return coroutineScope {
        microphone.startRecording()
        val recording =
          launch(Dispatchers.IO) {
            spoken.use { out ->
              val buffer = ByteArray(CarAudioRecord.AUDIO_CONTENT_BUFFER_SIZE)
              try {
                while (isActive) {
                  // -1: the driver dismissed the microphone.
                  val read = microphone.read(buffer, 0, buffer.size)
                  if (read < 0) break
                  out.send(buffer, read)
                }
              } catch (_: ErrnoException) {
                // The recognizer has heard enough and closed its end.
              } catch (_: IllegalStateException) {
                // Stopped from the other side, by the timeout or the answer.
              }
            }
          }
        // A recognizer that never hears the end of it (a loud road) gets one: the sound stops.
        val limit = launch {
          delay(LONGEST_QUESTION)
          recording.cancel()
        }
        try {
          speech.listen(
            request = {
              putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, heard)
              putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
              putExtra(
                RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING,
                AudioFormat.ENCODING_PCM_16BIT,
              )
              putExtra(
                RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE,
                CarAudioRecord.AUDIO_CONTENT_SAMPLING_RATE,
              )
            },
          )
        } finally {
          limit.cancel()
          recording.cancel()
          microphone.stopRecording()
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: DeviceSpeechException) {
      throw e
    } catch (_: Exception) {
      throw DeviceSpeechException("The car's microphone can't be used. Try again.")
    } finally {
      heard.close()
      audio.abandonAudioFocusRequest(focus)
    }
  }

  override suspend fun speak(text: String) = speech.speak(text)

  override fun close() = speech.close()

  private companion object {
    val LONGEST_QUESTION = 15.seconds
  }
}

/** Writes [count] bytes of [bytes] to this non-blocking pipe, as fast as they are read there. */
internal suspend fun ParcelFileDescriptor.send(bytes: ByteArray, count: Int) {
  var sent = 0
  while (sent < count) {
    try {
      sent += Os.write(fileDescriptor, bytes, sent, count - sent)
    } catch (e: ErrnoException) {
      if (e.errno != OsConstants.EAGAIN) throw e
      delay(20.milliseconds)
    }
  }
}
