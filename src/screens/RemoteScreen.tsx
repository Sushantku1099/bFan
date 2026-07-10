import React, { useState } from 'react';
import {
  ActivityIndicator,
  Alert,
  Modal,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  View,
} from 'react-native';
import { useBroadLinkContext } from '../state/BroadLinkContext';
import { BUTTONS, ButtonName } from '../broadlink/buttons';

function label(name: string): string {
  const b = BUTTONS.find((x) => x.name === name);
  return b ? (b.sub ? `${b.label} ${b.sub}` : b.label) : name;
}

export default function RemoteScreen() {
  const {
    state,
    sendButton,
    learnButton,
    goSettings,
    createRemoteProfile,
    selectRemoteProfile,
  } = useBroadLinkContext();
  const [learning, setLearning] = useState<{ name: ButtonName; captured: boolean } | null>(null);
  const [learnError, setLearnError] = useState<string | null>(null);

  const startLearn = (name: ButtonName) => {
    if (state.isSendingCommand || state.busy) return;
    setLearnError(null);
    setLearning({ name, captured: false });
    learnButton(name)
      .then(() => setLearning((l) => (l ? { ...l, captured: true } : l)))
      .catch((e: any) => setLearnError(e?.message || 'Learn failed'));
  };

  const testAndClose = async () => {
    if (!learning) return;
    const name = learning.name;
    setLearning(null);
    await sendButton(name).catch(() => {});
  };

  const closeOverlay = () => {
    setLearning(null);
    setLearnError(null);
  };

  const onTap = (name: ButtonName) => {
    if (state.isSendingCommand || state.busy) return;
    const cmd = state.commands[name];
    if (cmd) {
      sendButton(name).catch(() => {});
    } else {
      Alert.alert('Learn required', `${label(name)} is not learned yet. Learn now?`, [
        { text: 'Cancel', style: 'cancel' },
        { text: 'Learn', onPress: () => startLearn(name) },
      ]);
    }
  };

  const addRemote = () => {
    Alert.alert('Add remote', 'Create a new saved BedFan remote profile?', [
      { text: 'Cancel', style: 'cancel' },
      {
        text: 'Create',
        onPress: () => createRemoteProfile().catch(() => {}),
      },
    ]);
  };

  const learnedCount = Object.keys(state.commands).length;
  const verifiedCount = Object.values(state.commands).filter((c) => c.verified).length;
  const sending = state.isSendingCommand || state.busy;

  return (
    <View style={styles.container}>
      <View style={styles.header}>
        <View style={{ flex: 1 }}>
          <Text style={styles.appName}>bFan</Text>
          <Text style={styles.title}>{state.currentRemote?.name || 'BedFan Remote'}</Text>
          <Text style={styles.subtitle}>
            {state.device ? state.device.name || state.device.mac : 'No device'} · {state.rfSettings.frequencyMHz} MHz · x{state.rfSettings.repeatCount}
          </Text>
        </View>
        <Pressable style={styles.settingsBtn} onPress={goSettings}>
          <Text style={styles.settingsText}>Settings</Text>
        </Pressable>
      </View>

      <View style={styles.profileCard}>
        <Text style={styles.sectionTitle}>Saved remotes</Text>
        <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={styles.remoteChips}>
          {(state.remotes.length ? state.remotes : state.currentRemote ? [state.currentRemote] : []).map((r) => {
            const active = r.id === state.currentRemote?.id;
            return (
              <Pressable
                key={r.id}
                disabled={active || sending}
                onPress={() => selectRemoteProfile(r.id).catch(() => {})}
                style={[styles.remoteChip, active && styles.remoteChipActive]}
              >
                <Text style={[styles.remoteChipText, active && styles.remoteChipTextActive]}>{r.name}</Text>
              </Pressable>
            );
          })}
          <Pressable disabled={sending} onPress={addRemote} style={styles.remoteChipAdd}>
            <Text style={styles.remoteChipAddText}>+ Add</Text>
          </Pressable>
        </ScrollView>
        <Text style={styles.profileMeta}>{learnedCount}/6 learned · {verifiedCount} verified</Text>
      </View>

      <View style={styles.powerWrap}>
        {renderRemoteButton(BUTTONS[0], state.commands[BUTTONS[0].name], onTap, sending, state.activeButtonName)}
      </View>

      <View style={styles.pad}>
        {BUTTONS.slice(1).map((b) => renderRemoteButton(b, state.commands[b.name], onTap, sending, state.activeButtonName))}
      </View>

      {sending && (
        <View style={styles.sendingPill}>
          <ActivityIndicator color="#4fd1c5" />
          <Text style={styles.sendingText}>Sending {state.activeButtonName ? label(state.activeButtonName) : 'command'}…</Text>
        </View>
      )}
      {state.lastSend?.message ? <Text style={styles.lastSend}>{state.lastSend.message}</Text> : null}
      {state.error && <Text style={styles.err}>Error: {state.error}</Text>}

      <Modal visible={!!learning} transparent animationType="slide">
        <View style={styles.overlay}>
          <View style={styles.sheet}>
            {learning && (
              <>
                <Text style={styles.sheetTitle}>Learn {label(learning.name)}</Text>
                {!learning.captured && !learnError && (
                  <>
                    <ActivityIndicator style={{ marginVertical: 12 }} color="#4fd1c5" />
                    <Text style={styles.sheetMsg}>
                      Press and HOLD {label(learning.name)} on the BedFan remote near the RM4 Pro.
                    </Text>
                    <Text style={styles.sheetHint}>Keep holding until capture completes.</Text>
                  </>
                )}
                {learnError && (
                  <>
                    <Text style={styles.err}>{learnError}</Text>
                    <View style={styles.row}>
                      <Btn title="Retry" onPress={() => startLearn(learning.name)} />
                      <Btn title="Cancel" onPress={closeOverlay} />
                    </View>
                  </>
                )}
                {learning.captured && (
                  <>
                    <Text style={styles.sheetMsg}>Command captured successfully.</Text>
                    <Text style={styles.sheetHint}>Test it once. If you tap YES, future taps will send directly with no popup.</Text>
                    <View style={styles.row}>
                      <Btn title="Test command" onPress={testAndClose} />
                      <Btn title="Later" onPress={closeOverlay} />
                    </View>
                  </>
                )}
              </>
            )}
          </View>
        </View>
      </Modal>
    </View>
  );
}

