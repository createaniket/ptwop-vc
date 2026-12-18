import React, { useEffect, useState } from 'react';
import {
  Alert,
  BackHandler,
  Pressable,
  StyleSheet,
  Text,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { CallVideoView } from '../components/CallVideoView';
import { Icon, type IconName } from '../components/Icon';
import { PulseDot } from '../components/ui';
import { requestCallPermissions } from '../hooks/usePermissions';
import {
  errorMessage,
  showNotice,
  useCallState,
  VideoCall,
} from '../native/VideoCall';
import type { CallSnapshot } from '../native/types';
import { colors, radius, space, toneColors, type, type Tone } from '../theme';
import { formatDuration, initials } from '../utils/format';

export function CallScreen() {
  const state = useCallState();
  const insets = useSafeAreaInsets();
  const call = state.call;
  const now = useClock(
    call?.phase === 'connected' || call?.phase === 'reconnecting',
  );

  useEffect(() => {
    const sub = BackHandler.addEventListener('hardwareBackPress', () => {
      Alert.alert('End the call?', undefined, [
        { text: 'Stay', style: 'cancel' },
        {
          text: 'End call',
          style: 'destructive',
          onPress: () => VideoCall.endCall(),
        },
      ]);
      return true;
    });
    return () => sub.remove();
  }, []);

  if (!call) {
    return <View style={styles.root} />;
  }

  const { local, remote } = state;
  const peer = call.peerName;
  const status = statusFor(state, now);
  const showLocalVideo =
    local.hasVideoTrack && local.cameraEnabled && !local.pausedForBackground;
  const remoteMessage = remotePlaceholder(state);

  const askForPermission = async () => {
    await requestCallPermissions();
  };

  const toggleCamera = () => {
    if (!local.cameraPermission) {
      askForPermission();
      return;
    }
    VideoCall.toggleCamera();
  };

  const toggleMic = () => {
    if (!local.microphonePermission) {
      askForPermission();
      return;
    }
    VideoCall.toggleMicrophone();
  };

  const flip = async () => {
    try {
      await VideoCall.switchCamera();
    } catch (e) {
      showNotice(errorMessage(e), 'cameraError');
    }
  };

  return (
    <View style={styles.root}>
      {/* Remote video is always mounted, so frames that arrive early render as soon as they decode. */}
      <CallVideoView
        stream="remote"
        scaleMode="cover"
        style={StyleSheet.absoluteFill}
      />

      {remoteMessage ? (
        <View style={[StyleSheet.absoluteFill, styles.placeholder]}>
          <View style={styles.avatar}>
            <Text style={styles.avatarText}>{initials(peer)}</Text>
          </View>
          <Text style={styles.placeholderName}>{peer}</Text>
          <Text style={styles.placeholderText}>{remoteMessage}</Text>
        </View>
      ) : null}

      <View
        style={[styles.topBar, { paddingTop: insets.top + space.sm }]}
        pointerEvents="box-none"
      >
        <View style={styles.topText}>
          <Text style={styles.peer} numberOfLines={1}>
            {peer}
          </Text>
          <View style={styles.statusRow}>
            <PulseDot
              color={toneColors[status.tone].fg}
              active={status.pulse}
            />
            <Text
              style={[styles.status, { color: toneColors[status.tone].fg }]}
            >
              {status.label}
            </Text>
          </View>
          {remote.micMuted && call.phase !== 'outgoing' ? (
            <View style={styles.chip}>
              <Text style={styles.chipText}>{peer} is muted</Text>
            </View>
          ) : null}
        </View>

        <View style={styles.preview}>
          {showLocalVideo ? (
            <CallVideoView
              stream="local"
              mirror={local.frontCamera}
              overlay
              scaleMode="cover"
              style={styles.previewVideo}
            />
          ) : (
            <View style={[styles.previewVideo, styles.previewOff]}>
              <Text style={styles.previewOffText}>
                {!local.cameraPermission
                  ? 'No camera access'
                  : local.pausedForBackground
                  ? 'Paused'
                  : 'Camera off'}
              </Text>
            </View>
          )}
        </View>
      </View>

      {local.audioInterrupted ? (
        <View style={[styles.banner, { top: insets.top + 150 }]}>
          <Text style={styles.bannerText}>
            Your audio is paused by another app or a phone call.
          </Text>
        </View>
      ) : null}

      <View
        style={[styles.controls, { paddingBottom: insets.bottom + space.lg }]}
      >
        <Control
          icon="mic"
          off={local.micMuted || !local.hasAudioTrack}
          label={
            !local.microphonePermission
              ? 'Allow mic'
              : local.micMuted
              ? 'Unmute'
              : 'Mute'
          }
          onPress={toggleMic}
        />
        <Control
          icon="camera"
          off={!local.cameraEnabled || !local.hasVideoTrack}
          label={
            !local.cameraPermission
              ? 'Allow camera'
              : local.cameraEnabled
              ? 'Camera off'
              : 'Camera on'
          }
          onPress={toggleCamera}
        />
        <Control
          icon="flip"
          label="Flip"
          onPress={flip}
          disabled={!local.canSwitchCamera || !local.cameraActive}
        />
        <Control
          icon={local.speakerOn ? 'speaker' : 'earpiece'}
          label={
            local.speakerOn
              ? 'Speaker'
              : local.headsetConnected
              ? 'Headset'
              : 'Earpiece'
          }
          active={local.speakerOn}
          onPress={() => VideoCall.setSpeakerphoneOn(!local.speakerOn)}
        />
        <Control
          icon="end"
          label={call.phase === 'outgoing' ? 'Cancel' : 'End'}
          danger
          onPress={() => VideoCall.endCall()}
        />
      </View>
    </View>
  );
}

function Control({
  icon,
  label,
  onPress,
  off = false,
  active = false,
  danger = false,
  disabled = false,
}: {
  icon: IconName;
  label: string;
  onPress: () => void;
  off?: boolean;
  active?: boolean;
  danger?: boolean;
  disabled?: boolean;
}) {
  const bg = danger
    ? colors.danger
    : off
    ? colors.white
    : active
    ? colors.accent
    : 'rgba(255,255,255,0.16)';
  const fg = danger ? colors.white : off ? colors.black : colors.white;
  return (
    <Pressable
      onPress={onPress}
      disabled={disabled}
      accessibilityRole="button"
      accessibilityLabel={label}
      accessibilityState={{ disabled, selected: off || active }}
      style={({ pressed }) => [
        styles.control,
        (pressed || disabled) && styles.dim,
      ]}
    >
      <View style={[styles.controlCircle, { backgroundColor: bg }]}>
        <Icon name={icon} color={fg} off={off} />
      </View>
      <Text style={styles.controlLabel} numberOfLines={1}>
        {label}
      </Text>
    </Pressable>
  );
}

function useClock(running: boolean) {
  const [now, setNow] = useState(Date.now());
  useEffect(() => {
    if (!running) {
      return;
    }
    setNow(Date.now());
    const id = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(id);
  }, [running]);
  return now;
}

function statusFor(
  state: CallSnapshot,
  now: number,
): { label: string; tone: Tone; pulse: boolean } {
  const call = state.call;
  switch (call?.phase) {
    case 'outgoing':
      return { label: 'Ringing…', tone: 'info', pulse: true };
    case 'connecting':
      return { label: 'Connecting…', tone: 'info', pulse: true };
    case 'connected':
      return {
        label: `Connected · ${formatDuration(now - call.connectedAt)}`,
        tone: 'success',
        pulse: false,
      };
    case 'reconnecting':
      return { label: 'Reconnecting…', tone: 'warning', pulse: true };
    default:
      return { label: '', tone: 'neutral', pulse: false };
  }
}

/** Text shown over the remote video area, or null when live remote video should be visible. */
function remotePlaceholder(state: CallSnapshot): string | null {
  const call = state.call;
  const { remote } = state;
  if (!call) {
    return null;
  }
  if (call.phase === 'outgoing') {
    return 'Calling…';
  }
  if (call.phase === 'connecting') {
    return 'Setting up the connection…';
  }
  if (remote.videoPaused) {
    return 'Video paused. The other app is in the background.';
  }
  if (!remote.cameraEnabled) {
    return 'Camera is off';
  }
  if (!remote.receivingVideo) {
    return call.phase === 'reconnecting'
      ? 'Reconnecting…'
      : 'Waiting for video…';
  }
  return null;
}

const PREVIEW_W = 108;
const PREVIEW_H = 160;

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: colors.black },
  placeholder: {
    backgroundColor: colors.bg,
    alignItems: 'center',
    justifyContent: 'center',
    gap: space.md,
    padding: space.xl,
  },
  avatar: {
    width: 120,
    height: 120,
    borderRadius: 60,
    backgroundColor: colors.surfaceRaised,
    alignItems: 'center',
    justifyContent: 'center',
  },
  avatarText: { fontSize: 40, fontWeight: '800', color: colors.text },
  placeholderName: { ...type.title, color: colors.text },
  placeholderText: {
    ...type.body,
    color: colors.textMuted,
    textAlign: 'center',
  },
  topBar: {
    position: 'absolute',
    left: 0,
    right: 0,
    top: 0,
    flexDirection: 'row',
    alignItems: 'flex-start',
    paddingHorizontal: space.lg,
    gap: space.md,
  },
  topText: { flex: 1, gap: 6, paddingTop: space.xs },
  peer: {
    fontSize: 22,
    fontWeight: '800',
    color: colors.white,
    textShadowColor: 'rgba(0,0,0,0.6)',
    textShadowRadius: 6,
  },
  statusRow: { flexDirection: 'row', alignItems: 'center', gap: space.sm },
  status: { fontSize: 14, fontWeight: '700' },
  chip: {
    alignSelf: 'flex-start',
    backgroundColor: colors.scrim,
    borderRadius: radius.pill,
    paddingHorizontal: space.md,
    paddingVertical: 4,
  },
  chipText: { color: colors.white, fontSize: 12, fontWeight: '600' },
  preview: {
    width: PREVIEW_W + 4,
    height: PREVIEW_H + 4,
    borderRadius: radius.md,
    padding: 2,
    backgroundColor: 'rgba(255,255,255,0.25)',
  },
  previewVideo: {
    width: PREVIEW_W,
    height: PREVIEW_H,
    borderRadius: radius.md - 2,
    overflow: 'hidden',
  },
  previewOff: {
    backgroundColor: colors.surfaceRaised,
    alignItems: 'center',
    justifyContent: 'center',
    padding: space.sm,
  },
  previewOffText: {
    color: colors.textMuted,
    fontSize: 12,
    fontWeight: '600',
    textAlign: 'center',
  },
  banner: {
    position: 'absolute',
    left: space.lg,
    right: space.lg,
    backgroundColor: colors.warningSoft,
    borderColor: colors.warning,
    borderWidth: 1,
    borderRadius: radius.md,
    padding: space.md,
  },
  bannerText: { color: colors.warning, fontWeight: '600', fontSize: 14 },
  controls: {
    position: 'absolute',
    left: 0,
    right: 0,
    bottom: 0,
    flexDirection: 'row',
    justifyContent: 'space-evenly',
    paddingTop: space.lg,
    paddingHorizontal: space.sm,
    backgroundColor: colors.scrim,
  },
  control: { alignItems: 'center', gap: 6, width: 68 },
  controlCircle: {
    width: 56,
    height: 56,
    borderRadius: 28,
    alignItems: 'center',
    justifyContent: 'center',
  },
  controlLabel: { color: colors.white, fontSize: 12, fontWeight: '600' },
  dim: { opacity: 0.45 },
});
