package com.ramprakash.iris.runtime

import android.app.Activity
import android.content.Context
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import com.ramprakash.iris.audio.AudioUiState
import com.ramprakash.iris.audio.FastPathResult
import com.ramprakash.iris.audio.IrisAudioController
import com.ramprakash.iris.audio.ListenMode
import com.ramprakash.iris.audio.LocalFastPath
import com.ramprakash.iris.diagnostics.IrisDiagnostics
import com.ramprakash.iris.network.BridgeEvent
import com.ramprakash.iris.network.BridgeStatus
import com.ramprakash.iris.network.ConnectionState
import com.ramprakash.iris.network.IrisBridgeClient
import com.ramprakash.iris.service.IrisBluetoothHelper
import com.ramprakash.iris.service.IrisCompanionService
import com.ramprakash.iris.service.IrisForegroundService
import com.ramprakash.iris.service.IrisTileService
import com.ramprakash.iris.service.SystemHealthHelper
import com.ramprakash.iris.service.SystemHealthStatus
import com.ramprakash.iris.wearables.GlassesStatus
import com.ramprakash.iris.wearables.GlassesTrigger
import com.ramprakash.iris.wearables.VisionQualityProfile
import com.ramprakash.iris.wearables.WearablesManager
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class TtsProvider(val id: String, val label: String) {
  ANDROID("android", "Android TTS"),
  GEMINI("gemini", "Gemini TTS"),
  ELEVENLABS("elevenlabs", "ElevenLabs"),
}

enum class PersonaPreset(val id: String, val label: String) {
  WARM("warm", "Natural Warm"),
  CONCISE("concise", "Concise Direct"),
  WITTY("witty", "Witty Companion"),
  COACH("coach", "Calm Coach"),
}

data class ChatMessage(
    val id: Long,
    val fromUser: Boolean,
    val text: String,
    val hadImage: Boolean = false,
    val metaLabel: String? = null,
)

data class IrisUiState(
    val masterEnabled: Boolean = true,
    val autoWakeOnBluetooth: Boolean = true,
    val standbySleeping: Boolean = false,
    val btAudioConnected: Boolean = false,
    val homeHost: String = "",
    val awayHost: String = "",
    val port: String = "8765",
    val token: String = "",
    val useTls: Boolean = false,
    val wakeWord: String = "hey iris",
    val listenMode: ListenMode = ListenMode.PUSH_TO_TALK,
    val pocketServiceEnabled: Boolean = false,
    val autoFollowUpEnabled: Boolean = false,
    val hardwareButtonsEnabled: Boolean = true,
    val nativePcmAudioEnabled: Boolean = false,
    val directAudioEnabled: Boolean = false,
    val ttsProvider: TtsProvider = TtsProvider.ANDROID,
    val cloudVoice: String = "Aoede",
    val personaPreset: PersonaPreset = PersonaPreset.WARM,
    val customPersona: String = "",
    val speechRate: Float = 1.0f,
    val liveActive: Boolean = false,
    val liveWithVideo: Boolean = false,
    val liveStatus: String = "",
    val livePartialText: String = "",
    val isSending: Boolean = false,
    val glasses: GlassesStatus = GlassesStatus(),
    val audio: AudioUiState = AudioUiState(),
    val bridge: BridgeStatus = BridgeStatus(),
    val systemHealth: SystemHealthStatus = SystemHealthStatus(),
    val diagnosticsLines: List<String> = emptyList(),
    val messages: List<ChatMessage> = emptyList(),
    val bannerError: String? = null,
)

/**
 * Process-scoped Iris hardware & network runtime (Module 5 M5.5). Owned by Application /
 * IrisForegroundService so WebSocket, Meta DAT session, hardware inputs, and voice listening keep
 * working even when MainActivity is swiped closed from Recents, and cleanly yield back to stock
 * glasses behavior whenever the master toggle is turned OFF.
 */
