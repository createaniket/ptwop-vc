package com.localvideocall.call

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.provider.Settings
import android.util.Log
import com.localvideocall.call.discovery.NsdHelper
import com.localvideocall.call.media.CallAudioManager
import com.localvideocall.call.media.LocalMedia
import com.localvideocall.call.media.RtcFactory
import com.localvideocall.call.media.VideoTrackRegistry
import com.localvideocall.call.media.VideoTrackRegistry.StreamType
import com.localvideocall.call.media.WebRtcSession
import com.localvideocall.call.service.CallForegroundService
import com.localvideocall.call.service.CallNotifications
import com.localvideocall.call.signaling.DuplicateFilter
import com.localvideocall.call.signaling.Signal
import com.localvideocall.call.signaling.SignalType
import com.localvideocall.call.signaling.SignalingClient
import com.localvideocall.call.signaling.SignalingServer
import com.localvideocall.call.util.NetUtils
import com.localvideocall.call.util.Permissions
import java.net.URI
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.min
import org.java_websocket.WebSocket
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.IceCandidate
import org.webrtc.PeerConnection.PeerConnectionState
import org.webrtc.SessionDescription
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import org.webrtc.VideoTrack

enum class Role(val json: String) { NONE("none"), HOST("host"), CLIENT("client") }

enum class LinkState(val json: String) {
  IDLE("idle"),
  CONNECTING("connecting"),
  CONNECTED("connected"),
  RECONNECTING("reconnecting"),
  FAILED("failed"),
  DISCONNECTED("disconnected"),
}

enum class CallPhase(val json: String) {
  OUTGOING("outgoing"),
  INCOMING("incoming"),
  CONNECTING("connecting"),
  CONNECTED("connected"),
  RECONNECTING("reconnecting"),
}

class CallError(val code: String, message: String) : Exception(message)

fun interface Completion {
  fun done(error: CallError?)
}

/**
 * The call engine: one process-wide state machine that owns the signaling server or client, NSD,
 * the WebRTC session, local media, audio routing and the call lifecycle.
 *
 * Threading: every public method posts onto a single HandlerThread and every callback (WebSocket,
 * NSD, WebRTC, camera, audio focus) is re-posted there too, so all state below is only touched from
 * that one thread. After each change the engine publishes a full JSON snapshot to its observers
 * (the React Native module), so the UI can never drift from the real native state.
 */
class CallEngine private constructor(private val context: Context) {

  interface Observer {
    fun onStateChanged(json: String, inCall: Boolean)
    fun onNotice(json: String)
  }

  private class Call(val id: String, val isCaller: Boolean, var phase: CallPhase, val peerName: String) {
    var everConnected = false
    var connectedAt = 0L
  }

  private data class Target(val ip: String, val port: Int, val roomId: String)

  private class RemoteMedia {
    var micMuted = false
    var cameraEnabled = true
    var videoPaused = false
    var receivingVideo = false
  }

  private val thread = HandlerThread("CallEngine").apply { start() }
  private val handler = Handler(thread.looper)
  private val observers = CopyOnWriteArraySet<Observer>()
  private val deviceName = resolveDeviceName(context)
  private val clientId = NetUtils.randomId(12)
  private val inbound = DuplicateFilter()

  @Volatile private var snapshot: String = "{}"

  // ---------------- State (engine thread only) ----------------
  private var role = Role.NONE
  private var localIps: List<NetUtils.LocalAddress> = emptyList()

  // Host
  private var server: SignalingServer? = null
  private var serverRunning = false
  private var serverPort = 0
  private var roomId: String? = null
  private var pendingServerStart: Completion? = null
  private var triedFallbackPort = false
  private var activePeer: WebSocket? = null
  private var activePeerClientId: String? = null
  private var peerLeftGracefully = false
  private val joinTimeouts = HashMap<WebSocket, Runnable>()
  private var ipRefreshTask: Runnable? = null

  // Client
  private var client: SignalingClient? = null
  private var link = LinkState.IDLE
  private var target: Target? = null
  private var everJoined = false
  private var userDisconnected = false
  private var reconnectAttempt = 0
  private var linkError: String? = null
  private var pendingConnect: Completion? = null
  private var joinTimeout: Runnable? = null
  private var reconnectTask: Runnable? = null

  // Peer
  private var peerConnected = false
  private var peerName: String? = null

  // Call
  private var call: Call? = null
  private var session: WebRtcSession? = null
  private var media: LocalMedia? = null
  private var audio: CallAudioManager? = null
  private var remote = RemoteMedia()
  private var remoteVideoTrack: VideoTrack? = null
  private var firstFrameSink: FirstFrameSink? = null
  private var ringTimer: Runnable? = null
  private var connectTimer: Runnable? = null
  private var graceTimer: Runnable? = null
  private var iceRestartTask: Runnable? = null

  // Local media preferences for the current call
  private var micMuted = false
  private var cameraEnabled = true
  private var speakerOn = true
  private var pausedForBackground = false
  private var audioInterrupted = false
  private var appInForeground = true

  // Discovery
  private var nsd: NsdHelper? = null
  private var discoveryActive = false
  private var discoveryWanted = false
  private var discoveryError: String? = null
  private val discoveredHosts = LinkedHashMap<String, NsdHelper.DiscoveredHost>()

  init {
    RtcFactory.init(context)
    RtcFactory.audioErrorListener = { message -> post { notice("audioError", message) } }
    CallNotifications.ensureChannels(context)
    snapshot = buildSnapshot()
    post {
      localIps = NetUtils.localIPv4Addresses(context)
      emitState()
    }
  }

  // =====================================================================
  // Public API (any thread)
  // =====================================================================

  fun addObserver(observer: Observer) {
    observers.add(observer)
  }

  fun removeObserver(observer: Observer) {
    observers.remove(observer)
  }

  fun currentSnapshot(): String = snapshot

  fun startLocalServer(port: Int, done: Completion) = post { hostStart(port, done) }

  fun stopLocalServer(done: Completion) = post {
    hostStop()
    done.done(null)
  }

  fun acceptCall(done: Completion) = post { hostAccept(done) }

  fun rejectCall() = post { hostReject() }

  fun startDiscovery() = post {
    discoveryWanted = true
    discoveredHosts.clear()
    updateDiscovery()
    emitState()
  }

  fun stopDiscovery() = post {
    discoveryWanted = false
    updateDiscovery()
    emitState()
  }

  fun connectToHost(ip: String, port: Int, roomId: String, done: Completion) = post { clientConnect(ip, port, roomId, done) }

  fun disconnect() = post { clientDisconnect() }

  fun startVideoCall(done: Completion) = post { clientStartCall(done) }

  fun endCall() = post {
    val c = call ?: return@post
    endCurrentCall(if (c.phase == CallPhase.OUTGOING) "cancelled" else "hangup", notifyPeer = true)
  }

