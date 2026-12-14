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
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.core.app.ActivityCompat
import java.io.OutputStream
import java.util.ArrayDeque
import java.util.Locale
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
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
    private const val PRE_ROLL_FRAMES = 22 // ~660ms pre-roll so wake word isn't clipped
    private const val SPEECH_ONSET_FRAMES = 5 // ~150ms sustained voice
    private const val MIN_RMS_THRESHOLD = 780.0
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
  private var continuousLoop = false
  private var useWakeWordFilter = false
  private var suppressWakeFilterOnce = false
  private var pendingFollowUp = false
  private var wakeWord = "hey iris"

  @Volatile private var externalPcmActive = false
  @Volatile private var vadRunning = false
  @Volatile private var pipeStreaming = false
  private var vadThread: Thread? = null
  private var noiseFloor = 220.0
  private var consecutiveSpeechFrames = 0
  private var clientErrorRetries = 0
  private var lastPartialTranscript = ""
  private val preRollLock = Any()
  private val preRollFrames = ArrayDeque<ShortArray>(PRE_ROLL_FRAMES + 2)
  @Volatile private var activePipeReadFd: ParcelFileDescriptor? = null
  @Volatile private var activePipeOutputStream: OutputStream? = null
  @Volatile private var pipeQueue: LinkedBlockingQueue<ShortArray>? = null
  private var pipeWriterThread: Thread? = null
  @Volatile private var pipeDisabledForSession = false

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
                    mainHandler.post { handleSpeechPlaybackComplete() }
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
      val hadSco = _state.value.bluetoothScoConnected
      if (hadSco) {
        // Release HFP SCO so A2DP plays crisp stereo audio through glasses speakers.
        clearAudioRoute()
      }
      val startTts = Runnable {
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
    closePipeResources()
    vadThread?.let { t ->
      if (Thread.currentThread() !== t) {
        runCatching { t.join(250L) }
      }
    }
    vadThread = null
  }

  private fun finishPipeWriteOnly() {
    pipeStreaming = false
    pipeQueue = null
    pipeWriterThread?.interrupt()
    pipeWriterThread = null
    runCatching { activePipeOutputStream?.close() }
    activePipeOutputStream = null
  }

  private fun closePipeResources() {
    finishPipeWriteOnly()
    runCatching { activePipeReadFd?.close() }
    activePipeReadFd = null
  }

  private fun recordPreRoll(samples: ShortArray) {
    synchronized(preRollLock) {
      if (preRollFrames.size >= PRE_ROLL_FRAMES) {
        preRollFrames.removeFirst()
      }
      preRollFrames.addLast(samples.copyOf())
    }
  }

  private fun snapshotPreRoll(): List<ShortArray> =
      synchronized(preRollLock) { preRollFrames.toList().also { preRollFrames.clear() } }

  private fun writePcmLittleEndian(out: OutputStream, samples: ShortArray) {
    val bytes = ByteArray(samples.size * 2)
    for (i in samples.indices) {
      val s = samples[i].toInt()
      bytes[i * 2] = (s and 0xFF).toByte()
      bytes[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
    }
    out.write(bytes)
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
        if (read <= 0) continue
        val slice = if (read == buf.size) buf else buf.copyOf(read)

        if (pipeStreaming) {
          val q = pipeQueue ?: break
          q.offer(slice)
          continue
        }

        if (processVadFrame(slice, allowPipeStream = true)) {
          if (!pipeStreaming) break
        }
      }
    } catch (e: Exception) {
      Log.w(TAG, "Local VAD error", e)
    } finally {
      vadRunning = false
      closePipeResources()
      runCatching { record?.stop() }
      runCatching { record?.release() }
    }
  }

  /** Returns true once sustained speech onset is detected. */
  private fun processVadFrame(samples: ShortArray, allowPipeStream: Boolean = false): Boolean {
    recordPreRoll(samples)

    var sum = 0.0
    for (s in samples) {
      val v = s.toDouble()
      sum += v * v
    }
    val rms = sqrt(sum / samples.size)
    val level = (rms / 6000.0).toFloat().coerceIn(0f, 1f)
    _state.update { it.copy(micLevel = level) }

    val threshold = maxOf(MIN_RMS_THRESHOLD, noiseFloor * 2.5)
    if (rms > threshold) {
      consecutiveSpeechFrames += 1
      if (consecutiveSpeechFrames >= SPEECH_ONSET_FRAMES) {
        consecutiveSpeechFrames = 0
        val canUsePipe =
            allowPipeStream &&
                !pipeDisabledForSession &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        if (canUsePipe) {
          val startedPipe = startRecognizerWithPreRollPipe()
          if (startedPipe) {
            return true
          }
        }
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

  private fun startRecognizerWithPreRollPipe(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
    return runCatching {
          val pipe = ParcelFileDescriptor.createPipe()
          val readFd = pipe[0]
          val writeStream = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
          val queue = LinkedBlockingQueue<ShortArray>()
          activePipeReadFd = readFd
          activePipeOutputStream = writeStream
          pipeQueue = queue
          pipeStreaming = true

          val preRoll = snapshotPreRoll()
          for (frame in preRoll) {
            queue.offer(frame)
          }

          // Start SpeechRecognizer immediately on main thread while writer thread drains pre-roll + live frames.
          mainHandler.post {
            _state.update { it.copy(isVadArmed = false, micLevel = 0f) }
            if (!useWakeWordFilter) {
              playTone(ToneGenerator.TONE_PROP_BEEP)
            }
            launchSpeechRecognizer(silenceMillis = 2200L, audioSourceReadFd = readFd)
          }

          pipeWriterThread =
              Thread(
                      {
                        try {
                          var preRollRemaining = preRoll.size
                          while (pipeStreaming) {
                            val chunk = queue.poll(50, TimeUnit.MILLISECONDS) ?: continue
                            writePcmLittleEndian(writeStream, chunk)
                            writeStream.flush()
                            if (preRollRemaining > 0) {
                              preRollRemaining -= 1
                              Thread.sleep(26L)
                            }
                          }
                        } catch (_: InterruptedException) {
                          // Normal shutdown on finishPipeWriteOnly()
                        } catch (e: Exception) {
                          Log.d(TAG, "Pipe writer ended: ${e.message}")
                          pipeStreaming = false
                        }
                      },
                      "IrisPipeWriter",
                  )
                  .apply { start() }
          true
        }
        .getOrElse { e ->
          Log.w(TAG, "Pipe pre-roll setup failed, falling back to direct mic", e)
          closePipeResources()
          false
        }
  }

  private fun beginRecognizerInternal(silenceMillis: Long = 2200L) {
    if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
      _state.update { it.copy(error = "Speech recognition service unavailable on device.") }
      return
    }

    val hadActiveVad = vadRunning || vadThread != null
    val hadScoBefore = _state.value.bluetoothScoConnected
    disarmVadMonitor()
    val scoNow = routeGlassesScoIfAvailable()
    val needsAudioSettle = hadActiveVad || (!hadScoBefore && scoNow)

    val launch = Runnable { launchSpeechRecognizer(silenceMillis, audioSourceReadFd = null) }

    if (needsAudioSettle) {
      // Allow AudioRecord release / BT SCO routing to settle so Samsung SpeechRecognizer avoids ERROR_CLIENT (5).
      mainHandler.postDelayed(launch, 140L)
    } else {
      launch.run()
    }
  }

  private fun launchSpeechRecognizer(silenceMillis: Long, audioSourceReadFd: ParcelFileDescriptor?) {
    if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
      closePipeResources()
      _state.update { it.copy(error = "Speech recognition service unavailable on device.") }
      return
    }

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
          putExtra(
              RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
              maxOf(1600L, silenceMillis - 400L),
          )
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            putStringArrayListExtra(
                RecognizerIntent.EXTRA_BIASING_STRINGS,
                arrayListOf("Hey Iris", "Iris", wakeWord),
            )
            if (audioSourceReadFd != null) {
              putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, audioSourceReadFd)
              putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, SAMPLE_RATE)
              putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
              putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            }
          }
        }

    runCatching {
          speechRecognizer?.startListening(intent)
          _state.update { it.copy(isListening = true, error = null) }
        }
        .onFailure { e ->
          closePipeResources()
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

  private fun createListener(): RecognitionListener =
      object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
          clientErrorRetries = 0
          lastPartialTranscript = ""
          Log.d(TAG, "SpeechRecognizer ready")
        }

        override fun onBeginningOfSpeech() {}

        override fun onRmsChanged(rmsdB: Float) {}

        override fun onBufferReceived(buffer: ByteArray?) {}

        override fun onEndOfSpeech() {
          // Only signal EOF on the write end; keep readFd open until onResults/onError arrives.
          finishPipeWriteOnly()
          _state.update { it.copy(isListening = false) }
        }

        override fun onError(error: Int) {
          val wasPipe = activePipeReadFd != null || pipeStreaming
          val rescuedPartial = lastPartialTranscript.trim()
          lastPartialTranscript = ""
          closePipeResources()
          val bypassWakeOnce = suppressWakeFilterOnce
          suppressWakeFilterOnce = false
          _state.update {
            it.copy(isListening = false, isFollowUpWindow = false, partialTranscript = "")
          }
          Log.w(TAG, "SpeechRecognizer onError=$error (wasPipe=$wasPipe, partial='$rescuedPartial')")

          if ((error == SpeechRecognizer.ERROR_NO_MATCH ||
                  error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) &&
              rescuedPartial.isNotEmpty() &&
              dispatchRecognizedText(rescuedPartial, bypassWakeOnce)) {
            return
          }

          val isClientBusyError =
              error == SpeechRecognizer.ERROR_CLIENT ||
                  error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
          if (wasPipe && (isClientBusyError || error == SpeechRecognizer.ERROR_AUDIO)) {
            pipeDisabledForSession = true
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
            mainHandler.postDelayed({ beginRecognizerInternal() }, 180L)
            return
          }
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
          closePipeResources()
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
            it.copy(isListening = false, isFollowUpWindow = false, partialTranscript = "")
          }
          Log.d(TAG, "SpeechRecognizer onResults='$text' (bypassWake=$bypassWakeOnce)")

          if (text.isNotEmpty() && dispatchRecognizedText(text, bypassWakeOnce)) {
            return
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
          if (partial.isNotBlank()) {
            lastPartialTranscript = partial
          }
          _state.update { it.copy(partialTranscript = partial) }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
      }

  private fun dispatchRecognizedText(text: String, bypassWakeOnce: Boolean): Boolean {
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
        playTone(ToneGenerator.TONE_PROP_BEEP)
        beginRecognizerInternal(silenceMillis = 2200L)
        true
      }
      WakeMatch.NotFound -> {
        Log.d(TAG, "Wake word '$wakeWord' not matched in '$text'")
        _state.update { it.copy(partialTranscript = "Ignored (say \"$wakeWord\"): $text") }
        mainHandler.postDelayed(
            {
              _state.update { s ->
                if (s.partialTranscript.startsWith("Ignored (")) s.copy(partialTranscript = "")
                else s
              }
            },
            1800L,
        )
        false
      }
    }
  }

  private fun matchWakeWord(raw: String): WakeMatch {
    if (!useWakeWordFilter) return WakeMatch.Query(raw)
    val lower = raw.lowercase(Locale.US).trim()
    val candidates =
        if (wakeWord == "hey iris") {
          listOf(
              "hey iris",
              "hi iris",
              "ok iris",
              "a iris",
              "high iris",
              "hey harris",
              "hi harris",
              "hey virus",
              "hey ires",
              "hey iries",
          )
        } else {
          listOf(wakeWord)
        }
    for (candidate in candidates) {
      val idx = lower.indexOf(candidate)
      if (idx in 0..16) {
        val after = raw.trim().substring(idx + candidate.length).trim(' ', ',', '.', ':', ';', '!', '?')
        return if (after.isNotEmpty()) WakeMatch.Query(after) else WakeMatch.WakeWordOnly
      }
    }
    if (wakeWord == "hey iris") {
      // Also match clipped single-word wake variants ONLY when spoken at the start of an utterance.
      val prefixMatch = Regex("""^(?:iris|harris|aries)\b[,:;!?\s]*""").find(lower)
      if (prefixMatch != null) {
        val after =
            raw.trim().substring(prefixMatch.value.length).trim(' ', ',', '.', ':', ';', '!', '?')
        return if (after.isNotEmpty()) WakeMatch.Query(after) else WakeMatch.WakeWordOnly
      }
    }
    return WakeMatch.NotFound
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