class IrisRuntime(context: Context) {
  companion object {
    private const val PREFS = "iris_prefs"
    val CLOUD_VOICES = listOf("Aoede", "Kore", "Puck", "Fenrir", "Charon", "Leda")
    private val VISION_PHRASE_PATTERNS =
        listOf(
            "what is this",
            "what is that",
            "what's this",
            "what's that",
            "what am i looking at",
            "what do you see",
            "in front of me",
            "look at this",
            "look at that",
            "looking at",
            "read this",
            "read that",
            "describe this",
            "describe that",
            "identify this",
            "identify that",
            "who is this",
            "check this",
            "take a photo",
            "take a picture",
            "glasses camera",
        ).map { Regex("""\b${Regex.escape(it)}\b""") }
    private val HIGH_DETAIL_VISION_REGEX =
        Regex(
            """\b(?:read|menu|label|code|sign|price|receipt|ingredients|serial|text|zoom|small|number|document|page|nutrition|nutritional|calories)\b""",
        )
    private val QUICK_CAPTURE_PREFIXES =
        listOf(
            "save this",
            "save photo",
            "save note",
            "capture this",
            "capture photo",
            "test capture",
            "quick note",
            "remember this",
            "note to self",
            "take a note",
            "note:",
        )
  }

  private val appContext = context.applicationContext
  private val runtimeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  val wearables = WearablesManager(appContext, runtimeScope)
  val bridge = IrisBridgeClient(appContext, runtimeScope)
  val audio = IrisAudioController(appContext) { transcript -> handleUserTranscript(transcript) }

  private val _uiState =
      MutableStateFlow(
          IrisUiState(
              masterEnabled = prefs.getBoolean("master_enabled", true),
              autoWakeOnBluetooth = prefs.getBoolean("auto_wake_bt", true),
              homeHost = prefs.getString("home_host", "") ?: "",
              awayHost = prefs.getString("away_host", "") ?: "",
              port = prefs.getString("port", "8765") ?: "8765",
              token = prefs.getString("token", "") ?: "",
              useTls = prefs.getBoolean("use_tls", false),
              wakeWord = prefs.getString("wake_word", "hey iris") ?: "hey iris",
              directAudioEnabled = prefs.getBoolean("direct_audio", false),
              ttsProvider =
                  TtsProvider.entries.firstOrNull {
                    it.id == prefs.getString("tts_provider", "android")
                  } ?: TtsProvider.ANDROID,
              cloudVoice = prefs.getString("cloud_voice", "Aoede") ?: "Aoede",
              personaPreset =
                  PersonaPreset.entries.firstOrNull {
                    it.id == prefs.getString("persona_preset", "warm")
                  } ?: PersonaPreset.WARM,
              customPersona = prefs.getString("custom_persona", "") ?: "",
              speechRate = prefs.getFloat("speech_rate", 1.0f),
              systemHealth = SystemHealthHelper.check(appContext),
          ),
      )
  val uiState: StateFlow<IrisUiState> = _uiState.asStateFlow()

  private var messageSeq = 0L
  private var forceVisionNextUtterance = false
  private var buttonSessionArmedOnce = false
  private var lastAssistantReply: String? = null
  @Volatile private var isUiTaskAlive = false
  private var hadActiveGlassesSeen = false
  private var sleepCheckJob: Job? = null
  @Volatile private var requestWearablesPermission: (suspend (Permission) -> PermissionStatus)? = null