  fun toggleMicrophone() = post {
    if (call == null) return@post
    micMuted = !micMuted
    applyAudioEnabled()
    sendMediaState()
    emitState()
  }

  fun toggleCamera() = post {
    if (call == null) return@post
    if (!cameraEnabled && !Permissions.hasCamera(context)) {
      notice("permission", "Camera access is off. Allow it to turn your camera on.")
      return@post
    }
    cameraEnabled = !cameraEnabled
    applyCamera()
    sendMediaState()
    emitState()
  }

  fun switchCamera(callback: (Boolean?, CallError?) -> Unit) = post {
    val m = media ?: return@post callback(null, CallError("E_NO_CAMERA", "The camera is not active."))
    m.switchCamera { front, error ->
      post {
        if (error != null) {
          callback(null, CallError("E_SWITCH_CAMERA", error))
        } else {
          emitState()
          callback(front, null)
        }
      }
    }
  }

  fun setSpeakerphoneOn(on: Boolean) = post {
    speakerOn = on
    audio?.let {
      it.setSpeakerphoneOn(on)
      speakerOn = it.speakerOn
    }
    emitState()
  }

  fun refreshPermissions() = post {
    val m = media
    if (m != null && call != null) {
      val audioBefore = m.audioTrack
      val videoBefore = m.videoTrack
      m.ensureAudioTrack()
      applyAudioEnabled()
      applyCamera()
      if (m.audioTrack !== audioBefore || m.videoTrack !== videoBefore) {
        session?.updateLocalTracks(m.audioTrack, m.videoTrack)
        sendMediaState()
      }
    }
    emitState()
  }

  fun onAppForeground() = post {
    appInForeground = true
    CallNotifications.cancelIncoming(context)
    if (pausedForBackground) {
      pausedForBackground = false
      applyCamera()
      sendMediaState()
    }
    refreshIps(force = true)
    emitState()
  }

  fun onAppBackground() = post {
    appInForeground = false
    val c = call
    val m = media
    if (c != null && m != null && m.isCapturing) {
      // Android blocks camera access for background apps; pause it explicitly and tell the peer.
      m.stopCapture()
      pausedForBackground = true
      sendMediaState()
    }
    if (c != null && c.phase == CallPhase.INCOMING) CallNotifications.showIncoming(context, c.peerName)
    emitState()
  }

  fun onAppDestroyed() = post {
    if (call != null) endCurrentCall("hangup", notifyPeer = true)
    when (role) {
      Role.HOST -> hostStop()
      Role.CLIENT -> clientDisconnect()
      Role.NONE -> Unit
    }
    discoveryWanted = false
    updateDiscovery()
  }

  // =====================================================================
  // Host
  // =====================================================================

  private val serverListener =
    object : SignalingServer.Listener {
      override fun onServerStarted(server: SignalingServer, port: Int) = post { hostServerStarted(server, port) }

      override fun onServerError(server: SignalingServer, error: Exception, beforeStart: Boolean) =
        post { hostServerError(server, error, beforeStart) }

      override fun onPeerOpened(server: SignalingServer, conn: WebSocket) = post { hostPeerOpened(server, conn) }

      override fun onPeerMessage(server: SignalingServer, conn: WebSocket, text: String) =
        post { hostPeerMessage(server, conn, text) }

      override fun onPeerClosed(server: SignalingServer, conn: WebSocket, code: Int, reason: String?, remote: Boolean) =
        post { hostPeerClosed(server, conn) }
    }

  private fun hostStart(port: Int, done: Completion) {
    if (role == Role.CLIENT) return done.done(CallError("E_BUSY", "Disconnect from the host before hosting a call."))
    if (serverRunning) return done.done(null)
    if (server != null) return done.done(CallError("E_BUSY", "The server is already starting."))
    localIps = NetUtils.localIPv4Addresses(context)
    if (localIps.isEmpty()) {
      return done.done(
        CallError("E_NO_NETWORK", "No Wi-Fi or hotspot network found. Join a Wi-Fi network or turn on your hotspot, then try again."),
      )
    }
    discoveryWanted = false
    updateDiscovery()
    role = Role.HOST
    roomId = NetUtils.generateRoomId()
    triedFallbackPort = false
    pendingServerStart = done
    launchServer(if (port in 1..65535) port else DEFAULT_PORT)
    emitState()
  }

  private fun launchServer(port: Int) {
    val s = SignalingServer(port, serverListener)
    server = s
    try {
      s.start()
    } catch (e: Exception) {
      hostServerError(s, e, beforeStart = true)
    }
  }

  private fun hostServerStarted(s: SignalingServer, port: Int) {
    if (s !== server) return
    serverRunning = true
    serverPort = port
    nsdHelper().register(port, roomId ?: "", deviceName)
    startIpRefresh()
    pendingServerStart?.done(null)
    pendingServerStart = null
    Log.i(TAG, "Signaling server listening on port $port, room $roomId")
    emitState()
  }

  private fun hostServerError(s: SignalingServer, error: Exception, beforeStart: Boolean) {
    if (s !== server) return
    if (beforeStart || !serverRunning) {
      server = null
      if (!triedFallbackPort) {
        // The default port is taken (another app, or a previous server still closing): let the OS pick one.
        Log.w(TAG, "Port unavailable (${error.message}); retrying on a free port")
        triedFallbackPort = true
        launchServer(0)
        return
      }
      val callback = pendingServerStart
      pendingServerStart = null
      resetHostState()
      callback?.done(CallError("E_SERVER", "Could not start the local server: ${error.message}"))
      emitState()
    } else {
      notice("error", "Signaling server error: ${error.message}")
    }
  }

  private fun hostStop() {
    if (role != Role.HOST) return
    if (call != null) endCurrentCall("hostStopped", notifyPeer = true)
    activePeer?.let { sendTo(it, Signal.of(SignalType.HOST_CLOSED)) }
    val s = server
    pendingServerStart?.done(CallError("E_CANCELLED", "Hosting was stopped."))
    pendingServerStart = null
    resetHostState()
    s?.shutdown()
    emitState()
  }

  private fun resetHostState() {
    role = Role.NONE
    server = null
    serverRunning = false
    serverPort = 0
    roomId = null
    activePeer = null
    activePeerClientId = null
    peerConnected = false
    peerName = null
    joinTimeouts.values.forEach { handler.removeCallbacks(it) }
    joinTimeouts.clear()
    stopIpRefresh()
    nsd?.unregister()
  }

  private fun hostPeerOpened(s: SignalingServer, conn: WebSocket) {
    if (s !== server) {
      closeQuietly(conn, 1001, "Server stopped")
      return
    }
    joinTimeouts[conn] =
      schedule(JOIN_TIMEOUT_MS) {
        joinTimeouts.remove(conn)
        if (conn !== activePeer) closeQuietly(conn, 4001, "Join timeout")
      }
  }

