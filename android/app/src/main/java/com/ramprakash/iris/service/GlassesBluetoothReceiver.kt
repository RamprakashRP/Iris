package com.ramprakash.iris.service

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.ramprakash.iris.IrisApplication
import com.ramprakash.iris.diagnostics.IrisDiagnostics

object IrisBluetoothHelper {
  private const val PREFS = "iris_prefs"
  private const val KEY_GLASSES_ADDRS = "known_glasses_bt_addrs"
  private val META_NAME_KEYWORDS =
      listOf("ray-ban", "rayban", "meta", "oakley", "rb meta", "wayfarer", "headliner", "skyler")

  fun hasConnectPermission(context: Context): Boolean =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
      } else {
        true
      }

  @SuppressLint("MissingPermission")
  fun isLikelyMetaGlasses(context: Context, device: BluetoothDevice?): Boolean {
    if (device == null) return false
    val addr = device.address.orEmpty()
    if (addr.isNotBlank() && addr in getKnownAddresses(context)) {
      return true
    }
    if (!hasConnectPermission(context)) return false
    val name = runCatching { device.name }.getOrNull().orEmpty().lowercase()
    if (META_NAME_KEYWORDS.any { name.contains(it) }) {
      if (addr.isNotBlank()) rememberAddress(context, addr)
      return true
    }
    return false
  }

  fun rememberAddress(context: Context, address: String) {
    if (address.isBlank()) return
    val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val next = (prefs.getStringSet(KEY_GLASSES_ADDRS, emptySet()) ?: emptySet()) + address
    prefs.edit().putStringSet(KEY_GLASSES_ADDRS, next).apply()
  }

  private fun getKnownAddresses(context: Context): Set<String> =
      context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
          .getStringSet(KEY_GLASSES_ADDRS, emptySet()) ?: emptySet()

  /**
   * Checks both AudioManager output/SCO routes and Bluetooth profile connection state to determine
   * whether Ray-Ban Meta glasses are currently linked over Bluetooth.
   */
  @SuppressLint("MissingPermission")
  fun isAnyGlassesAudioConnected(context: Context): Boolean {
    val am = context.getSystemService(AudioManager::class.java)
    if (am != null) {
      val audioConnected =
          am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { info ->
            val isBt =
                info.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    info.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        info.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
            if (!isBt) return@any false
            val label = info.productName?.toString()?.lowercase().orEmpty()
            val addr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.address else ""
            META_NAME_KEYWORDS.any { label.contains(it) } ||
                (addr.isNotBlank() && addr in getKnownAddresses(context))
          }
      if (audioConnected) return true
    }

    if (!hasConnectPermission(context)) return false
    val btAdapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return false
    if (!btAdapter.isEnabled) return false

    val headsetState = btAdapter.getProfileConnectionState(BluetoothProfile.HEADSET)
    val a2dpState = btAdapter.getProfileConnectionState(BluetoothProfile.A2DP)
    if (headsetState != BluetoothAdapter.STATE_CONNECTED &&
        a2dpState != BluetoothAdapter.STATE_CONNECTED) {
      return false
    }
    // Check if any bonded Meta glasses exist when BT audio profile is active
    val bonded = runCatching { btAdapter.bondedDevices }.getOrNull().orEmpty()
    return bonded.any { dev ->
      val addr = dev.address.orEmpty()
      val name = runCatching { dev.name }.getOrNull().orEmpty().lowercase()
      (addr in getKnownAddresses(context)) || META_NAME_KEYWORDS.any { name.contains(it) }
    }
  }
}

/**
 * Listens for Ray-Ban Meta Bluetooth connect/disconnect events (M5.5 Battery-Smart Wake): wakes
 * Iris when glasses activate over Bluetooth and puts Iris completely to sleep when disconnected and
 * MainActivity is closed.
 */
class GlassesBluetoothReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val action = intent.action ?: return
    val device: BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
          @Suppress("DEPRECATION")
          intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }

    if (!IrisBluetoothHelper.isLikelyMetaGlasses(context, device)) return
    val app = context.applicationContext as? IrisApplication ?: return

    when (action) {
      BluetoothDevice.ACTION_ACL_CONNECTED -> {
        IrisDiagnostics.log("BT", "Glasses ACL connected -> waking Iris")
        app.runtime.onGlassesBluetoothConnected(device?.address.orEmpty())
      }
      BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
        IrisDiagnostics.log("BT", "Glasses ACL disconnected -> checking sleep")
        app.runtime.onGlassesBluetoothDisconnected()
      }
      BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
      BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> {
        val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
        if (state == BluetoothProfile.STATE_CONNECTED) {
          IrisDiagnostics.log("BT", "Glasses profile connected -> waking Iris")
          app.runtime.onGlassesBluetoothConnected(device?.address.orEmpty())
        } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
          IrisDiagnostics.log("BT", "Glasses profile disconnected -> checking sleep")
          app.runtime.onGlassesBluetoothDisconnected()
        }
      }
    }
  }
}
