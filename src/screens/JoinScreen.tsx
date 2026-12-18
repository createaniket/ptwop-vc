import React, { useCallback, useEffect, useState } from 'react';
import {
  ActivityIndicator,
  Alert,
  BackHandler,
  Pressable,
  StyleSheet,
  Text,
  View,
} from 'react-native';
import {
  Button,
  Card,
  Field,
  Header,
  Screen,
  SectionLabel,
  StatusPill,
} from '../components/ui';
import { ensureCallPermissions } from '../hooks/usePermissions';
import { errorMessage, useCallState, VideoCall } from '../native/VideoCall';
import type { DiscoveredHost } from '../native/types';
import { colors, radius, space, type } from '../theme';
import {
  DEFAULT_PORT,
  isValidIPv4,
  isValidRoomId,
  normalizeRoomId,
  parsePort,
} from '../utils/format';

export function JoinScreen({ onExit }: { onExit: () => void }) {
  const state = useCallState();
  const { client, peer, discovery } = state;
  const [ip, setIp] = useState(client.ip ?? '');
  const [roomId, setRoomId] = useState(client.roomId ?? '');
  const [port, setPort] = useState(String(client.port || DEFAULT_PORT));
  const [showPort, setShowPort] = useState(false);
  const [errors, setErrors] = useState<{
    ip?: string;
    room?: string;
    port?: string;
    form?: string;
  }>({});
  const [busy, setBusy] = useState(false);
  const [calling, setCalling] = useState(false);

  const isClient = state.role === 'client';
  const link = client.link;

  // Browse for hosts while the picker is visible; the engine also browses on its own while reconnecting.
  useEffect(() => {
    if (isClient) {
      return;
    }
    VideoCall.startDiscovery();
    return () => VideoCall.stopDiscovery();
  }, [isClient]);

  const connect = useCallback(
    async (targetIp: string, targetPort: number, targetRoom: string) => {
      setErrors({});
      setBusy(true);
      try {
        await VideoCall.connectToHost(targetIp, targetPort, targetRoom);
      } catch (e) {
        setErrors({ form: errorMessage(e) });
      } finally {
        setBusy(false);
      }
    },
    [],
  );

  const submit = () => {
    const room = normalizeRoomId(roomId);
    const p = parsePort(port);
    const next: typeof errors = {};
    if (!isValidIPv4(ip)) {
      next.ip = 'Enter the IPv4 address shown on the host, e.g. 192.168.1.20';
    }
    if (!isValidRoomId(room)) {
      next.room = 'The room ID is 4–12 letters or digits';
    }
    if (p === null) {
      next.port = 'Port must be a number from 1 to 65535';
    }
    setErrors(next);
    if (Object.keys(next).length === 0 && p !== null) {
      setRoomId(room);
      connect(ip.trim(), p, room);
    }
  };

  const pickHost = (h: DiscoveredHost) => {
    setIp(h.ip);
    setPort(String(h.port));
    setRoomId(h.roomId);
    connect(h.ip, h.port, h.roomId);
  };

  const call = async () => {
    if (!(await ensureCallPermissions())) {
      return;
    }
    setCalling(true);
    try {
      await VideoCall.startVideoCall();
    } catch (e) {
      Alert.alert('Could not start the call', errorMessage(e));
    } finally {
      setCalling(false);
    }
  };

  const disconnect = useCallback(() => {
    VideoCall.disconnect();
  }, []);

  const back = useCallback(() => {
    if (
      isClient &&
      (link === 'connected' || link === 'reconnecting' || link === 'connecting')
    ) {
      Alert.alert('Disconnect from the host?', undefined, [
        { text: 'Stay', style: 'cancel' },
        {
          text: 'Disconnect',
          style: 'destructive',
          onPress: () => {
            VideoCall.disconnect();
            onExit();
          },
        },
      ]);
      return;
    }
    if (isClient) {
      VideoCall.disconnect();
    }
    onExit();
  }, [isClient, link, onExit]);

  useEffect(() => {
    const sub = BackHandler.addEventListener('hardwareBackPress', () => {
      back();
      return true;
    });
    return () => sub.remove();
  }, [back]);

  const hostLabel = peer.name ?? 'the host';
  const target = client.ip ? `${client.ip}:${client.port}` : '';

  // ----- Connected / connecting / reconnecting / failed -----
  if (isClient && link !== 'idle') {
    const failed = link === 'failed' || link === 'disconnected';
    return (
      <Screen
        footer={
          failed ? (
            <>
              <Button
                label="Reconnect"
                onPress={() =>
                  client.ip &&
                  client.roomId &&
                  connect(client.ip, client.port, client.roomId)
                }
                loading={busy}
              />
              <Button
                label="Change host"
                variant="ghost"
                onPress={disconnect}
              />
            </>
          ) : link === 'connected' ? (
            <>
              <Button
                label={`Call ${hostLabel}`}
                variant="success"
                onPress={call}
                loading={calling}
              />
              <Button label="Disconnect" variant="ghost" onPress={disconnect} />
            </>
          ) : (
            <Button
              label={link === 'connecting' ? 'Cancel' : 'Disconnect'}
              variant="ghost"
              onPress={disconnect}
            />
          )
        }
      >
        <Header title="Join a call" onBack={back} backLabel="Home" />
        {link === 'connected' ? (
          <StatusPill label={`Connected to ${hostLabel}`} tone="success" />
        ) : link === 'connecting' ? (
          <StatusPill label="Connecting…" tone="info" pulse />
        ) : link === 'reconnecting' ? (
          <StatusPill
            label={`Reconnecting… attempt ${client.attempt} of ${client.maxAttempts}`}
            tone="warning"
            pulse
          />
        ) : (
          <StatusPill
            label={link === 'disconnected' ? 'Disconnected' : 'Not connected'}
            tone="danger"
          />
        )}

        <Card>
          <SectionLabel>Host</SectionLabel>
          <Text style={styles.hostName}>{peer.name ?? target}</Text>
          <View style={styles.metaRow}>
            <Meta label="Room" value={client.roomId ?? '—'} />
            <Meta label="Address" value={target} />
          </View>
          {link === 'connecting' ? (
            <View style={styles.inline}>
              <ActivityIndicator color={colors.accent} />
              <Text style={styles.muted}>
                Reaching the host and joining the room…
              </Text>
            </View>
          ) : null}
          {link === 'reconnecting' ? (
            <Text style={styles.muted}>
              The connection to the host dropped. Retrying automatically; an
              ongoing call keeps its media if the network allows.
            </Text>
          ) : null}
          {failed && client.error ? (
            <Text style={styles.error}>{client.error}</Text>
          ) : null}
          {link === 'connected' ? (
            <Text style={styles.muted}>
              Ready. Tap “Call {hostLabel}” to ring the host. It can accept or
              decline.
            </Text>
          ) : null}
        </Card>
      </Screen>
    );
  }

  // ----- Not connected: pick a host or enter it manually -----
  return (
    <Screen footer={<Button label="Connect" onPress={submit} loading={busy} />}>
      <Header title="Join a call" onBack={back} backLabel="Home" />

      <Card>
        <View style={styles.rowBetween}>
          <SectionLabel>Hosts on this network</SectionLabel>
          {discovery.active ? (
            <ActivityIndicator size="small" color={colors.textMuted} />
          ) : null}
        </View>
        {discovery.hosts.length === 0 ? (
          <Text style={styles.muted}>
            {discovery.error
              ? `Automatic discovery isn't available (${discovery.error}). Enter the host's details below.`
              : discovery.active
              ? 'Searching… Make sure the other phone is on Host a call. Some networks block discovery; you can always enter the address below.'
              : 'Discovery is off. Enter the host details below.'}
          </Text>
        ) : (
          discovery.hosts.map(h => (
            <Pressable
              key={h.serviceName}
              onPress={() => pickHost(h)}
              disabled={busy}
              accessibilityRole="button"
              accessibilityLabel={`Connect to ${h.name}, room ${h.roomId}`}
              style={({ pressed }) => [
                styles.hostRow,
                pressed && styles.pressed,
              ]}
            >
              <View style={styles.flex}>
                <Text style={styles.hostRowName} numberOfLines={1}>
                  {h.name}
                </Text>
                <Text style={styles.hostRowMeta}>
                  Room {h.roomId} · {h.ip}:{h.port}
                </Text>
              </View>
              <Text style={styles.connectText}>Connect</Text>
            </Pressable>
          ))
        )}
      </Card>

      <Card>
        <SectionLabel>Or enter the details shown on the host</SectionLabel>
        <Field
          label="Host IP address"
          value={ip}
          onChangeText={setIp}
          placeholder="192.168.1.20"
          keyboardType="decimal-pad"
          autoCorrect={false}
          autoCapitalize="none"
          error={errors.ip}
          returnKeyType="next"
        />
        <Field
          label="Room ID"
          value={roomId}
          onChangeText={v => setRoomId(normalizeRoomId(v))}
          placeholder="K7P2QX"
          autoCapitalize="characters"
          autoCorrect={false}
          maxLength={12}
          error={errors.room}
          style={styles.roomInput}
          onSubmitEditing={submit}
          returnKeyType="go"
        />
        {showPort ? (
          <Field
            label="Port"
            value={port}
            onChangeText={setPort}
            keyboardType="number-pad"
            error={errors.port}
            hint={`The host shows it after the colon. Default ${DEFAULT_PORT}.`}
          />
        ) : (
          <Pressable
            onPress={() => setShowPort(true)}
            accessibilityRole="button"
            hitSlop={8}
          >
            <Text style={styles.link}>
              Port {port || DEFAULT_PORT} · change
            </Text>
          </Pressable>
        )}
        {errors.form ? <Text style={styles.error}>{errors.form}</Text> : null}
      </Card>
    </Screen>
  );
}