  private fun hostPeerMessage(s: SignalingServer, conn: WebSocket, text: String) {
    if (s !== server) return
    val signal = Signal.decode(text) ?: return
    if (inbound.isDuplicate(signal.id)) return
    if (signal.type == SignalType.JOIN) return hostHandleJoin(conn, signal)
    if (conn !== activePeer) return
    when (signal.type) {
      SignalType.CALL_REQUEST -> hostHandleCallRequest(signal)
      SignalType.OFFER -> hostHandleOffer(signal)
      SignalType.ICE_CANDIDATE -> handleRemoteCandidate(signal)
      SignalType.MEDIA_STATE -> handleRemoteMediaState(signal)
      SignalType.CALL_ENDED -> handleRemoteCallEnded(signal)
      SignalType.LEAVE -> peerLeftGracefully = true
      else -> Log.d(TAG, "Host ignoring ${signal.type}")
    }
  }

  private fun hostHandleJoin(conn: WebSocket, signal: Signal) {
    joinTimeouts.remove(conn)?.let { handler.removeCallbacks(it) }
    val p = signal.payload
    val requestedRoom = NetUtils.normalizeRoomId(p.optString("roomId", ""))
    val joiningId = p.optString("clientId", "")
    val name = p.optString("deviceName", "").ifBlank { "Guest" }.take(40)

    if (requestedRoom != roomId) {
      rejectJoin(conn, "INVALID_ROOM", "Room \"$requestedRoom\" doesn't exist on this host. Check the room ID.")
      notice("joinRejected", "A phone tried to join with the wrong room ID ($requestedRoom)")
      return
    }

    val current = activePeer
    val sameClient = joiningId.isNotEmpty() && joiningId == activePeerClientId
    if (current != null && current !== conn) {
      if (sameClient) {
        // The same phone reconnected before its old socket timed out: replace it.
        activePeer = null
        closeQuietly(current, 1000, "Replaced by a new connection")
      } else if (current.isOpen) {
        rejectJoin(conn, "ROOM_FULL", "This host is already connected to another phone.")
        return
      }
    }

    val c = call
    val resumeId = p.optString("resumeCallId", "")
    var resumed = false
    if (c != null) {
      if (sameClient && resumeId.isNotEmpty() && resumeId == c.id) {
        resumed = true
      } else {
        endCurrentCall("connectionLost", notifyPeer = false)
      }
    }

    activePeer = conn
    activePeerClientId = joiningId
    peerLeftGracefully = false
    peerConnected = true
    peerName = name
    sendTo(
      conn,
      Signal.of(
        SignalType.JOINED,
        "roomId" to roomId,
        "hostName" to deviceName,
        "callActive" to resumed,
        "callId" to (if (resumed) c?.id else ""),
      ),
    )
    if (resumed) sendMediaState()
    if (sameClient) notice("clientReconnected", "$name reconnected") else notice("clientConnected", "$name joined the room")
    emitState()
  }

  private fun rejectJoin(conn: WebSocket, code: String, message: String) {
    sendTo(conn, Signal.of(SignalType.JOIN_ERROR, "code" to code, "message" to message))
    schedule(300) { closeQuietly(conn, 4000, code) }
  }

  private fun hostPeerClosed(s: SignalingServer, conn: WebSocket) {
    if (s !== server) return
    joinTimeouts.remove(conn)?.let { handler.removeCallbacks(it) }
    if (conn !== activePeer) return
    activePeer = null
    peerConnected = false
    val name = peerName ?: "The guest"
    val c = call
    if (peerLeftGracefully) {
      activePeerClientId = null
      if (c != null) endCurrentCall("peerLeft", notifyPeer = false)
      notice("clientDisconnected", "$name left the room")
    } else {
      if (c != null) onSignalingLostDuringCall(c)
      notice("clientDisconnected", "$name disconnected. Waiting for it to reconnect…")
    }
    emitState()
  }

  private fun hostHandleCallRequest(signal: Signal) {
    val id = signal.callId
    if (id.isEmpty()) return
    val existing = call
    if (existing != null) {
      if (existing.id != id) sendToPeer(Signal.of(SignalType.CALL_REJECTED, "callId" to id, "reason" to "busy"))
      return // Same id: duplicate request.
    }
    val caller = signal.payload.optString("callerName", "").ifBlank { peerName ?: "Guest" }
    resetCallPreferences()
    call = Call(id, isCaller = false, phase = CallPhase.INCOMING, peerName = caller)
    remote = RemoteMedia()
    ringTimer =
      schedule(RING_TIMEOUT_MS) {
        ringTimer = null
        val current = call
        if (current != null && current.id == id && current.phase == CallPhase.INCOMING) {
          sendToPeer(Signal.of(SignalType.CALL_REJECTED, "callId" to id, "reason" to "noAnswer"))
          endCurrentCall("missed", notifyPeer = false)
        }
      }
    if (!appInForeground) CallNotifications.showIncoming(context, caller)
    notice("incomingCall", "$caller is calling")
    emitState()
  }

  private fun hostAccept(done: Completion) {
    val c = call ?: return done.done(CallError("E_NO_CALL", "There is no incoming call to answer."))
    if (c.isCaller) return done.done(CallError("E_STATE", "Only the host can answer a call."))
    if (c.phase != CallPhase.INCOMING) return done.done(null) // Already answered.
    if (activePeer == null) {
      endCurrentCall("callerDisconnected", notifyPeer = false)
      return done.done(CallError("E_NOT_CONNECTED", "The caller is no longer connected."))
    }
    if (!Permissions.hasCamera(context) && !Permissions.hasMicrophone(context)) {
      return done.done(CallError("E_PERMISSION", "Allow camera or microphone access to answer the call."))
    }
    cancel(ringTimer)
    ringTimer = null
    CallNotifications.cancelIncoming(context)
    prepareLocalMedia()
    if (createSession(isOfferer = false) == null) {
      endCurrentCall("negotiationFailed", notifyPeer = true)
      return done.done(CallError("E_WEBRTC", "Could not create the media connection."))
    }
    c.phase = CallPhase.CONNECTING
    sendToPeer(Signal.of(SignalType.CALL_ACCEPTED, "callId" to c.id))
    sendMediaState()
    startConnectTimer()
    done.done(null)
    emitState()
  }

  private fun hostReject() {
    val c = call ?: return
    if (c.isCaller || c.phase != CallPhase.INCOMING) return
    sendToPeer(Signal.of(SignalType.CALL_REJECTED, "callId" to c.id, "reason" to "rejected"))
    endCurrentCall("declined", notifyPeer = false)
  }

