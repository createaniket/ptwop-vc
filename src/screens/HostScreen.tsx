import React, { useCallback, useEffect, useRef, useState } from 'react';
import {
  ActivityIndicator,
  Alert,
  BackHandler,
  StyleSheet,
  Text,
} from 'react-native';
import {
  Button,
  Card,
  CopyRow,
  Divider,
  Header,
  Screen,
  SectionLabel,
  StatusPill,
} from '../components/ui';
import {
  errorMessage,
  showNotice,
  useCallState,
  VideoCall,
} from '../native/VideoCall';
import { colors, space, type } from '../theme';

export function HostScreen({ onExit }: { onExit: () => void }) {
  const state = useCallState();
  const [startError, setStartError] = useState<string | null>(null);
  const [stopping, setStopping] = useState(false);
  const started = useRef(false);

  const start = useCallback(async () => {
    setStartError(null);
    try {
      await VideoCall.startLocalServer();
    } catch (e) {
      setStartError(errorMessage(e));
    }
  }, []);

  // Start once on mount. If the native engine is already hosting (e.g. after a JS reload) keep it.
  useEffect(() => {
    if (started.current) {
      return;
    }
    started.current = true;
    if (state.role === 'none') {
      start();
    }
  }, [state.role, start]);

  const stop = useCallback(async () => {
    setStopping(true);
    try {
      await VideoCall.stopLocalServer();
    } finally {
      setStopping(false);
      onExit();
    }
  }, [onExit]);

  const confirmStop = useCallback(() => {
    if (state.role !== 'host') {
      onExit();
      return;
    }
    Alert.alert(
      'Stop hosting?',
      'The other phone will be disconnected and the room closed.',
      [
        { text: 'Keep hosting', style: 'cancel' },
        { text: 'Stop', style: 'destructive', onPress: stop },
      ],
    );
  }, [onExit, state.role, stop]);

  useEffect(() => {
    const sub = BackHandler.addEventListener('hardwareBackPress', () => {
      confirmStop();
      return true;
    });
    return () => sub.remove();
  }, [confirmStop]);

  const { host, peer, network } = state;
  const address = host.ip && host.port ? `${host.ip}:${host.port}` : null;
  const otherAddresses = network.addresses.slice(1);

  const copy = (label: string, value: string) => {
    VideoCall.copyToClipboard(label, value);
    showNotice(`${label} copied`, 'info');
  };

  let pill: React.ReactNode;
  if (startError) {
    pill = <StatusPill label="Server not running" tone="danger" />;
  } else if (!host.running) {
    pill = <StatusPill label="Starting server…" tone="neutral" pulse />;
  } else if (peer.connected) {
    pill = (
      <StatusPill label={`${peer.name ?? 'Guest'} connected`} tone="success" />
    );
  } else {
    pill = <StatusPill label="Waiting for the other phone" tone="info" pulse />;
  }

  return (
    <Screen
      footer={
        <Button
          label={state.role === 'host' ? 'Stop hosting' : 'Back'}
          variant="ghost"
          onPress={confirmStop}
          loading={stopping}
        />
      }
    >
      <Header title="Host a call" onBack={confirmStop} backLabel="Home" />
      {pill}

      {startError ? (
        <Card>
          <Text style={styles.error}>{startError}</Text>
          <Button label="Try again" onPress={start} />
        </Card>
      ) : !host.running || !host.roomId ? (
        <Card style={styles.center}>
          <ActivityIndicator color={colors.accent} />
          <Text style={styles.muted}>
            Opening a local server on this phone…
          </Text>
        </Card>
      ) : (
        <>
          <Card>
            <SectionLabel>Share these with the other phone</SectionLabel>
            <CopyRow
              label="Room ID"
              value={host.roomId}
              large
              onCopy={() => copy('Room ID', host.roomId ?? '')}
            />
            <Divider />
            {address ? (
              <CopyRow
                label="Host address"
                value={address}
                onCopy={() => copy('Host address', address)}
              />
            ) : null}
            {otherAddresses.length > 0 ? (
              <Text style={styles.small}>
                Also reachable at{' '}
                {otherAddresses.map(a => `${a.ip}:${host.port}`).join(', ')}.
                Use the address on the same network as the other phone.
              </Text>
            ) : null}
          </Card>

          <Card>
            <SectionLabel>The other phone</SectionLabel>
            {peer.connected ? (
              <>
                <Text style={styles.peerName}>{peer.name}</Text>
                <Text style={styles.muted}>
                  Connected and ready. Their call will appear here as an
                  incoming call.
                </Text>
              </>
            ) : (
              <>
                <Text style={styles.muted}>
                  Nobody has joined yet. On the other phone, tap Join a call.
                  This phone appears in its list automatically, or it can enter
                  the address and room ID above.
                </Text>
              </>
            )}
          </Card>
        </>
      )}
    </Screen>
  );
}

const styles = StyleSheet.create({
  center: { alignItems: 'center', paddingVertical: space.xl },
  muted: { ...type.body, color: colors.textMuted },
  small: { ...type.small, color: colors.textFaint },
  error: { ...type.body, color: colors.danger },
  peerName: { ...type.title, color: colors.text },
});
