package com.ramprakash.iris.wearables

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import com.meta.wearable.dat.camera.Camera
import com.meta.wearable.dat.camera.Stream
import com.meta.wearable.dat.camera.addCamera
import com.meta.wearable.dat.camera.types.AudioCodec
import com.meta.wearable.dat.camera.types.AudioSampleRate
import com.meta.wearable.dat.camera.types.PhotoData
import com.meta.wearable.dat.camera.types.StreamConfiguration
import com.meta.wearable.dat.camera.types.StreamState
import com.meta.wearable.dat.camera.types.VideoFrame
import com.meta.wearable.dat.camera.types.VideoQuality
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.selectors.AutoDeviceSelector
import com.meta.wearable.dat.core.session.DeviceSession
import com.meta.wearable.dat.core.session.DeviceSessionState
import com.meta.wearable.dat.core.types.ChargingState
import com.meta.wearable.dat.core.types.DeviceCompatibility
import com.meta.wearable.dat.core.types.DeviceIdentifier
import com.meta.wearable.dat.core.types.DonState
import com.meta.wearable.dat.core.types.HingeState
import com.meta.wearable.dat.core.types.LinkState
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import com.meta.wearable.dat.core.types.RegistrationState
import com.meta.wearable.dat.inputs.Inputs
import com.meta.wearable.dat.inputs.addInputs
import com.meta.wearable.dat.inputs.removeInputs
import com.meta.wearable.dat.inputs.types.CapturePressType
import com.meta.wearable.dat.inputs.types.InputEvent
import com.meta.wearable.dat.inputs.types.InputSource
import com.meta.wearable.dat.inputs.types.InputsConfiguration
import com.meta.wearable.dat.inputs.types.InputsState
import com.meta.wearable.dat.mockdevice.MockDeviceKit
import com.meta.wearable.dat.mockdevice.api.GlassesModel
import com.meta.wearable.dat.mockdevice.api.MockGlasses
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class VisionQualityProfile(
    val maxDim: Int,
    val jpegQuality: Int,
    val label: String,
) {
  STANDARD(maxDim = 768, jpegQuality = 70, label = "768px@70%"),
  HIGH_DETAIL(maxDim = 1280, jpegQuality = 85, label = "1280px@85%"),
}

enum class GlassesTrigger {
  TALK,
  TALK_WITH_VISION,
  INTERRUPT,
}

data class GlassesStatus(
    val sdkInitialized: Boolean = false,
    val registrationState: RegistrationState = RegistrationState.UNAVAILABLE,
    val devices: List<DeviceIdentifier> = emptyList(),
    val hasActiveDevice: Boolean = false,
    val donState: DonState = DonState.UNKNOWN,
    val hingeState: HingeState = HingeState.UNKNOWN,
    val chargingState: ChargingState = ChargingState.UNKNOWN,
    val linkState: LinkState = LinkState.DISCONNECTED,
    val batteryPercent: Int = -1,
    val sessionState: DeviceSessionState = DeviceSessionState.STOPPED,
    val streamState: StreamState = StreamState.STOPPED,
    val inputsActive: Boolean = false,
    val inputsStatus: String = "Off",
    val nativeAudioActive: Boolean = false,
    val liveVideoActive: Boolean = false,
    val pcmRmsLevel: Float = 0f,
    val isFirmwareUpdateRequired: Boolean = false,
    val mockEnabled: Boolean = false,
    val lastCapturedPhoto: Bitmap? = null,
    val lastError: String? = null,
) {
  val isRegistered: Boolean
    get() =
        registrationState == RegistrationState.REGISTERED ||
            registrationState == RegistrationState.UNREGISTERING
}

/**
 * Manages Meta Wearables DAT SDK lifecycle, registration, device session, on-demand camera
 * capture (auto-sleeping after idle to preserve glasses battery), and optional MockDeviceKit mode.
 */