  private fun hostHandleOffer(signal: Signal) {
    val c = call ?: return
    if (signal.callId != c.id) return
    val s = session ?: return
    val sdp = signal.payload.optString("sdp", "")
    if (sdp.isEmpty()) return
    s.onRemoteOffer(sdp, signal.payload.optBoolean("iceRestart", false))
  }

  private fun startIpRefresh() {
    stopIpRefresh()
    val task =
      object : Runnable {
        override fun run() {
          if (role != Role.HOST) return
          try {
            refreshIps(force = false)
          } catch (t: Throwable) {
            Log.w(TAG, "IP refresh failed", t)
          }
          handler.postDelayed(this, IP_REFRESH_MS)
        }
      }
    ipRefreshTask = task
    handler.postDelayed(task, IP_REFRESH_MS)
  }

  private fun stopIpRefresh() {
    ipRefreshTask?.let { handler.removeCallbacks(it) }
    ipRefreshTask = null
  }

  private fun refreshIps(force: Boolean) {
    val ips = NetUtils.localIPv4Addresses(context)
    if (ips != localIps) {
      localIps = ips
      if (!force) emitState()
    }
  }

  // =====================================================================
  // Client
  // =====================================================================

  private val clientListener =
    object : SignalingClient.Listener {
      override fun onOpen(client: SignalingClient) = post { clientOpened(client) }

      override fun onMessage(client: SignalingClient, text: String) = post { clientMessage(client, text) }

      override fun onClosed(client: SignalingClient, code: Int, reason: String?, remote: Boolean) =
        post { clientClosed(client, reason) }
    }

  private fun clientConnect(ip: String, port: Int, room: String, done: Completion) {
    if (role == Role.HOST) return done.done(CallError("E_BUSY", "Stop hosting before joining another phone."))
    val cleanIp = ip.trim()
    val cleanRoom = NetUtils.normalizeRoomId(room)
    if (!NetUtils.isValidIPv4(cleanIp)) {
      return done.done(CallError("E_INVALID_IP", "Enter a valid IPv4 address, for example 192.168.1.20."))
    }
    if (!NetUtils.isValidRoomId(cleanRoom)) {
      return done.done(CallError("E_INVALID_ROOM", "A room ID is 4 to 12 letters or digits."))
    }
    if (call != null) endCurrentCall("hangup", notifyPeer = true)
    closeClient(sendLeave = false)
    cancel(reconnectTask)
    reconnectTask = null
    pendingConnect?.done(CallError("E_CANCELLED", "Replaced by a new connection attempt."))
    role = Role.CLIENT
    target = Target(cleanIp, if (port in 1..65535) port else DEFAULT_PORT, cleanRoom)
    everJoined = false
    userDisconnected = false
    reconnectAttempt = 0
    linkError = null
    peerConnected = false
    peerName = null
    pendingConnect = done
    link = LinkState.CONNECTING
    openClient()
    emitState()
  }

  private fun openClient() {
    val t = target ?: return
    val c =
      try {
        SignalingClient(URI("ws://${t.ip}:${t.port}/"), clientListener)
      } catch (e: Exception) {
        linkError = "Invalid host address: ${e.message}"
        link = LinkState.FAILED
        pendingConnect?.done(CallError("E_INVALID_IP", linkError ?: "Invalid host address"))
        pendingConnect = null
        return
      }
    client = c
    try {
      c.connect()
    } catch (e: Exception) {
      clientClosed(c, e.message)
    }
  }

  private fun closeClient(sendLeave: Boolean) {
    val c = client ?: return
    client = null
    cancel(joinTimeout)
    joinTimeout = null
    if (sendLeave) c.sendSafely(Signal.of(SignalType.LEAVE).encode())
    try {
      c.close()
    } catch (e: Exception) {
      Log.w(TAG, "close failed: ${e.message}")
    }
  }

  private fun clientOpened(c: SignalingClient) {
    if (c !== client) return
    val t = target ?: return
    c.sendSafely(
      Signal.of(
        SignalType.JOIN,
        "roomId" to t.roomId,
        "clientId" to clientId,
        "deviceName" to deviceName,
        "resumeCallId" to (call?.id ?: ""),
      ).encode(),
    )
    cancel(joinTimeout)
    joinTimeout =
      schedule(JOIN_TIMEOUT_MS) {
        joinTimeout = null
        if (c === client && link != LinkState.CONNECTED) {
          linkError = "The host did not respond."
          try {
            c.close()
          } catch (_: Exception) {
          }
        }
      }
  }

  private fun clientMessage(c: SignalingClient, text: String) {
    if (c !== client) return
    val signal = Signal.decode(text) ?: return
    if (inbound.isDuplicate(signal.id)) return
    when (signal.type) {
      SignalType.JOINED -> clientJoined(signal)
      SignalType.JOIN_ERROR -> clientJoinRejected(signal)
      SignalType.CALL_ACCEPTED -> clientCallAccepted(signal)
      SignalType.CALL_REJECTED -> clientCallRejected(signal)
      SignalType.ANSWER -> clientAnswer(signal)
      SignalType.ICE_CANDIDATE -> handleRemoteCandidate(signal)
      SignalType.MEDIA_STATE -> handleRemoteMediaState(signal)
      SignalType.CALL_ENDED -> handleRemoteCallEnded(signal)
      SignalType.HOST_CLOSED -> clientHostClosed()
      else -> Log.d(TAG, "Client ignoring ${signal.type}")
    }
  }

  private fun clientJoined(signal: Signal) {
    cancel(joinTimeout)
    joinTimeout = null
    cancel(reconnectTask)
    reconnectTask = null
    val wasReconnect = everJoined
    everJoined = true
    reconnectAttempt = 0
    linkError = null
    link = LinkState.CONNECTED
    peerConnected = true
    peerName = signal.payload.optString("hostName", "").ifBlank { "Host" }
    updateDiscovery()
    pendingConnect?.done(null)
    pendingConnect = null

    val c = call
    if (c != null) {
      val stillActive = signal.payload.optBoolean("callActive", false) && signal.payload.optString("callId", "") == c.id
      when {
        stillActive && c.phase != CallPhase.OUTGOING -> {
          sendMediaState()
          if (c.phase != CallPhase.CONNECTED) scheduleIceRestart(0)
        }
        stillActive -> Unit // Host is still ringing.
        c.phase == CallPhase.OUTGOING ->
          // The request was lost with the old connection: ring again.
          sendToPeer(Signal.of(SignalType.CALL_REQUEST, "callId" to c.id, "callerName" to deviceName))
        else -> endCurrentCall("connectionLost", notifyPeer = false)
      }
    }
    if (wasReconnect) notice("reconnected", "Reconnected to ${peerName ?: "the host"}")
    emitState()
  }

