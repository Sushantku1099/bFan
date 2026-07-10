/**
 * bFan BedFan RF remote — React Native only drives UI + state.
 * All BroadLink SDK work happens in the native Kotlin module.
 *
 * On launch we load the persisted profile (loadProfile). If a device is already
 * paired, we open the Remote screen directly (no re-provision / re-pair /
 * re-learn). Only when there is no paired device do we show the Setup flow.
 */
import { StatusBar, StyleSheet, View } from 'react-native';
import { useEffect, useState } from 'react';
import { BroadLinkProvider, useBroadLinkContext } from './src/state/BroadLinkContext';
import SetupFlow from './src/screens/SetupFlow';
import RemoteScreen from './src/screens/RemoteScreen';
import SettingsScreen from './src/screens/SettingsScreen';

function AppRoot() {
  const { state, loadProfile } = useBroadLinkContext();
  const [ready, setReady] = useState(false);

  useEffect(() => {
    let mounted = true;
    loadProfile()
      .catch(() => {})
      .finally(() => {
        if (mounted) setReady(true);
      });
    return () => {
      mounted = false;
    };
  }, [loadProfile]);

  if (!ready) {
    return (
      <View style={styles.root}>
        <StatusBar barStyle="light-content" />
      </View>
    );
  }

  return (
    <View style={styles.root}>
      <StatusBar barStyle="light-content" />
      {state.screen === 'remote' ? (
        <RemoteScreen />
      ) : state.screen === 'settings' ? (
        <SettingsScreen />
      ) : (
        <SetupFlow />
      )}
    </View>
  );
}

export default function App() {
  return (
    <BroadLinkProvider>
      <AppRoot />
    </BroadLinkProvider>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1, backgroundColor: '#0f1115' },
});
