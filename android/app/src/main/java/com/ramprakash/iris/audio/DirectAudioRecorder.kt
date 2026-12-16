package com.ramprakash.iris.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Captures a single spoken utterance directly to 16kHz mono PCM WAV (Module 4 M4.1) using an
 * adaptive RMS silence detector so accents, names, and noisy environments bypass Android STT.
 */
class DirectAudioRecorder {
  companion object {
    private const val SAMPLE_RATE = 16_000
    private const val CHANNELS = 1
    private const val BITS_PER_SAMPLE = 16
    private const val ONSET_TIMEOUT_MS = 4_000L
    private const val SILENCE_TAIL_MS = 1_300L
    private const val MAX_RECORD_MS = 12_000L
    private const val SPEECH_RMS_THRESHOLD = 360.0
  }

  @Volatile private var cancelled = false

  fun cancel() {
    cancelled = true
  }

  @SuppressLint("MissingPermission")
  fun recordWav(
      useCommunicationSource: Boolean,
      onMicLevel: (Float) -> Unit,
  ): ByteArray? {
    cancelled = false
    val minBuf =
        AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
    if (minBuf <= 0) return null

    val bufSize = maxOf(minBuf * 2, 6400)
    val source =
        if (useCommunicationSource) {
          MediaRecorder.AudioSource.VOICE_COMMUNICATION
        } else {
          MediaRecorder.AudioSource.VOICE_RECOGNITION
        }

    val recorder =
        runCatching {
              AudioRecord(
                  source,
                  SAMPLE_RATE,
                  AudioFormat.CHANNEL_IN_MONO,
                  AudioFormat.ENCODING_PCM_16BIT,
                  bufSize,
              )
            }
            .getOrNull() ?: return null

    if (recorder.state != AudioRecord.STATE_INITIALIZED) {
      runCatching { recorder.release() }
      return null
    }

    val pcmOut = ByteArrayOutputStream(SAMPLE_RATE * 2 * 4)
    val shortBuf = ShortArray(1600) // 100ms @ 16kHz
    val startMs = System.currentTimeMillis()
    var speechStartedAt = 0L
    var lastSpeechAt = startMs

    try {
      recorder.startRecording()
      while (!cancelled) {
        val now = System.currentTimeMillis()
        val elapsed = now - startMs
        if (elapsed >= MAX_RECORD_MS) break

        val read = recorder.read(shortBuf, 0, shortBuf.size)
        if (read <= 0) continue

        val rms = computeRms(shortBuf, read)
        onMicLevel(((rms / 4500.0).toFloat()).coerceIn(0f, 1f))

        // Always append a rolling buffer so initial syllables aren't clipped
        val byteChunk = ByteBuffer.allocate(read * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until read) byteChunk.putShort(shortBuf[i])
        pcmOut.write(byteChunk.array())

        if (rms >= SPEECH_RMS_THRESHOLD) {
          if (speechStartedAt == 0L) speechStartedAt = now
          lastSpeechAt = now
        } else if (speechStartedAt == 0L && elapsed >= ONSET_TIMEOUT_MS) {
          return null
        } else if (speechStartedAt > 0L && now - lastSpeechAt >= SILENCE_TAIL_MS) {
          break
        }
      }
    } finally {
      onMicLevel(0f)
      runCatching { recorder.stop() }
      runCatching { recorder.release() }
    }

    if (cancelled || speechStartedAt == 0L || pcmOut.size() < 3200) return null
    return wrapPcmAsWav(pcmOut.toByteArray())
  }

  private fun computeRms(samples: ShortArray, len: Int): Double {
    var sum = 0.0
    for (i in 0 until len) {
      val v = samples[i].toDouble()
      sum += v * v
    }
    return sqrt(sum / len)
  }

  private fun wrapPcmAsWav(pcm: ByteArray): ByteArray {
    val byteRate = SAMPLE_RATE * CHANNELS * (BITS_PER_SAMPLE / 8)
    val blockAlign = CHANNELS * (BITS_PER_SAMPLE / 8)
    val out = ByteArray(44 + pcm.size)
    val header = ByteBuffer.wrap(out, 0, 44).order(ByteOrder.LITTLE_ENDIAN)
    header.put("RIFF".toByteArray(Charsets.US_ASCII))
    header.putInt(36 + pcm.size)
    header.put("WAVE".toByteArray(Charsets.US_ASCII))
    header.put("fmt ".toByteArray(Charsets.US_ASCII))
    header.putInt(16)
    header.putShort(1.toShort())
    header.putShort(CHANNELS.toShort())
    header.putInt(SAMPLE_RATE)
    header.putInt(byteRate)
    header.putShort(blockAlign.toShort())
    header.putShort(BITS_PER_SAMPLE.toShort())
    header.put("data".toByteArray(Charsets.US_ASCII))
    header.putInt(pcm.size)
    System.arraycopy(pcm, 0, out, 44, pcm.size)
    return out
  }
}
