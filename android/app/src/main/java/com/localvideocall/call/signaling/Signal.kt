package com.localvideocall.call.signaling

import com.localvideocall.call.util.NetUtils
import org.json.JSONException
import org.json.JSONObject

/**
 * Wire format (one JSON object per WebSocket text frame):
 *
 *   { "v": 1, "id": "<unique message id>", "type": "<SignalType>", "payload": { ... } }
 *
 * `id` lets the receiver drop duplicates. Every call-scoped message carries `payload.callId`, so
 * messages that belong to an older call (late ICE candidates, a stale answer) are ignored.
 */
object SignalType {
  const val JOIN = "join"                    // client -> host  {roomId, clientId, deviceName, resumeCallId}
  const val JOINED = "joined"                // host -> client  {roomId, hostName, callActive, callId}
  const val JOIN_ERROR = "joinError"         // host -> client  {code: INVALID_ROOM | ROOM_FULL, message}
  const val CALL_REQUEST = "callRequest"     // client -> host  {callId, callerName}
  const val CALL_ACCEPTED = "callAccepted"   // host -> client  {callId}
  const val CALL_REJECTED = "callRejected"   // host -> client  {callId, reason: rejected | busy | noAnswer}
  const val OFFER = "offer"                  // client -> host  {callId, sdp, iceRestart}
  const val ANSWER = "answer"                // host -> client  {callId, sdp}
  const val ICE_CANDIDATE = "iceCandidate"   // both            {callId, candidate, sdpMid, sdpMLineIndex}
  const val MEDIA_STATE = "mediaState"       // both            {callId, micMuted, cameraEnabled, videoPaused}
  const val CALL_ENDED = "callEnded"         // both            {callId, reason}
  const val LEAVE = "leave"                  // client -> host  graceful disconnect
  const val HOST_CLOSED = "hostClosed"       // host -> client  host stopped the room
}

class Signal(
  val type: String,
  val payload: JSONObject = JSONObject(),
  val id: String = NetUtils.randomId(10),
) {
  fun encode(): String =
    JSONObject()
      .put("v", PROTOCOL_VERSION)
      .put("id", id)
      .put("type", type)
      .put("payload", payload)
      .toString()

  val callId: String get() = payload.optString("callId", "")

  companion object {
    const val PROTOCOL_VERSION = 1

    fun decode(text: String): Signal? =
      try {
        val json = JSONObject(text)
        val type = json.optString("type", "")
        if (type.isEmpty()) {
          null
        } else {
          Signal(type, json.optJSONObject("payload") ?: JSONObject(), json.optString("id", NetUtils.randomId(10)))
        }
      } catch (_: JSONException) {
        null
      }

    fun of(type: String, vararg pairs: Pair<String, Any?>): Signal {
      val payload = JSONObject()
      for ((k, v) in pairs) payload.put(k, v ?: JSONObject.NULL)
      return Signal(type, payload)
    }
  }
}

/** Remembers recently seen message ids so a duplicated frame is processed only once. */
class DuplicateFilter(private val capacity: Int = 512) {
  private val seen = LinkedHashSet<String>()

  @Synchronized
  fun isDuplicate(id: String): Boolean {
    if (!seen.add(id)) return true
    if (seen.size > capacity) {
      val it = seen.iterator()
      it.next()
      it.remove()
    }
    return false
  }
}
