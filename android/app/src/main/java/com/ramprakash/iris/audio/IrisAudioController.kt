package com.ramprakash.iris.audio

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import android.util.Log
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class ListenMode(val label: String) {
  PUSH_TO_TALK("Tap / Button"),
  WAKE_WORD("Hey Iris"),
  CONTINUOUS("Hands-Free"),
}

data class AudioUiState(
    val isListening: Boolean = false,
    val isVadArmed: Boolean = false,
    val isFollowUpWindow: Boolean = false,
    val isSpeaking: Boolean = false,
    val isLiveStreaming: Boolean = false,
    val bluetoothScoConnected: Boolean = false,
    val micLevel: Float = 0f,
    val partialTranscript: String = "",
    val ttsReady: Boolean = false,
    val error: String? = null,
)

/**
 * Handles voice I/O for Iris using direct-mic SpeechRecognizer (avoiding AudioRecord/pipe handoff
 * clipping and mid-sentence cutoffs), epoch-guarded listen lifecycles, wake-word filtering,
 * optional follow-up window (M2.3), and Bluetooth SCO -> A2DP TTS playback.
 */
class IrisAudioController(
    context: Context,
    private val onFinalTranscript: (String) -> Unit,
) {
  companion object {
    private const val TAG = "IrisAudioController"
    private const val SILENCE_MS = 2200L
    private const val MIN_INPUT_MS = 2500L
  }

  private sealed interface WakeMatch {
    data class Query(val text: String) : WakeMatch

    data object WakeWordOnly : WakeMatch

    data object NotFound : WakeMatch
  }

  private val appContext = context.applicationContext
  private val mainHandler = Handler(Looper.getMainLooper())
  private val audioManager = appContext.getSystemService(AudioManager::class.java)

  private val _state = MutableStateFlow(AudioUiState())
  val state: StateFlow<AudioUiState> = _state.asStateFlow()

  private var speechRecognizer: SpeechRecognizer? = null
  private var tts: TextToSpeech? = null
  private var mediaPlayer: MediaPlayer? = null
  private var directRecorder: DirectAudioRecorder? = null
  private var directRecordThread: Thread? = null
  private val liveEngine = LiveDuplexAudioEngine()
  private var speechRate = 1.0f
  private var speechPitch = 1.0f
  private var continuousLoop = false
  private var useWakeWordFilter = false
  private var suppressWakeFilterOnce = false
  private var pendingFollowUp = false
  private var wakeWord = "hey iris"

  // Incremented on every start/stop so stale delayed callbacks can never restart listening.
  @Volatile private var listenEpoch = 0L
  @Volatile private var recognizerSessionId = 0L
  @Volatile private var userCancelled = false
  private var clientErrorRetries = 0
  private var lastPartialTranscript = ""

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
                    Log.d(TAG, "TTS onStart")
                    _state.update { it.copy(isSpeaking = true) }
                  }

                  override fun onDone(utteranceId: String?) {
                    Log.d(TAG, "TTS onDone")
                    _state.update { it.copy(isSpeaking = false) }
                    val epoch = listenEpoch
                    mainHandler.post { handleSpeechPlaybackComplete(epoch) }
                  }

                  @Deprecated("Deprecated in Java")
                  @Suppress("OVERRIDE_DEPRECATION")
                  override fun onError(utteranceId: String?) {
                    Log.w(TAG, "TTS onError")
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

  private fun handleSpeechPlaybackComplete(epoch: Long) {
    if (userCancelled || epoch != listenEpoch) return
    if (pendingFollowUp) {
      pendingFollowUp = false
      suppressWakeFilterOnce = true
      _state.update { it.copy(isFollowUpWindow = true) }
      beginRecognizerInternal(epoch, playStartTone = true)
      return
    }
    if (continuousLoop) {
      scheduleRestart(epoch, delayMs = 300L)
    }
  }

  fun setWakeWord(word: String) {
    wakeWord = word.trim().lowercase(Locale.US).ifEmpty { "hey iris" }
  }

  fun clearError() {
    _state.update { it.copy(error = null) }
  }

  fun setSpeechStyle(rate: Float, pitch: Float = 1.0f) {
    speechRate = rate.coerceIn(0.7f, 1.5f)
    speechPitch = pitch.coerceIn(0.8f, 1.25f)
    tts?.setSpeechRate(speechRate)
    tts?.setPitch(speechPitch)
  }

  fun setExternalPcmSourceActive(@Suppress("UNUSED_PARAMETER") active: Boolean) {
    // Reserved for M2.2 telemetry display; direct SpeechRecognizer handles STT capture cleanly.
  }

  fun onExternalPcmFrame(@Suppress("UNUSED_PARAMETER") samples: ShortArray) {}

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
    val epoch = ++listenEpoch
    userCancelled = false
    clientErrorRetries = 0
    continuousLoop = continuous || useWakeWord
    this.useWakeWordFilter = useWakeWord
    suppressWakeFilterOnce = false
    pendingFollowUp = false
    mainHandler.post {
      if (epoch != listenEpoch || userCancelled) return@post
      stopSpeakingInternal()
      beginRecognizerInternal(epoch, playStartTone = !continuousLoop)
    }
  }

  fun stopListening() {
    userCancelled = true
    listenEpoch += 1
    recognizerSessionId += 1
    continuousLoop = false
    pendingFollowUp = false
    suppressWakeFilterOnce = false
    lastPartialTranscript = ""
    directRecorder?.cancel()
    directRecordThread?.interrupt()
    directRecordThread = null
    mainHandler.post {
      runCatching {
        speechRecognizer?.cancel()
        speechRecognizer?.destroy()
      }
      speechRecognizer = null
      if (!_state.value.isSpeaking && !_state.value.isLiveStreaming) {
        clearAudioRoute()
      }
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

  /**
   * Captures a direct 16kHz WAV clip bypassing Android SpeechRecognizer (Module 4 M4.1).
   */
  fun captureRawAudioQuery(onCapturedWav: (ByteArray) -> Unit) {
    val epoch = ++listenEpoch
    userCancelled = false
    continuousLoop = false
    pendingFollowUp = false
    suppressWakeFilterOnce = false

    mainHandler.post {
      if (epoch != listenEpoch || userCancelled) return@post
      stopSpeakingInternal()
      directRecorder?.cancel()
      runCatching {
        speechRecognizer?.cancel()
        speechRecognizer?.destroy()
      }
      speechRecognizer = null

      val hadSco = _state.value.bluetoothScoConnected
      val scoNow = routeGlassesScoIfAvailable()
      val settleMs = if (!hadSco && scoNow) 180L else 0L

      mainHandler.postDelayed(
          {
            if (epoch != listenEpoch || userCancelled) return@postDelayed
            playTone(ToneGenerator.TONE_PROP_BEEP)
            _state.update {
              it.copy(
                  isListening = true,
                  isVadArmed = false,
                  partialTranscript = "Recording high-accuracy audio...",
                  error = null,
              )
            }
            val recorder = DirectAudioRecorder()
            directRecorder = recorder
            val t =
                Thread(
                    {
                      val wav =
                          recorder.recordWav(useCommunicationSource = scoNow) { lvl ->
                            _state.update { it.copy(micLevel = lvl) }
                          }
                      mainHandler.post {
                        _state.update {
                          it.copy(isListening = false, micLevel = 0f, partialTranscript = "")
                        }
                        if (epoch == listenEpoch && !userCancelled && wav != null) {
                          playTone(ToneGenerator.TONE_PROP_ACK)
                          onCapturedWav(wav)
                        }
                      }
                    },
                    "IrisDirectAudio",
                )
            directRecordThread = t
            t.start()
          },
          settleMs,
      )
    }
  }

  /**
   * Plays Cloud TTS audio bytes (WAV / MP3) returned by the bridge server over A2DP glasses
   * speakers (Module 4 M4.3), falling back to Android TextToSpeech if decoding fails.
   */
  fun playEncodedSpeech(
      audioBase64: String,
      mimeType: String,
      fallbackText: String,
      expectFollowUp: Boolean = false,
  ) {
    val bytes = runCatching { Base64.decode(audioBase64, Base64.DEFAULT) }.getOrNull()
    if (bytes == null || bytes.isEmpty()) {
      speak(fallbackText, expectFollowUp)
      return
    }

    val epoch = listenEpoch
    pendingFollowUp = expectFollowUp
    recognizerSessionId += 1

    mainHandler.post {
      if (epoch != listenEpoch || userCancelled) return@post
      runCatching {
        speechRecognizer?.cancel()
        speechRecognizer?.destroy()
      }
      speechRecognizer = null
      _state.update { it.copy(isListening = false, isVadArmed = false, isSpeaking = true) }

      val hadSco = _state.value.bluetoothScoConnected
      if (hadSco) {
        clearAudioRoute()
      }

      val startPlayback = Runnable {
        if (epoch != listenEpoch || userCancelled) return@Runnable
        val ext = if (mimeType.contains("mpeg", ignoreCase = true) || mimeType.contains("mp3", ignoreCase = true)) "mp3" else "wav"
        val outFile = File(appContext.cacheDir, "iris_tts_reply.$ext")
        runCatching {
              outFile.writeBytes(bytes)
              mediaPlayer?.release()
              val mp =
                  MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    setDataSource(outFile.absolutePath)
                    setOnCompletionListener { player ->
                      runCatching { player.release() }
                      if (mediaPlayer === player) mediaPlayer = null
                      _state.update { it.copy(isSpeaking = false) }
                      handleSpeechPlaybackComplete(epoch)
                    }
                    setOnErrorListener { player, _, _ ->
                      runCatching { player.release() }
                      if (mediaPlayer === player) mediaPlayer = null
                      _state.update { it.copy(isSpeaking = false) }
                      speak(fallbackText, expectFollowUp)
                      true
                    }
                    prepare()
                    if (speechRate != 1.0f || speechPitch != 1.0f) {
                      runCatching {
                        playbackParams =
                            PlaybackParams().setSpeed(speechRate).setPitch(speechPitch)
                      }
                    }
                    start()
                  }
              mediaPlayer = mp
            }
            .onFailure { err ->
              Log.w(TAG, "Cloud TTS playback failed, falling back to Android TTS", err)
              _state.update { it.copy(isSpeaking = false) }
              speak(fallbackText, expectFollowUp)
            }
      }

      if (hadSco) {
        mainHandler.postDelayed(startPlayback, 260L)
      } else {
        startPlayback.run()
      }
    }
  }

  /** Starts bidirectional Gemini Live audio streaming over glasses HFP/SCO or device mic (M4.2). */
  fun startLiveAudio(
      scope: CoroutineScope,
      onPcmChunkBase64: (String) -> Unit,
  ) {
    stopListening()
    stopSpeaking()
    userCancelled = false
    val hadSco = _state.value.bluetoothScoConnected
    val scoNow = routeGlassesScoIfAvailable()
    val settleMs = if (!hadSco && scoNow) 200L else 0L
    mainHandler.postDelayed(
        {
          if (userCancelled) return@postDelayed
          _state.update { it.copy(isLiveStreaming = true, isListening = true, error = null) }
          playTone(ToneGenerator.TONE_PROP_BEEP)
          liveEngine.start(
              scope = scope,
              useCommunicationRoute = scoNow,
              onPcmChunkBase64 = onPcmChunkBase64,
              onMicLevel = { lvl -> _state.update { it.copy(micLevel = lvl) } },
          )
        },
        settleMs,
    )
  }

  fun enqueueLiveSpeakerPcm(pcmBase64: String, sampleRate: Int = 24_000) {
    liveEngine.enqueueSpeakerPcm(pcmBase64, sampleRate)
  }

  fun clearLiveSpeakerQueue() {
    liveEngine.clearSpeakerQueue()
  }

  fun stopLiveAudio() {
    liveEngine.stop()
    clearAudioRoute()
    _state.update { it.copy(isLiveStreaming = false, isListening = false, micLevel = 0f) }
  }

  fun speak(text: String, expectFollowUp: Boolean = false) {
    if (text.isBlank()) return
    val epoch = listenEpoch
    pendingFollowUp = expectFollowUp
    recognizerSessionId += 1
    mainHandler.post {
      if (epoch != listenEpoch || userCancelled) return@post
      runCatching {
        speechRecognizer?.cancel()
        speechRecognizer?.destroy()
      }
      speechRecognizer = null
      _state.update { it.copy(isListening = false, isVadArmed = false) }

      val hadSco = _state.value.bluetoothScoConnected
      if (hadSco) {
        clearAudioRoute()
      }
      val startTts = Runnable {
        if (epoch != listenEpoch || userCancelled) return@Runnable
        val utteranceId = UUID.randomUUID().toString()
        val res = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        Log.d(TAG, "speak() len=${text.length} hadSco=$hadSco result=$res")
      }
      if (hadSco) {
        mainHandler.postDelayed(startTts, 260L)
      } else {
        startTts.run()
      }
    }
  }

  fun stopSpeaking() {
    userCancelled = true
    listenEpoch += 1
    recognizerSessionId += 1
    pendingFollowUp = false
    mainHandler.post { stopSpeakingInternal() }
  }

  private fun stopSpeakingInternal() {
    pendingFollowUp = false
    tts?.stop()
    runCatching {
      mediaPlayer?.stop()
      mediaPlayer?.release()
    }
    mediaPlayer = null
    _state.update { it.copy(isSpeaking = false) }
  }

  private fun scheduleRestart(epoch: Long, delayMs: Long) {
    mainHandler.postDelayed(
        {
          if (!userCancelled &&
              epoch == listenEpoch &&
              continuousLoop &&
              !_state.value.isSpeaking &&
              !_state.value.isListening) {
            beginRecognizerInternal(epoch, playStartTone = false)
          }
        },
        delayMs,
    )
  }

  private fun beginRecognizerInternal(epoch: Long, playStartTone: Boolean) {
    if (userCancelled || epoch != listenEpoch) return
    if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
      _state.update { it.copy(error = "Speech recognition service unavailable on device.") }
      return
    }

    val hadScoBefore = _state.value.bluetoothScoConnected
    val scoNow = routeGlassesScoIfAvailable()
    val settleMs = if (!hadScoBefore && scoNow) 180L else 0L

    val launch = Runnable {
      if (userCancelled || epoch != listenEpoch) return@Runnable
      if (playStartTone) {
        playTone(ToneGenerator.TONE_PROP_BEEP)
      }
      val sessionId = ++recognizerSessionId
      if (speechRecognizer == null) {
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
      }
      speechRecognizer?.setRecognitionListener(createListener(epoch, sessionId))

      val intent =
          Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, SILENCE_MS)
            putExtra(
                RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                SILENCE_MS - 300L,
            )
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, MIN_INPUT_MS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
              putStringArrayListExtra(
                  RecognizerIntent.EXTRA_BIASING_STRINGS,
                  arrayListOf("Hey Iris", "Iris", wakeWord),
              )
            }
          }

      runCatching {
            speechRecognizer?.startListening(intent)
            _state.update { it.copy(isListening = true, isVadArmed = continuousLoop, error = null) }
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

    if (settleMs > 0L) {
      mainHandler.postDelayed(launch, settleMs)
    } else {
      launch.run()
    }
  }

  private fun createListener(sessionEpoch: Long, sessionId: Long): RecognitionListener =
      object : RecognitionListener {
        private fun isStale(): Boolean =
            userCancelled || sessionEpoch != listenEpoch || sessionId != recognizerSessionId

        override fun onReadyForSpeech(params: Bundle?) {
          if (isStale()) return
          lastPartialTranscript = ""
          Log.d(TAG, "SpeechRecognizer ready")
        }

        override fun onBeginningOfSpeech() {}

        override fun onRmsChanged(rmsdB: Float) {
          if (isStale()) return
          // SpeechRecognizer emits ~ -2..10 dB; normalize roughly to 0..1 for the live mic bar.
          val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
          _state.update { it.copy(micLevel = norm) }
        }

        override fun onBufferReceived(buffer: ByteArray?) {}

        override fun onEndOfSpeech() {
          if (isStale()) return
          _state.update { it.copy(isListening = false, micLevel = 0f) }
        }

        override fun onError(error: Int) {
          if (isStale()) {
            Log.d(TAG, "Ignoring stale SpeechRecognizer onError=$error")
            return
          }
          val epoch = sessionEpoch
          val rescuedPartial = lastPartialTranscript.trim()
          lastPartialTranscript = ""
          val bypassWakeOnce = suppressWakeFilterOnce
          suppressWakeFilterOnce = false
          _state.update {
            it.copy(
                isListening = false,
                isFollowUpWindow = false,
                micLevel = 0f,
                partialTranscript = "",
            )
          }
          Log.w(TAG, "SpeechRecognizer onError=$error (partial='$rescuedPartial', loop=$continuousLoop)")

          if ((error == SpeechRecognizer.ERROR_NO_MATCH ||
                  error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) &&
              rescuedPartial.isNotEmpty() &&
              dispatchRecognizedText(rescuedPartial, bypassWakeOnce, epoch)) {
            return
          }

          val isClientBusyError =
              error == SpeechRecognizer.ERROR_CLIENT ||
                  error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
          if (isClientBusyError) {
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
            if (!continuousLoop && clientErrorRetries < 1 && !_state.value.isSpeaking) {
              clientErrorRetries += 1
              mainHandler.postDelayed({ beginRecognizerInternal(epoch, playStartTone = false) }, 220L)
              return
            }
          }

          val recoverable =
              error == SpeechRecognizer.ERROR_NO_MATCH ||
                  error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                  isClientBusyError
          if (continuousLoop && recoverable && !_state.value.isSpeaking) {
            scheduleRestart(epoch, delayMs = if (isClientBusyError) 450L else 250L)
          } else if (!recoverable) {
            _state.update { it.copy(error = "Speech error code: $error") }
          } else if (isClientBusyError) {
            _state.update { it.copy(error = "Voice recognizer busy (code $error) — tap Talk again.") }
          }
        }

        override fun onResults(results: Bundle?) {
          if (isStale()) return
          val epoch = sessionEpoch
          clientErrorRetries = 0
          val bypassWakeOnce = suppressWakeFilterOnce
          suppressWakeFilterOnce = false
          val finalText =
              results
                  ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                  ?.firstOrNull()
                  ?.trim()
                  .orEmpty()
          val text = finalText.ifEmpty { lastPartialTranscript.trim() }
          lastPartialTranscript = ""

          _state.update {
            it.copy(
                isListening = false,
                isFollowUpWindow = false,
                micLevel = 0f,
                partialTranscript = "",
            )
          }
          Log.d(TAG, "SpeechRecognizer onResults='$text' (bypassWake=$bypassWakeOnce, wake=$useWakeWordFilter)")

          if (text.isNotEmpty() && dispatchRecognizedText(text, bypassWakeOnce, epoch)) {
            return
          }
          if (continuousLoop && !_state.value.isSpeaking) {
            scheduleRestart(epoch, delayMs = 250L)
          }
        }

        override fun onPartialResults(partialResults: Bundle?) {
          if (isStale()) return
          val partial =
              partialResults
                  ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                  ?.firstOrNull()
                  .orEmpty()
          if (partial.isNotBlank()) {
            lastPartialTranscript = partial
          }
          _state.update { it.copy(partialTranscript = partial) }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
      }

  private fun dispatchRecognizedText(
      text: String,
      bypassWakeOnce: Boolean,
      epoch: Long,
  ): Boolean {
    if (bypassWakeOnce) {
      playTone(ToneGenerator.TONE_PROP_ACK)
      onFinalTranscript(text)
      return true
    }
    return when (val match = matchWakeWord(text)) {
      is WakeMatch.Query -> {
        playTone(ToneGenerator.TONE_PROP_ACK)
        onFinalTranscript(match.text)
        true
      }
      WakeMatch.WakeWordOnly -> {
        suppressWakeFilterOnce = true
        _state.update { it.copy(isFollowUpWindow = true) }
        playTone(ToneGenerator.TONE_PROP_BEEP2)
        beginRecognizerInternal(epoch, playStartTone = false)
        true
      }
      WakeMatch.NotFound -> {
        Log.d(TAG, "Wake word '$wakeWord' not matched in '$text'")
        _state.update { it.copy(partialTranscript = "Say \"$wakeWord\" first (heard: $text)") }
        mainHandler.postDelayed(
            {
              _state.update { s ->
                if (s.partialTranscript.startsWith("Say \"")) s.copy(partialTranscript = "") else s
              }
            },
            2000L,
        )
        false
      }
    }
  }

  private fun matchWakeWord(raw: String): WakeMatch {
    if (!useWakeWordFilter) return WakeMatch.Query(raw)
    val trimmed = raw.trim()
    val lower = trimmed.lowercase(Locale.US)
    val wakeRegex =
        if (wakeWord == "hey iris") {
          Regex(
              """^(?:(?:hey|hi|ok|a|high|yeah)[,:\s]+(?:iris|harris|aries|ires|iries|virus|sire|cyrus|eris|irish|ice|it\s+is)|(?:iris|harris|aries|sire|cyrus))\b[,:;!?\s-]*""",
          )
        } else {
          Regex("""^${Regex.escape(wakeWord)}\b[,:;!?\s-]*""")
        }
    wakeRegex.find(lower)?.let { match ->
      val afterIdx = (match.range.last + 1).coerceAtMost(trimmed.length)
      val after = trimmed.substring(afterIdx).trim(' ', ',', '.', ':', ';', '!', '?')
      return if (after.isNotEmpty()) WakeMatch.Query(after) else WakeMatch.WakeWordOnly
    }
    val explicitIdx = lower.indexOf(wakeWord)
    if (explicitIdx in 0..16) {
      val afterIdx = (explicitIdx + wakeWord.length).coerceAtMost(trimmed.length)
      val after = trimmed.substring(afterIdx).trim(' ', ',', '.', ':', ';', '!', '?')
      return if (after.isNotEmpty()) WakeMatch.Query(after) else WakeMatch.WakeWordOnly
    }
    return WakeMatch.NotFound
  }

  private fun playTone(tone: Int, durationMs: Int = 140) {
    runCatching {
      val stream =
          if (_state.value.bluetoothScoConnected) {
            AudioManager.STREAM_VOICE_CALL
          } else {
            AudioManager.STREAM_MUSIC
          }
      val gen = ToneGenerator(stream, 95)
      gen.startTone(tone, durationMs)
      mainHandler.postDelayed({ runCatching { gen.release() } }, durationMs + 100L)
    }
  }

  fun shutdown() {
    userCancelled = true
    listenEpoch += 1
    recognizerSessionId += 1
    continuousLoop = false
    pendingFollowUp = false
    directRecorder?.cancel()
    directRecordThread?.interrupt()
    liveEngine.stop()
    mainHandler.post {
      speechRecognizer?.destroy()
      speechRecognizer = null
      tts?.stop()
      tts?.shutdown()
      tts = null
      runCatching {
        mediaPlayer?.stop()
        mediaPlayer?.release()
      }
      mediaPlayer = null
      clearAudioRoute()
    }
  }
}