  init {
    audio.setWakeWord(_uiState.value.wakeWord)
    audio.setSpeechStyle(_uiState.value.speechRate)

    runtimeScope.launch {
      IrisDiagnostics.lines.collect { lines ->
        _uiState.update { it.copy(diagnosticsLines = lines) }
      }
    }

    runtimeScope.launch {
      wearables.status.collect { g ->
        _uiState.update { it.copy(glasses = g) }
        audio.setExternalPcmSourceActive(g.nativeAudioActive)
        if (g.hasActiveDevice) {
          val btNow = IrisBluetoothHelper.isAnyGlassesAudioConnected(appContext)
          if (btNow) {
            _uiState.update { it.copy(btAudioConnected = true) }
            if (isUiTaskAlive || _uiState.value.masterEnabled) {
              ensureBackgroundServiceRunningIfPermitted(fromBackgroundWake = !isUiTaskAlive)
            }
          }
          hadActiveGlassesSeen = true
          sleepCheckJob?.cancel()
        } else if (hadActiveGlassesSeen && !isUiTaskAlive && _uiState.value.masterEnabled) {
          hadActiveGlassesSeen = false
          scheduleStandbySleepCheck("Glasses session inactive while UI closed")
        }
        val glassesEngaged =
            g.mockEnabled ||
                (g.hasActiveDevice &&
                    (_uiState.value.btAudioConnected ||
                        g.donState == com.meta.wearable.dat.core.types.DonState.DONNED))
        if (_uiState.value.masterEnabled &&
            !_uiState.value.standbySleeping &&
            _uiState.value.hardwareButtonsEnabled &&
            !buttonSessionArmedOnce &&
            glassesEngaged &&
            (g.isRegistered || g.mockEnabled)) {
          buttonSessionArmedOnce = true
          IrisDiagnostics.log("DAT", "Arming hardware button inputs on active glasses")
          wearables.startButtonSession()
        }
        if (!glassesEngaged) {
          buttonSessionArmedOnce = false
        }
      }
    }

    runtimeScope.launch {
      wearables.triggers.collect { trigger ->
        if (!_uiState.value.masterEnabled) return@collect
        when (trigger) {
          GlassesTrigger.TALK -> startTalk(withVision = false)
          GlassesTrigger.TALK_WITH_VISION -> startTalk(withVision = true)
          GlassesTrigger.INTERRUPT -> interrupt()
        }
      }
    }

    runtimeScope.launch {
      wearables.pcmAudioFrames.collect { samples -> audio.onExternalPcmFrame(samples) }
    }

    runtimeScope.launch {
      audio.state.collect { a -> _uiState.update { it.copy(audio = a) } }
    }

    runtimeScope.launch {
      bridge.status.collect { b ->
        _uiState.update { state ->
          val clearedSending =
              if (b.state == ConnectionState.DISCONNECTED && state.isSending) false
              else state.isSending
          state.copy(bridge = b, isSending = clearedSending)
        }
      }
    }

    runtimeScope.launch {
      bridge.events.collect { event ->
        when (event) {
          is BridgeEvent.Reply -> {
            lastAssistantReply = event.text
            _uiState.update { it.copy(isSending = false, bannerError = null) }
            appendMessage(
                fromUser = false,
                text = event.text,
                hadImage = false,
                metaLabel = event.metaLabel,
            )
            val expectFollowUp =
                _uiState.value.autoFollowUpEnabled && event.text.trimEnd().endsWith("?")
            if (!event.audioBase64.isNullOrBlank()) {
              audio.playEncodedSpeech(
                  audioBase64 = event.audioBase64,
                  mimeType = event.audioMimeType ?: "audio/wav",
                  fallbackText = event.text,
                  expectFollowUp = expectFollowUp,
              )
            } else {
              audio.speak(event.text, expectFollowUp = expectFollowUp)
            }
          }
          is BridgeEvent.LiveStarted -> {
            IrisDiagnostics.log("Live", "Gemini Live session active (${event.model})")
            _uiState.update { it.copy(liveStatus = "Live active (${event.model})") }
            audio.startLiveAudio(runtimeScope) { pcmB64 -> bridge.sendLiveAudio(pcmB64) }
            if (_uiState.value.liveWithVideo) {
              val requester = requestWearablesPermission ?: { PermissionStatus.Denied }
              wearables.startLiveVideoLoop(
                  onFrameJpeg = { jpeg -> bridge.sendLiveVideo(jpeg) },
                  requestCameraPermission = { requester(Permission.CAMERA) },
              )
            }
          }
          is BridgeEvent.LiveAudio -> {
            audio.enqueueLiveSpeakerPcm(event.pcmBase64, event.sampleRate)
          }
          is BridgeEvent.LiveInterrupted -> {
            audio.clearLiveSpeakerQueue()
          }
          is BridgeEvent.LiveTranscript -> {
            if (!event.isFinal) {
              val prefix = if (event.role == "user") "You" else "Iris"
              _uiState.update { it.copy(livePartialText = "$prefix: ${event.text}") }
            } else {
              _uiState.update { it.copy(livePartialText = "") }
              val isUser = event.role == "user"
              appendMessage(
                  fromUser = isUser,
                  text = event.text,
                  hadImage = false,
                  metaLabel = if (isUser) "live-voice" else "gemini-live",
              )
            }
          }
          is BridgeEvent.LiveStopped -> {
            IrisDiagnostics.log("Live", "Stopped: ${event.reason}")
            audio.stopLiveAudio()
            wearables.stopLiveVideoLoop()
            _uiState.update {
              it.copy(
                  liveActive = false,
                  liveWithVideo = false,
                  liveStatus = "",
                  livePartialText = "",
              )
            }
          }
          is BridgeEvent.LiveError -> {
            IrisDiagnostics.log("Live", "Error: ${event.message}")
            audio.stopLiveAudio()
            wearables.stopLiveVideoLoop()
            _uiState.update {
              it.copy(
                  liveActive = false,
                  liveWithVideo = false,
                  liveStatus = "",
                  livePartialText = "",
                  bannerError = event.message,
              )
            }
          }
          is BridgeEvent.ServerError -> {
            _uiState.update { it.copy(isSending = false, bannerError = event.message) }
          }
        }
      }
    }

    IrisCompanionService.rememberAssociatedDevices(appContext)
  }