class WearablesManager(
    private val appContext: Context,
    private val scope: CoroutineScope,
) {
  companion object {
    private const val TAG = "WearablesManager"
    private const val SESSION_WAIT_MS = 10_000L
    private const val STREAM_WAIT_MS = 10_000L
    private const val CAMERA_IDLE_TIMEOUT_MS = 20_000L
    private const val DOUBLE_PRESS_WINDOW_MS = 420L

    @Volatile private var sdkInitializedInProcess = false
  }

  private val _status = MutableStateFlow(GlassesStatus())
  val status: StateFlow<GlassesStatus> = _status.asStateFlow()

  private val _triggers = MutableSharedFlow<GlassesTrigger>(extraBufferCapacity = 16)
  val triggers: SharedFlow<GlassesTrigger> = _triggers.asSharedFlow()

  private val _pcmAudioFrames = MutableSharedFlow<ShortArray>(extraBufferCapacity = 64)
  val pcmAudioFrames: SharedFlow<ShortArray> = _pcmAudioFrames.asSharedFlow()

  private val deviceSelector by lazy { AutoDeviceSelector() }
  private val cameraMutex = Mutex()
  private val deviceMonitoringJobs = mutableMapOf<DeviceIdentifier, Job>()

  private var initialized = false
  private var monitoringStarted = false
  private var session: DeviceSession? = null
  private var camera: Camera? = null
  private var stream: Stream? = null
  private var inputsCapability: Inputs? = null
  private var inputsCollectorsJob: Job? = null
  private var shortPressDebounceJob: Job? = null
  private var audioJob: Job? = null
  private var liveVideoJob: Job? = null
  private var idleShutdownJob: Job? = null
  private var mockGlasses: MockGlasses? = null

  @Volatile var hardwareButtonsEnabled: Boolean = true
  @Volatile var nativePcmAudioEnabled: Boolean = false

  fun clearError() {
    _status.update { it.copy(lastError = null) }
  }

  fun ensureInitialized(): Boolean {
    if (initialized) return true
    if (sdkInitializedInProcess) {
      initialized = true
      _status.update { it.copy(sdkInitialized = true, lastError = null) }
      startMonitoring()
      return true
    }
    var ok = false
    Wearables.initialize(appContext)
        .onSuccess {
          sdkInitializedInProcess = true
          initialized = true
          ok = true
          _status.update { it.copy(sdkInitialized = true, lastError = null) }
          startMonitoring()
        }
        .onFailure { error, _ ->
          if (error.description.contains("already initiali", ignoreCase = true)) {
            sdkInitializedInProcess = true
            initialized = true
            ok = true
            _status.update { it.copy(sdkInitialized = true, lastError = null) }
            startMonitoring()
          } else {
            _status.update { it.copy(lastError = "DAT init failed: ${error.description}") }
          }
        }
    return ok
  }

  private fun startMonitoring() {
    if (monitoringStarted) return
    monitoringStarted = true
    scope.launch {
      deviceSelector.activeDeviceFlow().collect { device ->
        _status.update { it.copy(hasActiveDevice = device != null) }
      }
    }
    scope.launch {
      Wearables.registrationState.collect { reg ->
        _status.update { it.copy(registrationState = reg) }
        if (reg != RegistrationState.REGISTERED) {
          stopCameraAndSession()
        }
      }
    }
    scope.launch {
      Wearables.devices.collect { deviceSet ->
        _status.update { it.copy(devices = deviceSet.toList()) }
        monitorDeviceCompatibility(deviceSet)
      }
    }
  }

  private fun monitorDeviceCompatibility(devices: Set<DeviceIdentifier>) {
    (deviceMonitoringJobs.keys - devices).forEach { id ->
      deviceMonitoringJobs.remove(id)?.cancel()
    }
    (devices - deviceMonitoringJobs.keys).forEach { id ->
      deviceMonitoringJobs[id] =
          scope.launch {
            Wearables.devicesMetadata[id]?.collect { meta ->
              val needsUpdate = meta.compatibility == DeviceCompatibility.DEVICE_UPDATE_REQUIRED
              _status.update {
                it.copy(
                    donState = meta.donState,
                    hingeState = meta.hingeState,
                    chargingState = meta.chargingState,
                    linkState = meta.linkState,
                    batteryPercent = meta.batteryLevel,
                    isFirmwareUpdateRequired = needsUpdate,
                    lastError =
                        if (needsUpdate) "Glasses firmware update required in Meta AI app."
                        else it.lastError,
                )
              }
            }
          }
    }
  }

  fun startRegistration(activity: Activity) {
    if (!ensureInitialized()) return
    Wearables.startRegistration(activity)
  }

  fun startUnregistration(activity: Activity) {
    if (!ensureInitialized()) return
    Wearables.startUnregistration(activity)
  }

  fun toggleMockGlasses(enable: Boolean) {
    if (!ensureInitialized()) return
    scope.launch {
      val kit = MockDeviceKit.getInstance(appContext)
      if (enable) {
        kit.enable()
        kit.pairGlasses(GlassesModel.RAYBAN_META)
            .onSuccess { glasses ->
              mockGlasses = glasses
              glasses.powerOn()
              glasses.unfold()
              glasses.don()
              _status.update { it.copy(mockEnabled = true, lastError = null) }
            }
            .onFailure { error, _ ->
              _status.update { it.copy(lastError = "Mock glasses failed: ${error.description}") }
            }
      } else {
        mockGlasses?.let { runCatching { kit.unpairDevice(it) } }
        mockGlasses = null
        kit.disable()
        _status.update { it.copy(mockEnabled = false) }
      }
    }
  }

  /**
   * Captures a JPEG photo from the glasses on demand. Ensures an active session & camera stream
   * exist, grabs a frame/photo, and schedules auto-shutdown after 20s idle to conserve battery.
   */
  suspend fun captureSnapshotJpeg(
      profile: VisionQualityProfile = VisionQualityProfile.STANDARD,
      requestCameraPermission: suspend () -> PermissionStatus,
  ): ByteArray? =
      cameraMutex.withLock {
        if (!ensureInitialized()) return@withLock null
        if (!_status.value.isRegistered && !_status.value.mockEnabled) {
          _status.update { it.copy(lastError = "Glasses not registered yet via Meta AI.") }
          return@withLock null
        }
        if (!_status.value.hasActiveDevice) {
          _status.update { it.copy(lastError = "No active glasses found. Unfold & wear glasses.") }
          return@withLock null
        }

        var camStatus: PermissionStatus? = null
        Wearables.checkPermissionStatus(Permission.CAMERA)
            .onSuccess { camStatus = it }
            .onFailure { err, _ ->
              _status.update {
                it.copy(lastError = "Camera permission check failed: ${err.description}")
              }
            }
        if (camStatus == null) return@withLock null
        if (camStatus != PermissionStatus.Granted) {
          val granted = requestCameraPermission()
          if (granted != PermissionStatus.Granted) {
            _status.update { it.copy(lastError = "Glasses camera permission denied in Meta AI.") }
            return@withLock null
          }
        }

        val activeStream = ensureStreaming() ?: return@withLock null
        scheduleIdleShutdown()

        var capturedBytes: ByteArray? = null
        activeStream
            .capturePhoto()
            .onSuccess { photoData ->
              val bitmap = withContext(Dispatchers.Default) { decodePhoto(photoData) }
              if (bitmap != null) {
                val scaled = withContext(Dispatchers.Default) { scaleDown(bitmap, profile.maxDim) }
                val jpeg = withContext(Dispatchers.Default) { compressJpeg(scaled, profile.jpegQuality) }
                Log.d(TAG, "Captured snapshot (${profile.label}, ${jpeg.size} bytes)")
                _status.update { it.copy(lastCapturedPhoto = scaled, lastError = null) }
                capturedBytes = jpeg
              } else {
                _status.update { it.copy(lastError = "Failed to decode glasses photo.") }
              }
            }
            .onFailure { error, _ ->
              _status.update { it.copy(lastError = "Photo capture failed: ${error.description}") }
            }

        capturedBytes
      }

  /** Arms the DAT DeviceSession and attaches hardware button inputs (M2.1) without waking camera. */
  suspend fun startButtonSession(): Boolean =
      cameraMutex.withLock {
        if (!ensureInitialized()) return@withLock false
        if (!_status.value.isRegistered && !_status.value.mockEnabled) {
          _status.update { it.copy(lastError = "Glasses not registered yet via Meta AI.") }
          return@withLock false
        }
        if (!_status.value.hasActiveDevice) {
          _status.update { it.copy(lastError = "No active glasses found. Unfold & wear glasses.") }
          return@withLock false
        }
        ensureSessionStarted() != null
      }

  /**
   * Starts native 16kHz PCM audio streaming over the glasses Camera stream (M2.2), falling back
   * cleanly if Microphone permission or capability approval is unavailable.
   */
  suspend fun startNativePcmStream(
      requestPermission: suspend (Permission) -> PermissionStatus,
  ): Boolean =
      cameraMutex.withLock {
        if (!ensureInitialized()) return@withLock false
        if (!_status.value.isRegistered && !_status.value.mockEnabled) return@withLock false
        if (!_status.value.hasActiveDevice) return@withLock false

        if (!ensureWearablePermission(Permission.CAMERA, requestPermission)) return@withLock false
        if (!ensureWearablePermission(Permission.MICROPHONE, requestPermission)) return@withLock false

        nativePcmAudioEnabled = true
        ensureStreaming(includeAudio = true) != null
      }

  fun stopNativePcmStream() {
    nativePcmAudioEnabled = false
    scope.launch { cameraMutex.withLock { stopCameraOnly() } }
  }

  private suspend fun ensureWearablePermission(
      permission: Permission,
      requestPermission: suspend (Permission) -> PermissionStatus,
  ): Boolean {
    var permStatus: PermissionStatus? = null
    Wearables.checkPermissionStatus(permission)
        .onSuccess { permStatus = it }
        .onFailure { err, _ ->
          _status.update {
            it.copy(lastError = "${permission.name} permission check failed: ${err.description}")
          }
        }
    if (permStatus == null) return false
    if (permStatus == PermissionStatus.Granted) return true
    val granted = requestPermission(permission)
    if (granted != PermissionStatus.Granted) {
      _status.update {
        it.copy(lastError = "Glasses ${permission.name.lowercase()} permission denied in Meta AI.")
      }
      return false
    }
    return true
  }

  /**
   * Starts a continuous ~1fps JPEG stream from the glasses for Gemini Live Video Mode (M4.2).
   * Tries uncompressed `videoStream` frames first for shutter-free capture, falling back to a
   * compressed 1.1s `capturePhoto()` loop if uncompressed streaming isn't delivering frames.
   */
  fun startLiveVideoLoop(
      onFrameJpeg: (ByteArray) -> Unit,
      requestCameraPermission: suspend () -> PermissionStatus,
  ) {
    stopLiveVideoLoop()
    liveVideoJob =
        scope.launch {
          if (!ensureInitialized()) return@launch
          if ((!_status.value.isRegistered && !_status.value.mockEnabled) || !_status.value.hasActiveDevice) {
            _status.update { it.copy(lastError = "Connect & wear glasses before starting Live Video.") }
            return@launch
          }
          if (!ensureWearablePermission(Permission.CAMERA) { requestCameraPermission() }) {
            return@launch
          }

          val initialStream =
              cameraMutex.withLock {
                ensureStreaming(includeAudio = false, compressVideo = false)
              } ?: return@launch

          idleShutdownJob?.cancel()
          _status.update { it.copy(liveVideoActive = true, lastError = null) }

          var lastSentAt = 0L
          var receivedRawFrame = false

          val videoCollector =
              launch(Dispatchers.Default) {
                initialStream.videoStream.collect { frame ->
                  if (frame.isCodecConfig || frame.isCompressed) return@collect
                  receivedRawFrame = true
                  val now = System.currentTimeMillis()
                  if (now - lastSentAt < 1_000L) return@collect
                  lastSentAt = now
                  val jpeg = videoFrameI420ToJpeg(frame, quality = 68, maxDim = 640)
                  if (jpeg != null) {
                    val preview = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                    if (preview != null) {
                      _status.update { it.copy(lastCapturedPhoto = preview) }
                    }
                    onFrameJpeg(jpeg)
                  }
                }
              }

          // Give uncompressed stream 2.8s to emit a frame; otherwise switch cleanly to compressed capture loop
          delay(2_800L)
          if (!receivedRawFrame && isActive) {
            videoCollector.cancel()
            val fallbackStream =
                cameraMutex.withLock {
                  stopCameraOnly()
                  ensureStreaming(includeAudio = false, compressVideo = true)
                }
            while (isActive && fallbackStream != null) {
              fallbackStream.capturePhoto().onSuccess { photo ->
                val bmp = withContext(Dispatchers.Default) { decodePhoto(photo) }
                if (bmp != null) {
                  val scaled = withContext(Dispatchers.Default) { scaleDown(bmp, 640) }
                  val jpeg = withContext(Dispatchers.Default) { compressJpeg(scaled, 68) }
                  _status.update { it.copy(lastCapturedPhoto = scaled) }
                  onFrameJpeg(jpeg)
                }
              }
              delay(1_100L)
            }
          } else {
            videoCollector.join()
          }
        }
  }

  fun stopLiveVideoLoop() {
    liveVideoJob?.cancel()
    liveVideoJob = null
    _status.update { it.copy(liveVideoActive = false) }
    scope.launch {
      cameraMutex.withLock {
        if (!nativePcmAudioEnabled) {
          stopCameraOnly()
        }
      }
    }
  }

  private suspend fun ensureStreaming(
      includeAudio: Boolean = nativePcmAudioEnabled,
      compressVideo: Boolean = true,
  ): Stream? {
    val activeSession = ensureSessionStarted() ?: return null

    val currentStream = stream
    if (currentStream != null && currentStream.state.value == StreamState.STREAMING) {
      return currentStream
    }

    stopCameraOnly()

    val config =
        if (includeAudio) {
          StreamConfiguration(
              audioCodec = AudioCodec.PCM(AudioSampleRate.RATE_16000, 1),
              videoQuality = VideoQuality.LOW,
              frameRate = 7,
              compressVideo = compressVideo,
          )
        } else {
          StreamConfiguration(
              videoQuality = if (compressVideo) VideoQuality.MEDIUM else VideoQuality.LOW,
              frameRate = if (compressVideo) 15 else 7,
              compressVideo = compressVideo,
          )
        }

    var addedCamera: Camera? = null
    activeSession
        .addCamera(config)
        .onSuccess { addedCamera = it }
        .onFailure { error, _ ->
          _status.update { it.copy(lastError = "Camera attach failed: ${error.description}") }
        }
    val nonNullCamera = addedCamera ?: return null

    camera = nonNullCamera
    val newStream = nonNullCamera.stream
    stream = newStream

    if (includeAudio) {
      audioJob =
          scope.launch(Dispatchers.IO) {
            newStream.audioStream.collect { frame ->
              val shortBuf = frame.buffer.duplicate().order(ByteOrder.nativeOrder()).asShortBuffer()
              if (!shortBuf.hasRemaining()) return@collect
              val samples = ShortArray(shortBuf.remaining())
              shortBuf.get(samples)
              _pcmAudioFrames.tryEmit(samples)
              _status.update { it.copy(pcmRmsLevel = computeNormalizedRms(samples)) }
            }
          }
      _status.update { it.copy(nativeAudioActive = true) }
    }

    scope.launch {
      newStream.state.collect { s -> _status.update { it.copy(streamState = s) } }
    }
    scope.launch {
      newStream.errorStream.collect { err ->
        Log.w(TAG, "Stream error: ${err.description}")
        _status.update { it.copy(lastError = err.description) }
      }
    }

    var startFailed = false
    newStream.start().onFailure { error, _ ->
      _status.update { it.copy(lastError = "Stream start failed: ${error.description}") }
      startFailed = true
    }
    if (startFailed) {
      stopCameraOnly()
      return null
    }

    val ready =
        withTimeoutOrNull(STREAM_WAIT_MS) {
          newStream.state.first { it == StreamState.STREAMING }
        }
    if (ready == null) {
      _status.update { it.copy(lastError = "Timed out waiting for glasses camera stream.") }
      stopCameraOnly()
      return null
    }
    return newStream
  }

  private suspend fun ensureSessionStarted(): DeviceSession? {
    val existing = session
    if (existing != null && existing.state.value == DeviceSessionState.STARTED) {
      if (hardwareButtonsEnabled && inputsCapability == null) {
        attachInputsIfNeeded(existing)
      }
      return existing
    }

    if (existing != null && existing.state.value != DeviceSessionState.STOPPED) {
      detachInputs()
      existing.stop()
      withTimeoutOrNull(5_000L) { existing.state.first { it == DeviceSessionState.STOPPED } }
    }

    var createdSession: DeviceSession? = null
    Wearables.createSession(deviceSelector)
        .onSuccess { createdSession = it }
        .onFailure { error, _ ->
          if (_status.value.donState == DonState.DONNED || _status.value.mockEnabled) {
            _status.update { it.copy(lastError = "Session failed: ${error.description}") }
          } else {
            Log.d(TAG, "Idle session skipped: ${error.description}")
          }
        }
    val created = createdSession ?: return null

    session = created
    scope.launch {
      created.state.collect { state -> _status.update { it.copy(sessionState = state) } }
    }
    scope.launch {
      created.errors.collect { err ->
        Log.w(TAG, "Session error: ${err.description}")
        if (_status.value.donState == DonState.DONNED || _status.value.mockEnabled) {
          _status.update { it.copy(lastError = err.description) }
        }
      }
    }

    created.start()
    val started =
        withTimeoutOrNull(SESSION_WAIT_MS) {
          created.state.first { it == DeviceSessionState.STARTED }
        }
    if (started == null) {
      val s = _status.value
      val isActuallyWorn = s.donState == DonState.DONNED || s.mockEnabled
      if (isActuallyWorn) {
        _status.update {
          it.copy(lastError = "Glasses session timed out. Try power-cycling the glasses.")
        }
      } else {
        Log.d(TAG, "Glasses session timed out while idle/in-case (don=${s.donState}, charging=${s.chargingState})")
      }
      created.stop()
      session = null
      return null
    }
    if (hardwareButtonsEnabled) {
      attachInputsIfNeeded(created)
    }
    return created
  }

  private fun attachInputsIfNeeded(activeSession: DeviceSession) {
    if (inputsCapability != null) return
    activeSession
        .addInputs(
            InputsConfiguration(
                sources =
                    setOf(
                        InputSource.CAPTURE_BUTTON,
                        InputSource.CAPTOUCH,
                        InputSource.ACTION_BUTTON,
                    ),
                consumeBack = false,
            ),
        )
        .onSuccess { inputs ->
          inputsCapability = inputs
          _status.update { it.copy(inputsActive = true, inputsStatus = "Active") }
          inputsCollectorsJob =
              scope.launch {
                launch {
                  inputs.state.collect { state ->
                    _status.update {
                      it.copy(
                          inputsActive = state == InputsState.ACTIVE,
                          inputsStatus = state.name,
                      )
                    }
                  }
                }
                launch {
                  inputs.errors.collect { err ->
                    err?.let {
                      Log.w(TAG, "Inputs error: ${it.description}")
                      _status.update { s -> s.copy(inputsStatus = it.description) }
                    }
                  }
                }
                launch {
                  inputs.events.collect { event -> handleInputEvent(event) }
                }
              }
        }
        .onFailure { error, _ ->
          Log.w(TAG, "Inputs attach skipped: ${error.description}")
          _status.update {
            it.copy(
                inputsActive = false,
                inputsStatus = "Unavailable (${error.description})",
            )
          }
        }
  }

  private fun handleInputEvent(event: InputEvent) {
    when (event) {
      is InputEvent.Capture -> {
        when (event.pressType) {
          CapturePressType.DOUBLE_PRESS -> {
            shortPressDebounceJob?.cancel()
            shortPressDebounceJob = null
            _triggers.tryEmit(GlassesTrigger.TALK_WITH_VISION)
          }
          CapturePressType.SHORT_PRESS -> {
            if (shortPressDebounceJob?.isActive == true) {
              shortPressDebounceJob?.cancel()
              shortPressDebounceJob = null
              _triggers.tryEmit(GlassesTrigger.TALK_WITH_VISION)
            } else {
              shortPressDebounceJob =
                  scope.launch {
                    delay(DOUBLE_PRESS_WINDOW_MS)
                    _triggers.tryEmit(GlassesTrigger.TALK)
                  }
            }
          }
          CapturePressType.HOLD -> Unit
        }
      }
      is InputEvent.Back,
      is InputEvent.Button -> _triggers.tryEmit(GlassesTrigger.INTERRUPT)
      else -> Unit
    }
  }

  private fun detachInputs() {
    shortPressDebounceJob?.cancel()
    shortPressDebounceJob = null
    inputsCollectorsJob?.cancel()
    inputsCollectorsJob = null
    if (inputsCapability != null) {
      runCatching { session?.removeInputs() }
    }
    inputsCapability = null
    _status.update { it.copy(inputsActive = false, inputsStatus = "Off") }
  }

  private fun scheduleIdleShutdown() {
    if (nativePcmAudioEnabled) return
    idleShutdownJob?.cancel()
    idleShutdownJob =
        scope.launch {
          delay(CAMERA_IDLE_TIMEOUT_MS)
          cameraMutex.withLock { stopCameraOnly() }
        }
  }

  private fun stopCameraOnly() {
    audioJob?.cancel()
    audioJob = null
    runCatching { camera?.close() }
    camera = null
    stream = null
    _status.update {
      it.copy(
          streamState = StreamState.STOPPED,
          nativeAudioActive = false,
          liveVideoActive = false,
          pcmRmsLevel = 0f,
      )
    }
  }

  fun stopCameraAndSession() {
    liveVideoJob?.cancel()
    liveVideoJob = null
    idleShutdownJob?.cancel()
    idleShutdownJob = null
    nativePcmAudioEnabled = false
    stopCameraOnly()
    detachInputs()
    runCatching { session?.stop() }
    session = null
    _status.update { it.copy(sessionState = DeviceSessionState.STOPPED) }
  }

  private fun computeNormalizedRms(samples: ShortArray): Float {
    if (samples.isEmpty()) return 0f
    var sum = 0.0
    for (s in samples) {
      val v = s.toDouble()
      sum += v * v
    }
    val rms = sqrt(sum / samples.size)
    return (rms / 8000.0).toFloat().coerceIn(0f, 1f)
  }

  private fun decodePhoto(photo: PhotoData): Bitmap? =
      when (photo) {
        is PhotoData.Bitmap -> photo.bitmap
        is PhotoData.HEIC -> decodeWithOrientation(photo.data)
      }

  private fun decodeWithOrientation(data: ByteBuffer): Bitmap? {
    val buffer = data.duplicate().apply { rewind() }
    val bytes = ByteArray(buffer.remaining())
    buffer.get(bytes)
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
    val orientation =
        runCatching {
              ByteArrayInputStream(bytes).use {
                ExifInterface(it)
                    .getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL,
                    )
              }
            }
            .getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    val matrix = Matrix()
    when (orientation) {
      ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
      ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
      ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
      ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
      ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
      else -> return bitmap
    }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also {
      if (it !== bitmap) bitmap.recycle()
    }
  }

  private fun scaleDown(bitmap: Bitmap, maxDim: Int): Bitmap {
    val maxSide = maxOf(bitmap.width, bitmap.height)
    if (maxSide <= maxDim) return bitmap
    val ratio = maxDim.toFloat() / maxSide.toFloat()
    val w = (bitmap.width * ratio).toInt().coerceAtLeast(1)
    val h = (bitmap.height * ratio).toInt().coerceAtLeast(1)
    return Bitmap.createScaledBitmap(bitmap, w, h, true)
  }

  private fun compressJpeg(bitmap: Bitmap, quality: Int): ByteArray {
    val out = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
    return out.toByteArray()
  }

  private fun videoFrameI420ToJpeg(frame: VideoFrame, quality: Int, maxDim: Int): ByteArray? {
    val w = frame.width
    val h = frame.height
    if (w <= 0 || h <= 0) return null
    val ySize = w * h
    val uvSize = (w / 2) * (h / 2)
    val dup = frame.buffer.duplicate().apply { rewind() }
    if (dup.remaining() < ySize + uvSize * 2) return null

    val i420 = ByteArray(ySize + uvSize * 2)
    dup.get(i420)
    val nv21 = ByteArray(i420.size)
    System.arraycopy(i420, 0, nv21, 0, ySize)
    var outIdx = ySize
    for (i in 0 until uvSize) {
      nv21[outIdx++] = i420[ySize + uvSize + i] // V
      nv21[outIdx++] = i420[ySize + i] // U
    }

    val rawOut = ByteArrayOutputStream()
    YuvImage(nv21, ImageFormat.NV21, w, h, null).compressToJpeg(Rect(0, 0, w, h), quality, rawOut)
    val jpegBytes = rawOut.toByteArray()
    if (maxOf(w, h) <= maxDim) return jpegBytes
    val decoded = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size) ?: return jpegBytes
    val scaled = scaleDown(decoded, maxDim)
    val out = compressJpeg(scaled, quality)
    if (scaled !== decoded) scaled.recycle()
    decoded.recycle()
    return out
  }
}