  private fun clientJoinRejected(signal: Signal) {
    val code = signal.payload.optString("code", "JOIN_FAILED")
    val message = signal.payload.optString("message", "The host refused the connection.")
    userDisconnected = true // Never auto-retry into a rejection.
    linkError = message
    link = LinkState.FAILED
    if (call != null) endCurrentCall("connectionLost", notifyPeer = false)
    closeClient(sendLeave = false)
    cancel(reconnectTask)
    reconnectTask = null
    updateDiscovery()
    val callback = pendingConnect
    pendingConnect = null
    if (callback != null) callback.done(CallError("E_$code", message)) else notice("joinError", message)
    emitState()
  }

  private fun clientClosed(c: SignalingClient, reason: String?) {
    if (c !== client) return
    client = null
    cancel(joinTimeout)
    joinTimeout = null
    peerConnected = false
    if (userDisconnected) {
      emitState()
      return
    }
    if (!everJoined) {
      val t = target
      val message =
        linkError
          ?: ("Couldn't reach the host at ${t?.ip}:${t?.port}. Make sure both phones are on the same Wi-Fi or hotspot and the host is waiting." +
            (reason?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""))
      link = LinkState.FAILED
      linkError = message
      pendingConnect?.done(CallError("E_CONNECT", message))
      pendingConnect = null
      emitState()
      return
    }
    link = LinkState.RECONNECTING
    call?.let { onSignalingLostDuringCall(it) }
    scheduleReconnect()
    emitState()
  }

  private fun scheduleReconnect() {
    if (reconnectAttempt >= MAX_RECONNECT_ATTEMPTS) {
      link = LinkState.FAILED
      linkError = "Lost the connection to the host. Check the Wi-Fi network and tap Reconnect."
      if (call != null) endCurrentCall("connectionLost", notifyPeer = false)
      updateDiscovery()
      return
    }
    reconnectAttempt++
    val delay = RECONNECT_DELAYS_MS[min(reconnectAttempt - 1, RECONNECT_DELAYS_MS.lastIndex)]
    updateDiscovery() // Browse for the host in case its IP changed.
    cancel(reconnectTask)
    reconnectTask =
      schedule(delay) {
        reconnectTask = null
        if (role == Role.CLIENT && !userDisconnected && client == null && link == LinkState.RECONNECTING) openClient()
      }
  }

  private fun clientHostClosed() {
    userDisconnected = true
    if (call != null) endCurrentCall("hostClosed", notifyPeer = false)
    closeClient(sendLeave = false)
    cancel(reconnectTask)
    reconnectTask = null
    link = LinkState.DISCONNECTED
    linkError = "The host closed the room."
    peerConnected = false
    updateDiscovery()
    notice("hostClosed", "The host closed the room")
    emitState()
  }

  private fun clientDisconnect() {
    if (role != Role.CLIENT) return
    if (call != null) endCurrentCall(if (call?.phase == CallPhase.OUTGOING) "cancelled" else "hangup", notifyPeer = true)
    userDisconnected = true
    closeClient(sendLeave = true)
    cancel(reconnectTask)
    reconnectTask = null
    pendingConnect?.done(CallError("E_CANCELLED", "Connection cancelled."))
    pendingConnect = null
    role = Role.NONE
    link = LinkState.IDLE
    target = null
    linkError = null
    peerConnected = false
    peerName = null
    everJoined = false
    reconnectAttempt = 0
    updateDiscovery()
    emitState()
  }

  private fun clientStartCall(done: Completion) {
    if (role != Role.CLIENT || link != LinkState.CONNECTED) {
      return done.done(CallError("E_NOT_CONNECTED", "Connect to a host before calling."))
    }
    if (call != null) return done.done(CallError("E_BUSY", "A call is already in progress."))
    if (!Permissions.hasCamera(context) && !Permissions.hasMicrophone(context)) {
      return done.done(CallError("E_PERMISSION", "Allow camera or microphone access to start a call."))
    }
    resetCallPreferences()
    val c = Call(NetUtils.randomId(16), isCaller = true, phase = CallPhase.OUTGOING, peerName = peerName ?: "Host")
    call = c
    remote = RemoteMedia()
    prepareLocalMedia()
    if (!sendToPeer(Signal.of(SignalType.CALL_REQUEST, "callId" to c.id, "callerName" to deviceName))) {
      endCurrentCall("connectionLost", notifyPeer = false)
      return done.done(CallError("E_NOT_CONNECTED", "Lost the connection to the host."))
    }
    ringTimer =
      schedule(CALLER_TIMEOUT_MS) {
        ringTimer = null
        val current = call
        if (current != null && current.id == c.id && current.phase == CallPhase.OUTGOING) {
          endCurrentCall("noAnswer", notifyPeer = true)
        }
      }
    done.done(null)
    emitState()
  }

  private fun clientCallAccepted(signal: Signal) {
    val c = call ?: return
    if (!c.isCaller || c.id != signal.callId || c.phase != CallPhase.OUTGOING) return
    cancel(ringTimer)
    ringTimer = null
    c.phase = CallPhase.CONNECTING
    val s = createSession(isOfferer = true)
    if (s == null) {
      endCurrentCall("negotiationFailed", notifyPeer = true)
      return
    }
    s.createOffer(iceRestart = false)
    sendMediaState()
    startConnectTimer()
    emitState()
  }

  private fun clientCallRejected(signal: Signal) {
    val c = call ?: return
    if (c.id != signal.callId || c.phase != CallPhase.OUTGOING) return
    val reason =
      when (signal.payload.optString("reason", "")) {
        "busy" -> "busy"
        "noAnswer" -> "noAnswer"
        else -> "rejected"
      }
    endCurrentCall(reason, notifyPeer = false)
  }

  private fun clientAnswer(signal: Signal) {
    val c = call ?: return
    if (signal.callId != c.id) return
    val sdp = signal.payload.optString("sdp", "")
    if (sdp.isNotEmpty()) session?.onRemoteAnswer(sdp)
  }

  // =====================================================================
  // Shared call handling
  // =====================================================================

  private fun handleRemoteCandidate(signal: Signal) {
    val c = call ?: return
    if (signal.callId != c.id) return // Late candidate from an earlier call.
    val s = session ?: return
    val p = signal.payload
    val candidate = p.optString("candidate", "")
    if (candidate.isEmpty()) return
    s.addRemoteCandidate(IceCandidate(p.optString("sdpMid", ""), p.optInt("sdpMLineIndex", 0), candidate))
  }

  private fun handleRemoteMediaState(signal: Signal) {
    val c = call ?: return
    if (signal.callId != c.id) return
    val p = signal.payload
    remote.micMuted = p.optBoolean("micMuted", false)
    remote.cameraEnabled = p.optBoolean("cameraEnabled", true)
    remote.videoPaused = p.optBoolean("videoPaused", false)
    emitState()
  }

