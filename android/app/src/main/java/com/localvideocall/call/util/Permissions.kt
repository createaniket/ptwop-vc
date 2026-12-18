package com.localvideocall.call.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

object Permissions {
  fun hasCamera(context: Context): Boolean = granted(context, Manifest.permission.CAMERA)

  fun hasMicrophone(context: Context): Boolean = granted(context, Manifest.permission.RECORD_AUDIO)

  fun canPostNotifications(context: Context): Boolean =
    Build.VERSION.SDK_INT < 33 || granted(context, Manifest.permission.POST_NOTIFICATIONS)

  private fun granted(context: Context, permission: String): Boolean =
    context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}