  fun onUiTaskAttached() {
    isUiTaskAlive = true
    sleepCheckJob?.cancel()
    if (_uiState.value.masterEnabled) {
      wakeFromStandby("MainActivity opened / kept in Recents", fromBackgroundWake = false)
    }
  }

  fun onUiTaskDetached(fromTaskRemoved: Boolean) {
    isUiTaskAlive = false
    if (!_uiState.value.masterEnabled) return
    val label = if (fromTaskRemoved) "Swiped from Recents" else "Activity destroyed"
    evaluateStandbySleepNow(label)
  }

  fun onGlassesBluetoothConnected(address: String) {
    if (address.isNotBlank()) IrisBluetoothHelper.rememberAddress(appContext, address)
    _uiState.update { it.copy(btAudioConnected = true) }
    if (!_uiState.value.masterEnabled || !_uiState.value.autoWakeOnBluetooth) {
      IrisDiagnostics.log("BT", "Ignored BT connect (master=${_uiState.value.masterEnabled}, autoWake=${_uiState.value.autoWakeOnBluetooth})")
      return
    }
    sleepCheckJob?.cancel()
    wakeFromStandby("Glasses Bluetooth connected", fromBackgroundWake = !isUiTaskAlive)
  }

  fun onGlassesBluetoothDisconnected() {
    val btNow = IrisBluetoothHelper.isAnyGlassesAudioConnected(appContext)
    _uiState.update { it.copy(btAudioConnected = btNow) }
    if (!btNow && !_uiState.value.glasses.mockEnabled) {
      // Stop the persistent notification immediately once glasses are back in case / off,
      // even if UI stays open quietly searching in Recents.
      IrisForegroundService.stop(appContext)
      _uiState.update { it.copy(pocketServiceEnabled = false) }
    }
    if (isUiTaskAlive || !_uiState.value.masterEnabled || !_uiState.value.autoWakeOnBluetooth) return
    scheduleStandbySleepCheck("Glasses Bluetooth disconnected")
  }

  fun setAutoWakeOnBluetooth(enabled: Boolean) {
    prefs.edit().putBoolean("auto_wake_bt", enabled).apply()
    _uiState.update { it.copy(autoWakeOnBluetooth = enabled) }
    if (!enabled && !isUiTaskAlive) {
      evaluateStandbySleepNow("Auto-wake disabled while UI closed")
    }
  }

  private fun scheduleStandbySleepCheck(reason: String) {
    sleepCheckJob?.cancel()
    sleepCheckJob =
        runtimeScope.launch {
          delay(2_500L)
          if (!isUiTaskAlive) {
            evaluateStandbySleepNow(reason)
          }
        }
  }

  private fun evaluateStandbySleepNow(reason: String) {
    val btConnected = IrisBluetoothHelper.isAnyGlassesAudioConnected(appContext)
    _uiState.update { it.copy(btAudioConnected = btConnected) }
    if (isUiTaskAlive) {
      // Keep UI searching without showing an "Iris active" notification when glasses are off.
      if (!btConnected && !wearables.status.value.mockEnabled) {
        IrisForegroundService.stop(appContext)
        _uiState.update { it.copy(pocketServiceEnabled = false) }
      }
      return
    }
    // Note: Meta DAT activeDeviceFlow can remain cached after glasses enter the charging case,
    // so require actual Bluetooth audio link (or Mock mode) to keep background service alive.
    val glassesConnectedNow = btConnected || wearables.status.value.mockEnabled
    if (!glassesConnectedNow) {
      sleepToStandby(reason)
    } else {
      IrisDiagnostics.log("Lifecycle", "Staying active ($reason — glasses BT still connected)")
    }
  }

