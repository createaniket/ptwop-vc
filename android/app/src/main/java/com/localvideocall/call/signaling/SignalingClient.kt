package com.localvideocall.call.signaling

import android.util.Log
import java.net.URI
import org.java_websocket.client.WebSocketClient
import org.java_websocket.drafts.Draft_6455
import org.java_websocket.handshake.ServerHandshake

/**
 * Client-side WebSocket connection to the host. One instance is one connection attempt; the
 * engine creates a fresh instance for every (re)connect and ignores callbacks from stale ones.
 */
class SignalingClient(uri: URI, private val listener: Listener) :
  WebSocketClient(uri, Draft_6455(), null, CONNECT_TIMEOUT_MS) {

  interface Listener {
    fun onOpen(client: SignalingClient)
    fun onMessage(client: SignalingClient, text: String)
    /** Always called exactly once when the connection ends or could not be opened. */
    fun onClosed(client: SignalingClient, code: Int, reason: String?, remote: Boolean)
  }

  @Volatile var lastError: String? = null
    private set

  init {
    setTcpNoDelay(true)
    setConnectionLostTimeout(SignalingServer.HEARTBEAT_SECONDS)
  }

  override fun onOpen(handshakedata: ServerHandshake?) {
    listener.onOpen(this)
  }

  override fun onMessage(message: String?) {
    if (message != null) listener.onMessage(this, message)
  }

  override fun onClose(code: Int, reason: String?, remote: Boolean) {
    listener.onClosed(this, code, reason ?: lastError, remote)
  }

  override fun onError(ex: Exception?) {
    // Java-WebSocket follows onError with onClose, so only remember the cause here.
    lastError = ex?.message ?: ex?.javaClass?.simpleName
    Log.w(TAG, "Client error: $lastError")
  }

  fun sendSafely(text: String): Boolean =
    try {
      if (isOpen) {
        send(text)
        true
      } else {
        false
      }
    } catch (e: Exception) {
      Log.w(TAG, "Send failed: ${e.message}")
      false
    }

  companion object {
    private const val TAG = "SignalingClient"
    const val CONNECT_TIMEOUT_MS = 5000
  }
}
