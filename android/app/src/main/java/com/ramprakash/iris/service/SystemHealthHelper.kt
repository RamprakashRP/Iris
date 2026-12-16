package com.ramprakash.iris.service

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat

data class SystemHealthStatus(
    val batteryUnrestricted: Boolean = false,
    val recordAudioGranted: Boolean = false,
    val bluetoothConnectGranted: Boolean = false,
    val notificationsGranted: Boolean = true,
) {
  val allHealthy: Boolean
    get() =
        batteryUnrestricted &&
            recordAudioGranted &&
            bluetoothConnectGranted &&
            notificationsGranted
}

/**
 * Inspects Samsung One UI battery exemption & runtime permissions and offers 1-tap shortcuts into
 * Settings so background listening survives lock screen & App-Closed mode (Module 5 M5.4).
 */
object SystemHealthHelper {
  fun check(context: Context): SystemHealthStatus {
    val pm = context.getSystemService(PowerManager::class.java)
    val unrestricted = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    val audio =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    val bt =
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
    val notif =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
              PackageManager.PERMISSION_GRANTED
        } else {
          true
        }
    return SystemHealthStatus(
        batteryUnrestricted = unrestricted,
        recordAudioGranted = audio,
        bluetoothConnectGranted = bt,
        notificationsGranted = notif,
    )
  }

  fun openBatteryUnrestrictedSettings(context: Context) {
    val direct =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
          data = Uri.parse("package:${context.packageName}")
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    val opened = runCatching { context.startActivity(direct); true }.getOrDefault(false)
    if (!opened) {
      openAppDetails(context)
    }
  }

  fun openAppDetails(context: Context) {
    val intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
          data = Uri.fromParts("package", context.packageName, null)
          addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    runCatching { context.startActivity(intent) }
  }
}
