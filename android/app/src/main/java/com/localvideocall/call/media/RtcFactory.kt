package com.localvideocall.call.media

import android.content.Context
import android.util.Log
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.PeerConnectionFactory
import org.webrtc.audio.JavaAudioDeviceModule

/**
 * Process-wide WebRTC objects: the native library, one shared EGL context (used by the camera
 * capturer, the encoder/decoder and every renderer) and one PeerConnectionFactory. They are created
 * lazily and live as long as the process; each call creates and disposes its own PeerConnection,
 * tracks and capturer.
 */
object RtcFactory {
  private const val TAG = "RtcFactory"

  @Volatile private var initialized = false
  private var appContext: Context? = null
  private var eglBase: EglBase? = null
  private var factory: PeerConnectionFactory? = null

  /** Receives audio device errors (microphone busy, playback failure). Set by the engine. */
  @Volatile var audioErrorListener: ((String) -> Unit)? = null

  @Synchronized
  fun init(context: Context) {
    if (initialized) return
    val app = context.applicationContext
    appContext = app
    PeerConnectionFactory.initialize(
      PeerConnectionFactory.InitializationOptions.builder(app)
        .setEnableInternalTracer(false)
        .createInitializationOptions(),
    )
    initialized = true
  }

  @Synchronized
  fun eglContext(): EglBase.Context {
    val existing = eglBase
    if (existing != null) return existing.eglBaseContext
    val created = EglBase.create()
    eglBase = created
    return created.eglBaseContext
  }

  @Synchronized
  fun factory(): PeerConnectionFactory {
    factory?.let { return it }
    val app = checkNotNull(appContext) { "RtcFactory.init() must be called first" }
    val egl = eglContext()
    val adm =
      JavaAudioDeviceModule.builder(app)
        .setUseHardwareAcousticEchoCanceler(JavaAudioDeviceModule.isBuiltInAcousticEchoCancelerSupported())
        .setUseHardwareNoiseSuppressor(JavaAudioDeviceModule.isBuiltInNoiseSuppressorSupported())
        .setAudioRecordErrorCallback(
          object : JavaAudioDeviceModule.AudioRecordErrorCallback {
            override fun onWebRtcAudioRecordInitError(errorMessage: String?) = report("Microphone init failed: $errorMessage")

            override fun onWebRtcAudioRecordStartError(
              errorCode: JavaAudioDeviceModule.AudioRecordStartErrorCode?,
              errorMessage: String?,
            ) = report("Microphone could not start: $errorMessage")

            override fun onWebRtcAudioRecordError(errorMessage: String?) = report("Microphone error: $errorMessage")
          },
        )
        .setAudioTrackErrorCallback(
          object : JavaAudioDeviceModule.AudioTrackErrorCallback {
            override fun onWebRtcAudioTrackInitError(errorMessage: String?) = report("Audio playback init failed: $errorMessage")

            override fun onWebRtcAudioTrackStartError(
              errorCode: JavaAudioDeviceModule.AudioTrackStartErrorCode?,
              errorMessage: String?,
            ) = report("Audio playback could not start: $errorMessage")

            override fun onWebRtcAudioTrackError(errorMessage: String?) = report("Audio playback error: $errorMessage")
          },
        )
        .createAudioDeviceModule()

    val created =
      PeerConnectionFactory.builder()
        .setOptions(PeerConnectionFactory.Options())
        .setAudioDeviceModule(adm)
        .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl, true, true))
        .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl))
        .createPeerConnectionFactory()
    // The factory keeps its own reference to the audio device module.
    adm.release()
    factory = created
    return created
  }

  private fun report(message: String) {
    Log.w(TAG, message)
    audioErrorListener?.invoke(message)
  }
}
