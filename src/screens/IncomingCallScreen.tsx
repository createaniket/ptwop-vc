import React, { useEffect, useRef, useState } from 'react';
import {
  Alert,
  Animated,
  BackHandler,
  Easing,
  StyleSheet,
  Text,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { Button } from '../components/ui';
import { ensureCallPermissions } from '../hooks/usePermissions';
import { errorMessage, useCallState, VideoCall } from '../native/VideoCall';
import { colors, space, type } from '../theme';
import { initials } from '../utils/format';

export function IncomingCallScreen() {
  const state = useCallState();
  const insets = useSafeAreaInsets();
  const [accepting, setAccepting] = useState(false);
  const ring = useRef(new Animated.Value(0)).current;
  const caller = state.call?.peerName ?? 'Guest';

  useEffect(() => {
    const loop = Animated.loop(
      Animated.timing(ring, {
        toValue: 1,
        duration: 1600,
        easing: Easing.out(Easing.ease),
        useNativeDriver: true,
      }),
    );
    loop.start();
    return () => loop.stop();
  }, [ring]);

  // Back must not silently decline or dismiss an incoming call.
  useEffect(() => {
    const sub = BackHandler.addEventListener('hardwareBackPress', () => true);
    return () => sub.remove();
  }, []);

  const accept = async () => {
    if (!(await ensureCallPermissions())) {
      return;
    }
    setAccepting(true);
    try {
      await VideoCall.acceptCall();
    } catch (e) {
      Alert.alert('Could not answer', errorMessage(e));
    } finally {
      setAccepting(false);
    }
  };

  return (
    <View
      style={[
        styles.root,
        {
          paddingTop: insets.top + space.xxl,
          paddingBottom: insets.bottom + space.xl,
        },
      ]}
    >
      <View style={styles.top}>
        <Text style={styles.kicker}>Incoming video call</Text>
        <View style={styles.avatarWrap}>
          <Animated.View
            style={[
              styles.ring,
              {
                opacity: ring.interpolate({
                  inputRange: [0, 1],
                  outputRange: [0.5, 0],
                }),
                transform: [
                  {
                    scale: ring.interpolate({
                      inputRange: [0, 1],
                      outputRange: [1, 1.7],
                    }),
                  },
                ],
              },
            ]}
          />
          <View style={styles.avatar}>
            <Text style={styles.avatarText}>{initials(caller)}</Text>
          </View>
        </View>
        <Text style={styles.caller} accessibilityRole="header">
          {caller}
        </Text>
        <Text style={styles.sub}>
          is calling over your local network
          {state.host.roomId ? ` · room ${state.host.roomId}` : ''}
        </Text>
      </View>

      <View style={styles.buttons}>
        <Button
          label="Decline"
          variant="danger"
          onPress={() => VideoCall.rejectCall()}
          style={styles.flex}
          disabled={accepting}
        />
        <Button
          label="Accept"
          variant="success"
          onPress={accept}
          loading={accepting}
          style={styles.flex}
        />
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  root: {
    flex: 1,
    backgroundColor: colors.bg,
    paddingHorizontal: space.xl,
    justifyContent: 'space-between',
  },
  flex: { flex: 1 },
  top: { alignItems: 'center', gap: space.md, marginTop: space.xxl },
  kicker: { ...type.label, color: colors.success },
  avatarWrap: {
    width: 168,
    height: 168,
    alignItems: 'center',
    justifyContent: 'center',
    marginVertical: space.xl,
  },
  ring: {
    position: 'absolute',
    width: 132,
    height: 132,
    borderRadius: 66,
    backgroundColor: colors.success,
  },
  avatar: {
    width: 132,
    height: 132,
    borderRadius: 66,
    backgroundColor: colors.surfaceRaised,
    borderWidth: 2,
    borderColor: colors.success,
    alignItems: 'center',
    justifyContent: 'center',
  },
  avatarText: { fontSize: 44, fontWeight: '800', color: colors.text },
  caller: {
    fontSize: 30,
    fontWeight: '800',
    color: colors.text,
    textAlign: 'center',
  },
  sub: { ...type.body, color: colors.textMuted, textAlign: 'center' },
  buttons: { flexDirection: 'row', gap: space.md },
});
