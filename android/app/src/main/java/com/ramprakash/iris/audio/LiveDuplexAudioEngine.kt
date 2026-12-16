package com.ramprakash.iris.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Base64
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Full-duplex audio streaming engine for Gemini Live Mode (Module 4 M4.2):
 * captures 16kHz mono PCM mic chunks upstream with AEC/NS and plays back streaming 24kHz PCM
 * audio chunks with instant barge-in flushing.
 */
class LiveDuplexAudioEngine {
  companion object {
    private const val TAG = "LiveDuplexAudio"
    private const val IN_RATE = 16_000
    private const val CHUNK_SAMPLES = 1_600 // 100ms chunks
  }

  private var captureJob: Job? = null
  private var playbackJob: Job? = null
  private var audioRecord: AudioRecord? = null
  private var aec: AcousticEchoCanceler? = null
  private var ns: NoiseSuppressor? = null
  private var audioTrack: AudioTrack? = null
  private var currentOutRate = 0
  private var useVoiceCommRoute = false
  private var outChannel: Channel<Pair<ByteArray, Int>>? = null

  @SuppressLint("MissingPermission")
  fun start(
      scope: CoroutineScope,
      useCommunicationRoute: Boolean,
      onPcmChunkBase64: (String) -> Unit,
      onMicLevel: (Float) -> Unit,
  ) {
    stop()
    useVoiceCommRoute = useCommunicationRoute

    val queue = Channel<Pair<ByteArray, Int>>(capacity = 64)
    outChannel = queue

    playbackJob =
        scope.launch(Dispatchers.IO) {
          for ((bytes, rate) in queue) {
            ensureTrack(rate)
            runCatching { audioTrack?.write(bytes, 0, bytes.size) }
          }
        }

    captureJob =
        scope.launch(Dispatchers.IO) {
          val minBuf =
              AudioRecord.getMinBufferSize(
                  IN_RATE,
                  AudioFormat.CHANNEL_IN_MONO,
                  AudioFormat.ENCODING_PCM_16BIT,
              )
          if (minBuf <= 0) return@launch

          val recorder =
              runCatching {
                    AudioRecord(
                        MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                        IN_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        maxOf(minBuf * 2, CHUNK_SAMPLES * 4),
                    )
                  }
                  .getOrNull() ?: return@launch

          if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder.release() }
            return@launch
          }
          audioRecord = recorder

          if (AcousticEchoCanceler.isAvailable()) {
            aec = runCatching { AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true } }.getOrNull()
          }
          if (NoiseSuppressor.isAvailable()) {
            ns = runCatching { NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true } }.getOrNull()
          }

          val shorts = ShortArray(CHUNK_SAMPLES)
          val bytes = ByteArray(CHUNK_SAMPLES * 2)
          try {
            recorder.startRecording()
            while (isActive) {
              val read = recorder.read(shorts, 0, shorts.size)
              if (read <= 0) continue

              val rms = computeRms(shorts, read)
              onMicLevel(((rms / 4500.0).toFloat()).coerceIn(0f, 1f))

              val bb = ByteBuffer.wrap(bytes, 0, read * 2).order(ByteOrder.LITTLE_ENDIAN)
              for (i in 0 until read) bb.putShort(shorts[i])
              val b64 = Base64.encodeToString(bytes, 0, read * 2, Base64.NO_WRAP)
              onPcmChunkBase64(b64)
            }
          } catch (e: Exception) {
            Log.w(TAG, "Capture loop ended", e)
          } finally {
            onMicLevel(0f)
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
            runCatching { aec?.release() }
            runCatching { ns?.release() }
            aec = null
            ns = null
            audioRecord = null
          }
        }
  }

  fun enqueueSpeakerPcm(pcmBase64: String, sampleRate: Int = 24_000) {
    val bytes = runCatching { Base64.decode(pcmBase64, Base64.DEFAULT) }.getOrNull() ?: return
    if (bytes.isEmpty()) return
    outChannel?.trySend(bytes to sampleRate)
  }

  fun clearSpeakerQueue() {
    val q = outChannel ?: return
    while (q.tryReceive().isSuccess) {
      // Drain buffered chunks immediately on barge-in
    }
    runCatching {
      audioTrack?.pause()
      audioTrack?.flush()
      audioTrack?.play()
    }
  }

  fun stop() {
    captureJob?.cancel()
    captureJob = null
    outChannel?.close()
    outChannel = null
    playbackJob?.cancel()
    playbackJob = null
    runCatching { audioRecord?.stop() }
    runCatching { audioRecord?.release() }
    audioRecord = null
    runCatching { aec?.release() }
    runCatching { ns?.release() }
    aec = null
    ns = null
    runCatching { audioTrack?.stop() }
    runCatching { audioTrack?.release() }
    audioTrack = null
    currentOutRate = 0
  }

  private fun ensureTrack(sampleRate: Int) {
    if (audioTrack != null && currentOutRate == sampleRate) return
    runCatching { audioTrack?.stop() }
    runCatching { audioTrack?.release() }

    val minBuf =
        AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
    val usage =
        if (useVoiceCommRoute) {
          AudioAttributes.USAGE_VOICE_COMMUNICATION
        } else {
          AudioAttributes.USAGE_MEDIA
        }
    val track =
        AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(usage)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(maxOf(minBuf * 2, sampleRate / 2))
            .build()
    track.play()
    audioTrack = track
    currentOutRate = sampleRate
  }

  private fun computeRms(samples: ShortArray, len: Int): Double {
    var sum = 0.0
    for (i in 0 until len) {
      val v = samples[i].toDouble()
      sum += v * v
    }
    return sqrt(sum / len)
  }
}
