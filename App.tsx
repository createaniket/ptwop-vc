/**
 * LocalVideoCall: Android peer-to-peer video calls over the local network.
 *
 * Screen selection is derived from native state, so the right screen shows after a JS reload and
 * an incoming call can take over from anywhere:
 *   incoming call   -> IncomingCallScreen
 *   any other call  -> CallScreen
 *   hosting         -> HostScreen
 *   joined/joining  -> JoinScreen
 *   otherwise       -> HomeScreen (or the screen the user just picked)
 */
import React, { useState } from 'react';
import { StatusBar, StyleSheet, View } from 'react-native';
import { SafeAreaProvider } from 'react-native-safe-area-context';
import { NoticeBanner } from './src/components/NoticeBanner';
import { useCallState } from './src/native/VideoCall';
import { CallScreen } from './src/screens/CallScreen';
import { HomeScreen } from './src/screens/HomeScreen';
import { HostScreen } from './src/screens/HostScreen';
import { IncomingCallScreen } from './src/screens/IncomingCallScreen';
import { JoinScreen } from './src/screens/JoinScreen';
import { colors } from './src/theme';

type Intent = 'home' | 'host' | 'join';

export default function App() {
  return (
    <SafeAreaProvider>
      <StatusBar barStyle="light-content" />
      <View style={styles.root}>
        <Router />
        <NoticeBanner />
      </View>
    </SafeAreaProvider>
  );
}

function Router() {
  const state = useCallState();
  const [intent, setIntent] = useState<Intent>('home');
  const goHome = () => setIntent('home');
  const phase = state.call?.phase;

  if (phase === 'incoming') {
    return <IncomingCallScreen />;
  }
  if (phase) {
    return <CallScreen />;
  }
  if (state.role === 'host' || (state.role === 'none' && intent === 'host')) {
    return <HostScreen onExit={goHome} />;
  }
  if (state.role === 'client' || intent === 'join') {
    return <JoinScreen onExit={goHome} />;
  }
  return (
    <HomeScreen
      onHost={() => setIntent('host')}
      onJoin={() => setIntent('join')}
    />
  );
}

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: colors.bg },
});
