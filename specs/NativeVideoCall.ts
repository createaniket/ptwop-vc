/**
 * TurboModule spec for the Kotlin call engine (android/app/src/main/java/com/localvideocall/call).
 *
 * State flows one way: native owns the authoritative call/connection state and pushes a full
 * JSON snapshot through `onStateChanged` after every change. JS never guesses state; it only
 * renders the latest snapshot and calls the commands below.
 */
import type { CodegenTypes, TurboModule } from 'react-native';
import { TurboModuleRegistry } from 'react-native';

export interface Spec extends TurboModule {
  /** Current state snapshot as JSON (same shape as onStateChanged payloads). */
  getSnapshot(): string;

  // ---- Host ----
  /** Starts the WebSocket signaling server + NSD advertisement. Pass 0 to use the default port. */
  startLocalServer(port: number): Promise<void>;
  stopLocalServer(): Promise<void>;
  acceptCall(): Promise<void>;
  rejectCall(): void;

  // ---- Client ----
  startDiscovery(): void;
  stopDiscovery(): void;
  /** Connects to the host's signaling server and joins the room. Resolves once the host confirms. */
  connectToHost(ip: string, port: number, roomId: string): Promise<void>;
  /** Gracefully leaves the room and stops reconnect attempts. */
  disconnect(): void;
  /** Sends a call request to the host. Resolves once the request is on the wire. */
  startVideoCall(): Promise<void>;

  // ---- In call (both roles) ----
  endCall(): void;
  toggleMicrophone(): void;
  toggleCamera(): void;
  /** Resolves with true when the front camera is now active. */
  switchCamera(): Promise<boolean>;
  setSpeakerphoneOn(on: boolean): void;

  // ---- Utilities ----
  /** Re-reads camera/mic permission state (call after the user returns from a permission prompt or Settings). */
  refreshPermissions(): void;
  copyToClipboard(label: string, text: string): void;

  readonly onStateChanged: CodegenTypes.EventEmitter<string>;
  readonly onNotice: CodegenTypes.EventEmitter<string>;
}

export default TurboModuleRegistry.getEnforcing<Spec>('VideoCall');