  private fun wakeFromStandby(reason: String, fromBackgroundWake: Boolean) {
    if (!_uiState.value.masterEnabled) return
    val btConnected = IrisBluetoothHelper.isAnyGlassesAudioConnected(appContext)
    val wasSleeping = _uiState.value.standbySleeping
    _uiState.update { it.copy(standbySleeping = false, btAudioConnected = btConnected) }
    if (wasSleeping || fromBackgroundWake) {
      IrisDiagnostics.log("Lifecycle", "Waking Iris ($reason)")
    }
    // Only spin up the persistent foreground service/notification when glasses are actually connected.
    if (btConnected || wearables.status.value.mockEnabled || fromBackgroundWake) {
      ensureBackgroundServiceRunningIfPermitted(fromBackgroundWake = fromBackgroundWake)
    }
    wearables.ensureInitialized()
    val s = _uiState.value
    if (s.homeHost.isNotBlank() || s.awayHost.isNotBlank()) {
      if (s.bridge.state == ConnectionState.DISCONNECTED) {
        connectServer()
      }
    }
    IrisTileService.requestRefresh(appContext)
  }

  private fun sleepToStandby(reason: String) {
    IrisDiagnostics.log("Lifecycle", "Entering battery standby sleep: $reason")
    stopLiveSession()
    audio.stopSpeaking()
    audio.stopListening()
    bridge.disconnect()
    buttonSessionArmedOnce = false
    wearables.stopCameraAndSession()
    IrisForegroundService.stop(appContext)
    _uiState.update {
      it.copy(
          standbySleeping = true,
          listenMode = ListenMode.PUSH_TO_TALK,
          pocketServiceEnabled = false,
          isSending = false,
      )
    }
    IrisTileService.requestRefresh(appContext)
  }

  fun attachWearablesPermissionRequester(requester: (suspend (Permission) -> PermissionStatus)?) {
    requestWearablesPermission = requester
  }

  fun refreshSystemHealth() {
    val health = SystemHealthHelper.check(appContext)
    val btConnected = IrisBluetoothHelper.isAnyGlassesAudioConnected(appContext)
    _uiState.update { it.copy(systemHealth = health, btAudioConnected = btConnected) }
  }

  fun onRuntimePermissionsGranted() {
    refreshSystemHealth()
    if (_uiState.value.masterEnabled &&
        (isUiTaskAlive || IrisBluetoothHelper.isAnyGlassesAudioConnected(appContext))) {
      wakeFromStandby("Permissions granted", fromBackgroundWake = !isUiTaskAlive)
    }
  }

  /**
   * Single master toggle (Module 5 M5.5). Turning OFF immediately tears down active listening,
   * WebSocket, and Meta DAT session/inputs so glasses return cleanly to stock behavior, even when
   * activated from the persistent notification or Samsung Quick Settings tile.
   */
  fun setMasterActive(enabled: Boolean): Boolean {
    prefs.edit().putBoolean("master_enabled", enabled).apply()
    _uiState.update { it.copy(masterEnabled = enabled, standbySleeping = false, bannerError = null) }
    IrisDiagnostics.log("Master", if (enabled) "Iris turned ON" else "Iris turned OFF (glasses stock)")

    if (enabled) {
      val btConnected = IrisBluetoothHelper.isAnyGlassesAudioConnected(appContext)
      if (!isUiTaskAlive && !btConnected) {
        _uiState.update { it.copy(standbySleeping = true) }
        IrisTileService.requestRefresh(appContext)
        return true
      }
      val serviceStarted = ensureBackgroundServiceRunningIfPermitted(fromBackgroundWake = !isUiTaskAlive)
      wearables.ensureInitialized()
      val s = _uiState.value
      if (s.homeHost.isNotBlank() || s.awayHost.isNotBlank()) {
        connectServer()
      }
      IrisTileService.requestRefresh(appContext)
      return serviceStarted
    } else {
      sleepCheckJob?.cancel()
      stopLiveSession()
      audio.stopSpeaking()
      audio.stopListening()
      bridge.disconnect()
      buttonSessionArmedOnce = false
      wearables.stopCameraAndSession()
      IrisForegroundService.stop(appContext)
      _uiState.update {
        it.copy(
            listenMode = ListenMode.PUSH_TO_TALK,
            pocketServiceEnabled = false,
            isSending = false,
        )
      }
      IrisTileService.requestRefresh(appContext)
      return true
    }
  }

