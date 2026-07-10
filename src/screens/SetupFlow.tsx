import React, { useState } from 'react';
import {
  ActivityIndicator,
  Alert,
  FlatList,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  View,
} from 'react-native';
import { useBroadLinkContext } from '../state/BroadLinkContext';
import { DiscoveredDevice, SecurityType } from '../broadlink/BroadLinkNative';

const STEPS: { key: string; label: string }[] = [
  { key: 'init', label: '1. Init SDK' },
  { key: 'provision', label: '2. Wi-Fi Provision' },
  { key: 'discover', label: '3. Discover' },
  { key: 'pair', label: '4. Pair' },
  { key: 'learn', label: '5. Learn Power' },
  { key: 'replay', label: '6. Replay Power' },
];

const SECURITY_OPTIONS: SecurityType[] = ['WPA2', 'WPA/WPA2', 'WPA', 'WEP', 'None'];

export default function SetupFlow() {
  const {
    state,
    init,
    refreshWifi,
    openWifi,
    checkAp,
    setRoomSsid,
    setRoomPassword,
    setSecurityType,
    setDeviceIp,
    setManualConfirm,
    provision,
    continueToDiscovery,
    skipProvisioning,
    discoverAtIp,
    discover,
    stopDiscover,
    pair,
    setRfForceFreq,
    setRfRepeat,
    rfStartSweep,
    rfCheckFrequency,
    rfEnterFind,
    rfReadPacket,
    rfForceLearn,
    replay,
    // ---- BedFan persistent remote profile ----
    learnButton,
    sendButton,
    completeSetup,
    goRemote,
  } = useBroadLinkContext();
  const [selectedDid, setSelectedDid] = useState<string | null>(null);
  const powerCmd = state.commands['POWER'];

  const stepIndex = STEPS.findIndex((s) => s.key === state.step);
  const reached = (key: string) => stepIndex >= STEPS.findIndex((s) => s.key === key);

  // Swallow rejections from the async hook actions (errors are already surfaced
  // in the UI via state.error / provisionMessage).
  const tap = (fn: () => Promise<any>) => () => {
    fn().catch(() => {});
  };

  const renderDevice = ({ item }: { item: DiscoveredDevice }) => {
    const selected = item.did === selectedDid;
    return (
      <Pressable
        onPress={() => setSelectedDid(item.did)}
        style={[styles.device, selected && styles.deviceSelected]}
      >
        <Text style={styles.deviceName}>{item.name || 'BroadLink Device'}</Text>
        <Text style={styles.deviceMeta}>
          {item.mac}  type 0x{(item.deviceType || 0).toString(16).toUpperCase()}  {item.ip}:{item.port}
        </Text>
      </Pressable>
    );
  };

  const wifi = state.wifiInfo;
  const showProvisioning = state.step === 'provision';
  const showMainFlow = reached('discover');

  return (
    <View style={styles.container}>
      <Text style={styles.title}>bFan MVP — Power Proof</Text>
      <Text style={styles.subtitle}>Provision → Discover → Pair → Learn Power → Replay</Text>

      <View style={styles.steps}>
        {STEPS.map((s, i) => (
          <Text key={s.key} style={[styles.step, i === stepIndex && styles.stepActive]}>
            {s.label}
          </Text>
        ))}
      </View>

      <ScrollView style={styles.actions} contentContainerStyle={styles.actionsInner}>
        <Row label="SDK">
          <Btn title="Initialize SDK" disabled={state.initialized || state.busy} onPress={tap(init)} />
        </Row>

        {/* ---------------- Wi-Fi Provisioning (before discovery) ---------------- */}
        {showProvisioning && (
          <View style={styles.provision}>
            <Text style={styles.section}>Wi-Fi Setup / Provision BroadLink</Text>
            <Text style={styles.instruction}>
              Put your BroadLink RM4 Pro into setup mode. Connect your phone to the BroadLink
              temporary Wi-Fi/hotspot. Then return to bFan and tap Send Wi-Fi to BroadLink.
            </Text>

            <TextInput
              style={styles.input}
              placeholder="Room Wi-Fi SSID"
              placeholderTextColor="#64748b"
              autoCapitalize="none"
              value={state.roomSsid}
              onChangeText={setRoomSsid}
            />
            {state.roomSsid.length > 0 && (
              <Text style={styles.targetSsid}>Target SSID: &quot;{state.roomSsid}&quot;</Text>
            )}
            <Text style={styles.caseWarn}>
              Wi-Fi SSID is case-sensitive. Verify spelling &amp; capitalisation match your router exactly.
            </Text>
            <TextInput
              style={styles.input}
              placeholder="Room Wi-Fi Password"
              placeholderTextColor="#64748b"
              secureTextEntry
              autoCapitalize="none"
              value={state.roomPassword}
              onChangeText={setRoomPassword}
            />

            <Text style={styles.rowLabel}>Security type</Text>
            <View style={styles.segmented}>
              {SECURITY_OPTIONS.map((opt) => (
                <Pressable
                  key={opt}
                  onPress={() => setSecurityType(opt)}
                  style={[styles.segBtn, state.securityType === opt && styles.segBtnActive]}
                >
                  <Text style={[styles.segText, state.securityType === opt && styles.segTextActive]}>
                    {opt}
                  </Text>
                </Pressable>
              ))}
            </View>

            <View style={styles.rowActions}>
              <Btn title="Open Wi-Fi Settings" onPress={tap(openWifi)} />
              <Btn title="Refresh Wi-Fi" onPress={tap(refreshWifi)} />
            </View>

            {wifi && (
              <View style={styles.wifiBox}>
                <Text style={styles.wifiLine}>SSID: {wifi.ssid || '<unknown>'}</Text>
                <Text style={styles.wifiLine}>BSSID: {wifi.bssid || '-'}</Text>
                <Text style={styles.wifiLine}>IP: {wifi.ip || '-'}   Gateway: {wifi.gateway || '-'}</Text>
                <Text style={styles.wifiLine}>
                  On BroadLink AP: {wifi.isBroadLinkAp ? 'YES' : 'no'}   2.4GHz only:{' '}
                  {wifi.is5GHz ? 'NO (5GHz!)' : 'yes'}
                </Text>
              </View>
            )}

            <Row label="AP">
              <Btn
                title="I am connected to BroadLink setup Wi-Fi"
                disabled={state.busy}
                onPress={tap(checkAp)}
              />
            </Row>
            {state.wifiInfo?.isBroadLinkAp === true && (
              <Text style={[styles.ok, styles.okGreen]}>Connected to BroadLink setup Wi-Fi</Text>
            )}
            {state.connectedToAp === false && (
              <Text style={[styles.ok, styles.okAmber]}>
                BroadLink setup Wi-Fi not detected. Connect your phone to it, then tap the button again.
              </Text>
            )}
            {wifi && !wifi.canReadSsid && (
              <Text style={[styles.ok, styles.okAmber]}>
                Grant Location / Nearby Wi-Fi permission and enable Location services to read the SSID.
              </Text>
            )}
            {wifi && wifi.is5GHz && (
              <Text style={[styles.ok, styles.okAmber]}>
                BroadLink RM devices usually require 2.4 GHz Wi-Fi. Please use a 2.4 GHz network.
              </Text>
            )}

            <Row label="Provision">
              <Btn
                title="Send Wi-Fi to BroadLink"
                disabled={
                  !state.roomSsid ||
                  state.wifiInfo?.isBroadLinkAp !== true ||
                  state.busy ||
                  // require a password for secured networks; 'None' (open) is allowed empty
                  (state.securityType !== 'None' && !state.roomPassword)
                }
                onPress={tap(provision)}
              />
            </Row>
            {state.provisionLeftAp === true && (
              <Text style={[styles.ok, styles.okAmber]}>
                Provisioning packet sent. Now wait 30–60 seconds, then reconnect phone to room Wi-Fi and press Continue to Discovery.
              </Text>
            )}
            {state.provisionError && (
              <Text style={[styles.ok, styles.okRed]}>{state.provisionError}</Text>
            )}

            <Row label="Confirm">
              <Btn
                title="I confirmed BroadLink is on room Wi-Fi"
                disabled={state.manualConfirm || state.busy}
                onPress={() => setManualConfirm(true)}
              />
            </Row>
            {state.manualConfirm && (
              <Text style={[styles.ok, styles.okGreen]}>
                Manual confirmation set — you may Continue to Discovery even though the AP-leave check failed.
              </Text>
            )}

            <Row label="Continue">
              <Btn
                title="Continue to Discovery"
                disabled={!(state.provisionLeftAp === true || state.manualConfirm) || state.busy}
                onPress={tap(continueToDiscovery)}
              />
              <Btn title="Skip (already on Wi-Fi)" disabled={state.busy} onPress={tap(skipProvisioning)} />
            </Row>

            <Text style={styles.section}>Manual discovery (if broadcast fails)</Text>
            <Text style={styles.instruction}>
              Find the BroadLink&apos;s IP on your router&apos;s DHCP lease page, enter it, and probe directly.
              Useful when AP isolation / VLAN blocks broadcast discovery after provisioning.
            </Text>
            <TextInput
              style={styles.input}
              placeholder="BroadLink IP (e.g. 192.168.1.42)"
              placeholderTextColor="#64748b"
              autoCapitalize="none"
              keyboardType="numeric"
              value={state.deviceIp}
              onChangeText={setDeviceIp}
            />
            <Row label="Discover">
              <Btn
                title="Discover at IP"
                disabled={!state.deviceIp || state.busy}
                onPress={tap(discoverAtIp)}
              />
            </Row>

            {state.provisionMessage && <Text style={[styles.ok, styles.okAmber]}>{state.provisionMessage}</Text>}
          </View>
        )}

        {/* ---------------- Main flow (discover / pair / learn / replay) ---------------- */}
        {showMainFlow && (
          <>
            <Row label="Discover">
              <Btn
                title="Start Discovery"
                disabled={!state.initialized || state.discovering || state.busy}
                onPress={tap(discover)}
              />
              <Btn title="Stop" disabled={!state.discovering || state.busy} onPress={tap(stopDiscover)} />
            </Row>

            {state.devices.length > 0 && (
              <View style={styles.devicesWrap}>
                <Text style={styles.section}>Devices ({state.devices.length})</Text>
                <FlatList
                  data={state.devices}
                  keyExtractor={(d) => d.did}
                  renderItem={renderDevice}
                  style={styles.deviceList}
                />
              </View>
            )}

            <Row label="Pair">
              <Btn
                title="Pair selected"
                disabled={!selectedDid || state.paired != null || state.busy}
                onPress={() => {
                  if (selectedDid) pair(selectedDid).catch(() => {});
                }}
              />
              {state.paired && (
                <Text style={[styles.ok, styles.okGreen]}>
                  Device paired successfully (id {state.paired.controlId})
                </Text>
              )}
            </Row>

            <Text style={styles.caseWarn}>
              IR path disabled: BedFan remote is RF (433.92 MHz). Learn Power below, then open the Remote.
            </Text>

            <Row label="Power Learn">
              <Btn
                title="Learn Power (RF 433.92)"
                disabled={!state.paired || !!state.commands['POWER'] || state.busy}
                onPress={() => {
                  learnButton('POWER').catch(() => {});
                }}
              />
            </Row>

            {powerCmd && (
              <View style={styles.learnedRow}>
                <Text style={[styles.ok, styles.okGreen]}>
                  Power learned successfully (RF, {powerCmd.frequencyMHz} MHz)
                </Text>
                <Row label="Test">
                  <Btn
                    title="Test Power"
                    disabled={state.busy}
                    onPress={() => {
                      sendButton('POWER').catch(() => {});
                    }}
                  />
                  <Btn title="Go to Remote ›" disabled={state.busy} onPress={completeSetup} />
                </Row>
                {!powerCmd.verified && (
                  <Text style={[styles.ok, styles.okAmber]}>
                    Not yet verified. Tap Test, then confirm the fan responded.
                  </Text>
                )}
              </View>
            )}

            <Text style={styles.rowLabel}>Force frequency (skip auto sweep)</Text>
            <View style={styles.segmented}>
              <Pressable
                onPress={() => setRfForceFreq(433.92)}
                style={[styles.segBtn, state.rfForceFreq === 433.92 && styles.segBtnActive]}
              >
                <Text style={[styles.segText, state.rfForceFreq === 433.92 && styles.segTextActive]}>433.92 MHz</Text>
              </Pressable>
              <Pressable
                onPress={() => setRfForceFreq(315.0)}
                style={[styles.segBtn, state.rfForceFreq === 315 && styles.segBtnActive]}
              >
                <Text style={[styles.segText, state.rfForceFreq === 315 && styles.segTextActive]}>315 MHz</Text>
              </Pressable>
            </View>
            <Row label="Force">
              <Btn
                title={`Force ${state.rfForceFreq} MHz RF Learn (Power)`}
                disabled={!state.paired || state.busy}
                onPress={() => {
                  learnButton('POWER', state.rfForceFreq).catch(() => {});
                }}
              />
            </Row>

            <Text style={styles.section}>Step-by-step RF (debug)</Text>
            <Row label="A / B">
              <Btn title="A. Start Sweep" disabled={!state.paired || state.busy} onPress={tap(rfStartSweep)} />
              <Btn title="B. Check Freq" disabled={!state.paired || state.busy} onPress={tap(rfCheckFrequency)} />
            </Row>
            {state.rfPhase === 'SWEEPING' && (
              <Text style={[styles.ok, styles.okAmber]}>
                Hold and HOLD Power for 10–15 seconds near RM4 Pro.
              </Text>
            )}
            {state.rfPhase === 'LOCKED' && (
              <Text style={[styles.ok, styles.okAmber, styles.bigMsg]}>
                Frequency locked at {state.rfFreq} MHz. Now press and HOLD Power again.
              </Text>
            )}
            <Row label="Capture">
              <Btn
                title={
                  state.rfFreq != null
                    ? `Enter Find & Capture @ ${state.rfFreq} MHz`
                    : `Enter Find & Capture @ ${state.rfForceFreq} MHz`
                }
                disabled={!state.paired || state.busy}
                onPress={() => rfForceLearn(state.rfFreq ?? state.rfForceFreq)}
              />
            </Row>
            {state.rfPhase === 'FORCED' && (
              <Text style={[styles.ok, styles.okAmber]}>
                Capturing… hold Power near RM4 Pro (auto-poll 10–20 s).
              </Text>
            )}
            <Row label="Debug">
              <Btn
                title="C. Enter Find"
                disabled={!state.paired || state.busy}
                onPress={() => rfEnterFind(state.rfFreq ?? state.rfForceFreq)}
              />
              <Btn title="E. Read Packet" disabled={!state.paired || state.busy} onPress={tap(rfReadPacket)} />
            </Row>

            {state.rfRaw.length > 0 && (
              <View style={styles.rfRawBox}>
                <Text style={styles.rowLabel}>RF raw responses</Text>
                {state.rfRaw.map((l, i) => (
                  <Text key={i} style={styles.rfRawLine}>
                    {l}
                  </Text>
                ))}
              </View>
            )}

            <View style={styles.learnedRow}>
              {state.rfCommand && (
                <Text style={[styles.ok, styles.okGreen]}>
                  Power learned successfully (RF, {state.rfCommand.frequency} MHz)
                </Text>
              )}
              {state.busy && state.step === 'learn' && (
                <Text style={styles.hint}>Press POWER on the original fan remote, then wait for capture…</Text>
              )}
            </View>

            <Text style={styles.rowLabel}>RF repeat count (send x times, 150 ms gap)</Text>
            <TextInput
              style={styles.input}
              placeholder="3"
              placeholderTextColor="#64748b"
              keyboardType="numeric"
              autoCapitalize="none"
              value={String(state.rfRepeat)}
              onChangeText={(t) => setRfRepeat(parseInt(t.replace(/[^0-9]/g, ''), 10) || 1)}
            />
            <Row label="Replay Power">
              <Btn title="Send IR (disabled)" disabled={true} onPress={() => {}} />
              <Btn title={`Send RF x${state.rfRepeat}`} disabled={!state.rfCommand || state.busy} onPress={() => { replay('RF').catch(() => {}); }} />
            </Row>
            {state.lastSend && (
              <Text style={[styles.ok, state.lastSend.ok ? styles.okGreen : styles.okRed]}>
                {state.lastSend.message}
              </Text>
            )}
          </>
        )}

        {state.busy && <ActivityIndicator style={{ marginVertical: 8 }} />}
        {state.error && <Text style={styles.err}>Error: {state.error}</Text>}

        <Text style={styles.section}>Log</Text>
        {state.log.map((l, i) => (
          <Text key={i} style={styles.logLine}>
            {l}
          </Text>
        ))}
      </ScrollView>
    </View>
  );
}

