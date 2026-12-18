package com.localvideocall.call.media

import android.content.Context
import android.util.Log
import com.localvideocall.call.util.Permissions
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera1Enumerator
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraEnumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.MediaConstraints
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack

/**
 * Owns the local microphone track and camera capture for one call. All methods run on the engine
 * thread. Tracks are created only when the matching runtime permission is granted, so a call can
 * continue audio-only (or video-only) and pick up the missing track later.
 */
class LocalMedia(private val context: Context, private val events: Events) {

  interface Events {
    fun onCameraError(message: String)
    fun onCameraSwitched(front: Boolean)
  }

  var audioTrack: AudioTrack? = null
    private set
  var videoTrack: VideoTrack? = null
    private set
  var isCapturing = false
    private set
  var isFrontCamera = true
    private set
  var cameraCount = 0
    private set

  private var audioSource: AudioSource? = null
  private var videoSource: VideoSource? = null
  private var capturer: CameraVideoCapturer? = null
  private var textureHelper: SurfaceTextureHelper? = null
  private var disposed = false

  /** Returns the microphone track, creating it if the permission is granted. */
  fun ensureAudioTrack(): AudioTrack? {
    audioTrack?.let { return it }
    if (disposed || !Permissions.hasMicrophone(context)) return null
    val factory = RtcFactory.factory()
    val source = factory.createAudioSource(MediaConstraints())
    audioSource = source
    val track = factory.createAudioTrack(AUDIO_TRACK_ID, source)
    track.setEnabled(true)
    audioTrack = track
    return track
  }

  /** Returns the camera track, creating the capturer if the permission is granted. Does not start capture. */
  fun ensureVideoTrack(): VideoTrack? {
    videoTrack?.let { return it }
    if (disposed || !Permissions.hasCamera(context)) return null
    val created = createCapturer() ?: return null
    val factory = RtcFactory.factory()
    val helper = SurfaceTextureHelper.create("LocalCaptureThread", RtcFactory.eglContext())
    val source = factory.createVideoSource(created.isScreencast)
    created.initialize(helper, context.applicationContext, source.capturerObserver)
    capturer = created
    textureHelper = helper
    videoSource = source
    val track = factory.createVideoTrack(VIDEO_TRACK_ID, source)
    track.setEnabled(false)
    videoTrack = track
    return track
  }

  fun startCapture(): Boolean {
    val cap = capturer ?: return false
    if (isCapturing) return true
    return try {
      cap.startCapture(CAPTURE_WIDTH, CAPTURE_HEIGHT, CAPTURE_FPS)
      isCapturing = true
      videoTrack?.setEnabled(true)
      true
    } catch (e: Exception) {
      events.onCameraError("Camera could not start: ${e.message}")
      false
    }
  }

  /** Stops the camera hardware (LED off) and sends black frames until capture resumes. */
  fun stopCapture() {
    val cap = capturer ?: return
    videoTrack?.setEnabled(false)
    if (!isCapturing) return
    try {
      cap.stopCapture()
    } catch (_: InterruptedException) {
      Thread.currentThread().interrupt()
    } catch (e: Exception) {
      Log.w(TAG, "stopCapture failed: ${e.message}")
    }
    isCapturing = false
  }

  fun switchCamera(callback: (front: Boolean?, error: String?) -> Unit) {
    val cap = capturer
    when {
      cap == null -> callback(null, "Camera is not available")
      !isCapturing -> callback(null, "Turn the camera on to switch cameras")
      cameraCount < 2 -> callback(null, "This device has only one camera")
      else ->
        cap.switchCamera(
          object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFrontCamera: Boolean) {
              this@LocalMedia.isFrontCamera = isFrontCamera
              events.onCameraSwitched(isFrontCamera)
              callback(isFrontCamera, null)
            }

            override fun onCameraSwitchError(errorDescription: String?) {
              callback(null, errorDescription ?: "Camera switch failed")
            }
          },
        )
    }
  }

  fun dispose() {
    if (disposed) return
    disposed = true
    stopCapture()
    try { capturer?.dispose() } catch (e: Exception) { Log.w(TAG, "capturer.dispose: ${e.message}") }
    capturer = null
    videoTrack?.dispose()
    videoTrack = null
    videoSource?.dispose()
    videoSource = null
    textureHelper?.dispose()
    textureHelper = null
    audioTrack?.dispose()
    audioTrack = null
    audioSource?.dispose()
    audioSource = null
  }

  private fun createCapturer(): CameraVideoCapturer? {
    val enumerator: CameraEnumerator =
      if (Camera2Enumerator.isSupported(context)) Camera2Enumerator(context) else Camera1Enumerator(true)
    val names = enumerator.deviceNames
    cameraCount = names.size
    if (names.isEmpty()) {
      events.onCameraError("No camera found on this device")
      return null
    }
    val preferred = names.firstOrNull { enumerator.isFrontFacing(it) } ?: names.first()
    isFrontCamera = enumerator.isFrontFacing(preferred)
    return enumerator.createCapturer(preferred, cameraEvents)
  }

  private val cameraEvents =
    object : CameraVideoCapturer.CameraEventsHandler {
      override fun onCameraError(errorDescription: String?) {
        events.onCameraError(errorDescription ?: "Camera error")
      }

      override fun onCameraDisconnected() {
        Log.i(TAG, "Camera disconnected")
      }

      override fun onCameraFreezed(errorDescription: String?) {
        Log.w(TAG, "Camera frozen: $errorDescription")
      }

      override fun onCameraOpening(cameraName: String?) = Unit

      override fun onFirstFrameAvailable() = Unit

      override fun onCameraClosed() = Unit
    }

  companion object {
    private const val TAG = "LocalMedia"
    private const val AUDIO_TRACK_ID = "lvc-audio"
    private const val VIDEO_TRACK_ID = "lvc-video"
    private const val CAPTURE_WIDTH = 1280
    private const val CAPTURE_HEIGHT = 720
    private const val CAPTURE_FPS = 30
  }
}
