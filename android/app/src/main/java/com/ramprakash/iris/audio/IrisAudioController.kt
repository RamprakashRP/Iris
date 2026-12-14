package com.ramprakash.iris.audio

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class ListenMode(val label: String) {
  PUSH_TO_TALK("Tap to Talk"),
  WAKE_WORD("Wake Word (Hey Iris)"),
  CONTINUOUS("Always Listen"),
}

data class AudioUiState(
    val isListening: Boolean = false,
    val isSpeaking: Boolean = false,
    val bluetoothScoConnected: Boolean = false,
    val partialTranscript: String = "",
    val ttsReady: Boolean = false,
    val error: String? = null,
)

/**
 * Handles Android SpeechRecognizer (with optional Bluetooth HFP/SCO routing to glasses mic),
 * wake-word filtering, audio chimes, and Android TTS playback to the glasses speakers.
 */
class IrisAudioController(
    context: Context,
    private val onFinalTranscript: (String) -> Unit,
) {
  companion object {
    private const val TAG = "IrisAudioController"
  }

  private val appContext = context.applicationContext
  private val mainHandler = Handler(Looper.getMainLooper())
  private val audioManager = appContext.getSystemService(AudioManager::class.java)

  private val _state = MutableStateFlow(AudioUiState())
  val state: StateFlow<AudioUiState> = _state.asStateFlow()

  private var speechRecognizer: SpeechRecognizer? = null
  private var tts: TextToSpeech? = null
  private var continuousLoop = false
  private var wakeWord = "hey iris"

  init {
    initTts()
  }

  private fun initTts() {
    tts =
        TextToSpeech(appContext) { status ->
          if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.US
            tts?.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            tts?.setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {
                  override fun onStart(utteranceId: String?) {
                    _state.update { it.copy(isSpeaking = true) }
                  }

                  override fun onDone(utteranceId: String?) {
                    _state.update { it.copy(isSpeaking = false) }
                    if (continuousLoop) {
                      mainHandler.postDelayed({ beginRecognizerInternal() }, 250L)
                    }
                  }

                  @Deprecated("Deprecated in Java")
                  override fun onError(utteranceId: String?) {
                    _state.update { it.copy(isSpeaking = false) }
                  }
                },
            )
            _state.update { it.copy(ttsReady = true) }
          } else {
            _state.update { it.copy(error = "Android TTS initialization failed ($status).") }
          }
        }
  }

  fun setWakeWord(word: String) {
    wakeWord = word.trim().lowercase(Locale.US).ifEmpty { "hey iris" }
  }

  fun routeGlassesScoIfAvailable(): Boolean {
    val scoDevice =
        runCatching {
              audioManager.availableCommunicationDevices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
              }
            }
            .getOrNull()
    if (scoDevice == null) {
      _state.update { it.copy(bluetoothScoConnected = false) }
      return false
    }
    return runCatching {
          audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
          val ok = audioManager.setCommunicationDevice(scoDevice)
          _state.update { it.copy(bluetoothScoConnected = ok) }
          ok
        }
        .getOrElse {
          Log.w(TAG, "Failed to route BT SCO", it)
          _state.update { it.copy(bluetoothScoConnected = false) }
          false
        }
  }

  fun clearAudioRoute() {
    runCatching {
      audioManager.clearCommunicationDevice()
      audioManager.mode = AudioManager.MODE_NORMAL
    }
    _state.update { it.copy(bluetoothScoConnected = false) }
  }

  fun startListening(continuous: Boolean, useWakeWord: Boolean) {
    continuousLoop = continuous || useWakeWord
    this.useWakeWordFilter = useWakeWord
    mainHandler.post {
      stopSpeakingInternal()
      playTone(ToneGenerator.TONE_PROP_BEEP)
      beginRecognizerInternal()
    }
  }

  private var useWakeWordFilter = false

  fun stopListening() {
    continuousLoop = false
    mainHandler.post {
      speechRecognizer?.cancel()
      _state.update { it.copy(isListening = false, partialTranscript = "") }
    }
  }

  fun speak(text: String) {
    if (text.isBlank()) return
    mainHandler.post {
      // Release HFP SCO briefly so A2DP plays crisp stereo audio through glasses if supported.
      if (_state.value.bluetoothScoConnected) {
        clearAudioRoute()
      }
      val utteranceId = UUID.randomUUID().toString()
      tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
    }
  }

  fun stopSpeaking() {
    mainHandler.post { stopSpeakingInternal() }
  }

  private fun stopSpeakingInternal() {
    tts?.stop()
    _state.update { it.copy(isSpeaking = false) }
  }

  private fun beginRecognizerInternal() {
    if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
      _state.update { it.copy(error = "Speech recognition service unavailable on device.") }
      return
    }

    routeGlassesScoIfAvailable()

    if (speechRecognizer == null) {
      speechRecognizer =
          SpeechRecognizer.createSpeechRecognizer(appContext).apply {
            setRecognitionListener(createListener())
          }
    }

    val intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
          putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
          putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
          putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
          putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1400L)
        }

    runCatching {
          speechRecognizer?.startListening(intent)
          _state.update { it.copy(isListening = true, error = null) }
        }
        .onFailure { e ->
          Log.e(TAG, "SpeechRecognizer start failed", e)
          _state.update { it.copy(isListening = false, error = "Mic start failed: ${e.message}") }
        }
  }

  private fun createListener(): RecognitionListener =
      object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}

        override fun onBeginningOfSpeech() {}

        override fun onRmsChanged(rmsdB: Float) {}

        override fun onBufferReceived(buffer: ByteArray?) {}

        override fun onEndOfSpeech() {
          _state.update { it.copy(isListening = false) }
        }

        override fun onError(error: Int) {
          _state.update { it.copy(isListening = false, partialTranscript = "") }
          val recoverable =
              error == SpeechRecognizer.ERROR_NO_MATCH ||
                  error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
          if (continuousLoop && recoverable && !_state.value.isSpeaking) {
            mainHandler.postDelayed({ beginRecognizerInternal() }, 300L)
          } else if (!recoverable) {
            _state.update { it.copy(error = "Speech error code: $error") }
          }
        }

        override fun onResults(results: Bundle?) {
          _state.update { it.copy(isListening = false, partialTranscript = "") }
          val text =
              results
                  ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                  ?.firstOrNull()
                  ?.trim()
                  .orEmpty()

          if (text.isNotEmpty()) {
            val payload = extractAfterWakeWordIfNeeded(text)
            if (payload != null) {
              playTone(ToneGenerator.TONE_PROP_ACK)
              onFinalTranscript(payload)
              return
            }
          }
          if (continuousLoop && !_state.value.isSpeaking) {
            mainHandler.postDelayed({ beginRecognizerInternal() }, 250L)
          }
        }

        override fun onPartialResults(partialResults: Bundle?) {
          val partial =
              partialResults
                  ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                  ?.firstOrNull()
                  .orEmpty()
          _state.update { it.copy(partialTranscript = partial) }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
      }

  private fun extractAfterWakeWordIfNeeded(raw: String): String? {
    if (!useWakeWordFilter) return raw
    val lower = raw.lowercase(Locale.US)
    val idx = lower.indexOf(wakeWord)
    if (idx < 0) return null
    val after = raw.substring(idx + wakeWord.length).trim(' ', ',', '.', ':', ';', '!', '?')
    return after.ifEmpty { null }
  }

  private fun playTone(tone: Int) {
    runCatching {
      val gen = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 60)
      gen.startTone(tone, 120)
      mainHandler.postDelayed({ gen.release() }, 200L)
    }
  }

  fun shutdown() {
    continuousLoop = false
    mainHandler.post {
      speechRecognizer?.destroy()
      speechRecognizer = null
      tts?.stop()
      tts?.shutdown()
      tts = null
      clearAudioRoute()
    }
  }
}
