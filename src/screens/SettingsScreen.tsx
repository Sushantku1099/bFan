import React, { useState } from 'react';
import {
  ActivityIndicator,
  Alert,
  Modal,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';
import { useBroadLinkContext } from '../state/BroadLinkContext';
import { BUTTONS, ButtonName, DEFAULT_FREQUENCY_MHZ } from '../broadlink/buttons';

function label(name: string): string {
  const b = BUTTONS.find((x) => x.name === name);
  return b ? (b.sub ? `${b.label} ${b.sub}` : b.label) : name;
}

export default function SettingsScreen() {
  const {
    state,
    goRemote,
    reconfigure,
    learnButton,
    setVerified,
    saveSettings,
    updateDeviceIp,
    clearLearned,
    relearnAll,
    resetAll,
    createRemoteProfile,
    selectRemoteProfile,
    deleteRemoteProfile,
  } = useBroadLinkContext();

  const [ip, setIp] = useState(state.device?.ip || '');
  const [repeat, setRepeat] = useState(String(state.rfSettings.repeatCount));
  const [saving, setSaving] = useState(false);
  const [learning, setLearning] = useState<{ name: ButtonName; captured: boolean } | null>(null);
  const [learnError, setLearnError] = useState<string | null>(null);

  const doRelearn = (name: ButtonName) => {
    setLearnError(null);
    setLearning({ name, captured: false });
    learnButton(name)
      .then(() => setLearning((l) => (l ? { ...l, captured: true } : l)))
      .catch((e: any) => setLearnError(e?.message || 'Learn failed'));
  };

  const finishLearn = (verified: boolean) => {
    if (learning) setVerified(learning.name, verified).catch(() => {});
    setLearning(null);
  };

  const onSaveIp = async () => {
    if (!ip.trim()) return;
    setSaving(true);
    await updateDeviceIp(ip.trim()).catch(() => {});
    setSaving(false);
  };

  const onSaveRepeat = async () => {
    const n = parseInt(repeat.replace(/[^0-9]/g, ''), 10) || 3;
    setSaving(true);
    await saveSettings(DEFAULT_FREQUENCY_MHZ, n).catch(() => {});
    setSaving(false);
  };

  const onReset = () => {
    Alert.alert('Reset setup?', 'This erases the paired device, all saved remotes and all learned commands.', [
      { text: 'Cancel', style: 'cancel' },
      { text: 'Reset', style: 'destructive', onPress: () => resetAll() },
    ]);
  };

  const onRelearnAll = () => {
    Alert.alert('Re-learn current remote?', 'This clears commands only for the selected remote profile.', [
      { text: 'Cancel', style: 'cancel' },
      { text: 'Continue', onPress: () => { relearnAll(); goRemote(); } },
    ]);
  };

  const onClearCurrent = () => {
    Alert.alert('Clear learned commands?', 'This clears commands for the selected remote only.', [
      { text: 'Cancel', style: 'cancel' },
      { text: 'Clear', style: 'destructive', onPress: clearLearned },
    ]);
  };

  const onCreateRemote = () => {
    Alert.alert('Create remote', 'Create another saved BedFan remote profile?', [
      { text: 'Cancel', style: 'cancel' },
      { text: 'Create', onPress: () => createRemoteProfile().catch(() => {}) },
    ]);
  };

  const onDeleteRemote = (remoteId: string, remoteName: string) => {
    Alert.alert('Delete remote?', `Delete “${remoteName}” and its learned buttons?`, [
      { text: 'Cancel', style: 'cancel' },
      { text: 'Delete', style: 'destructive', onPress: () => deleteRemoteProfile(remoteId).catch(() => {}) },
    ]);
  };

  const device = state.device;
  const learnedCount = Object.keys(state.commands).length;
  const verifiedCount = Object.values(state.commands).filter((c) => c.verified).length;

  return (
    <View style={styles.container}>
      <View style={styles.header}>
        <Pressable style={styles.backBtn} onPress={goRemote}>
          <Text style={styles.backText}>‹ Remote</Text>
        </Pressable>
        <Text style={styles.title}>Settings</Text>
      </View>

      <ScrollView style={styles.body} contentContainerStyle={styles.bodyInner}>
        <Text style={styles.section}>Remote Profiles</Text>
        <View style={styles.card}>
          {state.remotes.map((r) => {
            const active = r.id === state.currentRemote?.id;
            return (
              <View key={r.id} style={[styles.remoteRow, active && styles.remoteRowActive]}>
                <View style={{ flex: 1 }}>
                  <Text style={styles.rowName}>{r.name}</Text>
                  <Text style={styles.rowStatus}>{active ? 'Current remote' : 'Saved remote'}</Text>
                </View>
                {!active && <Btn title="Use" onPress={() => selectRemoteProfile(r.id).catch(() => {})} />}
                <Btn title="Delete" danger disabled={state.remotes.length <= 1} onPress={() => onDeleteRemote(r.id, r.name)} />
              </View>
            );
          })}
          <Btn title="Add another remote" onPress={onCreateRemote} />
          <Text style={styles.hint}>Each remote profile stores its own Power, Speed, Timer and ESC codes.</Text>
        </View>

        <Text style={styles.section}>Current Remote</Text>
        <View style={styles.card}>
          <Info label="Name" value={state.currentRemote?.name || '-'} />
          <Info label="Learned" value={`${learnedCount}/6`} />
          <Info label="Verified" value={`${verifiedCount}/6`} />
        </View>

        <Text style={styles.section}>BroadLink Device</Text>
        <View style={styles.card}>
          <Info label="Name" value={device?.name || '-'} />
          <Info label="MAC" value={device?.mac || '-'} />
          <Info label="IP" value={device?.ip || '-'} />
          <Info label="Type" value={device ? `0x${(device.deviceType || 0).toString(16).toUpperCase()}` : '-'} />
          <Info label="Control ID" value={device ? String(device.controlId) : '-'} />
        </View>

        <Text style={styles.section}>Manual Device IP</Text>
        <TextInput style={styles.input} placeholder="192.168.1.42" placeholderTextColor="#64748b" autoCapitalize="none" keyboardType="numeric" value={ip} onChangeText={setIp} />
        <Btn title={saving ? 'Saving…' : 'Update IP'} disabled={saving || !ip.trim()} onPress={onSaveIp} />

        <Text style={styles.section}>Repeat Count</Text>
        <TextInput style={styles.input} placeholder="3" placeholderTextColor="#64748b" keyboardType="numeric" value={repeat} onChangeText={setRepeat} />
        <Btn title={saving ? 'Saving…' : 'Save repeat count'} disabled={saving} onPress={onSaveRepeat} />
        <Text style={styles.hint}>Frequency is fixed at {state.rfSettings.frequencyMHz} MHz. Commands use a 150 ms gap.</Text>

        <Text style={styles.section}>Re-learn Current Remote Buttons</Text>
        {BUTTONS.map((b) => {
          const cmd = state.commands[b.name];
          return (
            <View key={b.name} style={styles.rowCard}>
              <View style={{ flex: 1 }}>
                <Text style={styles.rowName}>{label(b.name)}</Text>
                <Text style={[styles.rowStatus, cmd?.verified ? styles.ok : styles.warn]}>
                  {cmd ? (cmd.verified ? 'verified' : 'unverified') : 'not learned'}
                </Text>
              </View>
              <Btn title="Re-learn" onPress={() => doRelearn(b.name)} />
            </View>
          );
        })}

        <View style={{ height: 16 }} />
        <Btn title="Re-learn current remote" onPress={onRelearnAll} />
        <Btn title="Clear current remote commands" onPress={onClearCurrent} />
        <Btn title="Reconfigure BroadLink" onPress={reconfigure} />
        <Btn title="Reset all setup" danger onPress={onReset} />
      </ScrollView>

      <Modal visible={!!learning} transparent animationType="slide">
        <View style={styles.overlay}>
          <View style={styles.sheet}>
            {learning && (
              <>
                <Text style={styles.sheetTitle}>Re-learn {label(learning.name)}</Text>
                {!learning.captured && !learnError && (
                  <>
                    <ActivityIndicator style={{ marginVertical: 12 }} color="#4fd1c5" />
                    <Text style={styles.sheetMsg}>Press and HOLD {label(learning.name)} on the BedFan remote near the RM4 Pro…</Text>
                  </>
                )}
                {learnError && (
                  <>
                    <Text style={styles.err}>{learnError}</Text>
                    <View style={styles.row}>
                      <Btn title="Retry" onPress={() => doRelearn(learning.name)} />
                      <Btn title="Cancel" onPress={() => setLearning(null)} />
                    </View>
                  </>
                )}
                {learning.captured && (
                  <>
                    <Text style={styles.sheetMsg}>Captured. Did the fan respond when tested?</Text>
                    <View style={styles.row}>
                      <Btn title="Yes" onPress={() => finishLearn(true)} />
                      <Btn title="No" onPress={() => finishLearn(false)} />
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

function Info({ label, value }: { label: string; value: string }) {
  return (
    <View style={styles.infoRow}>
      <Text style={styles.infoLabel}>{label}</Text>
      <Text style={styles.infoValue}>{value}</Text>
    </View>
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
  container: { flex: 1, backgroundColor: '#0b1020', padding: 16, paddingTop: 48 },
  header: { flexDirection: 'row', alignItems: 'center', marginBottom: 12 },
  backBtn: { marginRight: 12 },
  backText: { color: '#4fd1c5', fontSize: 16, fontWeight: '700' },
  title: { color: '#fff', fontSize: 24, fontWeight: '800' },
  body: { flex: 1 },
  bodyInner: { paddingBottom: 28 },
  section: { color: '#94a3b8', fontSize: 12, marginTop: 18, marginBottom: 8, textTransform: 'uppercase', fontWeight: '800', letterSpacing: 0.8 },
  card: { backgroundColor: '#111827', borderRadius: 16, padding: 12, borderWidth: 1, borderColor: '#1f2a44' },
  infoRow: { flexDirection: 'row', justifyContent: 'space-between', paddingVertical: 5 },
  infoLabel: { color: '#64748b', fontSize: 13 },
  infoValue: { color: '#e2e8f0', fontSize: 13, fontFamily: 'monospace' },
  input: { backgroundColor: '#0f172a', color: '#fff', borderRadius: 12, paddingHorizontal: 12, paddingVertical: 12, marginBottom: 8, fontSize: 14, borderWidth: 1, borderColor: '#243247' },
  hint: { color: '#64748b', fontSize: 12, lineHeight: 17, marginTop: 8, marginBottom: 4 },
  remoteRow: { flexDirection: 'row', alignItems: 'center', borderRadius: 12, padding: 10, marginBottom: 8, backgroundColor: '#0f172a', borderWidth: 1, borderColor: '#1f2a44' },
  remoteRowActive: { borderColor: '#14b8a6', backgroundColor: '#0f2629' },
  rowCard: { flexDirection: 'row', alignItems: 'center', backgroundColor: '#111827', borderRadius: 12, padding: 12, marginBottom: 8, borderWidth: 1, borderColor: '#1f2a44' },
  rowName: { color: '#fff', fontSize: 15, fontWeight: '700' },
  rowStatus: { color: '#94a3b8', fontSize: 12, marginTop: 2, fontWeight: '700' },
  ok: { color: '#34d399' },
  warn: { color: '#fbbf24' },
  err: { color: '#f87171', fontSize: 12, marginVertical: 4 },
  overlay: { flex: 1, backgroundColor: 'rgba(0,0,0,0.7)', justifyContent: 'center', alignItems: 'center' },
  sheet: { width: '88%', backgroundColor: '#111827', borderRadius: 18, padding: 20, alignItems: 'center', borderWidth: 1, borderColor: '#243247' },
  sheetTitle: { color: '#fff', fontSize: 20, fontWeight: '800', marginBottom: 8 },
  sheetMsg: { color: '#cbd5e1', fontSize: 14, lineHeight: 20, textAlign: 'center', marginBottom: 8 },
  row: { flexDirection: 'row', flexWrap: 'wrap', justifyContent: 'center', marginTop: 8 },
  btnBase: { backgroundColor: '#2563eb', borderRadius: 12, paddingVertical: 10, paddingHorizontal: 14, margin: 5 },
  btnDisabled: { backgroundColor: '#334155', opacity: 0.7 },
  btnDanger: { backgroundColor: '#b91c1c' },
  btnBaseText: { color: '#fff', fontSize: 13, fontWeight: '800' },
});
