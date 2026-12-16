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
 * Foreground service keeping Iris alive while Ray-Ban Meta glasses are connected or MainActivity is
 * active. Automatically checks sleep eligibility inside [onTaskRemoved] when swiped from Recents
 * so Iris shuts off completely instead of idling forever when glasses are off.
 */
class IrisForegroundService : Service() {

  companion object {
    private const val TAG = "IrisForegroundService"
    private const val CHANNEL_ID = "iris_bridge_channel"
    private const val NOTIFICATION_ID = 1001
    private const val WAKE_PROMPT_NOTIFICATION_ID = 1002
    private const val WAKELOCK_TAG = "Iris::BridgeWakeLock"
    private const val WAKELOCK_TIMEOUT_MS = 4L * 60L * 60L * 1000L
    private const val ACTION_STOP = "com.ramprakash.iris.service.STOP"
    private const val ACTION_DISABLE_MASTER = "com.ramprakash.iris.service.DISABLE_MASTER"
    private const val EXTRA_ALLOW_DEGRADED = "allow_degraded"

    fun start(context: Context, fromBackgroundWake: Boolean = false): Boolean {
      val intent =
          Intent(context, IrisForegroundService::class.java).apply {
            `package` = context.packageName
            putExtra(EXTRA_ALLOW_DEGRADED, fromBackgroundWake)
          }
      return runCatching {
            context.startForegroundService(intent)
            true
          }
          .onFailure { e ->
            IrisDiagnostics.log("Service", "FGS start blocked: ${e.message}")
            if (fromBackgroundWake) {
              postTapToWakeNotification(context)
            }
          }
          .getOrDefault(false)
    }

    fun stop(context: Context) {
      val intent =
          Intent(context, IrisForegroundService::class.java).apply {
            `package` = context.packageName
            action = ACTION_STOP
          }
      runCatching { context.stopService(intent) }
      runCatching {
        context.getSystemService(NotificationManager::class.java)?.cancel(WAKE_PROMPT_NOTIFICATION_ID)
      }
    }

    private fun postTapToWakeNotification(context: Context) {
      runCatching {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(context, nm)
        val pi =
            PendingIntent.getActivity(
                context,
                9,
                Intent(context, MainActivity::class.java).apply {
                  flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val n =
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle("Ray-Ban Meta Connected")
                .setContentText("Tap to activate Iris voice & vision bridge")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
        nm.notify(WAKE_PROMPT_NOTIFICATION_ID, n)
      }
    }

    private fun ensureChannel(context: Context, nm: NotificationManager) {
      val channel =
          NotificationChannel(
                  CHANNEL_ID,
                  context.getString(R.string.notification_channel_name),
                  NotificationManager.IMPORTANCE_LOW,
              )
              .apply {
                description = context.getString(R.string.notification_channel_description)
                setShowBadge(false)
              }
      nm.createNotificationChannel(channel)
    }
  }

  private var wakeLock: PowerManager.WakeLock? = null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    getSystemService(NotificationManager::class.java)?.let { ensureChannel(this, it) }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_DISABLE_MASTER) {
      (applicationContext as? IrisApplication)?.runtime?.setMasterActive(false)
      stopSelfCleanly()
      return START_NOT_STICKY
    }

    if (intent?.action == ACTION_STOP) {
      stopSelfCleanly()
      return START_NOT_STICKY
    }

    val fullType =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
          ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
              ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
          ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        }

    val notification = createNotification()
    val started =
        runCatching {
              startForeground(NOTIFICATION_ID, notification, fullType)
              true
            }
            .getOrElse { firstErr ->
              // Android 14+ may block MICROPHONE type on background BT wake; degrade to CONNECTED_DEVICE.
              val allowDegraded = intent?.getBooleanExtra(EXTRA_ALLOW_DEGRADED, false) == true
              if (allowDegraded && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching {
                      startForeground(
                          NOTIFICATION_ID,
                          notification,
                          ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
                      )
                      true
                    }
                    .getOrElse { secondErr ->
                      Log.e(TAG, "Degraded startForeground failed", secondErr)
                      false
                    }
              } else {
                Log.e(TAG, "Failed to start foreground service", firstErr)
                false
              }
            }

    if (!started) {
      IrisDiagnostics.log("Service", "startForeground rejected by OS; posting wake prompt")
      postTapToWakeNotification(this)
      stopSelf()
      return START_NOT_STICKY
    }

    runCatching {
      getSystemService(NotificationManager::class.java)?.cancel(WAKE_PROMPT_NOTIFICATION_ID)
    }
    (applicationContext as? IrisApplication)?.runtime?.setServiceRunningState(true)
    acquireWakeLock()
    IrisDiagnostics.log("Service", "Foreground runtime active (START_STICKY)")
    return START_STICKY
  }

  override fun onTaskRemoved(rootIntent: Intent?) {
    super.onTaskRemoved(rootIntent)
    IrisDiagnostics.log("Service", "App swiped from Recents -> checking glasses state")
    (applicationContext as? IrisApplication)?.runtime?.onUiTaskDetached(fromTaskRemoved = true)
  }

  override fun onDestroy() {
    releaseWakeLock()
    (applicationContext as? IrisApplication)?.runtime?.setServiceRunningState(false)
    IrisDiagnostics.log("Service", "Foreground service stopped")
    super.onDestroy()
  }

  private fun stopSelfCleanly() {
    releaseWakeLock()
    (applicationContext as? IrisApplication)?.runtime?.setServiceRunningState(false)
    stopForeground(STOP_FOREGROUND_REMOVE)
    stopSelf()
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
        .setContentText("Iris active with Ray-Ban Meta")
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
