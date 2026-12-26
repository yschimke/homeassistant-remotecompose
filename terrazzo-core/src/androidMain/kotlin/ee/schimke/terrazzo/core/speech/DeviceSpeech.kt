package ee.schimke.terrazzo.core.speech

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.annotation.ChecksSdkIntAtLeast
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine

/** The microphone, its recognizer or the voice can't be used; [message] tells the person why. */
class DeviceSpeechException(message: String) : Exception(message)

/**
 * The device's own speech recognizer and voice, so talking works with nothing to set up in Home
 * Assistant. Recognition stays on the device where Android offers that; otherwise its speech
 * service hears it. Call on the main thread; [close] when the window goes.
 */
class DeviceSpeech(private val context: Context) : AutoCloseable {
  private val audio = context.getSystemService(AudioManager::class.java)
  private var voice: TextToSpeech? = null
  private var voiceReady: CompletableDeferred<Boolean>? = null

  /**
   * What the person says, or null when they say nothing. [request] adds to what the recognizer is
   * asked: a car's microphone in place of the device's. [onLevel] hears how loud they are, 0 to 1.
   */
  suspend fun listen(
    request: Intent.() -> Unit = {},
    onLevel: (Float) -> Unit = {},
    onPartial: (String) -> Unit = {},
  ): String? {
    val recognizer =
      if (onDevice(context)) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
      else SpeechRecognizer.createSpeechRecognizer(context)
    try {
      return suspendCancellableCoroutine { waiting ->
        recognizer.setRecognitionListener(
          object : RecognitionListener {
            override fun onPartialResults(partial: Bundle) {
              partial.words()?.let(onPartial)
            }

            override fun onResults(results: Bundle) {
              if (waiting.isActive) waiting.resume(results.words())
            }

            override fun onError(error: Int) {
              if (!waiting.isActive) return
              when (error) {
                // Nothing was said: the conversation is over.
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> waiting.resume(null)
                else -> waiting.resumeWithException(DeviceSpeechException(problem(error)))
              }
            }

            override fun onReadyForSpeech(params: Bundle?) = Unit

            override fun onBeginningOfSpeech() = Unit

            // Android gives no range; its recognizers go from about -2 in quiet to 10.
            override fun onRmsChanged(rmsdB: Float) = onLevel(((rmsdB + 2) / 12).coerceIn(0f, 1f))

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() = Unit

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
          },
        )
        recognizer.startListening(
          Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(
              RecognizerIntent.EXTRA_LANGUAGE_MODEL,
              RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .apply(request),
        )
      }
    } finally {
      recognizer.destroy()
    }
  }

  /** Says [text], returning once it was said; cancelling stops it. */
  suspend fun speak(text: String) {
    if (text.isBlank()) return
    val tts =
      voice() ?: throw DeviceSpeechException("This device has no voice to read replies with.")
    val focus =
      AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(ATTRIBUTES)
        .build()
    audio.requestAudioFocus(focus)
    try {
      // The engine refuses a longer text outright.
      text.chunked(TextToSpeech.getMaxSpeechInputLength() - 1).forEach { say(tts, it) }
    } finally {
      tts.stop()
      audio.abandonAudioFocusRequest(focus)
    }
  }

  private suspend fun say(tts: TextToSpeech, text: String) {
    val id = UUID.randomUUID().toString()
    suspendCancellableCoroutine { waiting ->
      fun done(utterance: String?) {
        if (utterance == id && waiting.isActive) waiting.resume(Unit)
      }
      tts.setOnUtteranceProgressListener(
        object : UtteranceProgressListener() {
          override fun onStart(utteranceId: String?) = Unit

          override fun onDone(utteranceId: String?) = done(utteranceId)

          @Deprecated("Deprecated in Java")
          override fun onError(utteranceId: String?) = done(utteranceId)

          override fun onError(utteranceId: String?, errorCode: Int) = done(utteranceId)

          override fun onStop(utteranceId: String?, interrupted: Boolean) = done(utteranceId)
        },
      )
      if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) done(id)
    }
  }

  private suspend fun voice(): TextToSpeech? {
    val ready =
      voiceReady
        ?: CompletableDeferred<Boolean>().also { started ->
          voiceReady = started
          voice =
            TextToSpeech(context) { started.complete(it == TextToSpeech.SUCCESS) }
              .apply { setAudioAttributes(ATTRIBUTES) }
        }
    return voice.takeIf { ready.await() }
  }

  override fun close() {
    voice?.shutdown()
    voice = null
    voiceReady = null
  }

  private fun Bundle.words(): String? =
    getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf {
      it.isNotBlank()
    }

  private fun problem(error: Int): String =
    when (error) {
      SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
        "Allow Terrazzo to use the microphone to talk."
      SpeechRecognizer.ERROR_NETWORK,
      SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
      SpeechRecognizer.ERROR_SERVER,
      SpeechRecognizer.ERROR_SERVER_DISCONNECTED ->
        "The device's speech service can't be reached. Try again."
      SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
      SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
        "The device's speech service doesn't have your language yet."
      else -> "Couldn't listen. Try again."
    }

  companion object {
    private val ATTRIBUTES =
      AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.S)
    private fun onDevice(context: Context): Boolean =
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    /** Whether this device has a speech recognizer at all: without one there is no mic button. */
    fun available(context: Context): Boolean =
      SpeechRecognizer.isRecognitionAvailable(context) || onDevice(context)
  }
}
