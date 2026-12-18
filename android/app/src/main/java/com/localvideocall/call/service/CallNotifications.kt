package com.localvideocall.call.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.localvideocall.call.util.Permissions

object CallNotifications {
  private const val TAG = "CallNotifications"
  private const val CHANNEL_ONGOING = "lvc_ongoing_call"
  private const val CHANNEL_INCOMING = "lvc_incoming_call"
  const val ID_ONGOING = 4101
  private const val ID_INCOMING = 4102

  fun ensureChannels(context: Context) {
    if (Build.VERSION.SDK_INT < 26) return
    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    nm.createNotificationChannel(
      NotificationChannel(CHANNEL_ONGOING, "Ongoing call", NotificationManager.IMPORTANCE_LOW).apply {
        description = "Shown while a call keeps running in the background"
        setShowBadge(false)
      },
    )
    nm.createNotificationChannel(
      NotificationChannel(CHANNEL_INCOMING, "Incoming calls", NotificationManager.IMPORTANCE_HIGH).apply {
        description = "Incoming call alerts when the app is in the background"
      },
    )
  }

  fun ongoing(context: Context, peerName: String): Notification {
    ensureChannels(context)
    return NotificationCompat.Builder(context, CHANNEL_ONGOING)
      .setSmallIcon(android.R.drawable.presence_video_online)
      .setContentTitle("Video call in progress")
      .setContentText("With $peerName · camera pauses while the app is in the background")
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setCategory(NotificationCompat.CATEGORY_CALL)
      .setPriority(NotificationCompat.PRIORITY_LOW)
      .setContentIntent(openAppIntent(context))
      .build()
  }

  fun showIncoming(context: Context, callerName: String) {
    if (!Permissions.canPostNotifications(context)) return
    ensureChannels(context)
    val notification =
      NotificationCompat.Builder(context, CHANNEL_INCOMING)
        .setSmallIcon(android.R.drawable.sym_call_incoming)
        .setContentTitle("Incoming video call")
        .setContentText("$callerName is calling. Tap to answer.")
        .setCategory(NotificationCompat.CATEGORY_CALL)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setAutoCancel(true)
        .setContentIntent(openAppIntent(context))
        .build()
    try {
      NotificationManagerCompat.from(context).notify(ID_INCOMING, notification)
    } catch (e: SecurityException) {
      Log.w(TAG, "Notification permission missing: ${e.message}")
    }
  }

  fun cancelIncoming(context: Context) {
    NotificationManagerCompat.from(context).cancel(ID_INCOMING)
  }

  private fun openAppIntent(context: Context): PendingIntent {
    val launch =
      context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
        addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
      } ?: Intent()
    return PendingIntent.getActivity(
      context,
      0,
      launch,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }
}