function Row({ label, children }: { label: string; children: React.ReactNode }) {
  return (
    <View style={styles.row}>
      <Text style={styles.rowLabel}>{label}</Text>
      <View style={styles.rowActions}>{children}</View>
    </View>
  );
}

function Btn({
  title,
  onPress,
  disabled,
}: {
  title: string;
  onPress: () => void;
  disabled?: boolean;
}) {
  return (
    <Pressable
      disabled={disabled}
      onPress={onPress}
      style={[styles.btn, disabled && styles.btnDisabled]}
    >
      <Text style={styles.btnText}>{title}</Text>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  container: { flex: 1, backgroundColor: '#0f1115', padding: 16, paddingTop: 48 },
  title: { color: '#fff', fontSize: 22, fontWeight: '700' },
  subtitle: { color: '#9aa4b2', fontSize: 13, marginTop: 4, marginBottom: 12 },
  steps: { flexDirection: 'row', flexWrap: 'wrap', marginBottom: 8 },
  step: { color: '#5b6573', fontSize: 12, marginRight: 10 },
  stepActive: { color: '#4fd1c5', fontWeight: '700' },
  actions: { flex: 1 },
  actionsInner: { paddingBottom: 24 },
  row: { marginVertical: 6, backgroundColor: '#171b22', borderRadius: 10, padding: 10 },
  rowLabel: { color: '#cbd5e1', fontSize: 13, marginBottom: 6, fontWeight: '600' },
  rowActions: { flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center' },
  btn: {
    backgroundColor: '#2563eb',
    borderRadius: 8,
    paddingVertical: 10,
    paddingHorizontal: 14,
    marginRight: 8,
    marginVertical: 4,
  },
  btnDisabled: { backgroundColor: '#334155', opacity: 0.7 },
  btnText: { color: '#fff', fontSize: 13, fontWeight: '600' },
  section: { color: '#9aa4b2', fontSize: 12, marginTop: 12, marginBottom: 4, textTransform: 'uppercase' },
  devicesWrap: { marginVertical: 6 },
  deviceList: { maxHeight: 150 },
  device: {
    backgroundColor: '#1f2733',
    borderRadius: 8,
    padding: 10,
    marginVertical: 4,
    borderWidth: 1,
    borderColor: 'transparent',
  },
  deviceSelected: { borderColor: '#4fd1c5' },
  deviceName: { color: '#fff', fontSize: 14, fontWeight: '600' },
  deviceMeta: { color: '#9aa4b2', fontSize: 11, marginTop: 2 },
  learnedRow: { flexDirection: 'row', flexWrap: 'wrap' },
  ok: { color: '#94a3b8', fontSize: 12, marginVertical: 2, marginRight: 12 },
  okGreen: { color: '#34d399' },
  okRed: { color: '#f87171' },
  okAmber: { color: '#fbbf24' },
  err: { color: '#f87171', fontSize: 12, marginVertical: 4 },
  hint: { color: '#fbbf24', fontSize: 13, marginTop: 6, fontWeight: '600' },
  logLine: { color: '#64748b', fontSize: 11, fontFamily: 'monospace', lineHeight: 16 },
  // provisioning
  provision: {
    marginVertical: 6,
    backgroundColor: '#11161d',
    borderRadius: 10,
    padding: 12,
    borderWidth: 1,
    borderColor: '#1e293b',
  },
  targetSsid: {
    color: '#e2e8f0',
    fontSize: 12,
    fontFamily: 'monospace',
    marginBottom: 4,
  },
  caseWarn: {
    color: '#fbbf24',
    fontSize: 12,
    lineHeight: 17,
    marginBottom: 8,
  },
  rfRawBox: {
    backgroundColor: '#0b0f14',
    borderRadius: 8,
    padding: 10,
    marginBottom: 8,
    borderWidth: 1,
    borderColor: '#1e293b',
  },
  rfRawLine: {
    color: '#7dd3fc',
    fontSize: 10,
    fontFamily: 'monospace',
    lineHeight: 15,
  },
  bigMsg: {
    fontSize: 15,
    fontWeight: '700',
    color: '#34d399',
    lineHeight: 20,
    marginVertical: 4,
  },
  instruction: { color: '#cbd5e1', fontSize: 13, lineHeight: 19, marginBottom: 10 },
  input: {
    backgroundColor: '#0b0f14',
    color: '#fff',
    borderRadius: 8,
    paddingHorizontal: 12,
    paddingVertical: 10,
    marginBottom: 8,
    fontSize: 14,
    borderWidth: 1,
    borderColor: '#1e293b',
  },
  segmented: { flexDirection: 'row', flexWrap: 'wrap', marginBottom: 10 },
  segBtn: {
    backgroundColor: '#0b0f14',
    borderRadius: 8,
    paddingVertical: 8,
    paddingHorizontal: 10,
    marginRight: 6,
    marginBottom: 6,
    borderWidth: 1,
    borderColor: '#1e293b',
  },
  segBtnActive: { backgroundColor: '#2563eb', borderColor: '#2563eb' },
  segText: { color: '#94a3b8', fontSize: 12, fontWeight: '600' },
  segTextActive: { color: '#fff' },
  wifiBox: {
    backgroundColor: '#0b0f14',
    borderRadius: 8,
    padding: 10,
    marginBottom: 8,
    borderWidth: 1,
    borderColor: '#1e293b',
  },
  wifiLine: { color: '#94a3b8', fontSize: 11, fontFamily: 'monospace', lineHeight: 16 },
});