  private fun handleRemoteCallEnded(signal: Signal) {
    val c = call ?: return
    if (signal.callId != c.id) return
    val reason =
      when (signal.payload.optString("reason", "hangup")) {
        "cancelled" -> "cancelledByPeer"
        "noAnswer" -> "missed"
        "connectionLost", "connectionFailed", "negotiationFailed" -> signal.payload.optString("reason")
        "hostStopped" -> "hostClosed"
        else -> "remoteHangup"
      }
    endCurrentCall(reason, notifyPeer = false)
  }

  /** Signaling dropped mid-call. Media may still be flowing; only calls that still need signaling get a deadline. */
  private fun onSignalingLostDuringCall(c: Call) {
    when (c.phase) {
      CallPhase.INCOMING -> endCurrentCall("callerDisconnected", notifyPeer = false)
      CallPhase.CONNECTING, CallPhase.RECONNECTING -> startGraceTimer()
      CallPhase.OUTGOING, CallPhase.CONNECTED -> Unit
    }
  }

  private fun createSession(isOfferer: Boolean): WebRtcSession? {
    val s = WebRtcSession(isOfferer, { block -> post(block) }, sessionListener)
    if (!s.create(media?.audioTrack, media?.videoTrack)) {
      s.dispose()
      return null
    }
    session = s
    return s
  }

  private val sessionListener =
    object : WebRtcSession.Listener {
      override fun onLocalDescription(session: WebRtcSession, description: SessionDescription, iceRestart: Boolean) {
        if (session !== this@CallEngine.session) return
        val c = call ?: return
        val type = if (description.type == SessionDescription.Type.OFFER) SignalType.OFFER else SignalType.ANSWER
        sendToPeer(Signal.of(type, "callId" to c.id, "sdp" to description.description, "iceRestart" to iceRestart))
      }

      override fun onLocalCandidate(session: WebRtcSession, candidate: IceCandidate) {
        if (session !== this@CallEngine.session) return
        val c = call ?: return
        sendToPeer(
          Signal.of(
            SignalType.ICE_CANDIDATE,
            "callId" to c.id,
            "candidate" to candidate.sdp,
            "sdpMid" to candidate.sdpMid,
            "sdpMLineIndex" to candidate.sdpMLineIndex,
          ),
        )
      }

      override fun onConnectionStateChanged(session: WebRtcSession, state: PeerConnectionState) {
        if (session !== this@CallEngine.session) return
        handlePeerConnectionState(state)
      }

      override fun onRemoteVideoTrack(session: WebRtcSession, track: VideoTrack) {
        if (session !== this@CallEngine.session) return
        attachRemoteVideo(track)
      }

      override fun onNegotiationError(session: WebRtcSession, message: String) {
        if (session !== this@CallEngine.session) return
        Log.w(TAG, "Negotiation error: $message")
        notice("error", message)
        endCurrentCall("negotiationFailed", notifyPeer = true)
      }
    }

  /** The UI says "Connected" only when DTLS and ICE are both up, never earlier. */
  private fun handlePeerConnectionState(state: PeerConnectionState) {
    val c = call ?: return
    Log.i(TAG, "PeerConnection: $state (phase ${c.phase})")
    when (state) {
      PeerConnectionState.CONNECTED -> {
        cancel(connectTimer)
        connectTimer = null
        cancel(graceTimer)
        graceTimer = null
        cancel(iceRestartTask)
        iceRestartTask = null
        val first = !c.everConnected
        c.phase = CallPhase.CONNECTED
        if (first) {
          c.everConnected = true
          c.connectedAt = System.currentTimeMillis()
          CallForegroundService.start(context, c.peerName)
        } else {
          notice("mediaReconnected", "Call reconnected")
        }
        emitState()
      }
      PeerConnectionState.DISCONNECTED -> {
        if (c.phase == CallPhase.CONNECTED) {
          c.phase = CallPhase.RECONNECTING
          startGraceTimer()
          scheduleIceRestart(ICE_RESTART_DELAY_MS) // ICE often recovers on its own within a few seconds.
          emitState()
        }
      }
      PeerConnectionState.FAILED -> {
        if (c.everConnected) {
          c.phase = CallPhase.RECONNECTING
          startGraceTimer()
          scheduleIceRestart(0)
          emitState()
        } else {
          endCurrentCall("connectionFailed", notifyPeer = true)
        }
      }
      else -> Unit
    }
  }

  /** Only the caller (offerer) restarts ICE; the host answers the restart offer. */
  private fun scheduleIceRestart(delayMs: Long) {
    val c = call ?: return
    if (!c.isCaller) return
    cancel(iceRestartTask)
    iceRestartTask =
      schedule(delayMs) {
        iceRestartTask = null
        val current = call ?: return@schedule
        if (current.id != c.id || current.phase == CallPhase.CONNECTED) return@schedule
        if (link == LinkState.CONNECTED) {
          Log.i(TAG, "Restarting ICE")
          session?.createOffer(iceRestart = true)
        }
        scheduleIceRestart(ICE_RESTART_RETRY_MS)
      }
  }

  private fun startGraceTimer() {
    if (graceTimer != null) return
    graceTimer =
      schedule(RECONNECT_GRACE_MS) {
        graceTimer = null
        val c = call ?: return@schedule
        if (c.phase != CallPhase.CONNECTED) endCurrentCall("connectionLost", notifyPeer = true)
      }
  }

  private fun startConnectTimer() {
    cancel(connectTimer)
    connectTimer =
      schedule(CONNECT_TIMEOUT_MS) {
        connectTimer = null
        val c = call ?: return@schedule
        if (!c.everConnected) endCurrentCall("connectionFailed", notifyPeer = true)
      }
  }

  private fun attachRemoteVideo(track: VideoTrack) {
    if (remoteVideoTrack === track) return
    detachFirstFrameSink()
    remoteVideoTrack = track
    remote.receivingVideo = false
    val sink = FirstFrameSink()
    firstFrameSink = sink
    try {
      track.addSink(sink)
    } catch (e: IllegalStateException) {
      Log.w(TAG, "Remote track already disposed")
    }
    VideoTrackRegistry.setTrack(StreamType.REMOTE, track)
    emitState()
  }

  private fun detachFirstFrameSink() {
    val sink = firstFrameSink ?: return
    firstFrameSink = null
    try {
      remoteVideoTrack?.removeSink(sink)
    } catch (_: IllegalStateException) {
    }
  }

  private inner class FirstFrameSink : VideoSink {
    @Volatile private var fired = false

    override fun onFrame(frame: VideoFrame?) {
      if (fired) return
      fired = true
      post {
        if (firstFrameSink === this) {
          remote.receivingVideo = true
          emitState()
        }
      }
    }
  }

