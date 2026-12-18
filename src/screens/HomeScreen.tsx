import React from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import {
  Button,
  Card,
  Header,
  Screen,
  SectionLabel,
  StatusPill,
} from '../components/ui';
import { usePermissions } from '../hooks/usePermissions';
import { useCallState } from '../native/VideoCall';
import { colors, radius, space, type } from '../theme';

export function HomeScreen({
  onHost,
  onJoin,
}: {
  onHost: () => void;
  onJoin: () => void;
}) {
  const state = useCallState();
  const { status, request } = usePermissions();
  const addresses = state.network.addresses;
  const onNetwork = addresses.length > 0;
  const permissionsOk =
    status?.camera === 'granted' && status?.microphone === 'granted';
  const blocked =
    status?.camera === 'blocked' || status?.microphone === 'blocked';

  return (
    <Screen>
      <Header
        title="LocalVideoCall"
        subtitle="Private video calls between two phones on the same Wi-Fi or hotspot. No internet, no accounts, no servers."
      />

      <Card>
        <SectionLabel>This phone</SectionLabel>
        <View style={styles.rowBetween}>
          <Text style={styles.deviceName} numberOfLines={1}>
            {state.deviceName}
          </Text>
          <StatusPill
            label={onNetwork ? 'On a local network' : 'No local network'}
            tone={onNetwork ? 'success' : 'warning'}
          />
        </View>
        {onNetwork ? (
          addresses.map(a => (
            <Text key={a.ip} style={styles.ip}>
              {a.ip} <Text style={styles.iface}>({a.iface})</Text>
            </Text>
          ))
        ) : (
          <Text style={styles.muted}>
            Join a Wi-Fi network, or turn on this phone's hotspot and connect
            the other phone to it.
          </Text>
        )}
      </Card>

      <View style={styles.actions}>
        <ActionCard
          title="Host a call"
          body="Wait for the other phone. You get a room ID to share and answer the incoming call."
          accent={colors.accent}
          onPress={onHost}
        />
        <ActionCard
          title="Join a call"
          body="Find the host on this network or type its address, then call it."
          accent={colors.success}
          onPress={onJoin}
        />
      </View>

      <Card>
        <View style={styles.rowBetween}>
          <SectionLabel>Camera and microphone</SectionLabel>
          {status ? (
            <StatusPill
              label={permissionsOk ? 'Allowed' : 'Not allowed'}
              tone={permissionsOk ? 'success' : 'warning'}
            />
          ) : null}
        </View>
        <Text style={styles.muted}>
          {permissionsOk
            ? 'Both are allowed. You can start a call right away.'
            : 'Needed for video calls. You can also allow them when the call starts.'}
        </Text>
        {status && !permissionsOk ? (
          <Button
            label={blocked ? 'Open Settings' : 'Allow access'}
            variant="secondary"
            onPress={request}
          />
        ) : null}
      </Card>

      <Card>
        <SectionLabel>How it works</SectionLabel>
        <Step
          n={1}
          text="Put both phones on the same Wi-Fi, or connect one phone to the other's hotspot."
        />
        <Step
          n={2}
          text="On one phone tap Host a call. It shows a room ID and address."
        />
        <Step
          n={3}
          text="On the other phone tap Join a call, pick the host (or type its details) and call."
        />
      </Card>
    </Screen>
  );
}

function ActionCard({
  title,
  body,
  accent,
  onPress,
}: {
  title: string;
  body: string;
  accent: string;
  onPress: () => void;
}) {
  return (
    <Pressable
      onPress={onPress}
      accessibilityRole="button"
      accessibilityLabel={title}
      accessibilityHint={body}
      style={({ pressed }) => [
        styles.action,
        { borderColor: accent },
        pressed && styles.pressed,
      ]}
    >
      <View style={[styles.actionBar, { backgroundColor: accent }]} />
      <View style={styles.actionText}>
        <Text style={styles.actionTitle}>{title}</Text>
        <Text style={styles.actionBody}>{body}</Text>
      </View>
      <Text style={[styles.chevron, { color: accent }]}>›</Text>
    </Pressable>
  );
}

function Step({ n, text }: { n: number; text: string }) {
  return (
    <View style={styles.step}>
      <View style={styles.stepNum}>
        <Text style={styles.stepNumText}>{n}</Text>
      </View>
      <Text style={styles.stepText}>{text}</Text>
    </View>
  );
}

const styles = StyleSheet.create({
  rowBetween: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    gap: space.md,
  },
  deviceName: { ...type.title, color: colors.text, flexShrink: 1 },
  ip: { fontSize: 17, fontWeight: '700', color: colors.text, ...type.mono },
  iface: { fontSize: 13, fontWeight: '400', color: colors.textFaint },
  muted: { ...type.body, color: colors.textMuted },
  actions: { gap: space.md },
  action: {
    flexDirection: 'row',
    alignItems: 'center',
    backgroundColor: colors.surface,
    borderRadius: radius.lg,
    borderWidth: 1,
    overflow: 'hidden',
    minHeight: 96,
  },
  actionBar: { width: 5, alignSelf: 'stretch' },
  actionText: { flex: 1, padding: space.lg, gap: 4 },
  actionTitle: { fontSize: 20, fontWeight: '800', color: colors.text },
  actionBody: { ...type.small, color: colors.textMuted },
  chevron: { fontSize: 34, fontWeight: '300', paddingRight: space.lg },
  pressed: { opacity: 0.8 },
  step: { flexDirection: 'row', gap: space.md, alignItems: 'flex-start' },
  stepNum: {
    width: 24,
    height: 24,
    borderRadius: 12,
    backgroundColor: colors.accentSoft,
    alignItems: 'center',
    justifyContent: 'center',
    marginTop: 1,
  },
  stepNumText: { color: colors.accent, fontWeight: '800', fontSize: 13 },
  stepText: { ...type.body, color: colors.textMuted, flex: 1 },
});
