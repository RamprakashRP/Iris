package com.ramprakash.iris.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.ramprakash.iris.IrisApplication
import com.ramprakash.iris.MainActivity
import com.ramprakash.iris.R
import com.ramprakash.iris.diagnostics.IrisDiagnostics

/**
 * Foreground service keeping the glasses session, wake-word / speech listener, and WebSocket
 * bridge alive across screen lock AND when MainActivity is swiped from Recents (Module 5 M5.5).
 * Includes a 1-tap Stop action returning glasses immediately to stock behavior.
 */
class IrisForegroundService : Service() {

  companion object {
    private const val TAG = "IrisForegroundService"
    private const val CHANNEL_ID = "iris_bridge_channel"
    private const val NOTIFICATION_ID = 1001
    private const val WAKELOCK_TAG = "Iris::BridgeWakeLock"
    private const val WAKELOCK_TIMEOUT_MS = 4L * 60L * 60L * 1000L
    private const val ACTION_STOP = "com.ramprakash.iris.service.STOP"
    private const val ACTION_DISABLE_MASTER = "com.ramprakash.iris.service.DISABLE_MASTER"

    fun start(context: Context): Boolean {
      val intent =
          Intent(context, IrisForegroundService::class.java).apply {
            `package` = context.packageName
          }
      return runCatching {
            context.startForegroundService(intent)
            true
          }
          .onFailure { e -> IrisDiagnostics.log("Service", "FGS start blocked: ${e.message}") }
          .getOrDefault(false)
    }

    fun stop(context: Context) {
      val intent =
          Intent(context, IrisForegroundService::class.java).apply {
            `package` = context.packageName
            action = ACTION_STOP
          }
      runCatching { context.stopService(intent) }
    }
  }

  private var wakeLock: PowerManager.WakeLock? = null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    createNotificationChannel()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_DISABLE_MASTER) {
      (applicationContext as? IrisApplication)?.runtime?.setMasterActive(false)
      stopSelfCleanly()
      return START_NOT_STICKY
    }

    val serviceType =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
          ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
              ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
          ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        }

    try {
      startForeground(NOTIFICATION_ID, createNotification(), serviceType)
    } catch (e: Exception) {
      Log.e(TAG, "Failed to start foreground service", e)
      IrisDiagnostics.log("Service", "startForeground failed: ${e.message}")
      stopSelf()
      return START_NOT_STICKY
    }

    if (intent?.action == ACTION_STOP) {
      stopSelfCleanly()
      return START_NOT_STICKY
    }

    (applicationContext as? IrisApplication)?.runtime?.setServiceRunningState(true)
    acquireWakeLock()
    IrisDiagnostics.log("Service", "Foreground runtime active (START_STICKY)")
    return START_STICKY
  }

  override fun onDestroy() {
    releaseWakeLock()
    (applicationContext as? IrisApplication)?.runtime?.setServiceRunningState(false)
    IrisDiagnostics.log("Service", "Foreground service destroyed")
    super.onDestroy()
  }

  private fun stopSelfCleanly() {
    releaseWakeLock()
    (applicationContext as? IrisApplication)?.runtime?.setServiceRunningState(false)
    stopForeground(STOP_FOREGROUND_REMOVE)
    stopSelf()
  }

  private fun createNotificationChannel() {
    val channel =
        NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            )
            .apply {
              description = getString(R.string.notification_channel_description)
              setShowBadge(false)
            }
    getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
  }

  private fun createNotification(): Notification {
    val openIntent =
        PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
              flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    val stopMasterIntent =
        PendingIntent.getService(
            this,
            2,
            Intent(this, IrisForegroundService::class.java).apply {
              `package` = packageName
              action = ACTION_DISABLE_MASTER
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    return NotificationCompat.Builder(this, CHANNEL_ID)
        .setContentTitle(getString(R.string.app_name))
        .setContentText("Iris active in background for Ray-Ban Meta")
        .setSmallIcon(android.R.drawable.ic_btn_speak_now)
        .setContentIntent(openIntent)
        .addAction(android.R.drawable.ic_media_pause, "Stop (Stock Mode)", stopMasterIntent)
        .setOngoing(true)
        .setSilent(true)
        .build()
  }

  private fun acquireWakeLock() {
    if (wakeLock?.isHeld == true) return
    val pm = getSystemService(PowerManager::class.java)
    wakeLock =
        pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKELOCK_TAG).apply {
          setReferenceCounted(false)
          acquire(WAKELOCK_TIMEOUT_MS)
        }
  }

  private fun releaseWakeLock() {
    runCatching {
      if (wakeLock?.isHeld == true) {
        wakeLock?.release()
      }
    }
    wakeLock = null
  }
}
