package com.ramprakash.iris.ui

import android.app.Activity
import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import com.ramprakash.iris.audio.AudioUiState
import com.ramprakash.iris.audio.IrisAudioController
import com.ramprakash.iris.audio.ListenMode
import com.ramprakash.iris.network.BridgeEvent
import com.ramprakash.iris.network.BridgeStatus
import com.ramprakash.iris.network.ConnectionState
import com.ramprakash.iris.network.IrisBridgeClient
import com.ramprakash.iris.service.IrisForegroundService
import com.ramprakash.iris.wearables.GlassesStatus
import com.ramprakash.iris.wearables.WearablesManager
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChatMessage(
    val id: Long,
    val fromUser: Boolean,
    val text: String,
    val hadImage: Boolean = false,
)

data class IrisUiState(
    val homeHost: String = "",
    val awayHost: String = "",
    val port: String = "8765",
    val token: String = "",
    val wakeWord: String = "hey iris",
    val listenMode: ListenMode = ListenMode.PUSH_TO_TALK,
    val pocketServiceEnabled: Boolean = false,
    val isSending: Boolean = false,
    val glasses: GlassesStatus = GlassesStatus(),
    val audio: AudioUiState = AudioUiState(),
    val bridge: BridgeStatus = BridgeStatus(),
    val messages: List<ChatMessage> = emptyList(),
    val bannerError: String? = null,
)

/**
 * Coordinates the Glasses SDK (WearablesManager), Voice I/O (IrisAudioController), and Backend
 * WebSocket bridge (IrisBridgeClient).
 */
class IrisViewModel(application: Application) : AndroidViewModel(application) {
  companion object {
    private const val PREFS = "iris_prefs"
    private val VISION_KEYWORDS =
        listOf(
            "this",
            "that",
            "look",
            "see",
            "seeing",
            "looking at",
            "read",
            "what is",
            "identify",
            "camera",
            "photo",
            "picture",
            "describe",
            "show",
        )
  }

  private val prefs = application.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
  private val wearables = WearablesManager(application, viewModelScope)
  private val bridge = IrisBridgeClient(viewModelScope)
  private val audio = IrisAudioController(application) { transcript -> handleUserTranscript(transcript) }

  private val _uiState =
      MutableStateFlow(
          IrisUiState(
              homeHost = prefs.getString("home_host", "") ?: "",
              awayHost = prefs.getString("away_host", "") ?: "",
              port = prefs.getString("port", "8765") ?: "8765",
              token = prefs.getString("token", "") ?: "",
              wakeWord = prefs.getString("wake_word", "hey iris") ?: "hey iris",
          ),
      )
  val uiState: StateFlow<IrisUiState> = _uiState.asStateFlow()

  private var messageSeq = 0L
  private var forceVisionNextUtterance = false
  private var requestGlassesCameraPermission: (suspend () -> PermissionStatus)? = null

  init {
    audio.setWakeWord(_uiState.value.wakeWord)

    viewModelScope.launch {
      wearables.status.collect { g -> _uiState.update { it.copy(glasses = g) } }
    }
    viewModelScope.launch {
      audio.state.collect { a -> _uiState.update { it.copy(audio = a) } }
    }
    viewModelScope.launch {
      bridge.status.collect { b -> _uiState.update { it.copy(bridge = b) } }
    }
    viewModelScope.launch {
      bridge.events.collect { event ->
        when (event) {
          is BridgeEvent.Reply -> {
            _uiState.update { it.copy(isSending = false, bannerError = null) }
            appendMessage(fromUser = false, text = event.text, hadImage = false)
            audio.speak(event.text)
          }
          is BridgeEvent.ServerError -> {
            _uiState.update { it.copy(isSending = false, bannerError = event.message) }
          }
        }
      }
    }

    if (_uiState.value.homeHost.isNotBlank() || _uiState.value.awayHost.isNotBlank()) {
      connectServer()
    }
  }

  fun attachCameraPermissionRequester(requester: suspend () -> PermissionStatus) {
    requestGlassesCameraPermission = requester
  }

  fun onRuntimePermissionsGranted() {
    wearables.ensureInitialized()
  }

