import { useCallback, useEffect, useState } from 'react';
import {
  Alert,
  AppState,
  Linking,
  PermissionsAndroid,
  Platform,
  type Permission,
} from 'react-native';
import { showNotice, VideoCall } from '../native/VideoCall';

export type PermissionStatus = 'granted' | 'denied' | 'blocked';

export interface CallPermissions {
  camera: PermissionStatus;
  microphone: PermissionStatus;
}

const CAMERA = PermissionsAndroid.PERMISSIONS.CAMERA;
const MICROPHONE = PermissionsAndroid.PERMISSIONS.RECORD_AUDIO;
const NOTIFICATIONS = PermissionsAndroid.PERMISSIONS.POST_NOTIFICATIONS;

/** Android only reports "never ask again" from a request, so remember it between checks. */
const blocked = new Set<Permission>();

async function statusOf(permission: Permission): Promise<PermissionStatus> {
  const granted = await PermissionsAndroid.check(permission);
  if (granted) {
    blocked.delete(permission);
    return 'granted';
  }
  return blocked.has(permission) ? 'blocked' : 'denied';
}

export async function checkCallPermissions(): Promise<CallPermissions> {
  const [camera, microphone] = await Promise.all([
    statusOf(CAMERA),
    statusOf(MICROPHONE),
  ]);
  return { camera, microphone };
}

export async function requestCallPermissions(): Promise<CallPermissions> {
  const wanted: Permission[] = [CAMERA, MICROPHONE];
  if (Platform.OS === 'android' && Number(Platform.Version) >= 33) {
    wanted.push(NOTIFICATIONS);
  }
  const results = await PermissionsAndroid.requestMultiple(wanted);
  const map = (p: Permission): PermissionStatus => {
    const r = results[p];
    if (r === PermissionsAndroid.RESULTS.GRANTED) {
      blocked.delete(p);
      return 'granted';
    }
    if (r === PermissionsAndroid.RESULTS.NEVER_ASK_AGAIN) {
      blocked.add(p);
      return 'blocked';
    }
    return 'denied';
  };
  VideoCall.refreshPermissions();
  return { camera: map(CAMERA), microphone: map(MICROPHONE) };
}

/**
 * Makes sure a call can start: asks for whatever is missing. Returns false only when neither the
 * camera nor the microphone is available. With one of them missing the call goes ahead
 * (audio-only or video-only) and the user is told.
 */
export async function ensureCallPermissions(): Promise<boolean> {
  let status = await checkCallPermissions();
  if (status.camera !== 'granted' || status.microphone !== 'granted') {
    status = await requestCallPermissions();
  }
  if (status.camera === 'granted' && status.microphone === 'granted') {
    return true;
  }
  if (status.camera !== 'granted' && status.microphone !== 'granted') {
    const anyBlocked =
      status.camera === 'blocked' || status.microphone === 'blocked';
    Alert.alert(
      'Camera and microphone needed',
      anyBlocked
        ? 'Access was turned off for this app. Open Settings → Permissions and allow the camera and microphone.'
        : 'A video call needs your camera or microphone. Allow access to continue.',
      anyBlocked
        ? [
            { text: 'Not now', style: 'cancel' },
            { text: 'Open Settings', onPress: () => Linking.openSettings() },
          ]
        : [{ text: 'OK' }],
    );
    return false;
  }
  showNotice(
    status.camera !== 'granted'
      ? 'No camera access: the call will be audio-only. You can allow it later from the call screen.'
      : 'No microphone access: the other phone will not hear you.',
    'permission',
  );
  return true;
}

/** Live permission status, refreshed whenever the app returns to the foreground (e.g. from Settings). */
export function usePermissions() {
  const [status, setStatus] = useState<CallPermissions | null>(null);

  const refresh = useCallback(async () => {
    const next = await checkCallPermissions();
    setStatus(next);
    VideoCall.refreshPermissions();
    return next;
  }, []);

  useEffect(() => {
    refresh();
    const sub = AppState.addEventListener('change', state => {
      if (state === 'active') {
        refresh();
      }
    });
    return () => sub.remove();
  }, [refresh]);

  const request = useCallback(async () => {
    const current = await checkCallPermissions();
    const anyBlocked =
      current.camera === 'blocked' || current.microphone === 'blocked';
    if (anyBlocked) {
      await Linking.openSettings();
      return current;
    }
    const next = await requestCallPermissions();
    setStatus(next);
    return next;
  }, []);

  return { status, refresh, request };
}
