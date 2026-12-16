package com.ramprakash.iris.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Base64
import android.util.Log
import com.ramprakash.iris.diagnostics.IrisDiagnostics
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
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
  data class Reply(
      val text: String,
      val metaLabel: String? = null,
      val audioBase64: String? = null,
      val audioMimeType: String? = null,
      val ttsProvider: String? = null,
  ) : BridgeEvent

  data class ServerError(val message: String) : BridgeEvent

  data class LiveStarted(val model: String) : BridgeEvent

  data class LiveAudio(val pcmBase64: String, val sampleRate: Int) : BridgeEvent

  data class LiveTranscript(val role: String, val text: String, val isFinal: Boolean) : BridgeEvent

  data object LiveInterrupted : BridgeEvent

  data class LiveStopped(val reason: String) : BridgeEvent

  data class LiveError(val message: String) : BridgeEvent
}

/**
 * WebSocket client connecting Iris (Android) to either the local Windows Gemini test bridge or
 * Project 2 (Personal AI Agent). Supports Home LAN + Away Tailscale host fallback.
 */
class IrisBridgeClient(
    context: Context,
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

  private val connectivityManager =
      context.applicationContext.getSystemService(ConnectivityManager::class.java)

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
  private var handoffJob: Job? = null
  private var shouldStayConnected = false
  private var networkCallbackRegistered = false

  private var savedHomeHost = ""
  private var savedAwayHost = ""
  private var savedPort = 8765
  private var savedToken = ""
  private var savedUseTls = false
  private var tryAwayNext = false
  private var lastNetworkKey = ""

  private val networkCallback =
      object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
          scheduleNetworkHandoff("Network available ($network)")
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
          val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
          val isVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
          val key = "${network}:${isWifi}:${isVpn}"
          if (key != lastNetworkKey) {
            lastNetworkKey = key
            scheduleNetworkHandoff("Network changed (wifi=$isWifi, vpn=$isVpn)")
          }
        }

        override fun onLost(network: Network) {
          scheduleNetworkHandoff("Network lost ($network)")
        }
      }

  fun connect(
      homeHost: String,
      awayHost: String,
      port: Int,
      token: String,
      useTls: Boolean = false,
  ) {
    savedHomeHost = cleanHost(homeHost)
    savedAwayHost = cleanHost(awayHost)
    savedPort = port
    savedToken = token.trim()
    savedUseTls = useTls
    shouldStayConnected = true
    tryAwayNext = false
    reconnectJob?.cancel()
    handoffJob?.cancel()
    registerNetworkCallback()
    probeAndOpenPreferredEndpoint()
  }

  fun disconnect() {
    shouldStayConnected = false
    reconnectJob?.cancel()
    reconnectJob = null
    handoffJob?.cancel()
    handoffJob = null
    unregisterNetworkCallback()
    val old = webSocket
    webSocket = null
    old?.close(1000, "User disconnected")
    _status.update {
      it.copy(state = ConnectionState.DISCONNECTED, activeEndpointLabel = "", lastError = null)
    }
    IrisDiagnostics.log("Bridge", "Disconnected by user")
  }

  fun clearError() {
    _status.update { it.copy(lastError = null) }
  }

  fun sendQuery(
      text: String,
      imageJpeg: ByteArray?,
      visionProfile: String? = null,
      audioWav: ByteArray? = null,
      persona: String = "warm",
      customPersona: String = "",
      ttsProvider: String = "android",
      ttsVoice: String = "Aoede",
  ): Boolean =
      sendPayload(
          type = "query",
          text = text,
          imageJpeg = imageJpeg,
          visionProfile = visionProfile,
          audioWav = audioWav,
          persona = persona,
          customPersona = customPersona,
          ttsProvider = ttsProvider,
          ttsVoice = ttsVoice,
      )

  fun sendCapture(text: String, imageJpeg: ByteArray?): Boolean =
      sendPayload("capture", text, imageJpeg, visionProfile = null)

  fun sendLiveStart(
      persona: String,
      customPersona: String,
      voiceName: String,
      withVideo: Boolean,
  ): Boolean {
    val ws = webSocket ?: return false
    val json =
        JSONObject().apply {
          put("type", "live_start")
          put("persona", persona)
          put("customPersona", customPersona)
          put("voiceName", voiceName)
          put("withVideo", withVideo)
        }
    return ws.send(json.toString())
  }

  fun sendLiveAudio(pcmBase64: String): Boolean {
    val ws = webSocket ?: return false
    val json =
        JSONObject().apply {
          put("type", "live_audio")
          put("pcmBase64", pcmBase64)
        }
    return ws.send(json.toString())
  }

  fun sendLiveVideo(imageJpeg: ByteArray): Boolean {
    val ws = webSocket ?: return false
    val json =
        JSONObject().apply {
          put("type", "live_video")
          put("mimeType", "image/jpeg")
          put("imageBase64", Base64.encodeToString(imageJpeg, Base64.NO_WRAP))
        }
    return ws.send(json.toString())
  }

  fun sendLiveStop(): Boolean {
    val ws = webSocket ?: return false
    return ws.send(JSONObject().apply { put("type", "live_stop") }.toString())
  }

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
      audioWav: ByteArray? = null,
      persona: String = "warm",
      customPersona: String = "",
      ttsProvider: String = "android",
      ttsVoice: String = "Aoede",
  ): Boolean {
    val ws = webSocket ?: return false
    val json =
        JSONObject().apply {
          put("type", type)
          put("id", UUID.randomUUID().toString())
          put("text", text)
          put("persona", persona)
          if (customPersona.isNotBlank()) put("customPersona", customPersona)
          put("ttsProvider", ttsProvider)
          put("ttsVoice", ttsVoice)
          put("timestamp", System.currentTimeMillis())
          if (imageJpeg != null) {
            put("mimeType", "image/jpeg")
            put("imageBase64", Base64.encodeToString(imageJpeg, Base64.NO_WRAP))
            if (!visionProfile.isNullOrBlank()) {
              put("visionProfile", visionProfile)
            }
          }
          if (audioWav != null) {
            put("audioMimeType", "audio/wav")
            put("audioBase64", Base64.encodeToString(audioWav, Base64.NO_WRAP))
          }
        }
    return ws.send(json.toString())
  }

  private fun registerNetworkCallback() {
    if (networkCallbackRegistered) return
    runCatching {
      connectivityManager?.registerDefaultNetworkCallback(networkCallback)
      networkCallbackRegistered = true
      IrisDiagnostics.log("Network", "Registered NetworkCallback for instant Wi-Fi/5G handoff")
    }
  }

  private fun unregisterNetworkCallback() {
    if (!networkCallbackRegistered) return
    runCatching { connectivityManager?.unregisterNetworkCallback(networkCallback) }
    networkCallbackRegistered = false
  }

  private fun scheduleNetworkHandoff(reason: String) {
    if (!shouldStayConnected) return
    handoffJob?.cancel()
    handoffJob =
        scope.launch {
          delay(400L)
          if (!shouldStayConnected) return@launch
          IrisDiagnostics.log("Network", "Re-probing bridge endpoint: $reason")
          probeAndOpenPreferredEndpoint()
        }
  }

  private fun probeAndOpenPreferredEndpoint() {
    handoffJob?.cancel()
    handoffJob =
        scope.launch {
          val activeNet = connectivityManager?.activeNetwork
          val caps = activeNet?.let { connectivityManager?.getNetworkCapabilities(it) }
          val onWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
          if (savedHomeHost.isNotEmpty() && savedAwayHost.isNotEmpty()) {
            val homeOk = if (onWifi) tcpReachable(savedHomeHost, savedPort) else false
            tryAwayNext = !homeOk && tcpReachable(savedAwayHost, savedPort)
          } else {
            tryAwayNext = savedHomeHost.isEmpty() && savedAwayHost.isNotEmpty()
          }
          openSocket()
        }
  }

  private suspend fun tcpReachable(host: String, port: Int): Boolean =
      withContext(Dispatchers.IO) {
        runCatching {
              Socket().use { s ->
                s.connect(InetSocketAddress(host, port), 1_200)
              }
              true
            }
            .getOrDefault(false)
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

    val previous = webSocket
    webSocket = null
    previous?.cancel()
    _status.update { it.copy(state = ConnectionState.CONNECTING, activeEndpointLabel = label, lastError = null) }

    val scheme = if (savedUseTls) "wss" else "ws"
    val url = "$scheme://$host:$savedPort/ws"
    IrisDiagnostics.log("Bridge", "Connecting to $url ($label)")
    val requestBuilder = Request.Builder().url(url)
    if (savedToken.isNotEmpty()) {
      requestBuilder.header("Authorization", "Bearer $savedToken")
    }

    lateinit var createdSocket: WebSocket
    createdSocket =
        client.newWebSocket(
            requestBuilder.build(),
            object : WebSocketListener() {
              override fun onOpen(webSocket: WebSocket, response: Response) {
                if (this@IrisBridgeClient.webSocket !== webSocket) return
                Log.i(TAG, "Connected to $url ($label)")
                IrisDiagnostics.log("Bridge", "Connected ($label: $host)")
                _status.update {
                  it.copy(
                      state = ConnectionState.CONNECTED,
                      activeEndpointLabel = label,
                      lastError = null,
                  )
                }
              }

              override fun onMessage(webSocket: WebSocket, text: String) {
                if (this@IrisBridgeClient.webSocket !== webSocket) return
                handleIncoming(text)
              }

              override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
              }

              override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (this@IrisBridgeClient.webSocket !== webSocket) return
                IrisDiagnostics.log("Bridge", "Closed ($code $reason)")
                handleDisconnect(null)
              }

              override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (this@IrisBridgeClient.webSocket !== webSocket) return
                Log.w(TAG, "WebSocket failure ($url): ${t.message}")
                IrisDiagnostics.log("Bridge", "Failure ($url): ${t.message}")
                handleDisconnect(t.message ?: "Connection failed")
              }
            },
        )
    webSocket = createdSocket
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
                val audioB64 = obj.optString("audioBase64").takeIf { it.isNotBlank() }
                val audioMime = obj.optString("audioMimeType").takeIf { it.isNotBlank() }
                val provider = obj.optString("provider").takeIf { it.isNotBlank() }
                _events.tryEmit(BridgeEvent.Reply(replyText, metaLabel, audioB64, audioMime, provider))
              }
            }
            "live_started" -> {
              _events.tryEmit(BridgeEvent.LiveStarted(obj.optString("model", "gemini-live")))
            }
            "live_audio" -> {
              val pcm = obj.optString("pcmBase64")
              if (pcm.isNotBlank()) {
                _events.tryEmit(BridgeEvent.LiveAudio(pcm, obj.optInt("sampleRate", 24_000)))
              }
            }
            "live_transcript" -> {
              val text = obj.optString("text")
              if (text.isNotBlank()) {
                _events.tryEmit(
                    BridgeEvent.LiveTranscript(
                        role = obj.optString("role", "model"),
                        text = text,
                        isFinal = obj.optBoolean("final", false),
                    ),
                )
              }
            }
            "live_interrupted" -> {
              _events.tryEmit(BridgeEvent.LiveInterrupted)
            }
            "live_stopped" -> {
              _events.tryEmit(BridgeEvent.LiveStopped(obj.optString("reason", "Stopped")))
            }
            "live_error" -> {
              _events.tryEmit(BridgeEvent.LiveError(obj.optString("message", "Gemini Live error")))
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
