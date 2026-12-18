# LocalVideoCall

Android-only, peer-to-peer video calling between two phones on the same Wi-Fi network or hotspot.
One phone **hosts** (it runs the signaling server and answers), the other **joins** (it connects and calls).
There is no cloud backend, no external signaling server, and no STUN or TURN server. After signaling, audio and
video flow directly between the two phones over WebRTC.

- **UI:** React Native 0.89.1 (New Architecture), TypeScript
- **Native:** Kotlin TurboModule and Fabric component, WebRTC, Java-WebSocket, Android NSD, AudioManager, a foreground service

---

## Contents

1. [Features](#features)
2. [Setup and build](#setup-and-build)
3. [Project structure](#project-structure)
4. [Architecture](#architecture)
5. [Signaling protocol and flow](#signaling-protocol-and-flow)
6. [Connection handling and lifecycle](#connection-handling-and-lifecycle)
7. [Native API exposed to React Native](#native-api-exposed-to-react-native)
8. [Dependencies](#dependencies)
9. [LAN-only connectivity: limitations](#lan-only-connectivity-limitations)
10. [Known limitations and unresolved issues](#known-limitations-and-unresolved-issues)
11. [Two-device test plan](#two-device-test-plan)

---

## Features

| Area | What is implemented |
| --- | --- |
| Host mode | Start or stop a local WebSocket server (port 8765, or any free port if that one is taken). Generates a room ID, shows and copies the room ID and host IP, advertises itself over NSD, and shows guest status. |
| Client mode | Finds hosts automatically (NSD) or takes a manual IP, port and room ID. Connects, joins the room and shows status, with readable errors for unreachable hosts and wrong room IDs. |
| Calling | Client calls host. The host gets a full-screen incoming-call screen (plus a notification when the app is in the background) and can accept or decline. Unanswered calls time out after 30 s. |
| Media | Two-way audio and video. The remote video fills the screen and a floating local preview sits on top. Mute or unmute, camera on or off (the hardware is actually released), front/rear switch, and speaker/earpiece with automatic wired- or USB-headset routing. Either phone can end the call. |
| Status | "Connected" appears only when the WebRTC PeerConnection reports `CONNECTED` (ICE and DTLS up). The remote video appears after its first decoded frame. The peer's mute, camera-off and background-pause states are shown. |
| Resilience | Duplicate messages are dropped. Messages from older calls are ignored. Early ICE candidates are queued. The client reconnects automatically with backoff and follows the host to a new IP via NSD. The caller restarts ICE after network loss, with a 30 s grace period before the call is dropped. |
| Lifecycle | Camera pauses in the background and resumes in the foreground. A microphone foreground service keeps audio alive. Audio focus loss (another app or a phone call) is handled. Permission denial and later grant work mid-call. Every resource is released on hang-up. |

---

## Setup and build

### Requirements

| Tool | Version |
| --- | --- |
| Node.js | 22.11+ (`engines` in package.json) |
| JDK | 17 or newer |
| Android SDK | Platform 37, Build-Tools 37.0.0, NDK 28.2.13676358, CMake (installed by Gradle or Android Studio) |
| Devices | Two physical Android phones, Android 7.0 (API 24) or newer, each with a camera and microphone |

### Install and check

```bash
npm install
npm run typecheck      # tsc --noEmit
npm run lint           # eslint
npm test               # jest (input validation helpers)
```

### Build the APK

```bash
# Self-contained APK with the JS bundle embedded (signed with the debug keystore). Use this on the test phones.
npm run build:apk
# -> android/app/build/outputs/apk/release/app-release.apk

# Debug APK. It loads JavaScript from Metro, so the phone needs `npm start` running and `adb reverse tcp:8081 tcp:8081`.
npm run build:apk:debug
# -> android/app/build/outputs/apk/debug/app-debug.apk
```

Install the APK on both phones (`adb install -r <apk>`), or run `npm run android` with a phone connected over USB.

> The build targets `armeabi-v7a` and `arm64-v8a` (`android/gradle.properties`). To run on an x86_64 emulator, add
> `x86_64` there or pass `-PreactNativeArchitectures=x86_64`. Emulators can't call each other across the LAN, so use phones.

---

## Project structure

```
App.tsx                          Screen router driven by native state
specs/
  NativeVideoCall.ts             TurboModule spec (codegen)
  CallVideoViewNativeComponent.ts  Fabric video view spec (codegen)
src/
  native/VideoCall.ts            Single native subscription, useCallState(), commands
  native/types.ts                Snapshot and notice types (mirror of the native JSON)
  hooks/usePermissions.ts        Camera/mic/notification permissions, settings deep-link
  screens/                       Home, Host, Join, IncomingCall, Call
  components/                    UI kit, CallVideoView wrapper, Icon, NoticeBanner
  utils/format.ts                Validation and formatting helpers (unit tested)
android/app/src/main/java/com/localvideocall/call/
  CallEngine.kt                  State machine: roles, signaling, call lifecycle, timers
  VideoCallModule.kt             TurboModule: commands in, state snapshots and notices out
  CallPackage.kt                 Registers module + view manager
  signaling/                     Signal (wire format), SignalingServer, SignalingClient
  discovery/NsdHelper.kt         NSD advertise, browse and resolve
  media/                         RtcFactory, WebRtcSession, LocalMedia, CallAudioManager, VideoTrackRegistry
  view/                          CallVideoView (SurfaceViewRenderer) + Fabric view manager
  service/                       Foreground service + notifications
  util/                          NetUtils (local IPs, room IDs), Permissions
```

---

## Architecture

```mermaid
flowchart TB
  subgraph JS["React Native (TypeScript)"]
    Screens["Screens<br/>Home · Host · Join · Incoming · Call"]
    Store["VideoCall.ts<br/>useCallState() · commands"]
    VV["&lt;CallVideoView&gt;"]
    Screens --> Store
    Screens --> VV
  end

  subgraph Native["Android (Kotlin)"]
    Module["VideoCallModule<br/>(TurboModule)"]
    Engine["CallEngine<br/>single-threaded state machine"]
    Sig["SignalingServer / SignalingClient<br/>(WebSocket, JSON)"]
    NSD["NsdHelper<br/>_lvcall._tcp"]
    RTC["WebRtcSession<br/>PeerConnection, host candidates only"]
    Media["LocalMedia<br/>Camera2 capturer, mic track"]
    Audio["CallAudioManager<br/>focus, routing"]
    Reg["VideoTrackRegistry"]
    View["CallVideoView<br/>SurfaceViewRenderer"]
    FGS["CallForegroundService"]
    Module <--> Engine
    Engine --> Sig
    Engine --> NSD
    Engine --> RTC
    Engine --> Media
    Engine --> Audio
    Engine --> FGS
    RTC -- remote track --> Reg
    Media -- local track --> Reg
    Reg -- frames --> View
  end

  Store -- "commands (Promise)" --> Module
  Module -- "onStateChanged(JSON snapshot)<br/>onNotice(JSON)" --> Store
  VV -. Fabric .-> View
```

**Design decisions**

- **Native owns all state.** `CallEngine` is the only source of truth. After every change it emits a full JSON
  snapshot, which JS renders via `useSyncExternalStore`. JS never infers call state from event order, so a JS reload
  (or a late event) can't leave the UI out of sync. `getSnapshot()` re-syncs on start.
- **One thread.** Every engine method and every callback (WebSocket, NSD, WebRTC, camera, audio focus) is posted to a
  single `HandlerThread`. There are no locks around call state and no races between signaling and media callbacks.
- **Roles fixed per room.** The client is always the WebRTC offerer and the host always answers. That rules out offer
  glare, including during ICE restarts.
- **Renderer and track are decoupled.** `VideoTrackRegistry` binds renderers to the current local or remote track by
  stream type. A remote track that arrives before the call screen mounts (or a view that mounts before the track
  exists) is wired up the moment the other side appears. Tracks are always unpublished before they are disposed.
- **Native-first media.** Capture, encoding, rendering and audio routing are all native. JS only renders a Fabric view
  and calls commands.
- **Alternatives considered.** `react-native-webrtc` would put the PeerConnection in JS. The assignment asks for a
  Kotlin implementation behind native methods, so WebRTC is driven directly from Kotlin. Raw TCP sockets would work for
  signaling, but WebSocket gives framing and heartbeats out of the box.

---

## Signaling protocol and flow

Transport: WebSocket (`ws://<host-ip>:8765/`), one JSON object per text frame:

```json
{ "v": 1, "id": "k3j9x0a1b2", "type": "offer", "payload": { "callId": "…", "sdp": "…", "iceRestart": false } }
```

| Type | Direction | Payload | Purpose |
| --- | --- | --- | --- |
| `join` | client → host | `roomId, clientId, deviceName, resumeCallId` | Join the room. On reconnect, `resumeCallId` resumes the current call. |
| `joined` | host → client | `roomId, hostName, callActive, callId` | Join accepted. Tells a reconnecting client whether its call is still alive. |
| `joinError` | host → client | `code: INVALID_ROOM \| ROOM_FULL, message` | Join refused, then the socket closes. |
| `callRequest` | client → host | `callId, callerName` | Ring the host. |
| `callAccepted` | host → client | `callId` | Host answered. The client then creates the offer. |
| `callRejected` | host → client | `callId, reason: rejected \| busy \| noAnswer` | Declined, busy, or not answered within 30 s. |
| `offer` / `answer` | client → host / host → client | `callId, sdp, iceRestart` | SDP exchange, including ICE restarts. |
| `iceCandidate` | both | `callId, candidate, sdpMid, sdpMLineIndex` | Trickle ICE (host candidates). |
| `mediaState` | both | `callId, micMuted, cameraEnabled, videoPaused` | Drives the "muted", "camera off" and "paused" indicators. |
| `callEnded` | both | `callId, reason` | Either side hangs up, cancels or times out. |
| `leave` | client → host | none | Graceful disconnect, so no reconnect wait. |
| `hostClosed` | host → client | none | Host stopped the room, so the client doesn't retry. |

`clientConnected` / `clientDisconnected` are not wire messages. They are notices raised on the host when the
socket joins or drops.

```mermaid
sequenceDiagram
  autonumber
  participant C as Client phone
  participant H as Host phone

  Note over H: startLocalServer() → WebSocket :8765, room K7P2QX,<br/>NSD advertises _lvcall._tcp
  C->>C: NSD browse → resolves host IP/port/room (or manual entry)
  C->>H: WebSocket connect
  C->>H: join {roomId, clientId, deviceName}
  alt wrong room
    H-->>C: joinError {INVALID_ROOM} + close
  else room full
    H-->>C: joinError {ROOM_FULL} + close
  else ok
    H-->>C: joined {hostName}
  end

  C->>H: callRequest {callId}
  Note over H: Incoming call screen (30 s ring timeout)
  alt declined / timeout
    H-->>C: callRejected {rejected | noAnswer}
  else accepted
    H->>H: start camera + mic, create PeerConnection (answerer)
    H-->>C: callAccepted {callId}
    C->>C: create PeerConnection (offerer), add audio+video transceivers
    C->>H: offer {sdp}
    H-->>C: answer {sdp}
    par trickle ICE (queued until remote SDP is set)
      C->>H: iceCandidate …
      H-->>C: iceCandidate …
    end
    Note over C,H: PeerConnection CONNECTED → "Connected", timer starts<br/>Audio/video flow directly phone↔phone (SRTP)
    C-)H: mediaState (mute / camera / paused) whenever it changes
    H-)C: mediaState
  end

  opt network drop
    Note over C,H: ICE DISCONNECTED → "Reconnecting…", 30 s grace timer
    C->>H: (after WS reconnect) join {resumeCallId}
    H-->>C: joined {callActive: true}
    C->>H: offer {iceRestart: true}
    H-->>C: answer
    Note over C,H: CONNECTED again, or the call ends as "connection lost" when grace expires
  end

  C->>H: callEnded {hangup}  (or H→C)
  Note over C,H: Both release PeerConnection, tracks, capturer, audio mode, foreground service
```

---

## Connection handling and lifecycle

**Connection states (client):** `connecting → connected → reconnecting → connected | failed`, plus
`disconnected` (host closed the room) and `idle`.

| Situation | Behaviour |
| --- | --- |
| Host unreachable on first connect | Fails fast (5 s connect timeout) with a readable message. There is no silent retry, and the user can retry with Reconnect. |
| Wrong room ID / room full | Host replies `joinError`. The client shows the reason and does **not** auto-retry. |
| Signaling drops after joining | Heartbeats (ping every 3 s) detect the loss within about 5–8 s, or immediately if the socket errors. The client retries after 1, 2, 3, 5, then 8 s and keeps going for up to 20 attempts, while browsing NSD in case the host's IP changed. The host keeps the room open and waits. |
| Signaling drops during a call | Media keeps flowing if it can. Calls still negotiating get a 30 s deadline. On rejoin the client sends `resumeCallId`, and the call resumes or is cleaned up on both sides. |
| Media drops (Wi-Fi loss, IP change) | The PeerConnection goes `DISCONNECTED`, the UI shows "Reconnecting…", and the caller restarts ICE after 2.5 s, then every 6 s. The call ends as "connection lost" if media isn't back within 30 s. If it never connected in the first place (e.g. AP isolation), the call ends after ICE fails, or after 25 s at most. |
| Same phone reconnects before the old socket times out | The host recognises its `clientId` and replaces the stale socket. A different phone gets `ROOM_FULL`. |
| Duplicate or late messages | Every frame has an `id` (an LRU of 512 ids drops repeats). Every call-scoped message carries `callId`, so candidates or answers from an earlier call are ignored. Duplicate `callRequest`, `callAccepted` and `answer` messages are no-ops. |
| SDP / ICE errors | Any `createOffer`/`setLocalDescription`/`setRemoteDescription`/`createAnswer` failure ends the call on both sides as "Call setup failed". Failed `addIceCandidate` calls (stale generations) are logged and ignored. |
| App goes to background in a call | The camera is stopped (Android blocks background camera use anyway) and the peer sees "video paused". Audio continues through a `microphone` foreground service with an ongoing notification. On return the camera restarts. |
| Host app in background when a call arrives | A high-priority notification opens the app on the incoming-call screen. |
| Audio interruption | Losing audio focus (a phone call, another app) mutes the outgoing audio and tells the peer. It resumes when focus returns. |
| Headset plugged in or out | Audio routes to the wired or USB headset, and back to the loudspeaker when it's removed. |
| Permission denied | Calls need the camera **or** the microphone. With only one, the call is audio-only or video-only. If access is turned off for good, the app offers to open Settings. If access is granted mid-call (from the call screen or Settings), the new track is attached without renegotiation (`RtpSender.setTrack`). |
| App closed / activity destroyed | The call is ended (the peer is notified), the server stopped or the client disconnected, and everything is released. |
| Screen | Kept on during calls only. |

**Resource release order** (one exit path, `CallEngine.endCurrentCall`): cancel timers → detach every renderer
and frame sink from the tracks → dispose the PeerConnection (transceivers and receivers) → stop and dispose the
camera capturer, video source, texture helper and audio source/track → restore the audio mode, focus and routing →
stop the foreground service and clear notifications.

**Duplicate listeners:** JS keeps exactly one subscription per native event for the whole app (created lazily
in `VideoCall.ts`). The native module registers one engine observer and one lifecycle listener, and removes both in
`invalidate()`. Screens never subscribe to native events directly.

---

## Native API exposed to React Native

`specs/NativeVideoCall.ts` (TurboModule `VideoCall`):

| Method | Notes |
| --- | --- |
| `startLocalServer(port)` / `stopLocalServer()` | Host. `0` = default port 8765, falling back to any free port. |
| `acceptCall()` / `rejectCall()` | Host. |
| `startDiscovery()` / `stopDiscovery()` | Client NSD browse. |
| `connectToHost(ip, port, roomId)` / `disconnect()` | Client. Resolves once the host confirms the join. |
| `startVideoCall()` | Client → host call request. |
| `endCall()` | Either side, including cancelling an outgoing call. |
| `toggleMicrophone()` / `toggleCamera()` / `switchCamera()` / `setSpeakerphoneOn(on)` | In-call controls. |
| `refreshPermissions()` | Re-reads permissions and attaches newly allowed tracks. |
| `getSnapshot()` | Synchronous current state (JSON). |
| `onStateChanged` / `onNotice` | Typed codegen event emitters. |

`specs/CallVideoViewNativeComponent.ts`: `<CallVideoView streamType="local|remote" mirror scaleMode="cover|contain" overlay />`.

---

## Dependencies

| Dependency | Version | Why |
| --- | --- | --- |
| `react-native` | 0.89.1 | UI, New Architecture (TurboModules + Fabric) |
| `react` | 19.3.0 | |
| `react-native-safe-area-context` | ^5.5.2 | Safe-area insets (Android 15+ is always edge-to-edge) |
| `io.getstream:stream-webrtc-android` | 1.3.10 | Prebuilt Google libwebrtc for Android (PeerConnection, Camera2 capturer, HW codecs, `JavaAudioDeviceModule`) |
| `org.java-websocket:Java-WebSocket` | 1.6.0 | WebSocket server (host) and client, with heartbeats |
| Android framework | | `NsdManager`, `AudioManager`, `NotificationManager`, foreground service |
| `androidx.core` | via react-android | `NotificationCompat`, `ContextCompat` |
| Dev: TypeScript 6, ESLint (`@react-native/eslint-config`), Jest, Prettier | | |

There are no Firebase, Supabase, hosted signaling, STUN/TURN or third-party calling SDKs.

---

## LAN-only connectivity: limitations

The PeerConnection is created with an **empty ICE server list**, so each phone offers only its own *host*
candidates (local interface IPs). This works when the two phones can reach each other directly:

- Same Wi-Fi network (same subnet), or
- One phone runs a hotspot and the other joins it (the host can be either phone).

It does **not** work when:

- **The router isolates clients** ("AP/client isolation", common on guest, hotel, campus and some mesh networks).
  Signaling also fails in that case, so the client can't connect at all.
- **The phones are on different subnets/VLANs** without routing between them, or one is on mobile data.
- **Multicast is filtered.** Only NSD discovery stops working; manual IP entry still works.
- **A VPN is active** on either phone, if it captures LAN traffic.

Without STUN there are no server-reflexive candidates, and without TURN there is no relay fallback. Both would need
an outside server, which the brief rules out.

---

## Known limitations and unresolved issues

- **One guest per room.** This is a 1:1 call. A second phone gets `ROOM_FULL`.
- **Signaling is unencrypted** (`ws://`) and the room ID is the only gate. Media is still encrypted end to end by
  WebRTC (DTLS-SRTP). Anyone on the same network who knows the room ID could join an idle room.
- **Host role is fixed.** Only the client can start a call.
- **Background video is paused by design.** Background audio needs the foreground service, which Android 12+ only
  allows to start while the app is visible. That's when it starts, at the moment the call connects.
- **Bluetooth headsets** are not routed explicitly (no `BLUETOOTH_CONNECT` permission). Wired and USB headsets are.
- **Incoming calls while the host app is fully killed** can't ring, because the server only runs while the app
  process is alive.
- **The IP shown is the first private IPv4 address found.** Other addresses (e.g. a hotspot interface) are listed
  below it. IPv6-only networks are not supported for manual entry.
- **Portrait only.**
- **Device-dependent:** hardware encoders on some devices misbehave with H.264 (WebRTC falls back to VP8 when both
  sides support it), and some OEMs restrict multicast (NSD) when the screen is off.
- **Physical-device verification:** every scenario below must be run on two real phones before release. The results
  table is the record of that run.

---

## Two-device test plan

**Setup:** install the release APK on phone A (host) and phone B (client). Put both on the same Wi-Fi, or turn on
A's hotspot and join it from B. Grant camera and microphone on first use.

| # | Scenario | Steps | Expected | Result |
| --- | --- | --- | --- | --- |
| 1 | Host starts server | A: Host a call | "Waiting for the other phone". Shows room ID and `IP:8765`. Copy works. | |
| 2 | Discovery + connect | B: Join a call | A appears under "Hosts on this network". Tap it → "Connected to A". A shows "B connected". | |
| 3 | Manual connect | B: enter A's IP + room | Same as 2 | |
| 4 | Room validation | B: wrong room ID | "Room … doesn't exist on this host". No retry loop. | |
| 5 | Unreachable host | B: wrong IP | Error within about 5 s. "Reconnect" retries. | |
| 6 | Call + reject | B: Call → A: Decline | B: "A declined the call". Both back to their room screens. | |
| 7 | Call + no answer | B: Call, A ignores | After 30 s B: "A didn't answer". A: "Missed call". | |
| 8 | Call + accept | B: Call → A: Accept | "Connecting…" then "Connected · 0:01". Both see live remote video full screen plus a local preview. Both hear each other. | |
| 9 | Mic | Mute on A, then unmute | B hears nothing while muted and shows "A is muted". | |
| 10 | Camera | Camera off on B, then on | Camera LED off. A shows "Camera is off", then live video again. | |
| 11 | Switch camera | Flip on each phone | Rear camera image on the peer. Local preview mirrors only for the front camera. | |
| 12 | Speaker | Toggle Speaker/Earpiece. Plug in a wired headset | Audio route changes accordingly. | |
| 13 | End from host | A: End | Both leave the call screen. Camera/mic indicators go off on both. | |
| 14 | End from client | Repeat 8, then B: End | Same as 13 | |
| 15 | Cancel outgoing | B: Call, then Cancel before A answers | A's incoming screen closes: "B cancelled the call". | |
| 16 | Network drop in call | In a call, turn Wi-Fi off on B for 5–10 s, then on | Both show "Reconnecting…". B reconnects to signaling and video/audio resume ("Call reconnected"). | |
| 17 | Long network loss | Wi-Fi off on B for 40 s | Call ends on both: "Call dropped: the connection was lost". B keeps retrying signaling and reconnects when Wi-Fi returns. | |
| 18 | Background / foreground | In a call, press Home on A for 10 s, then reopen | B sees "Video paused". Audio continues (ongoing notification on A). Video resumes on return. | |
| 19 | Incoming while backgrounded | A in background, B calls | Notification on A. Tapping it opens the incoming-call screen. | |
| 20 | Permissions denied → granted | Deny camera on B, call | Audio-only call. "Allow camera" button. Grant → video starts without redialling. | |
| 21 | Permissions blocked | "Don't allow" twice, then call | Dialog offers Open Settings. After allowing, the call works. | |
| 22 | Audio interruption | Receive a regular phone call on A during the call | B sees A as muted. Audio resumes after the phone call ends. | |
| 23 | Host stops | A: Stop hosting | B: "The host closed the room", no retry. | |
| 24 | Resource release | After ending, open the system camera app on both | The camera is available immediately and no mic indicator remains. Repeat 8 → 13 five times without restarting the app. | |
| 25 | Hotspot mode | Repeat 2 + 8 with B joined to A's hotspot | Works. | |

Record the screen on both phones (Quick Settings → Screen record, with audio) while running scenarios 2, 8–14 and
16 for the submission video.
