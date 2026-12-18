/** Mirrors the JSON snapshot built by CallEngine.buildSnapshot() on the native side. */

export type Role = 'none' | 'host' | 'client';
export type LinkState =
  | 'idle'
  | 'connecting'
  | 'connected'
  | 'reconnecting'
  | 'failed'
  | 'disconnected';
export type CallPhase =
  | 'outgoing'
  | 'incoming'
  | 'connecting'
  | 'connected'
  | 'reconnecting';

export interface DiscoveredHost {
  serviceName: string;
  name: string;
  ip: string;
  port: number;
  roomId: string;
}

export interface CallSnapshot {
  role: Role;
  deviceName: string;
  network: { addresses: { ip: string; iface: string }[] };
  host: {
    running: boolean;
    starting: boolean;
    port: number;
    roomId: string | null;
    ip: string | null;
  };
  client: {
    link: LinkState;
    ip: string | null;
    port: number;
    roomId: string | null;
    attempt: number;
    maxAttempts: number;
    error: string | null;
  };
  peer: { connected: boolean; name: string | null };
  call: {
    id: string;
    phase: CallPhase;
    isCaller: boolean;
    peerName: string;
    /** Epoch ms when media first connected, 0 before that. */
    connectedAt: number;
  } | null;
  local: {
    micMuted: boolean;
    cameraEnabled: boolean;
    cameraActive: boolean;
    frontCamera: boolean;
    canSwitchCamera: boolean;
    hasAudioTrack: boolean;
    hasVideoTrack: boolean;
    speakerOn: boolean;
    headsetConnected: boolean;
    pausedForBackground: boolean;
    audioInterrupted: boolean;
    cameraPermission: boolean;
    microphonePermission: boolean;
  };
  remote: {
    micMuted: boolean;
    cameraEnabled: boolean;
    videoPaused: boolean;
    /** True once the first remote video frame has been decoded. */
    receivingVideo: boolean;
  };
  discovery: { active: boolean; error: string | null; hosts: DiscoveredHost[] };
}

export type NoticeKind =
  | 'callEnded'
  | 'incomingCall'
  | 'clientConnected'
  | 'clientReconnected'
  | 'clientDisconnected'
  | 'joinRejected'
  | 'joinError'
  | 'hostClosed'
  | 'reconnected'
  | 'mediaReconnected'
  | 'audioInterrupted'
  | 'audioResumed'
  | 'audioError'
  | 'cameraError'
  | 'permission'
  | 'error'
  | 'info';

export interface Notice {
  kind: NoticeKind | string;
  message: string;
  at: number;
  reason?: string;
  durationMs?: number;
}

export const EMPTY_SNAPSHOT: CallSnapshot = {
  role: 'none',
  deviceName: 'This phone',
  network: { addresses: [] },
  host: { running: false, starting: false, port: 0, roomId: null, ip: null },
  client: {
    link: 'idle',
    ip: null,
    port: 8765,
    roomId: null,
    attempt: 0,
    maxAttempts: 0,
    error: null,
  },
  peer: { connected: false, name: null },
  call: null,
  local: {
    micMuted: false,
    cameraEnabled: true,
    cameraActive: false,
    frontCamera: true,
    canSwitchCamera: false,
    hasAudioTrack: false,
    hasVideoTrack: false,
    speakerOn: true,
    headsetConnected: false,
    pausedForBackground: false,
    audioInterrupted: false,
    cameraPermission: false,
    microphonePermission: false,
  },
  remote: {
    micMuted: false,
    cameraEnabled: true,
    videoPaused: false,
    receivingVideo: false,
  },
  discovery: { active: false, error: null, hosts: [] },
};
