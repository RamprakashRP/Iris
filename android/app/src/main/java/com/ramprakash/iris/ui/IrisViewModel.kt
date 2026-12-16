package com.ramprakash.iris.ui

import android.app.Activity
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import com.ramprakash.iris.IrisApplication
import com.ramprakash.iris.audio.ListenMode
import com.ramprakash.iris.runtime.IrisUiState
import com.ramprakash.iris.runtime.PersonaPreset
import com.ramprakash.iris.runtime.TtsProvider
import kotlinx.coroutines.flow.StateFlow

/**
 * Thin lifecycle-aware ViewModel facade over the process-scoped [com.ramprakash.iris.runtime.IrisRuntime]
 * so background audio, Meta DAT sessions, and WebSocket connections survive when the UI is swiped
 * away from Recents (Module 5 M5.5).
 */
class IrisViewModel(application: Application) : AndroidViewModel(application) {
  private val runtime = (application as IrisApplication).runtime

  val uiState: StateFlow<IrisUiState> = runtime.uiState

  fun attachWearablesPermissionRequester(requester: suspend (Permission) -> PermissionStatus) {
    runtime.attachWearablesPermissionRequester(requester)
  }

  fun onRuntimePermissionsGranted() {
    runtime.onRuntimePermissionsGranted()
  }

  fun refreshSystemHealth() {
    runtime.refreshSystemHealth()
  }

  fun setMasterActive(enabled: Boolean) {
    runtime.setMasterActive(enabled)
  }

  fun onUiTaskAttached() {
    runtime.onUiTaskAttached()
  }

  fun onUiTaskDetached(fromTaskRemoved: Boolean) {
    runtime.onUiTaskDetached(fromTaskRemoved)
  }

  fun setAutoWakeOnBluetooth(enabled: Boolean) {
    runtime.setAutoWakeOnBluetooth(enabled)
  }

  fun updateServerSettings(
      homeHost: String,
      awayHost: String,
      port: String,
      token: String,
      useTls: Boolean,
  ) {
    runtime.updateServerSettings(homeHost, awayHost, port, token, useTls)
  }

  fun updateWakeWord(word: String) {
    runtime.updateWakeWord(word)
  }

  fun connectServer() {
    runtime.connectServer()
  }

  fun disconnectServer() {
    runtime.disconnectServer()
  }

  fun connectGlasses(activity: Activity) {
    runtime.connectGlasses(activity)
  }

  fun disconnectGlasses(activity: Activity) {
    runtime.disconnectGlasses(activity)
  }

  fun toggleMockGlasses() {
    runtime.toggleMockGlasses()
  }

  fun setListenMode(mode: ListenMode) {
    runtime.setListenMode(mode)
  }

  fun togglePocketService() {
    runtime.togglePocketService()
  }

  fun toggleAutoFollowUp() {
    runtime.toggleAutoFollowUp()
  }

  fun toggleHardwareButtons() {
    runtime.toggleHardwareButtons()
  }

  fun toggleNativePcmAudio() {
    runtime.toggleNativePcmAudio()
  }

  fun toggleDirectAudio() {
    runtime.toggleDirectAudio()
  }

  fun setTtsProvider(provider: TtsProvider) {
    runtime.setTtsProvider(provider)
  }

  fun setCloudVoice(voice: String) {
    runtime.setCloudVoice(voice)
  }

  fun setPersonaPreset(preset: PersonaPreset) {
    runtime.setPersonaPreset(preset)
  }

  fun setCustomPersona(style: String) {
    runtime.setCustomPersona(style)
  }

  fun setSpeechRate(rate: Float) {
    runtime.setSpeechRate(rate)
  }

  fun startLiveSession(withVideo: Boolean) {
    runtime.startLiveSession(withVideo)
  }

  fun stopLiveSession() {
    runtime.stopLiveSession()
  }

  fun startTalk(withVision: Boolean) {
    runtime.startTalk(withVision)
  }

  fun interrupt() {
    runtime.interrupt()
  }

  fun sendManualPrompt(prompt: String, withVision: Boolean) {
    runtime.sendManualPrompt(prompt, withVision)
  }

  fun clearError() {
    runtime.clearError()
  }

  fun clearMessages() {
    runtime.clearMessages()
  }

  fun clearDiagnostics() {
    runtime.clearDiagnostics()
  }

  fun exportDiagnostics(): String = runtime.exportDiagnostics()

  override fun onCleared() {
    super.onCleared()
    // Detach Activity-scoped permission launcher only; keep IrisRuntime alive in background.
    runtime.attachWearablesPermissionRequester(null)
  }
}