  fun setServiceRunningState(running: Boolean) {
    _uiState.update { it.copy(pocketServiceEnabled = running) }
  }

  private fun ensureBackgroundServiceRunningIfPermitted(fromBackgroundWake: Boolean = false): Boolean {
    val health = SystemHealthHelper.check(appContext)
    _uiState.update { it.copy(systemHealth = health) }
    if (!health.recordAudioGranted || !health.bluetoothConnectGranted) {
      IrisDiagnostics.log("Service", "Deferring FGS start until mic + BT permissions are granted")
      return false
    }
    val started = IrisForegroundService.start(appContext, fromBackgroundWake = fromBackgroundWake)
    if (started) {
      _uiState.update { it.copy(pocketServiceEnabled = true) }
    }
    return started
  }

  fun togglePocketService() {
    if (!_uiState.value.masterEnabled) {
      setMasterActive(true)
      return
    }
    val next = !_uiState.value.pocketServiceEnabled
    if (next) {
      ensureBackgroundServiceRunningIfPermitted()
    } else {
      IrisForegroundService.stop(appContext)
      _uiState.update { it.copy(pocketServiceEnabled = false) }
    }
  }

  fun updateServerSettings(
      homeHost: String,
      awayHost: String,
      port: String,
      token: String,
      useTls: Boolean,
  ) {
    val cleanPort = port.filter { it.isDigit() }.ifEmpty { "8765" }
    prefs.edit()
        .putString("home_host", homeHost)
        .putString("away_host", awayHost)
        .putString("port", cleanPort)
        .putString("token", token)
        .putBoolean("use_tls", useTls)
        .apply()
    _uiState.update {
      it.copy(
          homeHost = homeHost,
          awayHost = awayHost,
          port = cleanPort,
          token = token,
          useTls = useTls,
      )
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
    bridge.connect(state.homeHost, state.awayHost, portNum, state.token, state.useTls)
  }

  fun disconnectServer() {
    bridge.disconnect()
  }

  fun connectGlasses(activity: Activity) {
    if (!_uiState.value.masterEnabled) setMasterActive(true)
    wearables.startRegistration(activity)
  }

  fun disconnectGlasses(activity: Activity) {
    wearables.startUnregistration(activity)
  }

  fun toggleMockGlasses() {
    wearables.toggleMockGlasses(!_uiState.value.glasses.mockEnabled)
  }

  fun setListenMode(mode: ListenMode) {
    if (!_uiState.value.masterEnabled) setMasterActive(true)
    _uiState.update { it.copy(listenMode = mode) }
    when (mode) {
      ListenMode.PUSH_TO_TALK -> audio.stopListening()
      ListenMode.WAKE_WORD -> audio.startListening(continuous = true, useWakeWord = true)
      ListenMode.CONTINUOUS -> audio.startListening(continuous = true, useWakeWord = false)
    }
  }

  fun toggleAutoFollowUp() {
    _uiState.update { it.copy(autoFollowUpEnabled = !it.autoFollowUpEnabled) }
  }

  fun toggleHardwareButtons() {
    val next = !_uiState.value.hardwareButtonsEnabled
    wearables.hardwareButtonsEnabled = next
    _uiState.update { it.copy(hardwareButtonsEnabled = next) }
    runtimeScope.launch {
      if (next && _uiState.value.masterEnabled) {
        wearables.startButtonSession()
      } else {
        wearables.stopCameraAndSession()
      }
    }
  }

  fun toggleNativePcmAudio() {
    val next = !_uiState.value.nativePcmAudioEnabled
    _uiState.update { it.copy(nativePcmAudioEnabled = next) }
    runtimeScope.launch {
      if (next) {
        val requester = requestWearablesPermission ?: { PermissionStatus.Denied }
        val ok = wearables.startNativePcmStream(requester)
        if (!ok) {
          _uiState.update { it.copy(nativePcmAudioEnabled = false) }
        }
      } else {
        wearables.stopNativePcmStream()
      }
    }
  }

  fun toggleDirectAudio() {
    val next = !_uiState.value.directAudioEnabled
    prefs.edit().putBoolean("direct_audio", next).apply()
    _uiState.update { it.copy(directAudioEnabled = next) }
  }

  fun setTtsProvider(provider: TtsProvider) {
    prefs.edit().putString("tts_provider", provider.id).apply()
    _uiState.update { it.copy(ttsProvider = provider) }
  }

  fun setCloudVoice(voice: String) {
    prefs.edit().putString("cloud_voice", voice).apply()
    _uiState.update { it.copy(cloudVoice = voice) }
  }

  fun setPersonaPreset(preset: PersonaPreset) {
    prefs.edit().putString("persona_preset", preset.id).apply()
    _uiState.update { it.copy(personaPreset = preset) }
  }

  fun setCustomPersona(style: String) {
    prefs.edit().putString("custom_persona", style).apply()
    _uiState.update { it.copy(customPersona = style) }
  }

  fun setSpeechRate(rate: Float) {
    val clamped = rate.coerceIn(0.75f, 1.4f)
    prefs.edit().putFloat("speech_rate", clamped).apply()
    audio.setSpeechStyle(clamped)
    _uiState.update { it.copy(speechRate = clamped) }
  }

  fun startLiveSession(withVideo: Boolean) {
    if (!_uiState.value.masterEnabled) setMasterActive(true)
    if (_uiState.value.bridge.state != ConnectionState.CONNECTED) {
      _uiState.update { it.copy(bannerError = "Connect to bridge server before starting Gemini Live.") }
      return
    }
    audio.stopSpeaking()
    audio.stopListening()
    val s = _uiState.value
    _uiState.update {
      it.copy(
          listenMode = ListenMode.PUSH_TO_TALK,
          liveActive = true,
          liveWithVideo = withVideo,
          liveStatus = if (withVideo) "Starting Live + 1fps Video..." else "Starting Live Audio...",
          livePartialText = "",
          bannerError = null,
      )
    }
    bridge.sendLiveStart(
        persona = s.personaPreset.id,
        customPersona = s.customPersona,
        voiceName = s.cloudVoice,
        withVideo = withVideo,
    )
  }

  fun stopLiveSession() {
    bridge.sendLiveStop()
    audio.stopLiveAudio()
    wearables.stopLiveVideoLoop()
    _uiState.update {
      it.copy(liveActive = false, liveWithVideo = false, liveStatus = "", livePartialText = "")
    }
  }

  fun startTalk(withVision: Boolean) {
    if (!_uiState.value.masterEnabled || _uiState.value.liveActive) return
    forceVisionNextUtterance = withVision
    if (_uiState.value.directAudioEnabled) {
      audio.captureRawAudioQuery { wav -> handleRawAudioQuery(wav, wantsVision = withVision) }
    } else {
      audio.startListening(continuous = false, useWakeWord = false)
    }
  }

  fun interrupt() {
    if (_uiState.value.liveActive) {
      stopLiveSession()
    }
    audio.stopSpeaking()
    audio.stopListening()
    _uiState.update { it.copy(listenMode = ListenMode.PUSH_TO_TALK) }
  }

  fun sendManualPrompt(prompt: String, withVision: Boolean) {
    if (prompt.isBlank()) return
    if (!_uiState.value.masterEnabled) setMasterActive(true)
    forceVisionNextUtterance = withVision
    handleUserTranscript(prompt.trim())
  }

  fun clearError() {
    wearables.clearError()
    audio.clearError()
    bridge.clearError()
    _uiState.update { it.copy(bannerError = null) }
  }

  fun clearMessages() {
    _uiState.update { it.copy(messages = emptyList()) }
  }

  fun clearDiagnostics() {
    IrisDiagnostics.clear()
  }

  fun exportDiagnostics(): String = IrisDiagnostics.exportFullLog()

  private fun handleUserTranscript(transcript: String) {
    if (!_uiState.value.masterEnabled) return
    val forcedVision = forceVisionNextUtterance
    val fastPath =
        LocalFastPath.tryHandle(
            context = appContext,
            rawTranscript = transcript,
            lastAssistantReply = lastAssistantReply,
            forceVision = forcedVision,
        )
    if (fastPath != null) {
      forceVisionNextUtterance = false
      when (fastPath) {
        FastPathResult.Interrupt -> interrupt()
        is FastPathResult.LocalReply -> {
          appendMessage(fromUser = true, text = transcript, hadImage = false)
          appendMessage(
              fromUser = false,
              text = fastPath.text,
              hadImage = false,
              metaLabel = "phone-fast · 0 tok",
          )
          bridge.sendFastPathTelemetry(transcript, fastPath.text)
          audio.speak(fastPath.text, expectFollowUp = false)
        }
      }
      return
    }

    val quickCapture = isQuickCapture(transcript)
    val lower = transcript.lowercase(Locale.US)
    val wantsVision =
        forcedVision ||
            shouldAttachVision(transcript) ||
            (quickCapture &&
                (lower.contains("this") ||
                    lower.contains("photo") ||
                    lower.contains("capture") ||
                    lower.contains("picture")))
    forceVisionNextUtterance = false
    val visionProfile = selectVisionProfile(lower)

    runtimeScope.launch {
      _uiState.update { it.copy(isSending = true, bannerError = null) }

      val jpeg =
          if (wantsVision) {
            val requester = requestWearablesPermission ?: { PermissionStatus.Denied }
            wearables.captureSnapshotJpeg(profile = visionProfile) { requester(Permission.CAMERA) }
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
      val s = _uiState.value
      val sent =
          if (quickCapture) {
            bridge.sendCapture(transcript, jpeg)
          } else {
            bridge.sendQuery(
                text = transcript,
                imageJpeg = jpeg,
                visionProfile = visionProfile.label,
                persona = s.personaPreset.id,
                customPersona = s.customPersona,
                ttsProvider = s.ttsProvider.id,
                ttsVoice = s.cloudVoice,
            )
          }
      if (!sent) {
        _uiState.update {
          it.copy(isSending = false, bannerError = "Failed to send message over WebSocket.")
        }
      }
    }
  }

  private fun handleRawAudioQuery(wavBytes: ByteArray, wantsVision: Boolean) {
    forceVisionNextUtterance = false
    runtimeScope.launch {
      _uiState.update { it.copy(isSending = true, bannerError = null) }
      val jpeg =
          if (wantsVision) {
            val requester = requestWearablesPermission ?: { PermissionStatus.Denied }
            wearables.captureSnapshotJpeg(profile = VisionQualityProfile.STANDARD) {
              requester(Permission.CAMERA)
            }
          } else {
            null
          }
      if (_uiState.value.bridge.state != ConnectionState.CONNECTED) {
        _uiState.update {
          it.copy(isSending = false, bannerError = "Not connected to server. Check Host/Port.")
        }
        return@launch
      }
      val kb = wavBytes.size / 1024
      appendMessage(fromUser = true, text = "[Direct Voice Clip · ${kb} KB]", hadImage = jpeg != null)
      val s = _uiState.value
      val sent =
          bridge.sendQuery(
              text = "",
              imageJpeg = jpeg,
              visionProfile = if (jpeg != null) VisionQualityProfile.STANDARD.label else null,
              audioWav = wavBytes,
              persona = s.personaPreset.id,
              customPersona = s.customPersona,
              ttsProvider = s.ttsProvider.id,
              ttsVoice = s.cloudVoice,
          )
      if (!sent) {
        _uiState.update {
          it.copy(isSending = false, bannerError = "Failed to send direct audio clip.")
        }
      }
    }
  }

  private fun selectVisionProfile(lowerTranscript: String): VisionQualityProfile =
      if (HIGH_DETAIL_VISION_REGEX.containsMatchIn(lowerTranscript)) {
        VisionQualityProfile.HIGH_DETAIL
      } else {
        VisionQualityProfile.STANDARD
      }

  private fun isQuickCapture(text: String): Boolean {
    val lower = text.trim().lowercase(Locale.US)
    return QUICK_CAPTURE_PREFIXES.any { lower.startsWith(it) }
  }

  private fun shouldAttachVision(text: String): Boolean {
    val lower = text.lowercase(Locale.US)
    return VISION_PHRASE_PATTERNS.any { it.containsMatchIn(lower) }
  }

  private fun appendMessage(
      fromUser: Boolean,
      text: String,
      hadImage: Boolean,
      metaLabel: String? = null,
  ) {
    messageSeq += 1
    _uiState.update { state ->
      state.copy(
          messages =
              (state.messages + ChatMessage(messageSeq, fromUser, text, hadImage, metaLabel))
                  .takeLast(40),
      )
    }
  }
}
