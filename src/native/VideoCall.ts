/**
 * JS facade over the native call engine.
 *
 * - One native subscription per event for the whole app (created lazily, never per screen), so
 *   screens mounting and unmounting can't stack duplicate listeners.
 * - `useCallState()` exposes the latest native snapshot through useSyncExternalStore.
 * - Commands are thin pass-throughs; native validates and owns every state transition.
 */
import { useEffect, useRef, useSyncExternalStore } from 'react';
import type { EventSubscription } from 'react-native';
import NativeVideoCall from '../../specs/NativeVideoCall';
import { EMPTY_SNAPSHOT, type CallSnapshot, type Notice } from './types';

function parseSnapshot(json: string): CallSnapshot {
  try {
    const parsed = JSON.parse(json) as Partial<CallSnapshot>;
    return { ...EMPTY_SNAPSHOT, ...parsed } as CallSnapshot;
  } catch {
    return EMPTY_SNAPSHOT;
  }
}

let snapshot: CallSnapshot = parseSnapshot(NativeVideoCall.getSnapshot());
const stateListeners = new Set<() => void>();
const noticeListeners = new Set<(notice: Notice) => void>();
let stateSubscription: EventSubscription | null = null;
let noticeSubscription: EventSubscription | null = null;

function ensureSubscribed() {
  if (!stateSubscription) {
    stateSubscription = NativeVideoCall.onStateChanged(json => {
      snapshot = parseSnapshot(json);
      stateListeners.forEach(listener => listener());
    });
    // Pick up anything that changed before we subscribed.
    snapshot = parseSnapshot(NativeVideoCall.getSnapshot());
  }
  if (!noticeSubscription) {
    noticeSubscription = NativeVideoCall.onNotice(json => {
      try {
        dispatchNotice(JSON.parse(json) as Notice);
      } catch {
        // Ignore malformed notices.
      }
    });
  }
}

function dispatchNotice(notice: Notice) {
  noticeListeners.forEach(listener => listener(notice));
}

function subscribeState(listener: () => void) {
  ensureSubscribed();
  stateListeners.add(listener);
  return () => {
    stateListeners.delete(listener);
  };
}

const getState = () => snapshot;

export function useCallState(): CallSnapshot {
  return useSyncExternalStore(subscribeState, getState);
}

/** Calls `handler` for every native (and local) notice while the component is mounted. */
export function useNotices(handler: (notice: Notice) => void) {
  const ref = useRef(handler);
  ref.current = handler;
  useEffect(() => {
    ensureSubscribed();
    const listener = (notice: Notice) => ref.current(notice);
    noticeListeners.add(listener);
    return () => {
      noticeListeners.delete(listener);
    };
  }, []);
}

/** Shows a message in the app's notice banner without involving native code. */
export function showNotice(message: string, kind: Notice['kind'] = 'info') {
  dispatchNotice({ kind, message, at: Date.now() });
}

export const VideoCall = {
  startLocalServer: (port = 0) => NativeVideoCall.startLocalServer(port),
  stopLocalServer: () => NativeVideoCall.stopLocalServer(),
  acceptCall: () => NativeVideoCall.acceptCall(),
  rejectCall: () => NativeVideoCall.rejectCall(),
  startDiscovery: () => NativeVideoCall.startDiscovery(),
  stopDiscovery: () => NativeVideoCall.stopDiscovery(),
  connectToHost: (ip: string, port: number, roomId: string) =>
    NativeVideoCall.connectToHost(ip, port, roomId),
  disconnect: () => NativeVideoCall.disconnect(),
  startVideoCall: () => NativeVideoCall.startVideoCall(),
  endCall: () => NativeVideoCall.endCall(),
  toggleMicrophone: () => NativeVideoCall.toggleMicrophone(),
  toggleCamera: () => NativeVideoCall.toggleCamera(),
  switchCamera: () => NativeVideoCall.switchCamera(),
  setSpeakerphoneOn: (on: boolean) => NativeVideoCall.setSpeakerphoneOn(on),
  refreshPermissions: () => NativeVideoCall.refreshPermissions(),
  copyToClipboard: (label: string, text: string) =>
    NativeVideoCall.copyToClipboard(label, text),
};

export function errorMessage(error: unknown): string {
  if (error && typeof error === 'object' && 'message' in error) {
    return String((error as { message: unknown }).message);
  }
  return String(error);
}