  private fun prepareLocalMedia() {
    val m = media ?: LocalMedia(context, mediaEvents).also { media = it }
    m.ensureAudioTrack()
    applyAudioEnabled()
    m.ensureVideoTrack()?.let { VideoTrackRegistry.setTrack(StreamType.LOCAL, it) }
    applyCamera()
    val a = audio ?: CallAudioManager(context, handler, audioListener).also { audio = it }
    a.start(speakerOn)
    speakerOn = a.speakerOn
  }

  private fun applyAudioEnabled() {
    media?.audioTrack?.setEnabled(!micMuted && !audioInterrupted)
  }

  private fun applyCamera() {
    val m = media ?: return
    if (cameraEnabled && appInForeground && call != null) {
      val before = m.videoTrack
      val video = m.ensureVideoTrack() ?: return
      if (video !== before) {
        VideoTrackRegistry.setTrack(StreamType.LOCAL, video)
        session?.updateLocalTracks(m.audioTrack, video)
      }
      m.startCapture()
    } else {
      m.stopCapture()
    }
  }

  private fun resetCallPreferences() {
    micMuted = false
    cameraEnabled = true
    speakerOn = true
    pausedForBackground = false
    audioInterrupted = false
  }

  private fun sendMediaState() {
    val c = call ?: return
    if (c.phase == CallPhase.INCOMING) return
    val m = media
    sendToPeer(
      Signal.of(
        SignalType.MEDIA_STATE,
        "callId" to c.id,
        "micMuted" to (micMuted || audioInterrupted || m?.audioTrack == null),
        "cameraEnabled" to (cameraEnabled && m?.videoTrack != null),
        "videoPaused" to pausedForBackground,
      ),
    )
  }

  /** Single exit path for every call: releases media, timers and the PeerConnection in a safe order. */
  private fun endCurrentCall(reason: String, notifyPeer: Boolean) {
    val c = call ?: return
    if (notifyPeer) sendToPeer(Signal.of(SignalType.CALL_ENDED, "callId" to c.id, "reason" to reason))
    call = null
    listOf(ringTimer, connectTimer, graceTimer, iceRestartTask).forEach { cancel(it) }
    ringTimer = null
    connectTimer = null
    graceTimer = null
    iceRestartTask = null
    releaseMedia()
    remote = RemoteMedia()
    val duration = if (c.everConnected) System.currentTimeMillis() - c.connectedAt else 0L
    notice("callEnded", endMessage(reason, c.peerName), mapOf("reason" to reason, "durationMs" to duration))
    emitState()
  }

  private fun releaseMedia() {
    // Renderers and sinks come off the tracks before anything is disposed.
    detachFirstFrameSink()
    remoteVideoTrack = null
    VideoTrackRegistry.setTrack(StreamType.REMOTE, null)
    session?.dispose()
    session = null
    VideoTrackRegistry.setTrack(StreamType.LOCAL, null)
    media?.dispose()
    media = null
    audio?.stop()
    CallForegroundService.stop(context)
    CallNotifications.cancelIncoming(context)
    pausedForBackground = false
    audioInterrupted = false
  }

  private val mediaEvents =
    object : LocalMedia.Events {
      override fun onCameraError(message: String) = post {
        notice("cameraError", message)
        emitState()
      }

      override fun onCameraSwitched(front: Boolean) = post { emitState() }
    }

  private val audioListener =
    object : CallAudioManager.Listener {
      override fun onAudioInterruption(interrupted: Boolean) {
        if (audioInterrupted == interrupted || call == null) return
        audioInterrupted = interrupted
        applyAudioEnabled()
        sendMediaState()
        if (interrupted) {
          notice("audioInterrupted", "Audio paused by another app or a phone call")
        } else {
          notice("audioResumed", "Audio resumed")
        }
        emitState()
      }

      override fun onAudioRouteChanged(speakerOn: Boolean, headsetConnected: Boolean) {
        this@CallEngine.speakerOn = speakerOn
        emitState()
      }
    }

  // =====================================================================
  // Discovery
  // =====================================================================

  private val nsdListener =
    object : NsdHelper.Listener {
      override fun onHostFound(host: NsdHelper.DiscoveredHost) = post {
        discoveredHosts[host.serviceName] = host
        maybeRetarget(host)
        emitState()
      }

      override fun onHostLost(serviceName: String) = post {
        discoveredHosts.remove(serviceName)
        emitState()
      }

      override fun onDiscoveryStateChanged(active: Boolean, error: String?) = post {
        discoveryActive = active && nsd?.isDiscovering == true
        if (error != null) discoveryError = error
        emitState()
      }
    }

  private fun nsdHelper(): NsdHelper = nsd ?: NsdHelper(context, nsdListener).also { nsd = it }

  private fun updateDiscovery() {
    val shouldRun = role != Role.HOST && (discoveryWanted || (role == Role.CLIENT && link == LinkState.RECONNECTING))
    val helper = nsdHelper()
    if (shouldRun && !helper.isDiscovering) {
      discoveryError = null
      helper.startDiscovery()
    } else if (!shouldRun && helper.isDiscovering) {
      helper.stopDiscovery()
      discoveryActive = false
    }
  }

  /** While reconnecting, follow the host if it re-appears on a different IP or port with the same room. */
  private fun maybeRetarget(host: NsdHelper.DiscoveredHost) {
    val t = target ?: return
    if (role != Role.CLIENT || link != LinkState.RECONNECTING || host.roomId != t.roomId) return
    if (host.ip == t.ip && host.port == t.port) return
    Log.i(TAG, "Host moved to ${host.ip}:${host.port}")
    target = Target(host.ip, host.port, t.roomId)
    if (client == null) {
      cancel(reconnectTask)
      reconnectTask = null
      openClient()
    }
  }

  // =====================================================================
  // Plumbing
  // =====================================================================

  private fun sendToPeer(signal: Signal): Boolean =
    when (role) {
      Role.HOST -> activePeer?.let { sendTo(it, signal) } ?: false
      Role.CLIENT -> if (link == LinkState.CONNECTED) client?.sendSafely(signal.encode()) ?: false else false
      Role.NONE -> false
    }

  private fun sendTo(conn: WebSocket, signal: Signal): Boolean =
    try {
      if (conn.isOpen) {
        conn.send(signal.encode())
        true
      } else {
        false
      }
    } catch (e: Exception) {
      Log.w(TAG, "Send failed: ${e.message}")
      false
    }

  private fun closeQuietly(conn: WebSocket, code: Int, reason: String) {
    try {
      conn.close(code, reason)
    } catch (_: Exception) {
    }
  }

  private fun post(block: () -> Unit) {
    handler.post {
      try {
        block()
      } catch (t: Throwable) {
        Log.e(TAG, "Engine error", t)
        try {
          notice("error", "Unexpected error: ${t.message}")
          emitState()
        } catch (_: Throwable) {
        }
      }
    }
  }

