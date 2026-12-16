package com.ramprakash.iris

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import com.ramprakash.iris.diagnostics.IrisDiagnostics
import com.ramprakash.iris.service.IrisCompanionService
import com.ramprakash.iris.ui.IrisAppRoot
import com.ramprakash.iris.ui.IrisViewModel
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class MainActivity : ComponentActivity() {
  private val viewModel: IrisViewModel by viewModels()

  private val permissionMutex = Mutex()
  private var wearablesPermContinuation: CancellableContinuation<PermissionStatus>? = null

  private val runtimePermissionsLauncher =
      registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        val btGranted = results[Manifest.permission.BLUETOOTH_CONNECT] != false
        if (btGranted) {
          viewModel.onRuntimePermissionsGranted()
        }
      }

  private val wearablesPermissionLauncher =
      registerForActivityResult(Wearables.RequestPermissionContract()) { result ->
        val status = result.getOrDefault(PermissionStatus.Denied)
        wearablesPermContinuation?.resume(status)
        wearablesPermContinuation = null
      }

  private val companionAssociationLauncher =
      registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        IrisCompanionService.rememberAssociatedDevices(this)
        viewModel.refreshSystemHealth()
      }

  fun linkGlassesForAutoWake() {
    IrisCompanionService.requestGlassesAssociation(
        activity = this,
        onIntentSender = { sender ->
          runCatching {
            companionAssociationLauncher.launch(IntentSenderRequest.Builder(sender).build())
          }
        },
        onFailure = { msg -> IrisDiagnostics.log("CDM", msg) },
    )
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    viewModel.onUiTaskAttached()
    viewModel.attachWearablesPermissionRequester { perm -> requestWearablesPermission(perm) }
    setContent { IrisAppRoot(viewModel = viewModel, activity = this) }
  }

  override fun onDestroy() {
    super.onDestroy()
    if (!isChangingConfigurations) {
      viewModel.onUiTaskDetached(fromTaskRemoved = false)
    }
  }

  override fun onResume() {
    super.onResume()
    viewModel.refreshSystemHealth()
  }

  override fun onStart() {
    super.onStart()
    val perms = buildList {
      add(Manifest.permission.BLUETOOTH)
      add(Manifest.permission.BLUETOOTH_CONNECT)
      add(Manifest.permission.INTERNET)
      add(Manifest.permission.RECORD_AUDIO)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        add(Manifest.permission.POST_NOTIFICATIONS)
      }
    }
    runtimePermissionsLauncher.launch(perms.toTypedArray())
  }

  private suspend fun requestWearablesPermission(permission: Permission): PermissionStatus {
    return permissionMutex.withLock {
      suspendCancellableCoroutine { continuation ->
        wearablesPermContinuation = continuation
        continuation.invokeOnCancellation { wearablesPermContinuation = null }
        wearablesPermissionLauncher.launch(permission)
      }
    }
  }
}
