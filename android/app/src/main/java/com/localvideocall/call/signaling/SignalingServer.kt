package com.localvideocall.call.signaling

import android.util.Log
import java.net.InetSocketAddress
import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer

/**
 * Host-side WebSocket signaling server, bound to every interface (0.0.0.0) on [requestedPort].
 * Pass port 0 to let the OS pick a free port. Callbacks arrive on the server's own threads;
 * the listener is expected to hop to its own thread.
 */
class SignalingServer(requestedPort: Int, private val listener: Listener) :
  WebSocketServer(InetSocketAddress(requestedPort)) {

  interface Listener {
    fun onServerStarted(server: SignalingServer, port: Int)
    fun onServerError(server: SignalingServer, error: Exception, beforeStart: Boolean)
    fun onPeerOpened(server: SignalingServer, conn: WebSocket)
    fun onPeerMessage(server: SignalingServer, conn: WebSocket, text: String)
    fun onPeerClosed(server: SignalingServer, conn: WebSocket, code: Int, reason: String?, remote: Boolean)
  }

  @Volatile private var started = false

  init {
    setReuseAddr(true)
    setTcpNoDelay(true)
    // Ping every 3 s; a peer that stops answering is dropped after ~4.5 s (Wi-Fi loss, app killed).
    setConnectionLostTimeout(HEARTBEAT_SECONDS)
  }

  override fun onStart() {
    started = true
    listener.onServerStarted(this, port)
  }

  override fun onOpen(conn: WebSocket, handshake: ClientHandshake?) {
    listener.onPeerOpened(this, conn)
  }

  override fun onMessage(conn: WebSocket, message: String) {
    listener.onPeerMessage(this, conn, message)
  }

  override fun onClose(conn: WebSocket, code: Int, reason: String?, remote: Boolean) {
    listener.onPeerClosed(this, conn, code, reason, remote)
  }

  override fun onError(conn: WebSocket?, ex: Exception) {
    // Errors on a single connection are followed by onClose for that connection.
    if (conn == null) {
      listener.onServerError(this, ex, !started)
    } else {
      Log.w(TAG, "Connection error: ${ex.message}")
    }
  }

  fun shutdown() {
    try {
      stop(STOP_TIMEOUT_MS)
    } catch (_: InterruptedException) {
      Thread.currentThread().interrupt()
    } catch (e: Exception) {
      Log.w(TAG, "Server stop failed: ${e.message}")
    }
  }

  companion object {
    private const val TAG = "SignalingServer"
    const val HEARTBEAT_SECONDS = 3
    private const val STOP_TIMEOUT_MS = 1000
  }
}
