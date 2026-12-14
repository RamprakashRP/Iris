package com.ramprakash.iris.audio

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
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
import androidx.core.app.ActivityCompat
import java.util.Locale
import java.util.UUID
import kotlin.math.sqrt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class ListenMode(val label: String) {
  PUSH_TO_TALK("Tap / Button"),
  WAKE_WORD("VAD + Hey Iris"),
  CONTINUOUS("VAD Hands-Free"),
}

data class AudioUiState(
    val isListening: Boolean = false,
    val isVadArmed: Boolean = false,
    val isFollowUpWindow: Boolean = false,
    val isSpeaking: Boolean = false,
    val bluetoothScoConnected: Boolean = false,
    val micLevel: Float = 0f,
    val partialTranscript: String = "",
    val ttsReady: Boolean = false,
    val error: String? = null,
)

/**
 * Handles voice I/O for Iris:
 * - Silent offline RMS Voice Activity Detection (M2.4) using AudioRecord or M2.2 glasses PCM stream
 *   to avoid continuous SpeechRecognizer restart beeps and battery waste.
 * - One-shot Android SpeechRecognizer capture with Bluetooth HFP/SCO routing.
 * - Automatic follow-up listening window (M2.3) when Iris's reply ends with a question.
 * - Android TextToSpeech playback with instant interrupt.
 */
