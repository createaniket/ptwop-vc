package com.localvideocall.call.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import com.localvideocall.call.util.Permissions

/**
 * Keeps the process (and microphone access) alive while a connected call is in the background.
 * Android only lets a backgrounded app keep using the microphone from a foreground service of type
 * "microphone" that was started while the app was visible, which is when the engine starts it.
 * The camera is deliberately paused in the background (see CallEngine.onAppBackground).
 */
class CallForegroundService : Service() {

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val peer = intent?.getStringExtra(EXTRA_PEER) ?: "your contact"
    val notification = CallNotifications.ongoing(this, peer)
    try {
      if (Build.VERSION.SDK_INT >= 30) {
        startForeground(CallNotifications.ID_ONGOING, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
      } else {
        startForeground(CallNotifications.ID_ONGOING, notification)
      }
    } catch (e: Exception) {
      // E.g. ForegroundServiceStartNotAllowedException or a missing microphone permission.
      Log.w(TAG, "Could not enter foreground: ${e.message}")
      stopSelf()
    }
    return START_NOT_STICKY
  }

  override fun onTaskRemoved(rootIntent: Intent?) {
    // The user swiped the app away; the engine's activity-destroy hook ends the call.
    stopSelf()
    super.onTaskRemoved(rootIntent)
  }

  companion object {
    private const val TAG = "CallForegroundService"
    private const val EXTRA_PEER = "peer"

    fun start(context: Context, peerName: String) {
      if (!Permissions.hasMicrophone(context)) return
      val intent = Intent(context, CallForegroundService::class.java).putExtra(EXTRA_PEER, peerName)
      try {
        ContextCompat.startForegroundService(context, intent)
      } catch (e: Exception) {
        Log.w(TAG, "startForegroundService failed: ${e.message}")
      }
    }

    fun stop(context: Context) {
      try {
        context.stopService(Intent(context, CallForegroundService::class.java))
      } catch (e: Exception) {
        Log.w(TAG, "stopService failed: ${e.message}")
      }
    }
  }
}