function Meta({ label, value }: { label: string; value: string }) {
  return (
    <View style={styles.meta}>
      <Text style={styles.metaLabel}>{label}</Text>
      <Text style={styles.metaValue}>{value}</Text>
    </View>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  rowBetween: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
  },
  inline: { flexDirection: 'row', alignItems: 'center', gap: space.md },
  muted: { ...type.body, color: colors.textMuted },
  error: { ...type.body, color: colors.danger },
  link: { ...type.small, color: colors.accent, fontWeight: '600' },
  hostName: { ...type.title, color: colors.text },
  metaRow: { flexDirection: 'row', gap: space.xl },
  meta: { gap: 2 },
  metaLabel: { ...type.small, color: colors.textFaint },
  metaValue: {
    fontSize: 16,
    fontWeight: '700',
    color: colors.text,
    ...type.mono,
  },
  hostRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space.md,
    padding: space.md,
    borderRadius: radius.md,
    backgroundColor: colors.surfaceRaised,
  },
  hostRowName: { fontSize: 16, fontWeight: '700', color: colors.text },
  hostRowMeta: { ...type.small, color: colors.textMuted, ...type.mono },
  connectText: { color: colors.accent, fontWeight: '700' },
  pressed: { opacity: 0.75 },
  roomInput: { letterSpacing: 4, fontWeight: '700', ...type.mono },
});