class IrisAudioController(
    context: Context,
    private val onFinalTranscript: (String) -> Unit,
) {
  companion object {
    private const val TAG = "IrisAudioController"
    private const val SAMPLE_RATE = 16_000
    private const val FRAME_SAMPLES = 480 // 30ms @ 16kHz
    private const val SPEECH_ONSET_FRAMES = 5 // ~150ms sustained voice
    private const val MIN_RMS_THRESHOLD = 650.0
  }

  private val appContext = context.applicationContext
  private val mainHandler = Handler(Looper.getMainLooper())
  private val audioManager = appContext.getSystemService(AudioManager::class.java)

  private val _state = MutableStateFlow(AudioUiState())
  val state: StateFlow<AudioUiState> = _state.asStateFlow()

  private var speechRecognizer: SpeechRecognizer? = null
  private var tts: TextToSpeech? = null
  private var continuousLoop = false
  private var useWakeWordFilter = false
  private var suppressWakeFilterOnce = false
  private var pendingFollowUp = false
  private var wakeWord = "hey iris"

  @Volatile private var externalPcmActive = false
  @Volatile private var vadRunning = false
  private var vadThread: Thread? = null
  private var noiseFloor = 220.0
  private var consecutiveSpeechFrames = 0
  private var clientErrorRetries = 0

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
                    mainHandler.post { handleSpeechPlaybackComplete() }
                  }

                  @Deprecated("Deprecated in Java")
                  @Suppress("OVERRIDE_DEPRECATION")
                  override fun onError(utteranceId: String?) {
                    pendingFollowUp = false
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

  private fun handleSpeechPlaybackComplete() {
    if (pendingFollowUp) {
      pendingFollowUp = false
      suppressWakeFilterOnce = true
      _state.update { it.copy(isFollowUpWindow = true) }
      playTone(ToneGenerator.TONE_PROP_BEEP)
      beginRecognizerInternal(silenceMillis = 1600L)
      return
    }
    if (continuousLoop) {
      armVadMonitor()
    }
  }

  fun setWakeWord(word: String) {
    wakeWord = word.trim().lowercase(Locale.US).ifEmpty { "hey iris" }
  }

  fun setExternalPcmSourceActive(active: Boolean) {
    externalPcmActive = active
    if (active && vadRunning) {
      // Stop local AudioRecord thread; glasses PCM frames will drive VAD instead.
      stopLocalAudioRecordThread()
      if (continuousLoop && !_state.value.isListening && !_state.value.isSpeaking) {
        _state.update { it.copy(isVadArmed = true) }
      }
    } else if (!active && continuousLoop && !_state.value.isListening && !_state.value.isSpeaking) {
      armVadMonitor()
    }
  }

  /** Feeds 16kHz mono PCM samples from M2.2 glasses stream into the local VAD gate (M2.4). */
  fun onExternalPcmFrame(samples: ShortArray) {
    if (!externalPcmActive || !continuousLoop || _state.value.isListening || _state.value.isSpeaking) {
      return
    }
    processVadFrame(samples)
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
    suppressWakeFilterOnce = false
    mainHandler.post {
      stopSpeakingInternal()
      if (continuousLoop) {
        // Silent offline VAD gate: avoids continuous SpeechRecognizer restart beeps.
        armVadMonitor()
      } else {
        disarmVadMonitor()
        playTone(ToneGenerator.TONE_PROP_BEEP)
        beginRecognizerInternal()
      }
    }
  }

  fun stopListening() {
    continuousLoop = false
    pendingFollowUp = false
    suppressWakeFilterOnce = false
    disarmVadMonitor()
    mainHandler.post {
      speechRecognizer?.cancel()
      _state.update {
        it.copy(
            isListening = false,
            isFollowUpWindow = false,
            isVadArmed = false,
            micLevel = 0f,
            partialTranscript = "",
        )
      }
    }
  }

  fun speak(text: String, expectFollowUp: Boolean = false) {
    if (text.isBlank()) return
    pendingFollowUp = expectFollowUp
    disarmVadMonitor()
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
    pendingFollowUp = false
    mainHandler.post { stopSpeakingInternal() }
  }

  private fun stopSpeakingInternal() {
    pendingFollowUp = false
    tts?.stop()
    _state.update { it.copy(isSpeaking = false) }
  }

  private fun armVadMonitor() {
    if (!continuousLoop || _state.value.isListening || _state.value.isSpeaking) return
    consecutiveSpeechFrames = 0
    _state.update { it.copy(isVadArmed = true, error = null) }

    if (externalPcmActive) {
      // Driven externally via onExternalPcmFrame() from M2.2 glasses stream.
      return
    }
    if (vadRunning) return

    if (
        ActivityCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
    ) {
      _state.update { it.copy(isVadArmed = false, error = "Microphone permission required for VAD.") }
      return
    }

    vadRunning = true
    vadThread =
        Thread(
                {
                  runLocalAudioRecordVad()
                },
                "IrisLocalVad",
            )
            .apply { start() }
  }

  private fun disarmVadMonitor() {
    stopLocalAudioRecordThread()
    _state.update { it.copy(isVadArmed = false, micLevel = 0f) }
  }

  private fun stopLocalAudioRecordThread() {
    vadRunning = false
    vadThread?.let { t ->
      runCatching { t.join(250L) }
    }
    vadThread = null
  }

  private fun runLocalAudioRecordVad() {
    val minBuf =
        AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
    if (minBuf <= 0) {
      vadRunning = false
      _state.update { it.copy(isVadArmed = false, error = "AudioRecord unavailable for VAD.") }
      return
    }

    var record: AudioRecord? = null
    try {
      record =
          AudioRecord(
              MediaRecorder.AudioSource.VOICE_RECOGNITION,
              SAMPLE_RATE,
              AudioFormat.CHANNEL_IN_MONO,
              AudioFormat.ENCODING_PCM_16BIT,
              maxOf(minBuf, FRAME_SAMPLES * 4),
          )
      if (record.state != AudioRecord.STATE_INITIALIZED) {
        _state.update { it.copy(isVadArmed = false, error = "Failed to initialize local VAD mic.") }
        return
      }
      record.startRecording()
      val buf = ShortArray(FRAME_SAMPLES)
      while (vadRunning && continuousLoop) {
        val read = record.read(buf, 0, buf.size)
        if (read > 0) {
          val slice = if (read == buf.size) buf else buf.copyOf(read)
          if (processVadFrame(slice)) {
            break
          }
        }
      }
    } catch (e: Exception) {
      Log.w(TAG, "Local VAD error", e)
    } finally {
      vadRunning = false
      runCatching { record?.stop() }
      runCatching { record?.release() }
    }
  }

  /** Returns true once sustained speech onset is detected. */
  private fun processVadFrame(samples: ShortArray): Boolean {
    var sum = 0.0
    for (s in samples) {
      val v = s.toDouble()
      sum += v * v
    }
    val rms = sqrt(sum / samples.size)
    val level = (rms / 6000.0).toFloat().coerceIn(0f, 1f)
    _state.update { it.copy(micLevel = level) }

    val threshold = maxOf(MIN_RMS_THRESHOLD, noiseFloor * 2.6)
    if (rms > threshold) {
      consecutiveSpeechFrames += 1
      if (consecutiveSpeechFrames >= SPEECH_ONSET_FRAMES) {
        consecutiveSpeechFrames = 0
        vadRunning = false
        mainHandler.post {
          _state.update { it.copy(isVadArmed = false, micLevel = 0f) }
          if (!useWakeWordFilter) {
            playTone(ToneGenerator.TONE_PROP_BEEP)
          }
          beginRecognizerInternal()
        }
        return true
      }
    } else {
      consecutiveSpeechFrames = 0
      // Slow adaptive ambient floor update during silence.
      noiseFloor = (noiseFloor * 0.96 + rms * 0.04).coerceIn(120.0, 900.0)
    }
    return false
  }

  private fun beginRecognizerInternal(silenceMillis: Long = 1400L) {
    if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
      _state.update { it.copy(error = "Speech recognition service unavailable on device.") }
      return
    }

    val hadActiveVad = vadRunning || vadThread != null
    val hadScoBefore = _state.value.bluetoothScoConnected
    disarmVadMonitor()
    val scoNow = routeGlassesScoIfAvailable()
    val needsAudioSettle = hadActiveVad || (!hadScoBefore && scoNow)

    val launch = Runnable {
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
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, silenceMillis)
          }

      runCatching {
            speechRecognizer?.startListening(intent)
            _state.update { it.copy(isListening = true, error = null) }
          }
          .onFailure { e ->
            Log.e(TAG, "SpeechRecognizer start failed", e)
            _state.update {
              it.copy(
                  isListening = false,
                  isFollowUpWindow = false,
                  error = "Mic start failed: ${e.message}",
              )
            }
          }
    }

    if (needsAudioSettle) {
      // Allow AudioRecord release / BT SCO routing to settle so Samsung SpeechRecognizer avoids ERROR_CLIENT (5).
      mainHandler.postDelayed(launch, 140L)
    } else {
      launch.run()
    }
  }

  private fun createListener(): RecognitionListener =
      object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
          clientErrorRetries = 0
        }

        override fun onBeginningOfSpeech() {}

        override fun onRmsChanged(rmsdB: Float) {}

        override fun onBufferReceived(buffer: ByteArray?) {}

        override fun onEndOfSpeech() {
          _state.update { it.copy(isListening = false) }
        }

        override fun onError(error: Int) {
          suppressWakeFilterOnce = false
          _state.update {
            it.copy(isListening = false, isFollowUpWindow = false, partialTranscript = "")
          }
          val isClientBusyError =
              error == SpeechRecognizer.ERROR_CLIENT ||
                  error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
          if (isClientBusyError) {
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
            if (!continuousLoop && clientErrorRetries < 1 && !_state.value.isSpeaking) {
              clientErrorRetries += 1
              mainHandler.postDelayed({ beginRecognizerInternal() }, 220L)
              return
            }
          }

          val recoverable =
              error == SpeechRecognizer.ERROR_NO_MATCH ||
                  error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                  isClientBusyError
          if (continuousLoop && recoverable && !_state.value.isSpeaking) {
            mainHandler.postDelayed({ armVadMonitor() }, if (isClientBusyError) 450L else 300L)
          } else if (!recoverable) {
            _state.update { it.copy(error = "Speech error code: $error") }
          } else if (isClientBusyError) {
            _state.update {
              it.copy(error = "Voice recognizer busy (code $error) — tap Talk again.")
            }
          }
        }

        override fun onResults(results: Bundle?) {
          clientErrorRetries = 0
          val bypassWakeOnce = suppressWakeFilterOnce
          suppressWakeFilterOnce = false
          _state.update {
            it.copy(isListening = false, isFollowUpWindow = false, partialTranscript = "")
          }
          val text =
              results
                  ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                  ?.firstOrNull()
                  ?.trim()
                  .orEmpty()

          if (text.isNotEmpty()) {
            val payload = if (bypassWakeOnce) text else extractAfterWakeWordIfNeeded(text)
            if (payload != null) {
              playTone(ToneGenerator.TONE_PROP_ACK)
              onFinalTranscript(payload)
              return
            }
          }
          if (continuousLoop && !_state.value.isSpeaking) {
            mainHandler.postDelayed({ armVadMonitor() }, 250L)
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
    pendingFollowUp = false
    disarmVadMonitor()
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
