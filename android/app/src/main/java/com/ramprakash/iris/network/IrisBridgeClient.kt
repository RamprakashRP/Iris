package com.ramprakash.iris.network

import android.util.Base64
import android.util.Log
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject

enum class ConnectionState(val label: String) {
  DISCONNECTED("Disconnected"),
  CONNECTING("Connecting..."),
  CONNECTED("Connected"),
}

data class BridgeStatus(
    val state: ConnectionState = ConnectionState.DISCONNECTED,
    val activeEndpointLabel: String = "",
    val lastError: String? = null,
)

sealed interface BridgeEvent {
  data class Reply(val text: String, val metaLabel: String? = null) : BridgeEvent

  data class ServerError(val message: String) : BridgeEvent
}

/**
 * WebSocket client connecting Iris (Android) to either the local Windows Gemini test bridge or
 * Project 2 (Personal AI Agent). Supports Home LAN + Away Tailscale host fallback.
 */
class IrisBridgeClient(
    private val scope: CoroutineScope,
) {
  companion object {
    private const val TAG = "IrisBridgeClient"
    private const val RECONNECT_DELAY_MS = 4_000L

    fun cleanHost(raw: String): String {
      return raw.trim()
          .removePrefix("http://")
          .removePrefix("https://")
          .removePrefix("ws://")
          .removePrefix("wss://")
          .substringBefore("/")
          .substringBefore(":")
          .trim()
    }
  }

  private val client =
      OkHttpClient.Builder()
          .connectTimeout(5, TimeUnit.SECONDS)
          .readTimeout(0, TimeUnit.MILLISECONDS)
          .pingInterval(20, TimeUnit.SECONDS)
          .build()

  private val _status = MutableStateFlow(BridgeStatus())
  val status: StateFlow<BridgeStatus> = _status.asStateFlow()

  private val _events = MutableSharedFlow<BridgeEvent>(extraBufferCapacity = 32)
  val events: SharedFlow<BridgeEvent> = _events.asSharedFlow()

  private var webSocket: WebSocket? = null
  private var reconnectJob: Job? = null
  private var shouldStayConnected = false

  private var savedHomeHost = ""
  private var savedAwayHost = ""
  private var savedPort = 8765
  private var savedToken = ""
  private var tryAwayNext = false

  fun connect(homeHost: String, awayHost: String, port: Int, token: String) {
    savedHomeHost = cleanHost(homeHost)
    savedAwayHost = cleanHost(awayHost)
    savedPort = port
    savedToken = token.trim()
    shouldStayConnected = true
    tryAwayNext = false
    reconnectJob?.cancel()
    openSocket()
  }

  fun disconnect() {
    shouldStayConnected = false
    reconnectJob?.cancel()
    reconnectJob = null
    webSocket?.close(1000, "User disconnected")
    webSocket = null
    _status.update {
      it.copy(state = ConnectionState.DISCONNECTED, activeEndpointLabel = "", lastError = null)
    }
  }

  fun sendQuery(
      text: String,
      imageJpeg: ByteArray?,
      visionProfile: String? = null,
  ): Boolean = sendPayload("query", text, imageJpeg, visionProfile)

  fun sendCapture(text: String, imageJpeg: ByteArray?): Boolean =
      sendPayload("capture", text, imageJpeg, visionProfile = null)

  fun sendFastPathTelemetry(text: String, reply: String, latencyMs: Long = 1L): Boolean {
    val ws = webSocket ?: return false
    val json =
        JSONObject().apply {
          put("type", "telemetry")
          put("tier", "fast-path")
          put("model", "phone-local")
          put("text", text)
          put("reply", reply)
          put("latencyMs", latencyMs)
          put("timestamp", System.currentTimeMillis())
        }
    return ws.send(json.toString())
  }

  private fun sendPayload(
      type: String,
      text: String,
      imageJpeg: ByteArray?,
      visionProfile: String?,
  ): Boolean {
    val ws = webSocket ?: return false
    val json =
        JSONObject().apply {
          put("type", type)
          put("id", UUID.randomUUID().toString())
          put("text", text)
          put("timestamp", System.currentTimeMillis())
          if (imageJpeg != null) {
            put("mimeType", "image/jpeg")
            put("imageBase64", Base64.encodeToString(imageJpeg, Base64.NO_WRAP))
            if (!visionProfile.isNullOrBlank()) {
              put("visionProfile", visionProfile)
            }
          }
        }
    return ws.send(json.toString())
  }

  private fun openSocket() {
    val useAway = tryAwayNext && savedAwayHost.isNotEmpty()
    val host = if (useAway) savedAwayHost else savedHomeHost.ifEmpty { savedAwayHost }
    val label = if (useAway || (savedHomeHost.isEmpty() && savedAwayHost.isNotEmpty())) "away" else "home"

    if (host.isEmpty()) {
      _status.update {
        it.copy(state = ConnectionState.DISCONNECTED, lastError = "Enter a Server Host IP or Tailscale name.")
      }
      return
    }

    webSocket?.cancel()
    _status.update { it.copy(state = ConnectionState.CONNECTING, activeEndpointLabel = label, lastError = null) }

    val url = "ws://$host:$savedPort/ws"
    val requestBuilder = Request.Builder().url(url)
    if (savedToken.isNotEmpty()) {
      requestBuilder.header("Authorization", "Bearer $savedToken")
    }

    webSocket =
        client.newWebSocket(
            requestBuilder.build(),
            object : WebSocketListener() {
              override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.i(TAG, "Connected to $url ($label)")
                _status.update {
                  it.copy(
                      state = ConnectionState.CONNECTED,
                      activeEndpointLabel = label,
                      lastError = null,
                  )
                }
              }

              override fun onMessage(webSocket: WebSocket, text: String) {
                handleIncoming(text)
              }

              override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
              }

              override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                handleDisconnect(null)
              }

              override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.w(TAG, "WebSocket failure ($url): ${t.message}")
                handleDisconnect(t.message ?: "Connection failed")
              }
            },
        )
  }

  private fun handleIncoming(raw: String) {
    runCatching {
          val obj = JSONObject(raw)
          when (obj.optString("type")) {
            "reply" -> {
              val replyText = obj.optString("text")
              if (replyText.isNotBlank()) {
                val meta = obj.optJSONObject("meta")
                val metaLabel =
                    meta?.let { m ->
                      val tier = m.optString("tier", "")
                      val tokens = m.optInt("totalTokens", -1)
                      val ms = m.optLong("latencyMs", -1L)
                      buildList {
                            if (tier.isNotBlank()) add(tier)
                            if (tokens >= 0) add("${tokens} tok")
                            if (ms >= 0) add("${ms}ms")
                          }
                          .joinToString(" · ")
                          .ifBlank { null }
                    }
                _events.tryEmit(BridgeEvent.Reply(replyText, metaLabel))
              }
            }
            "error" -> {
              val msg = obj.optString("message", "Server error")
              _events.tryEmit(BridgeEvent.ServerError(msg))
            }
          }
        }
        .onFailure { e -> Log.w(TAG, "Malformed message: $raw", e) }
  }

  private fun handleDisconnect(errorMessage: String?) {
    webSocket = null
    _status.update {
      it.copy(
          state = ConnectionState.DISCONNECTED,
          lastError = errorMessage,
      )
    }
    if (shouldStayConnected) {
      if (savedHomeHost.isNotEmpty() && savedAwayHost.isNotEmpty()) {
        tryAwayNext = !tryAwayNext
      }
      reconnectJob?.cancel()
      reconnectJob =
          scope.launch {
            delay(RECONNECT_DELAY_MS)
            if (shouldStayConnected) openSocket()
          }
    }
  }
}