  fun updateServerSettings(homeHost: String, awayHost: String, port: String, token: String) {
    val cleanPort = port.filter { it.isDigit() }.ifEmpty { "8765" }
    prefs.edit()
        .putString("home_host", homeHost)
        .putString("away_host", awayHost)
        .putString("port", cleanPort)
        .putString("token", token)
        .apply()
    _uiState.update {
      it.copy(homeHost = homeHost, awayHost = awayHost, port = cleanPort, token = token)
    }
  }

  fun updateWakeWord(word: String) {
    prefs.edit().putString("wake_word", word).apply()
    audio.setWakeWord(word)
    _uiState.update { it.copy(wakeWord = word) }
  }

  fun connectServer() {
    val state = _uiState.value
    val portNum = state.port.toIntOrNull() ?: 8765
    bridge.connect(state.homeHost, state.awayHost, portNum, state.token)
  }

  fun disconnectServer() {
    bridge.disconnect()
  }

  fun connectGlasses(activity: Activity) {
    wearables.startRegistration(activity)
  }

  fun disconnectGlasses(activity: Activity) {
    wearables.startUnregistration(activity)
  }

  fun toggleMockGlasses() {
    wearables.toggleMockGlasses(!_uiState.value.glasses.mockEnabled)
  }

  fun setListenMode(mode: ListenMode) {
    _uiState.update { it.copy(listenMode = mode) }
    when (mode) {
      ListenMode.PUSH_TO_TALK -> audio.stopListening()
      ListenMode.WAKE_WORD -> audio.startListening(continuous = true, useWakeWord = true)
      ListenMode.CONTINUOUS -> audio.startListening(continuous = true, useWakeWord = false)
    }
  }

  fun togglePocketService() {
    val next = !_uiState.value.pocketServiceEnabled
    if (next) {
      IrisForegroundService.start(getApplication())
    } else {
      IrisForegroundService.stop(getApplication())
    }
    _uiState.update { it.copy(pocketServiceEnabled = next) }
  }

  fun startTalk(withVision: Boolean) {
    forceVisionNextUtterance = withVision
    audio.startListening(continuous = false, useWakeWord = false)
  }

  fun interrupt() {
    audio.stopSpeaking()
    audio.stopListening()
  }

  fun sendManualPrompt(prompt: String, withVision: Boolean) {
    if (prompt.isBlank()) return
    forceVisionNextUtterance = withVision
    handleUserTranscript(prompt.trim())
  }

  fun clearError() {
    _uiState.update { it.copy(bannerError = null) }
  }

  private fun handleUserTranscript(transcript: String) {
    val wantsVision = forceVisionNextUtterance || shouldAttachVision(transcript)
    forceVisionNextUtterance = false

    viewModelScope.launch {
      _uiState.update { it.copy(isSending = true, bannerError = null) }

      val jpeg =
          if (wantsVision) {
            val requester = requestGlassesCameraPermission ?: { PermissionStatus.Denied }
            wearables.captureSnapshotJpeg(requester)
          } else {
            null
          }

      if (_uiState.value.bridge.state != ConnectionState.CONNECTED) {
        _uiState.update {
          it.copy(
              isSending = false,
              bannerError = "Not connected to server. Check Host/Port and tap Connect.",
          )
        }
        return@launch
      }

      appendMessage(fromUser = true, text = transcript, hadImage = jpeg != null)
      val sent = bridge.sendQuery(transcript, jpeg)
      if (!sent) {
        _uiState.update {
          it.copy(isSending = false, bannerError = "Failed to send message over WebSocket.")
        }
      }
    }
  }

  private fun shouldAttachVision(text: String): Boolean {
    val lower = text.lowercase(Locale.US)
    return VISION_KEYWORDS.any { lower.contains(it) }
  }

  private fun appendMessage(fromUser: Boolean, text: String, hadImage: Boolean) {
    messageSeq += 1
    _uiState.update { state ->
      state.copy(
          messages = (state.messages + ChatMessage(messageSeq, fromUser, text, hadImage)).takeLast(40),
      )
    }
  }

  override fun onCleared() {
    super.onCleared()
    audio.shutdown()
    bridge.disconnect()
    wearables.stopCameraAndSession()
  }
}
