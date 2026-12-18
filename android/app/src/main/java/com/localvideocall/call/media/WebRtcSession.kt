package com.localvideocall.call.media

import android.util.Log
import org.webrtc.AddIceObserver
import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.VideoTrack

/**
 * One PeerConnection for one call.
 *
 * - LAN only: the ICE server list is empty, so only host candidates (the phones' own IPs) are used.
 * - The client is always the offerer and the host always answers, which rules out offer glare,
 *   including during ICE restarts.
 * - Remote ICE candidates that arrive before the matching remote description are queued and applied
 *   once it is set (this also covers candidates that race an ICE-restart offer/answer).
 * - Every WebRTC callback is re-posted through [post] onto the engine thread, so all state here is
 *   touched from one thread only.
 */
class WebRtcSession(
  private val isOfferer: Boolean,
  private val post: (() -> Unit) -> Unit,
  private val listener: Listener,
) {
  interface Listener {
    fun onLocalDescription(session: WebRtcSession, description: SessionDescription, iceRestart: Boolean)
    fun onLocalCandidate(session: WebRtcSession, candidate: IceCandidate)
    fun onConnectionStateChanged(session: WebRtcSession, state: PeerConnection.PeerConnectionState)
    fun onRemoteVideoTrack(session: WebRtcSession, track: VideoTrack)
    fun onNegotiationError(session: WebRtcSession, message: String)
  }

  private var pc: PeerConnection? = null
  private var audioTransceiver: RtpTransceiver? = null
  private var videoTransceiver: RtpTransceiver? = null
  private var localAudio: AudioTrack? = null
  private var localVideo: VideoTrack? = null
  private val pendingCandidates = ArrayList<IceCandidate>()
  private var remoteDescriptionReady = false
  private var negotiating = false
  private var disposed = false

  val isDisposed: Boolean get() = disposed

  fun create(audio: AudioTrack?, video: VideoTrack?): Boolean {
    localAudio = audio
    localVideo = video
    val config =
      PeerConnection.RTCConfiguration(emptyList()).apply {
        sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
        rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
        iceTransportsType = PeerConnection.IceTransportsType.ALL
        tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.ENABLED
        // Keep gathering after the first connection so a network change produces new candidates.
        continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        keyType = PeerConnection.KeyType.ECDSA
      }
    val connection = RtcFactory.factory().createPeerConnection(config, observer) ?: return false
    pc = connection
    if (isOfferer) {
      val streamIds = listOf(STREAM_ID)
      audioTransceiver =
        connection.addTransceiver(
          MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO,
          RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_RECV, streamIds),
        )
      videoTransceiver =
        connection.addTransceiver(
          MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO,
          RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_RECV, streamIds),
        )
      attachLocalTracks()
    }
    return true
  }

  /** Called when permissions change mid-call; swaps tracks in without renegotiation. */
  fun updateLocalTracks(audio: AudioTrack?, video: VideoTrack?) {
    if (disposed) return
    localAudio = audio
    localVideo = video
    attachLocalTracks()
  }

  // ---- Offerer (client) ----

  fun createOffer(iceRestart: Boolean) {
    val connection = pc ?: return
    if (disposed || !isOfferer) return
    if (negotiating && !iceRestart) return
    negotiating = true
    if (iceRestart) {
      // Candidates for the new ICE generation must wait for the new answer.
      remoteDescriptionReady = false
      connection.restartIce()
    }
    connection.createOffer(
      object : SdpAdapter("createOffer") {
        override fun onCreateSuccess(desc: SessionDescription?) {
          post {
            if (desc != null && !disposed) setLocal(desc, iceRestart) else if (!disposed) fail("createOffer returned no description")
          }
        }
      },
      MediaConstraints(),
    )
  }

  fun onRemoteAnswer(sdp: String) {
    val connection = pc ?: return
    if (disposed || !isOfferer) return
    if (connection.signalingState() != PeerConnection.SignalingState.HAVE_LOCAL_OFFER) {
      Log.i(TAG, "Ignoring answer in state ${connection.signalingState()} (duplicate or stale)")
      return
    }
    connection.setRemoteDescription(
      object : SdpAdapter("setRemoteDescription(answer)") {
        override fun onSetSuccess() {
          post {
            if (!disposed) {
              negotiating = false
              remoteDescriptionReady = true
              drainCandidates()
            }
          }
        }
      },
      SessionDescription(SessionDescription.Type.ANSWER, sdp),
    )
  }

  // ---- Answerer (host) ----

  fun onRemoteOffer(sdp: String, iceRestart: Boolean) {
    val connection = pc ?: return
    if (disposed || isOfferer) return
    remoteDescriptionReady = false
    connection.setRemoteDescription(
      object : SdpAdapter("setRemoteDescription(offer)") {
        override fun onSetSuccess() {
          post {
            if (!disposed) {
              remoteDescriptionReady = true
              attachLocalTracks()
              drainCandidates()
              createAnswer(iceRestart)
            }
          }
        }
      },
      SessionDescription(SessionDescription.Type.OFFER, sdp),
    )
  }

  private fun createAnswer(iceRestart: Boolean) {
    val connection = pc ?: return
    connection.createAnswer(
      object : SdpAdapter("createAnswer") {
        override fun onCreateSuccess(desc: SessionDescription?) {
          post {
            if (desc != null && !disposed) setLocal(desc, iceRestart) else if (!disposed) fail("createAnswer returned no description")
          }
        }
      },
      MediaConstraints(),
    )
  }

  // ---- Shared ----

  fun addRemoteCandidate(candidate: IceCandidate) {
    val connection = pc ?: return
    if (disposed) return
    if (!remoteDescriptionReady) {
      pendingCandidates.add(candidate)
      return
    }
    connection.addIceCandidate(
      candidate,
      object : AddIceObserver {
        override fun onAddSuccess() = Unit

        override fun onAddFailure(error: String?) {
          // Expected for candidates from a previous ICE generation; never fatal.
          Log.d(TAG, "addIceCandidate failed: $error")
        }
      },
    )
  }

  fun dispose() {
    if (disposed) return
    disposed = true
    pendingCandidates.clear()
    val connection = pc
    pc = null
    audioTransceiver = null
    videoTransceiver = null
    localAudio = null
    localVideo = null
    try {
      connection?.dispose()
    } catch (e: Exception) {
      Log.w(TAG, "PeerConnection.dispose failed: ${e.message}")
    }
  }

  private fun setLocal(desc: SessionDescription, iceRestart: Boolean) {
    val connection = pc ?: return
    connection.setLocalDescription(
      object : SdpAdapter("setLocalDescription(${desc.type})") {
        override fun onSetSuccess() {
          post { if (!disposed) listener.onLocalDescription(this@WebRtcSession, desc, iceRestart) }
        }
      },
      desc,
    )
  }

  private fun attachLocalTracks() {
    audioTransceiver?.let { t ->
      if (!isOfferer) t.setDirection(RtpTransceiver.RtpTransceiverDirection.SEND_RECV)
      if (t.sender.track() !== localAudio) t.sender.setTrack(localAudio, false)
    }
    videoTransceiver?.let { t ->
      if (!isOfferer) t.setDirection(RtpTransceiver.RtpTransceiverDirection.SEND_RECV)
      if (t.sender.track() !== localVideo) t.sender.setTrack(localVideo, false)
    }
  }

  private fun drainCandidates() {
    if (pendingCandidates.isEmpty()) return
    val queued = ArrayList(pendingCandidates)
    pendingCandidates.clear()
    queued.forEach { addRemoteCandidate(it) }
  }

  private fun fail(message: String) {
    negotiating = false
    listener.onNegotiationError(this, message)
  }

  private open inner class SdpAdapter(private val step: String) : SdpObserver {
    override fun onCreateSuccess(desc: SessionDescription?) = Unit

    override fun onSetSuccess() = Unit

    override fun onCreateFailure(error: String?) {
      post { if (!disposed) fail("$step failed: $error") }
    }

    override fun onSetFailure(error: String?) {
      post { if (!disposed) fail("$step failed: $error") }
    }
  }

  private val observer =
    object : PeerConnection.Observer {
      override fun onSignalingChange(newState: PeerConnection.SignalingState?) = Unit

      override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState?) {
        Log.d(TAG, "ICE connection: $newState")
      }

      override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
        if (newState == null) return
        post { if (!disposed) listener.onConnectionStateChanged(this@WebRtcSession, newState) }
      }

      override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit

      override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState?) = Unit

      override fun onIceCandidate(candidate: IceCandidate?) {
        if (candidate == null) return
        post { if (!disposed) listener.onLocalCandidate(this@WebRtcSession, candidate) }
      }

      override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit

      override fun onAddStream(stream: MediaStream?) = Unit

      override fun onRemoveStream(stream: MediaStream?) = Unit

      override fun onDataChannel(dataChannel: DataChannel?) = Unit

      override fun onRenegotiationNeeded() = Unit

      override fun onAddTrack(receiver: RtpReceiver?, mediaStreams: Array<out MediaStream>?) = Unit

      /**
       * Unified Plan: fired during setRemoteDescription for each transceiver that will receive media,
       * before the SRD success callback. The Java wrapper stays valid until the PeerConnection is
       * disposed. The answerer keeps these transceivers to send its own tracks back.
       */
      override fun onTrack(transceiver: RtpTransceiver?) {
        if (transceiver == null) return
        val mediaType = transceiver.mediaType
        val track = transceiver.receiver.track()
        post {
          if (!disposed) {
            if (!isOfferer) {
              if (mediaType == MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO && audioTransceiver == null) {
                audioTransceiver = transceiver
              } else if (mediaType == MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO && videoTransceiver == null) {
                videoTransceiver = transceiver
              }
            }
            if (track is VideoTrack) listener.onRemoteVideoTrack(this@WebRtcSession, track)
          }
        }
      }
    }

  companion object {
    private const val TAG = "WebRtcSession"
    private const val STREAM_ID = "lvc-stream"
  }
}
