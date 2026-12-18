package com.localvideocall.call.media

import android.util.Log
import org.webrtc.VideoSink
import org.webrtc.VideoTrack

/**
 * Connects video tracks to renderers regardless of which one shows up first.
 *
 * The engine publishes the current local/remote track here; every mounted CallVideoView binds its
 * renderer with a stream type. A remote track that arrives before the call screen has mounted is
 * attached the moment the view binds, and a view that mounts first starts rendering as soon as the
 * track is published. Tracks are always unpublished before they are disposed, so no renderer is ever
 * left attached to a dead native track.
 */
object VideoTrackRegistry {
  enum class StreamType { LOCAL, REMOTE }

  private const val TAG = "VideoTrackRegistry"
  private val lock = Any()
  private val tracks = HashMap<StreamType, VideoTrack>()
  private val bindings = HashMap<VideoSink, StreamType>()

  fun setTrack(type: StreamType, track: VideoTrack?) {
    synchronized(lock) {
      val old = tracks[type]
      if (old === track) return
      for ((sink, boundType) in bindings) {
        if (boundType != type) continue
        if (old != null) safeRemove(old, sink)
        if (track != null) safeAdd(track, sink)
      }
      if (track == null) tracks.remove(type) else tracks[type] = track
    }
  }

  fun bind(sink: VideoSink, type: StreamType) {
    synchronized(lock) {
      unbindLocked(sink)
      bindings[sink] = type
      tracks[type]?.let { safeAdd(it, sink) }
    }
  }

  fun unbind(sink: VideoSink) {
    synchronized(lock) { unbindLocked(sink) }
  }

  private fun unbindLocked(sink: VideoSink) {
    val type = bindings.remove(sink) ?: return
    tracks[type]?.let { safeRemove(it, sink) }
  }

  private fun safeAdd(track: VideoTrack, sink: VideoSink) {
    try {
      track.addSink(sink)
    } catch (e: IllegalStateException) {
      Log.w(TAG, "addSink on a disposed track: ${e.message}")
    }
  }

  private fun safeRemove(track: VideoTrack, sink: VideoSink) {
    try {
      track.removeSink(sink)
    } catch (e: IllegalStateException) {
      Log.w(TAG, "removeSink on a disposed track: ${e.message}")
    }
  }
}
