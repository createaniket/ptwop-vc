package com.localvideocall.call

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.WindowManager
import com.facebook.react.bridge.LifecycleEventListener
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.UiThreadUtil
import com.facebook.react.module.annotations.ReactModule
import com.localvideocall.specs.NativeVideoCallSpec

/**
 * TurboModule bridge between JS and [CallEngine]. It holds no call state of its own: commands are
 * forwarded to the engine and engine snapshots are emitted to JS. It registers exactly one engine
 * observer and one lifecycle listener, and removes both in [invalidate], so a JS reload never
 * leaves duplicate listeners behind.
 */
@ReactModule(name = NativeVideoCallSpec.NAME)
class VideoCallModule(reactContext: ReactApplicationContext) :
  NativeVideoCallSpec(reactContext),
  CallEngine.Observer,
  LifecycleEventListener {

  private val engine = CallEngine.get(reactContext)
  @Volatile private var keepScreenOn = false

  override fun initialize() {
    super.initialize()
    engine.addObserver(this)
    reactApplicationContext.addLifecycleEventListener(this)
  }

  override fun invalidate() {
    engine.removeObserver(this)
    reactApplicationContext.removeLifecycleEventListener(this)
    super.invalidate()
  }

  // ---- Commands ----

  override fun getSnapshot(): String = engine.currentSnapshot()

  override fun startLocalServer(port: Double, promise: Promise) = engine.startLocalServer(port.toInt(), promise.asCompletion())

  override fun stopLocalServer(promise: Promise) = engine.stopLocalServer(promise.asCompletion())

  override fun acceptCall(promise: Promise) = engine.acceptCall(promise.asCompletion())

  override fun rejectCall() = engine.rejectCall()

  override fun startDiscovery() = engine.startDiscovery()

  override fun stopDiscovery() = engine.stopDiscovery()

  override fun connectToHost(ip: String, port: Double, roomId: String, promise: Promise) =
    engine.connectToHost(ip, port.toInt(), roomId, promise.asCompletion())

  override fun disconnect() = engine.disconnect()

  override fun startVideoCall(promise: Promise) = engine.startVideoCall(promise.asCompletion())

  override fun endCall() = engine.endCall()

  override fun toggleMicrophone() = engine.toggleMicrophone()

  override fun toggleCamera() = engine.toggleCamera()

  override fun switchCamera(promise: Promise) =
    engine.switchCamera { front, error ->
      if (error != null) promise.reject(error.code, error.message, error) else promise.resolve(front == true)
    }

  override fun setSpeakerphoneOn(on: Boolean) = engine.setSpeakerphoneOn(on)

  override fun refreshPermissions() = engine.refreshPermissions()

  override fun copyToClipboard(label: String, text: String) {
    UiThreadUtil.runOnUiThread {
      val clipboard = reactApplicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
      clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
    }
  }

  // ---- Engine observer ----

  override fun onStateChanged(json: String, inCall: Boolean) {
    emitOnStateChanged(json)
    updateKeepScreenOn(inCall)
  }

  override fun onNotice(json: String) {
    emitOnNotice(json)
  }

  // ---- Activity lifecycle ----

  override fun onHostResume() = engine.onAppForeground()

  override fun onHostPause() = engine.onAppBackground()

  override fun onHostDestroy() = engine.onAppDestroyed()

  private fun updateKeepScreenOn(inCall: Boolean) {
    if (inCall == keepScreenOn) return
    keepScreenOn = inCall
    UiThreadUtil.runOnUiThread {
      val window = reactApplicationContext.currentActivity?.window ?: return@runOnUiThread
      if (inCall) {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      } else {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      }
    }
  }

  private fun Promise.asCompletion() =
    Completion { error -> if (error == null) resolve(null) else reject(error.code, error.message, error) }
}
