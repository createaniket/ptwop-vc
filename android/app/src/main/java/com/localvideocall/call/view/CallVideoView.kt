package com.localvideocall.call.view

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.view.ViewGroup
import com.localvideocall.call.media.RtcFactory
import com.localvideocall.call.media.VideoTrackRegistry
import com.localvideocall.call.media.VideoTrackRegistry.StreamType
import kotlin.math.roundToInt
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer

/**
 * Native view behind the <CallVideoView> Fabric component.
 *
 * Wraps a SurfaceViewRenderer and lays it out itself: React Native sizes this container, and the
 * container sizes the renderer for "cover" (fill and crop) or "contain" (letterbox to the video's
 * aspect ratio). The renderer is initialised when the view is attached and released when it is
 * detached, and it binds to the local or remote track through [VideoTrackRegistry].
 */
@SuppressLint("ViewConstructor")
class CallVideoView(context: Context) : ViewGroup(context), RendererCommon.RendererEvents {

  private val renderer = SurfaceViewRenderer(context)
  private var rendererReady = false
  private var attached = false
  private var streamType = StreamType.REMOTE
  private var contain = false
  private var mirror = false
  private var frameWidth = 0
  private var frameHeight = 0

  init {
    RtcFactory.init(context.applicationContext)
    renderer.setEnableHardwareScaler(true)
    addView(renderer, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
  }

  fun setStreamType(value: String?) {
    val type = if (value == "local") StreamType.LOCAL else StreamType.REMOTE
    if (type == streamType) return
    if (rendererReady) {
      VideoTrackRegistry.unbind(renderer)
      renderer.clearImage()
    }
    streamType = type
    frameWidth = 0
    frameHeight = 0
    if (rendererReady && attached) VideoTrackRegistry.bind(renderer, streamType)
  }

  fun setMirrorEnabled(value: Boolean) {
    mirror = value
    renderer.setMirror(value)
  }

  fun setScaleMode(value: String?) {
    contain = value == "contain"
    renderer.setScalingType(
      if (contain) RendererCommon.ScalingType.SCALE_ASPECT_FIT else RendererCommon.ScalingType.SCALE_ASPECT_FILL,
    )
    layoutRenderer()
  }

  /** Draws this surface above other video surfaces; must be set before the view is attached. */
  fun setOverlay(value: Boolean) {
    renderer.setZOrderMediaOverlay(value)
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    attached = true
    // Runs before the child SurfaceView is attached, so init precedes surface creation.
    if (!rendererReady) {
      renderer.init(RtcFactory.eglContext(), this)
      renderer.setMirror(mirror)
      rendererReady = true
    }
    VideoTrackRegistry.bind(renderer, streamType)
  }

  override fun onDetachedFromWindow() {
    attached = false
    release()
    super.onDetachedFromWindow()
  }

  fun release() {
    VideoTrackRegistry.unbind(renderer)
    if (rendererReady) {
      renderer.release()
      rendererReady = false
    }
  }

  override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
    layoutRenderer()
  }

  override fun onFirstFrameRendered() = Unit

  override fun onFrameResolutionChanged(videoWidth: Int, videoHeight: Int, rotation: Int) {
    val rotated = rotation % 180 != 0
    val w = if (rotated) videoHeight else videoWidth
    val h = if (rotated) videoWidth else videoHeight
    post {
      if (w != frameWidth || h != frameHeight) {
        frameWidth = w
        frameHeight = h
        layoutRenderer()
      }
    }
  }

  private fun layoutRenderer() {
    val w = width
    val h = height
    if (w <= 0 || h <= 0) return
    var childW = w
    var childH = h
    if (contain && frameWidth > 0 && frameHeight > 0) {
      val frameAspect = frameWidth.toFloat() / frameHeight
      val viewAspect = w.toFloat() / h
      if (frameAspect > viewAspect) {
        childH = (w / frameAspect).roundToInt()
      } else {
        childW = (h * frameAspect).roundToInt()
      }
    }
    val left = (w - childW) / 2
    val top = (h - childH) / 2
    renderer.measure(
      View.MeasureSpec.makeMeasureSpec(childW, View.MeasureSpec.EXACTLY),
      View.MeasureSpec.makeMeasureSpec(childH, View.MeasureSpec.EXACTLY),
    )
    renderer.layout(left, top, left + childW, top + childH)
  }
}