  private fun schedule(delayMs: Long, block: () -> Unit): Runnable {
    val runnable =
      Runnable {
        try {
          block()
        } catch (t: Throwable) {
          Log.e(TAG, "Timer error", t)
        }
      }
    handler.postDelayed(runnable, delayMs)
    return runnable
  }

  private fun cancel(runnable: Runnable?) {
    if (runnable != null) handler.removeCallbacks(runnable)
  }

  private fun emitState() {
    val json = buildSnapshot()
    snapshot = json
    val inCall = call != null
    observers.forEach { it.onStateChanged(json, inCall) }
  }

  private fun notice(kind: String, message: String, extra: Map<String, Any?> = emptyMap()) {
    val json = JSONObject().put("kind", kind).put("message", message).put("at", System.currentTimeMillis())
    for ((k, v) in extra) json.put(k, v ?: JSONObject.NULL)
    val text = json.toString()
    observers.forEach { it.onNotice(text) }
  }

  private fun buildSnapshot(): String {
    val c = call
    val m = media
    val t = target
    val json = JSONObject()
    json.put("role", role.json)
    json.put("deviceName", deviceName)
    json.put(
      "network",
      JSONObject().put(
        "addresses",
        JSONArray().apply { localIps.forEach { put(JSONObject().put("ip", it.ip).put("iface", it.iface)) } },
      ),
    )
    json.put(
      "host",
      JSONObject()
        .put("running", serverRunning)
        .put("starting", role == Role.HOST && !serverRunning)
        .put("port", serverPort)
        .put("roomId", roomId ?: JSONObject.NULL)
        .put("ip", localIps.firstOrNull()?.ip ?: JSONObject.NULL),
    )
    json.put(
      "client",
      JSONObject()
        .put("link", link.json)
        .put("ip", t?.ip ?: JSONObject.NULL)
        .put("port", t?.port ?: DEFAULT_PORT)
        .put("roomId", t?.roomId ?: JSONObject.NULL)
        .put("attempt", reconnectAttempt)
        .put("maxAttempts", MAX_RECONNECT_ATTEMPTS)
        .put("error", linkError ?: JSONObject.NULL),
    )
    json.put("peer", JSONObject().put("connected", peerConnected).put("name", peerName ?: JSONObject.NULL))
    json.put(
      "call",
      if (c == null) {
        JSONObject.NULL
      } else {
        JSONObject()
          .put("id", c.id)
          .put("phase", c.phase.json)
          .put("isCaller", c.isCaller)
          .put("peerName", c.peerName)
          .put("connectedAt", c.connectedAt)
      },
    )
    json.put(
      "local",
      JSONObject()
        .put("micMuted", micMuted)
        .put("cameraEnabled", cameraEnabled)
        .put("cameraActive", m?.isCapturing == true)
        .put("frontCamera", m?.isFrontCamera ?: true)
        .put("canSwitchCamera", (m?.cameraCount ?: 0) > 1)
        .put("hasAudioTrack", m?.audioTrack != null)
        .put("hasVideoTrack", m?.videoTrack != null)
        .put("speakerOn", speakerOn)
        .put("headsetConnected", audio?.headsetConnected == true)
        .put("pausedForBackground", pausedForBackground)
        .put("audioInterrupted", audioInterrupted)
        .put("cameraPermission", Permissions.hasCamera(context))
        .put("microphonePermission", Permissions.hasMicrophone(context)),
    )
    json.put(
      "remote",
      JSONObject()
        .put("micMuted", remote.micMuted)
        .put("cameraEnabled", remote.cameraEnabled)
        .put("videoPaused", remote.videoPaused)
        .put("receivingVideo", remote.receivingVideo),
    )
    json.put(
      "discovery",
      JSONObject()
        .put("active", discoveryActive)
        .put("error", discoveryError ?: JSONObject.NULL)
        .put(
          "hosts",
          JSONArray().apply {
            discoveredHosts.values.forEach { h ->
              put(
                JSONObject()
                  .put("serviceName", h.serviceName)
                  .put("name", h.hostName)
                  .put("ip", h.ip)
                  .put("port", h.port)
                  .put("roomId", h.roomId),
              )
            }
          },
        ),
    )
    return json.toString()
  }

  private fun endMessage(reason: String, peer: String): String =
    when (reason) {
      "hangup" -> "Call ended"
      "cancelled" -> "Call cancelled"
      "remoteHangup" -> "$peer ended the call"
      "cancelledByPeer" -> "$peer cancelled the call"
      "declined" -> "You declined the call"
      "rejected" -> "$peer declined the call"
      "busy" -> "$peer is already in a call"
      "noAnswer" -> "$peer didn't answer"
      "missed" -> "Missed call from $peer"
      "connectionLost" -> "Call dropped: the connection was lost"
      "connectionFailed" ->
        "Couldn't connect the call. Both phones must be on the same network, and the network must allow device-to-device traffic."
      "negotiationFailed" -> "Call setup failed"
      "callerDisconnected" -> "$peer disconnected before you answered"
      "peerLeft" -> "$peer left the room"
      "hostClosed" -> "The host closed the room"
      "hostStopped" -> "Hosting stopped"
      else -> "Call ended"
    }

  companion object {
    private const val TAG = "CallEngine"
    const val DEFAULT_PORT = 8765
    private const val JOIN_TIMEOUT_MS = 8_000L
    private const val RING_TIMEOUT_MS = 30_000L
    private const val CALLER_TIMEOUT_MS = 35_000L
    private const val CONNECT_TIMEOUT_MS = 25_000L
    private const val RECONNECT_GRACE_MS = 30_000L
    private const val ICE_RESTART_DELAY_MS = 2_500L
    private const val ICE_RESTART_RETRY_MS = 6_000L
    private const val IP_REFRESH_MS = 5_000L
    private const val MAX_RECONNECT_ATTEMPTS = 20
    private val RECONNECT_DELAYS_MS = longArrayOf(1_000, 2_000, 3_000, 5_000, 8_000)

    @Volatile private var instance: CallEngine? = null

    fun get(context: Context): CallEngine =
      instance ?: synchronized(this) { instance ?: CallEngine(context.applicationContext).also { instance = it } }

    private fun resolveDeviceName(context: Context): String {
      val userName =
        try {
          if (Build.VERSION.SDK_INT >= 25) Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) else null
        } catch (_: Exception) {
          null
        }
      if (!userName.isNullOrBlank()) return userName.take(40)
      val manufacturer = Build.MANUFACTURER.replaceFirstChar { it.uppercase() }
      val model = Build.MODEL ?: "Android"
      return (if (model.startsWith(manufacturer, ignoreCase = true)) model else "$manufacturer $model").take(40)
    }
  }
}
