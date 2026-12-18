import React, { useCallback, useEffect, useRef, useState } from 'react';
import { Animated, Pressable, StyleSheet, Text } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { useNotices } from '../native/VideoCall';
import type { Notice } from '../native/types';
import { colors, radius, space, toneColors, type Tone } from '../theme';
import { formatDuration } from '../utils/format';

/** Kinds that already have their own screen and don't need a banner. */
const SILENT = new Set(['incomingCall']);

function toneFor(notice: Notice): Tone {
  switch (notice.kind) {
    case 'error':
    case 'cameraError':
    case 'audioError':
    case 'joinError':
    case 'joinRejected':
      return 'danger';
    case 'audioInterrupted':
    case 'clientDisconnected':
    case 'hostClosed':
    case 'permission':
      return 'warning';
    case 'clientConnected':
    case 'clientReconnected':
    case 'reconnected':
    case 'mediaReconnected':
    case 'audioResumed':
      return 'success';
    case 'callEnded':
      return notice.reason === 'connectionLost' ||
        notice.reason === 'connectionFailed' ||
        notice.reason === 'negotiationFailed'
        ? 'danger'
        : 'neutral';
    default:
      return 'info';
  }
}

function textFor(notice: Notice): string {
  if (
    notice.kind === 'callEnded' &&
    notice.durationMs &&
    notice.durationMs > 0
  ) {
    return `${notice.message} · ${formatDuration(notice.durationMs)}`;
  }
  return notice.message;
}

/** App-wide toast that shows native notices (call ended, reconnected, errors) for a few seconds. */
export function NoticeBanner() {
  const insets = useSafeAreaInsets();
  const [notice, setNotice] = useState<Notice | null>(null);
  const progress = useRef(new Animated.Value(0)).current;
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null);

  const hide = useCallback(() => {
    Animated.timing(progress, {
      toValue: 0,
      duration: 180,
      useNativeDriver: true,
    }).start(({ finished }) => {
      if (finished) {
        setNotice(null);
      }
    });
  }, [progress]);

  useNotices(
    useCallback(
      (next: Notice) => {
        if (SILENT.has(next.kind)) {
          return;
        }
        setNotice(next);
        Animated.timing(progress, {
          toValue: 1,
          duration: 200,
          useNativeDriver: true,
        }).start();
        if (timer.current) {
          clearTimeout(timer.current);
        }
        timer.current = setTimeout(
          hide,
          next.kind === 'callEnded' ? 5000 : 4000,
        );
      },
      [hide, progress],
    ),
  );

  useEffect(
    () => () => {
      if (timer.current) {
        clearTimeout(timer.current);
      }
    },
    [],
  );

  if (!notice) {
    return null;
  }
  const tone = toneColors[toneFor(notice)];
  return (
    <Animated.View
      pointerEvents="box-none"
      style={[
        styles.wrap,
        {
          top: insets.top + space.sm,
          opacity: progress,
          transform: [
            {
              translateY: progress.interpolate({
                inputRange: [0, 1],
                outputRange: [-16, 0],
              }),
            },
          ],
        },
      ]}
    >
      <Pressable
        onPress={hide}
        accessibilityRole="alert"
        accessibilityLabel={textFor(notice)}
        style={[styles.banner, { borderColor: tone.fg }]}
      >
        <Text style={[styles.dot, { color: tone.fg }]}>●</Text>
        <Text style={styles.text}>{textFor(notice)}</Text>
      </Pressable>
    </Animated.View>
  );
}

const styles = StyleSheet.create({
  wrap: {
    position: 'absolute',
    left: space.lg,
    right: space.lg,
    zIndex: 100,
    elevation: 100,
  },
  banner: {
    flexDirection: 'row',
    alignItems: 'flex-start',
    gap: space.sm,
    backgroundColor: colors.surfaceRaised,
    borderRadius: radius.md,
    borderWidth: 1,
    paddingVertical: space.md,
    paddingHorizontal: space.lg,
  },
  dot: { fontSize: 10, marginTop: 4 },
  text: {
    flex: 1,
    color: colors.text,
    fontSize: 14,
    lineHeight: 20,
    fontWeight: '600',
  },
});
