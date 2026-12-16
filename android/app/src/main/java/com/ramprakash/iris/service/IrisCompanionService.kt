package com.ramprakash.iris.service

import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothDevice
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.companion.CompanionDeviceService
import android.content.Context
import android.content.IntentSender
import android.os.Build
import com.ramprakash.iris.IrisApplication
import com.ramprakash.iris.diagnostics.IrisDiagnostics
import java.util.regex.Pattern

/**
 * Android Companion Device Service granting OS-sanctioned background FGS startup when the user links
 * their Ray-Ban Meta glasses via CompanionDeviceManager.
 */
class IrisCompanionService : CompanionDeviceService() {
  companion object {
    fun requestGlassesAssociation(
        activity: Activity,
        onIntentSender: (IntentSender) -> Unit,
        onFailure: (String) -> Unit,
    ) {
      val cdm =
          activity.getSystemService(Context.COMPANION_DEVICE_SERVICE) as? CompanionDeviceManager
      if (cdm == null) {
        onFailure("CompanionDeviceManager unavailable on this device.")
        return
      }
      val filter =
          BluetoothDeviceFilter.Builder()
              .setNamePattern(Pattern.compile(".*(?:Ray-Ban|Meta|Oakley|RB).*", Pattern.CASE_INSENSITIVE))
              .build()
      val request =
          AssociationRequest.Builder()
              .addDeviceFilter(filter)
              .setSingleDevice(false)
              .build()

      cdm.associate(
          request,
          object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(intentSender: IntentSender) {
              onIntentSender(intentSender)
            }

            @Deprecated("Deprecated in Java")
            override fun onDeviceFound(intentSender: IntentSender) {
              onIntentSender(intentSender)
            }

            override fun onFailure(error: CharSequence?) {
              onFailure(error?.toString() ?: "Companion association cancelled")
            }
          },
          null,
      )
    }

    @SuppressLint("MissingPermission")
    fun rememberAssociatedDevices(context: Context) {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val cdm =
            context.getSystemService(Context.COMPANION_DEVICE_SERVICE) as? CompanionDeviceManager
        cdm?.myAssociations?.forEach { info ->
          info.deviceMacAddress?.toString()?.let { IrisBluetoothHelper.rememberAddress(context, it) }
        }
      }
    }
  }

  override fun onDeviceAppeared(associationInfo: AssociationInfo) {
    super.onDeviceAppeared(associationInfo)
    val addr =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          associationInfo.deviceMacAddress?.toString().orEmpty()
        } else {
          ""
        }
    IrisDiagnostics.log("CDM", "Companion glasses appeared ($addr)")
    (applicationContext as? IrisApplication)?.runtime?.onGlassesBluetoothConnected(addr)
  }

  @Deprecated("Deprecated in Java")
  override fun onDeviceAppeared(address: String) {
    @Suppress("DEPRECATION")
    super.onDeviceAppeared(address)
    IrisDiagnostics.log("CDM", "Companion glasses appeared ($address)")
    (applicationContext as? IrisApplication)?.runtime?.onGlassesBluetoothConnected(address)
  }

  override fun onDeviceDisappeared(associationInfo: AssociationInfo) {
    super.onDeviceDisappeared(associationInfo)
    IrisDiagnostics.log("CDM", "Companion glasses disappeared")
    (applicationContext as? IrisApplication)?.runtime?.onGlassesBluetoothDisconnected()
  }

  @Deprecated("Deprecated in Java")
  override fun onDeviceDisappeared(address: String) {
    @Suppress("DEPRECATION")
    super.onDeviceDisappeared(address)
    IrisDiagnostics.log("CDM", "Companion glasses disappeared ($address)")
    (applicationContext as? IrisApplication)?.runtime?.onGlassesBluetoothDisconnected()
  }
}