function renderRemoteButton(
  b: { name: ButtonName; label: string; sub?: string; big?: boolean },
  cmd: any,
  onTap: (name: ButtonName) => void,
  disabled: boolean,
  activeButtonName: string | null
) {
  const isPower = b.name === 'POWER';
  const isActive = activeButtonName === b.name;
  return (
    <Pressable
      key={b.name}
      disabled={disabled}
      onPress={() => onTap(b.name)}
      style={[
        styles.btn,
        isPower && styles.btnPower,
        !cmd && styles.btnMissing,
        cmd && !cmd.verified && styles.btnUnverified,
        disabled && styles.btnDisabled,
        isActive && styles.btnActive,
      ]}
    >
      <Text style={[styles.btnLabel, isPower && styles.btnPowerLabel]}>{isActive ? 'Sending…' : b.label}</Text>
      {b.sub ? <Text style={[styles.btnSub, isPower && styles.btnPowerLabel]}>{b.sub}</Text> : null}
      {!cmd ? (
        <Text style={styles.learnReq}>Learn</Text>
      ) : cmd.verified ? (
        <Text style={styles.ok}>Verified</Text>
      ) : (
        <Text style={styles.warn}>Test once</Text>
      )}
    </Pressable>
  );
}

function Btn({ title, onPress, disabled, danger }: { title: string; onPress: () => void; disabled?: boolean; danger?: boolean }) {
  return (
    <Pressable disabled={disabled} onPress={onPress} style={[styles.btnBase, disabled && styles.btnDisabled, danger && styles.btnDanger]}>
      <Text style={styles.btnBaseText}>{title}</Text>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  container: { flex: 1, backgroundColor: '#0b1020', padding: 18, paddingTop: 48 },
  header: { flexDirection: 'row', alignItems: 'center', marginBottom: 14 },
  appName: { color: '#4fd1c5', fontSize: 13, fontWeight: '800', letterSpacing: 1.5, textTransform: 'uppercase' },
  title: { color: '#fff', fontSize: 28, fontWeight: '800', marginTop: 2 },
  subtitle: { color: '#94a3b8', fontSize: 12, marginTop: 4 },
  settingsBtn: { backgroundColor: '#172033', borderRadius: 999, paddingVertical: 10, paddingHorizontal: 14, borderWidth: 1, borderColor: '#243247' },
  settingsText: { color: '#e2e8f0', fontSize: 14, fontWeight: '700' },
  profileCard: { backgroundColor: '#111827', borderRadius: 18, padding: 14, borderWidth: 1, borderColor: '#1f2a44', marginBottom: 14 },
  sectionTitle: { color: '#cbd5e1', fontSize: 13, fontWeight: '800', marginBottom: 10 },
  remoteChips: { alignItems: 'center', paddingRight: 8 },
  remoteChip: { paddingVertical: 8, paddingHorizontal: 14, borderRadius: 999, borderWidth: 1, borderColor: '#334155', marginRight: 8, backgroundColor: '#0f172a' },
  remoteChipActive: { backgroundColor: '#0f766e', borderColor: '#14b8a6' },
  remoteChipText: { color: '#cbd5e1', fontWeight: '700' },
  remoteChipTextActive: { color: '#fff' },
  remoteChipAdd: { paddingVertical: 8, paddingHorizontal: 14, borderRadius: 999, backgroundColor: '#2563eb' },
  remoteChipAddText: { color: '#fff', fontWeight: '800' },
  profileMeta: { color: '#64748b', fontSize: 12, marginTop: 10 },
  powerWrap: { marginTop: 2, marginBottom: 12 },
  pad: { flexDirection: 'row', flexWrap: 'wrap', justifyContent: 'space-between' },
  btn: { width: '48%', minHeight: 108, backgroundColor: '#111827', borderRadius: 20, marginBottom: 12, padding: 14, justifyContent: 'center', alignItems: 'center', borderWidth: 1, borderColor: '#243247' },
  btnPower: { width: '100%', minHeight: 130, backgroundColor: '#2563eb', borderColor: '#60a5fa' },
  btnMissing: { borderColor: '#92400e', backgroundColor: '#1c1710' },
  btnUnverified: { borderColor: '#eab308' },
  btnDisabled: { opacity: 0.55 },
  btnActive: { borderColor: '#4fd1c5' },
  btnLabel: { color: '#fff', fontSize: 20, fontWeight: '800', textAlign: 'center' },
  btnPowerLabel: { fontSize: 32 },
  btnSub: { color: '#e2e8f0', fontSize: 28, fontWeight: '900', textAlign: 'center', marginTop: 2 },
  learnReq: { color: '#f59e0b', fontSize: 12, marginTop: 8, fontWeight: '800' },
  ok: { color: '#34d399', fontSize: 12, marginTop: 8, fontWeight: '800' },
  warn: { color: '#fbbf24', fontSize: 12, marginTop: 8, fontWeight: '800' },
  err: { color: '#f87171', fontSize: 12, marginVertical: 4 },
  sendingPill: { flexDirection: 'row', alignItems: 'center', justifyContent: 'center', backgroundColor: '#111827', borderRadius: 999, paddingVertical: 10, marginTop: 4, borderWidth: 1, borderColor: '#243247' },
  sendingText: { color: '#cbd5e1', marginLeft: 8, fontWeight: '700' },
  lastSend: { color: '#94a3b8', fontSize: 12, textAlign: 'center', marginTop: 8 },
  overlay: { flex: 1, backgroundColor: 'rgba(0,0,0,0.72)', justifyContent: 'center', alignItems: 'center' },
  sheet: { width: '88%', backgroundColor: '#111827', borderRadius: 20, padding: 22, alignItems: 'center', borderWidth: 1, borderColor: '#243247' },
  sheetTitle: { color: '#fff', fontSize: 20, fontWeight: '800', marginBottom: 8 },
  sheetMsg: { color: '#cbd5e1', fontSize: 15, lineHeight: 22, textAlign: 'center', marginBottom: 8 },
  sheetHint: { color: '#94a3b8', fontSize: 12, textAlign: 'center', marginBottom: 8 },
  row: { flexDirection: 'row', flexWrap: 'wrap', justifyContent: 'center', marginTop: 8 },
  btnBase: { backgroundColor: '#2563eb', borderRadius: 12, paddingVertical: 12, paddingHorizontal: 16, margin: 6 },
  btnDanger: { backgroundColor: '#b91c1c' },
  btnBaseText: { color: '#fff', fontSize: 14, fontWeight: '700' },
});
