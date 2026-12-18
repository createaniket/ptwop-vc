package com.localvideocall.call.media

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.util.Log

/**
 * Call audio: communication mode, audio focus (so other apps and phone calls interrupt us
 * correctly), and routing between loudspeaker, earpiece and wired/USB headsets.
 * All methods must be called on the engine thread; callbacks are delivered on [handler].
 */
class CallAudioManager(context: Context, private val handler: Handler, private val listener: Listener) {

  interface Listener {
    /** Another app (or a phone call) took or returned audio focus. */
    fun onAudioInterruption(interrupted: Boolean)

    /** Routing changed because a headset was plugged in or removed. */
    fun onAudioRouteChanged(speakerOn: Boolean, headsetConnected: Boolean)
  }

  private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
  private var active = false
  private var savedMode = AudioManager.MODE_NORMAL
  private var savedMicMute = false
  private var savedSpeaker = false
  private var focusRequest: AudioFocusRequest? = null

  var speakerOn = true
    private set
  var headsetConnected = false
    private set

  private val focusListener =
    AudioManager.OnAudioFocusChangeListener { change ->
      handler.post {
        if (!active) return@post
        when (change) {
          AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> listener.onAudioInterruption(true)
          AudioManager.AUDIOFOCUS_GAIN -> listener.onAudioInterruption(false)
          else -> Unit // LOSS_TRANSIENT_CAN_DUCK: keep talking.
        }
      }
    }

  private val deviceCallback =
    object : AudioDeviceCallback() {
      override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
        if (addedDevices?.any { isHeadset(it) } == true) handler.post { onHeadsetChanged() }
      }

      override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
        if (removedDevices?.any { isHeadset(it) } == true) handler.post { onHeadsetChanged() }
      }
    }

  fun start(preferSpeaker: Boolean) {
    if (active) return
    active = true
    savedMode = audioManager.mode
    savedMicMute = audioManager.isMicrophoneMute
    @Suppress("DEPRECATION")
    savedSpeaker = audioManager.isSpeakerphoneOn
    requestFocus()
    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
    audioManager.isMicrophoneMute = false
    headsetConnected = detectHeadset()
    audioManager.registerAudioDeviceCallback(deviceCallback, handler)
    // A plugged-in headset wins over the loudspeaker default.
    applyRoute(if (headsetConnected) false else preferSpeaker)
  }

  fun setSpeakerphoneOn(on: Boolean) {
    if (!active) {
      speakerOn = on
      return
    }
    applyRoute(on)
  }

  fun stop() {
    if (!active) return
    active = false
    try {
      audioManager.unregisterAudioDeviceCallback(deviceCallback)
    } catch (_: Exception) {
    }
    if (Build.VERSION.SDK_INT >= 31) {
      audioManager.clearCommunicationDevice()
    } else {
      @Suppress("DEPRECATION")
      audioManager.isSpeakerphoneOn = savedSpeaker
    }
    audioManager.isMicrophoneMute = savedMicMute
    audioManager.mode = savedMode
    abandonFocus()
  }

  private fun onHeadsetChanged() {
    if (!active) return
    val connected = detectHeadset()
    if (connected == headsetConnected) return
    headsetConnected = connected
    // Plugging a headset in moves audio to it; unplugging returns to the loudspeaker.
    applyRoute(!connected)
    listener.onAudioRouteChanged(speakerOn, headsetConnected)
  }

  private fun applyRoute(speaker: Boolean) {
    speakerOn = speaker
    try {
      if (Build.VERSION.SDK_INT >= 31) {
        val devices = audioManager.availableCommunicationDevices
        val target =
          if (speaker) {
            devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
          } else {
            PRIVATE_ROUTES.firstNotNullOfOrNull { type -> devices.firstOrNull { it.type == type } }
          }
        if (target != null) audioManager.setCommunicationDevice(target) else audioManager.clearCommunicationDevice()
      } else {
        @Suppress("DEPRECATION")
        audioManager.isSpeakerphoneOn = speaker
      }
    } catch (e: Exception) {
      Log.w(TAG, "Audio routing failed: ${e.message}")
    }
  }

  private fun detectHeadset(): Boolean =
    audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { isHeadset(it) }

  private fun isHeadset(device: AudioDeviceInfo): Boolean = device.type in HEADSET_TYPES

  private fun requestFocus() {
    if (Build.VERSION.SDK_INT >= 26) {
      val request =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
          .setAudioAttributes(
            AudioAttributes.Builder()
              .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
              .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
              .build(),
          )
          .setOnAudioFocusChangeListener(focusListener, handler)
          .build()
      focusRequest = request
      audioManager.requestAudioFocus(request)
    } else {
      @Suppress("DEPRECATION")
      audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_VOICE_CALL, AudioManager.AUDIOFOCUS_GAIN)
    }
  }

  private fun abandonFocus() {
    if (Build.VERSION.SDK_INT >= 26) {
      focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
      focusRequest = null
    } else {
      @Suppress("DEPRECATION")
      audioManager.abandonAudioFocus(focusListener)
    }
  }

  companion object {
    private const val TAG = "CallAudioManager"

    private val HEADSET_TYPES =
      setOf(
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_USB_HEADSET,
      )

    /** Earpiece-or-headset routing, most specific first. */
    private val PRIVATE_ROUTES =
      listOf(
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
      )
  }
}
