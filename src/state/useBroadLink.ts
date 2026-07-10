import { useCallback, useEffect, useRef, useState } from 'react';
import { Alert, PermissionsAndroid, Platform } from 'react-native';
import BroadLink, {
  CommandType,
  DeviceProfile,
  DiscoveredDevice,
  LearnedCommand,
  LoadProfileResult,
  PairResult,
  PowerCommand,
  ProvisionPhase,
  RfSettings,
  RemoteProfile,
  SecurityType,
  WifiInfo,
  broadLinkEmitter,
  DEVICE_FOUND_EVENT,
} from '../broadlink/BroadLinkNative';
import { BUTTONS, DEFAULT_FREQUENCY_MHZ, DEFAULT_REPEAT_COUNT } from '../broadlink/buttons';

export type Step =
  | 'init' // SDK_READY
  | 'provision' // ROOM_WIFI_INPUT -> ... -> READY_TO_DISCOVER
  | 'discover' // DISCOVERING / DEVICE_FOUND
  | 'pair' // PAIRING / PAIRED
  | 'learn' // LEARNING_POWER / POWER_LEARNED
  | 'replay' // SENDING_POWER / POWER_SENT
  | 'complete'
  | 'error';

export type Screen = 'setup' | 'remote' | 'settings';

/** Friendly label for a BedFan button name (e.g. POWER -> "Power", SPEED_PLUS -> "Speed +"). */
function buttonLabel(name: string): string {
  const b = BUTTONS.find((x) => x.name === name);
  return b ? (b.sub ? `${b.label} ${b.sub}` : b.label) : name;
}

export interface UseBroadLinkState {
  initialized: boolean;
  discovering: boolean;
  busy: boolean;
  step: Step;
  log: string[];
  devices: DiscoveredDevice[];
  paired: PairResult | null;
  irCommand: PowerCommand | null;
  rfCommand: PowerCommand | null;
  // ---- RF learn (granular, step-by-step) ----
  rfPhase: 'IDLE' | 'SWEEPING' | 'LOCKED' | 'FINDING' | 'READING' | 'LEARNED' | 'FAILED' | 'FORCED';
  rfFreq: number | null;
  rfRaw: string[];
  rfForceFreq: number;
  rfRepeat: number;
  lastSend: { ok: boolean; message: string } | null;
  error: string | null;
  // ---- provisioning (AP mode) ----
  wifiInfo: WifiInfo | null;
  roomSsid: string;
  roomPassword: string;
  securityType: SecurityType;
  provisioned: boolean;
  connectedToAp: boolean | null;
  provisionPhase: ProvisionPhase;
  provisionMessage: string | null;
  // strict provisioning result gating (leftAp=false is a FAILURE, not success)
  provisionLeftAp: boolean | null;
  provisionError: string | null;
  // user-confirmed path when BroadLink is manually verified on room Wi-Fi
  manualConfirm: boolean;
  // manual unicast discovery fallback (router DHCP page IP)
  deviceIp: string;
  // ---- BedFan persistent remote profile ----
  // 'setup' -> provisioning/discovery/pair/learn-Power; 'remote' -> control pad;
  // 'settings' -> device info + re-learn + reset.
  screen: Screen;
  device: DeviceProfile | null;
  commands: Record<string, LearnedCommand>;
  rfSettings: RfSettings;
  remotes: RemoteProfile[];
  currentRemote: RemoteProfile | null;
  isSendingCommand: boolean;
  activeButtonName: string | null;
}

async function ensurePermissions(): Promise<boolean> {
  if (Platform.OS !== 'android') return true;
  const perms: any[] = [
    PermissionsAndroid.PERMISSIONS.ACCESS_FINE_LOCATION,
    'android.permission.ACCESS_WIFI_STATE',
    'android.permission.CHANGE_WIFI_STATE',
    'android.permission.ACCESS_NETWORK_STATE',
  ];
  if (Number(Platform.Version) >= 33) {
    perms.push(PermissionsAndroid.PERMISSIONS.NEARBY_WIFI_DEVICES);
  } else {
    // Legacy Android needs storage permission for Wi-Fi/scan caching on some devices.
    perms.push(
      'android.permission.WRITE_EXTERNAL_STORAGE',
      'android.permission.READ_EXTERNAL_STORAGE'
    );
  }
  try {
    await PermissionsAndroid.requestMultiple(perms);
    return true;
  } catch (e) {
    return false;
  }
}

export function useBroadLink() {
  const [state, setState] = useState<UseBroadLinkState>({
    initialized: false,
    discovering: false,
    busy: false,
    step: 'init',
    log: [],
    devices: [],
    paired: null,
    irCommand: null,
    rfCommand: null,
    rfPhase: 'IDLE',
    rfFreq: null,
    rfRaw: [],
    rfForceFreq: 433.92,
    rfRepeat: 3,
    lastSend: null,
    error: null,
    wifiInfo: null,
    roomSsid: '',
    roomPassword: '',
    securityType: 'WPA2',
    provisioned: false,
    connectedToAp: null,
    provisionPhase: 'ROOM_WIFI_INPUT',
    provisionMessage: null,
    provisionLeftAp: null,
    provisionError: null,
    manualConfirm: false,
    deviceIp: '',
    // BedFan persistent remote profile
    screen: 'setup',
    device: null,
    commands: {},
    rfSettings: { frequencyMHz: DEFAULT_FREQUENCY_MHZ, repeatCount: DEFAULT_REPEAT_COUNT },
    remotes: [],
    currentRemote: null,
    isSendingCommand: false,
    activeButtonName: null,
  });

  const logRef = useRef<string[]>([]);
  const sendingRef = useRef(false);
  const lastSendAtRef = useRef(0);
  const SEND_COOLDOWN_MS = 1200;
  const appendLog = useCallback((line: string) => {
    logRef.current = [...logRef.current, line].slice(-300);
    setState((s) => ({ ...s, log: logRef.current }));
  }, []);

  useEffect(() => {
    let sub: { remove: () => void } | null = null;
    try {
      sub = broadLinkEmitter.addListener(DEVICE_FOUND_EVENT, (device: DiscoveredDevice) => {
        setState((s) => {
          if (s.devices.find((d) => d.did === device.did)) return s;
          return { ...s, devices: [...s.devices, device] };
        });
        appendLog(`Found device: ${device.name || device.mac} (type 0x${(device.deviceType || 0).toString(16).toUpperCase()}) did=${device.did}`);
      });
    } catch (e) {
      appendLog(`Event listener error: ${(e as any)?.message}`);
    }
    return () => sub?.remove();
  }, [appendLog]);

  const run = useCallback(
    async (label: string, fn: () => Promise<any>) => {
      setState((s) => ({ ...s, busy: true, error: null }));
      appendLog(`> ${label}...`);
      try {
        const result = await fn();
        appendLog(`ok ${label}`);
        return result;
      } catch (e: any) {
        const msg = e?.message || String(e);
        appendLog(`ERROR ${label}: ${msg}`);
        setState((s) => ({ ...s, error: msg }));
        throw e;
      } finally {
        setState((s) => ({ ...s, busy: false }));
      }
    },
    [appendLog]
  );

  // ---- provisioning helpers (declared before init so init can use refreshWifi) ----

  const refreshWifi = useCallback(async (): Promise<WifiInfo | null> => {
    await ensurePermissions();
    const info = await run('Read Wi-Fi info', () => BroadLink.getCurrentWifiInfo());
    setState((s) => ({ ...s, wifiInfo: info }));
    return info;
  }, [run]);

  const openWifi = useCallback(async () => {
    await run('Open Wi-Fi settings', () => BroadLink.openWifiSettings());
  }, [run]);

  const setRoomSsid = useCallback((v: string) => setState((s) => ({ ...s, roomSsid: v })), []);
  const setRoomPassword = useCallback((v: string) => setState((s) => ({ ...s, roomPassword: v })), []);
  const setSecurityType = useCallback((v: SecurityType) => setState((s) => ({ ...s, securityType: v })), []);
  const setDeviceIp = useCallback((v: string) => setState((s) => ({ ...s, deviceIp: v })), []);
  const setManualConfirm = useCallback(
    (v: boolean) => setState((s) => ({ ...s, manualConfirm: v, provisionError: v ? null : s.provisionError })),
    []
  );

  const checkAp = useCallback(async (): Promise<boolean> => {
    // Always refresh the LIVE Wi-Fi snapshot; never latch a manual "connected" flag.
    const info = await refreshWifi();
    const onAp = !!info?.isBroadLinkAp;
    setState((s) => ({
      ...s,
      connectedToAp: onAp,
      provisionPhase: onAp ? 'CONNECTED_TO_BROADLINK_AP' : 'WAITING_FOR_BROADLINK_AP',
      provisionMessage: onAp
        ? null
        : 'Please connect your phone to the BroadLink setup Wi-Fi/hotspot, then return to bFan.',
    }));
    return onAp;
  }, [refreshWifi]);

  const provision = useCallback(async () => {
    const { roomSsid, roomPassword, securityType } = state;
    if (!roomSsid) {
      setState((s) => ({ ...s, provisionMessage: 'Enter the room Wi-Fi SSID first.' }));
      return;
    }
    // Re-read the LIVE Wi-Fi snapshot immediately before sending. Block unless we are
    // actually on the BroadLink AP (do not trust any previously latched flag).
    const info = await refreshWifi();
    if (!info?.isBroadLinkAp) {
      setState((s) => ({
        ...s,
        provisionPhase: 'WAITING_FOR_BROADLINK_AP',
        provisionMessage:
          'Phone is not connected to BroadLink setup Wi-Fi. Open Wi-Fi Settings and connect to BroadLink AP first.',
      }));
      return;
    }
    // Log the EXACT target SSID (case-sensitive) so the native side + log agree.
    appendLog(`Target SSID = "${roomSsid}"`);
    setState((s) => ({ ...s, provisionPhase: 'PROVISIONING_WIFI', provisionMessage: null, provisionError: null }));
    try {
      const r = await run('Send Wi-Fi to BroadLink', () =>
        BroadLink.provisionBroadLinkWifi(roomSsid, roomPassword, securityType)
      );
      // If the device did NOT leave its setup AP, that is a PROVISIONING FAILURE --
      // never treat it as success, and never auto-continue to discovery.
      if (!r.leftAp) {
        setState((s) => ({
          ...s,
          error: null,
          provisioned: false,
          provisionLeftAp: false,
          roomPassword: '', // zero from React state (never persisted)
          provisionPhase: 'PROVISION_FAILED',
          provisionError: 'Provisioning failed. BroadLink did not leave setup Wi-Fi.',
        }));
        appendLog(`ERROR Provisioning: BroadLink did NOT leave setup Wi-Fi (leftAp=false). SSID="${roomSsid}"`);
        return;
      }
      // Success: device left AP; safe to advance.
      setState((s) => ({
        ...s,
        error: null,
        provisioned: true,
        provisionLeftAp: true,
        roomPassword: '', // zero from React state (never persisted)
        provisionPhase: 'PROVISION_SENT',
        provisionError: null,
      }));
      appendLog(`ok Provisioning sent to '${r.ssid}' (device left AP=${r.leftAp})`);
    } catch (e: any) {
      const msg = e?.message || 'Provisioning failed';
      setState((s) => ({
        ...s,
        error: null,
        provisioned: false,
        provisionLeftAp: null,
        provisionPhase: 'WAITING_FOR_BROADLINK_AP',
        provisionError: msg,
      }));
      throw e;
    }
  }, [run, state.roomSsid, state.roomPassword, state.securityType, appendLog, refreshWifi]);

  // ---- SDK / discovery / pair / learn / replay ----

  const init = useCallback(async () => {
    const ok = await ensurePermissions();
    if (!ok) Alert.alert('Permissions', 'Required Wi-Fi/location permissions were not granted.');
    await run('Initialize SDK', () => BroadLink.initializeSdk());
    setState((s) => ({ ...s, initialized: true, step: 'provision', provisionPhase: 'ROOM_WIFI_INPUT' }));
    await refreshWifi().catch(() => {});
  }, [run, refreshWifi]);

  const discover = useCallback(async () => {
    await ensurePermissions();
    await run('Start discovery', () => BroadLink.startDiscovery());
    setState((s) => ({ ...s, discovering: true, step: 'discover' }));
  }, [run]);

  const stopDiscover = useCallback(async () => {
    await BroadLink.stopDiscovery().catch(() => {});
    setState((s) => ({ ...s, discovering: false }));
  }, []);

  const pair = useCallback(async (did: string) => {
    const r = await run('Pair device', () => BroadLink.pairDevice(did));
    setState((s) => ({ ...s, paired: r, step: 'learn' }));
    return r;
  }, [run]);

  const learnIr = useCallback(async () => {
    const r = await run('Learn Power (IR)', () => BroadLink.learnPowerIr());
    setState((s) => ({ ...s, irCommand: r }));
    return r;
  }, [run]);

  const learnRf = useCallback(async () => {
    const r = await run('Learn Power (RF)', () => BroadLink.learnPowerRf());
    setState((s) => ({
      ...s,
      rfCommand: r,
      rfPhase: 'LEARNED',
      rfFreq: r.frequency || s.rfFreq,
      rfRaw: r.rawHex ? r.rawHex.split('\n').filter(Boolean) : s.rfRaw,
    }));
    return r;
  }, [run, appendLog]);

  // ---------- granular RF learn steps (A-E) ----------
  const setRfForceFreq = useCallback((v: number) => setState((s) => ({ ...s, rfForceFreq: v })), []);
  const setRfRepeat = useCallback(
    (v: number) => setState((s) => ({ ...s, rfRepeat: Math.max(1, Math.min(5, Math.round(v))) })),
    []
  );
  const appendRfRaw = useCallback((line: string) => {
    setState((s) => ({ ...s, rfRaw: [...s.rfRaw, line].slice(-200) }));
  }, []);
  // Pull the native RF raw-response log and append it to the on-screen log.
  const refreshRfRaw = useCallback(async () => {
    try {
      const log = await BroadLink.getRfRawLog();
      if (!log) return;
      const lines = log.split('\n').filter(Boolean);
      if (lines.length === 0) return;
      setState((s) => ({ ...s, rfRaw: [...s.rfRaw, ...lines].slice(-200) }));
    } catch (e) {
      /* ignore */
    }
  }, []);

  const rfStartSweep = useCallback(async () => {
    setState((s) => ({ ...s, rfPhase: 'SWEEPING', rfRaw: [], rfFreq: null }));
    appendRfRaw('STEP A: Start RF sweep (cmd 0x19).');
    appendRfRaw('Hold and HOLD Power for 10–15 seconds near RM4 Pro.');
    await BroadLink.clearRfRawLog();
    const hex = await run('RF start sweep', () => BroadLink.rfStartSweep());
    appendRfRaw(`sweep cmd response = ${hex}`);
    await refreshRfRaw();
  }, [run, appendRfRaw, refreshRfRaw]);

  const rfCheckFrequency = useCallback(async () => {
    const r = await run('RF check frequency', () => BroadLink.rfCheckFrequency());
    appendRfRaw(`check frequency response = ${r.rawHex}`);
    if (r.found) {
      setState((s) => ({ ...s, rfPhase: 'LOCKED', rfFreq: r.frequencyMHz }));
      appendRfRaw(`FREQUENCY LOCKED at ${r.frequencyMHz} MHz`);
    } else {
      appendRfRaw(`no lock yet (raw=${r.rawHex})`);
    }
    await refreshRfRaw();
  }, [run, appendRfRaw, refreshRfRaw]);

  // C + E combined: enter find (0x1b), then auto-poll read (0x04) for the capture window.
  const rfForceLearn = useCallback(async (freq: number) => {
    setState((s) => ({ ...s, rfPhase: 'FORCED', rfRaw: [], rfFreq: freq }));
    appendRfRaw(`Enter Find & Capture @ ${freq} MHz (cmd 0x1b, then auto 0x04 poll 20s). HOLD Power near RM4 Pro now.`);
    await BroadLink.clearRfRawLog();
    const r = await run('RF force learn', () => BroadLink.rfForceLearn(freq, 20000));
    if (r.found && r.code) {
      const cmd = { buttonName: 'Power', commandType: 'RF' as const, code: r.code, frequency: r.frequencyMHz, rawHex: r.rawHex };
      setState((s) => ({ ...s, rfCommand: cmd, rfPhase: 'LEARNED' }));
      appendRfRaw(`RF packet captured: ${r.codeHex} @ ${r.frequencyMHz} MHz`);
    } else {
      setState((s) => ({ ...s, rfPhase: 'FAILED' }));
      appendRfRaw('RF packet read timed out / no packet.');
    }
    await refreshRfRaw();
  }, [run, appendRfRaw, refreshRfRaw]);

  // Manual step-by-step variants (advanced debugging only).
  const rfEnterFind = useCallback(async (freq: number) => {
    setState((s) => ({ ...s, rfPhase: 'FINDING' }));
    appendRfRaw(`STEP C: Enter find @ ${freq} MHz (cmd 0x1b). Press Power again.`);
    await BroadLink.clearRfRawLog();
    const hex = await run('RF enter find', () => BroadLink.rfEnterFind(freq));
    appendRfRaw(`find frequency response = ${hex}`);
    await refreshRfRaw();
  }, [run, appendRfRaw, refreshRfRaw]);

  const rfReadPacket = useCallback(async (timeoutMs = 20000) => {
    setState((s) => ({ ...s, rfPhase: 'READING' }));
    appendRfRaw(`STEP E: Read RF packet (timeout ${timeoutMs}ms, cmd 0x04)...`);
    const r = await run('RF read packet', () => BroadLink.rfReadPacket(timeoutMs));
    if (r.found && r.code) {
      const cmd = { buttonName: 'Power', commandType: 'RF' as const, code: r.code, frequency: r.frequencyMHz, rawHex: r.rawHex };
      setState((s) => ({ ...s, rfCommand: cmd, rfPhase: 'LEARNED' }));
      appendRfRaw(`RF packet captured: ${r.codeHex} @ ${r.frequencyMHz} MHz`);
    } else {
      setState((s) => ({ ...s, rfPhase: 'FAILED' }));
      appendRfRaw('RF packet read timed out / no packet.');
    }
    await refreshRfRaw();
  }, [run, appendRfRaw, refreshRfRaw]);

  const replay = useCallback(
    async (type: CommandType) => {
      const cmd = type === 'IR' ? state.irCommand : state.rfCommand;
      if (!cmd) {
        Alert.alert('No command', `Learn the ${type} Power command first.`);
        return;
      }
      let ok = false;
      if (type === 'RF') {
        // req 8: send the same RF command 3-5x with a 150ms gap
        ok = await run(`Send Power (RF x${state.rfRepeat})`, () =>
          BroadLink.sendRfRepeated(cmd.code, cmd.frequency, state.rfRepeat, 150)
        );
      } else {
        ok = await run(`Send Power (${type})`, () =>
          BroadLink.sendPowerCommand(cmd.code, type, cmd.frequency)
        );
      }
      setState((s) => ({
        ...s,
        lastSend: {
          ok: !!ok,
          message: ok ? 'Power command sent to fan' : 'Send reported failure',
        },
        step: 'complete',
      }));
      // req 10: local ACK != fan responded -> ask the user to confirm
      if (ok) {
        Alert.alert(
          'Did the fan respond?',
          'Local ACK only confirms the RM transmitted. Did the fan actually turn ON/OFF?',
          [
            { text: 'No', style: 'destructive', onPress: () => appendLog('User: fan did NOT respond to replay.') },
            { text: 'Yes', onPress: () => appendLog('User: fan responded to replay.') },
          ]
        );
      }
      return ok;
    },
    [run, state.irCommand, state.rfCommand, state.rfRepeat, appendLog]
  );

  // ---- provisioning continuation (declared after discover so it can call it) ----

  const continueToDiscovery = useCallback(async (): Promise<boolean> => {
    const { roomSsid, provisionLeftAp, manualConfirm } = state;
    // Only advance if the device actually left the AP, OR the user has manually
    // confirmed it is on the room Wi-Fi. Otherwise it is a provisioning failure.
    if (!provisionLeftAp && !manualConfirm) {
      setState((s) => ({
        ...s,
        provisionError: 'Cannot continue: BroadLink did not leave setup Wi-Fi and connection not confirmed.',
      }));
      return false;
    }
    setState((s) => ({ ...s, provisionPhase: 'WAITING_FOR_ROOM_WIFI', provisionMessage: null }));
    appendLog('Waiting for phone to reconnect to room Wi-Fi...');
    const reconnected = await run('Wait for room Wi-Fi', () => BroadLink.waitForRoomWifiReconnect(roomSsid));
    if (!reconnected) {
      setState((s) => ({
        ...s,
        provisionMessage:
          'BroadLink may still be joining Wi-Fi. Confirm phone and BroadLink are on the same 2.4 GHz network. Disable guest network/AP isolation, then retry discovery.',
      }));
      return false;
    }
    appendLog('Reconnected to room Wi-Fi. Starting discovery...');
    setState((s) => ({ ...s, provisionPhase: 'READY_TO_DISCOVER' }));
    await discover();
    return true;
  }, [run, state.roomSsid, state.provisionLeftAp, state.manualConfirm, discover, appendLog]);

  const skipProvisioning = useCallback(async () => {
    appendLog('Skipping provisioning (device already on Wi-Fi).');
    setState((s) => ({ ...s, provisionPhase: 'READY_TO_DISCOVER', step: 'discover' }));
    await discover();
  }, [discover, appendLog]);

  // Manual unicast discovery fallback: probe a specific IP from the router DHCP page.
  const discoverAtIp = useCallback(async () => {
    const ip = state.deviceIp.trim();
    if (!ip) {
      setState((s) => ({ ...s, provisionMessage: 'Enter the BroadLink IP (from router DHCP page) first.' }));
      return;
    }
    const d = await run(`Discover at ${ip}`, () => BroadLink.discoverAtIp(ip));
    if (d) {
      setState((s) => ({
        ...s,
        devices: s.devices.find((x) => x.did === d.did) ? s.devices : [...s.devices, d],
        step: 'discover',
        provisionMessage: null,
      }));
      appendLog(`Found device at ${ip}: ${d.name || d.mac}`);
    } else {
      appendLog(`No BroadLink responded at ${ip}`);
    }
  }, [run, state.deviceIp, appendLog]);

  // ====================================================================
  // BedFan persistent remote profile: load / learn / send / settings
  // ====================================================================

  // ---- screen navigation ----
  const goRemote = useCallback(() => setState((s) => ({ ...s, screen: 'remote' })), []);
  const goSettings = useCallback(() => setState((s) => ({ ...s, screen: 'settings' })), []);
  const goSetup = useCallback(() => setState((s) => ({ ...s, screen: 'setup' })), []);
  /** Add / Reconfigure: keep the paired device but return to discover+pair flow. */
  const reconfigure = useCallback(() => {
    setState((s) => ({
      ...s,
      screen: 'setup',
      step: 'discover',
      devices: [],
      paired: null,
      irCommand: null,
      rfCommand: null,
    }));
    appendLog('Reconfigure: returning to discover/pair flow (paired device kept).');
  }, [appendLog]);

  /**
   * Load the persisted profile on app launch and decide the landing screen:
   *  - device saved (+ any commands)  -> Remote (missing buttons show "Learn required")
   *  - no device                       -> Setup flow
   * No re-provisioning / re-pairing / re-learning happens here.
   */
  const loadProfile = useCallback(async (): Promise<LoadProfileResult | null> => {
    await ensurePermissions();
    await BroadLink.initializeSdk().catch(() => {});
    let profile: LoadProfileResult;
    try {
      profile = await BroadLink.loadProfile();
    } catch (e: any) {
      appendLog(`loadProfile error: ${e?.message}`);
      profile = {
        device: null,
        commands: [],
        settings: { frequencyMHz: DEFAULT_FREQUENCY_MHZ, repeatCount: DEFAULT_REPEAT_COUNT },
      };
    }
    const commands: Record<string, LearnedCommand> = {};
    (profile.commands || []).forEach((c) => {
      commands[c.buttonName] = c;
    });
    const settings = profile.settings ?? {
      frequencyMHz: DEFAULT_FREQUENCY_MHZ,
      repeatCount: DEFAULT_REPEAT_COUNT,
    };
    const hasDevice = !!profile.device;
    const screen: Screen = hasDevice ? 'remote' : 'setup';
    setState((s) => ({
      ...s,
      initialized: true,
      device: profile.device,
      commands,
      rfSettings: settings,
      remotes: profile.remotes || [],
      currentRemote: profile.currentRemote || null,
      screen,
      step: screen === 'setup' ? 'provision' : s.step,
      provisionPhase: screen === 'setup' ? 'ROOM_WIFI_INPUT' : s.provisionPhase,
    }));
    if (profile.device) {
      appendLog(
        `Profile loaded: device ${profile.device.name || profile.device.mac}, ` +
          `${Object.keys(commands).length} commands learned.`
      );
    } else {
      appendLog('No paired device — showing setup flow.');
      await refreshWifi().catch(() => {});
    }
    return profile;
  }, [ensurePermissions, appendLog, refreshWifi]);

  /** Learn a named BedFan RF button at the (default 433.92 MHz) frequency. */
  const learnButton = useCallback(
    async (buttonName: string, frequency?: number): Promise<LearnedCommand> => {
      const freq = frequency ?? state.rfSettings.frequencyMHz;
      setState((s) => ({ ...s, busy: true, error: null }));
      appendLog(`> Learn ${buttonName} @ ${freq} MHz...`);
      try {
        await BroadLink.clearRfRawLog();
        appendLog(`Hold and HOLD ${buttonLabel(buttonName)} on BedFan remote near RM4 Pro.`);
        const lc = await BroadLink.learnRfCommand(buttonName, freq);
        setState((s) => ({ ...s, commands: { ...s.commands, [buttonName]: lc } }));
        appendLog(`ok Learned ${buttonName} @ ${lc.frequencyMHz} MHz`);
        return lc;
      } catch (e: any) {
        const msg = e?.message || String(e);
        appendLog(`ERROR Learn ${buttonName}: ${msg}`);
        setState((s) => ({ ...s, error: msg }));
        throw e;
      } finally {
        setState((s) => ({ ...s, busy: false }));
      }
    },
    [state.rfSettings.frequencyMHz, appendLog]
  );

  /** Mark a learned command verified (or not) -- set after the user confirms fan response. */
  const setVerified = useCallback(
    async (buttonName: string, verified: boolean) => {
      try {
        await BroadLink.setCommandVerified(buttonName, verified);
        setState((s) => {
          const c = s.commands[buttonName];
          if (!c) return s;
          return { ...s, commands: { ...s.commands, [buttonName]: { ...c, verified } } };
        });
        appendLog(`${buttonName} verified=${verified}`);
      } catch (e: any) {
        appendLog(`ERROR setVerified ${buttonName}: ${e?.message}`);
      }
    },
    [appendLog]
  );

  /**
   * Send a learned RF button with production-safe UX:
   * - if not learned: ask to learn
   * - if verified: send silently, no popup
   * - if unverified: ask once whether fan responded
   * - block rapid/repeated taps with a global lock + cooldown
   */
  const sendButton = useCallback(
    async (buttonName: string): Promise<boolean> => {
      const now = Date.now();
      const cmd = state.commands[buttonName];

      if (!cmd) {
        Alert.alert(
          'Learn required',
          `${buttonLabel(buttonName)} is not learned yet. Learn now?`,
          [
            { text: 'Cancel', style: 'cancel' },
            { text: 'Learn', onPress: () => { learnButton(buttonName).catch(() => {}); } },
          ]
        );
        return false;
      }

      if (sendingRef.current || state.isSendingCommand) {
        appendLog(`Ignored ${buttonName}: command already sending`);
        return false;
      }

      if (now - lastSendAtRef.current < SEND_COOLDOWN_MS) {
        appendLog(`Ignored ${buttonName}: cooldown active`);
        return false;
      }

      sendingRef.current = true;
      lastSendAtRef.current = now;
      setState((s) => ({ ...s, isSendingCommand: true, activeButtonName: buttonName, busy: true, error: null }));
      appendLog(`> Send ${buttonName} (x${state.rfSettings.repeatCount})...`);

      try {
        const ok = await BroadLink.sendRfCommandForButton(buttonName);
        appendLog(ok ? `ok Sent ${buttonName}` : `Send ${buttonName} reported failure`);

        if (!ok) return false;

        if (cmd.verified === true) {
          setState((s) => ({
            ...s,
            lastSend: { ok: true, message: `${buttonLabel(buttonName)} sent` },
          }));
          return true;
        }

        Alert.alert(
          'Did the fan respond?',
          `Did the fan respond to ${buttonLabel(buttonName)}? This question will not appear again after you tap YES.`,
          [
            {
              text: 'No',
              style: 'destructive',
              onPress: () => { setVerified(buttonName, false); },
            },
            {
              text: 'Yes',
              onPress: () => { setVerified(buttonName, true); },
            },
          ]
        );
        return true;
      } catch (e: any) {
        const msg = e?.message || String(e);
        appendLog(`ERROR Send ${buttonName}: ${msg}`);
        setState((s) => ({ ...s, error: msg }));
        Alert.alert('Send failed', msg);
        return false;
      } finally {
        setTimeout(() => {
          sendingRef.current = false;
          setState((s) => ({ ...s, isSendingCommand: false, activeButtonName: null, busy: false }));
        }, SEND_COOLDOWN_MS);
      }
    },
    [state.commands, state.rfSettings.repeatCount, state.isSendingCommand, appendLog, setVerified, learnButton]
  );

  const refreshRemoteProfiles = useCallback(async () => {
    const r = await BroadLink.getRemoteProfiles();
    setState((s) => ({ ...s, remotes: r.remotes || [], currentRemote: r.currentRemote || null }));
    return r;
  }, []);

  const createRemoteProfile = useCallback(async (name?: string) => {
    const defaultName = name?.trim() || `BedFan ${state.remotes.length + 1}`;
    const result = await BroadLink.createRemoteProfile(defaultName);
    const remotes = await BroadLink.getRemoteProfiles();
    const commands: Record<string, LearnedCommand> = {};
    (result.commands || []).forEach((c) => { commands[c.buttonName] = c; });
    setState((s) => ({
      ...s,
      remotes: remotes.remotes || [],
      currentRemote: result.remote || remotes.currentRemote || null,
      commands,
      screen: 'remote',
    }));
    appendLog(`Created remote: ${result.remote?.name || defaultName}`);
    return result.remote;
  }, [state.remotes.length, appendLog]);

  const selectRemoteProfile = useCallback(async (remoteId: string) => {
    const result = await BroadLink.selectRemoteProfile(remoteId);
    if (!result?.remote) return null;
    const commands: Record<string, LearnedCommand> = {};
    (result.commands || []).forEach((c) => { commands[c.buttonName] = c; });
    const remotes = await BroadLink.getRemoteProfiles();
    setState((s) => ({
      ...s,
      remotes: remotes.remotes || s.remotes,
      currentRemote: result.remote,
      commands,
      screen: 'remote',
    }));
    appendLog(`Selected remote: ${result.remote.name}`);
    return result.remote;
  }, [appendLog]);

  const deleteRemoteProfile = useCallback(async (remoteId: string) => {
    const result = await BroadLink.deleteRemoteProfile(remoteId);
    const commands: Record<string, LearnedCommand> = {};
    (result.commands || []).forEach((c) => { commands[c.buttonName] = c; });
    setState((s) => ({
      ...s,
      remotes: result.remotes || [],
      currentRemote: result.currentRemote || null,
      commands,
      screen: 'remote',
    }));
    appendLog(result.deleted ? 'Remote deleted.' : 'Remote was not deleted. Keep at least one remote.');
    return result.deleted;
  }, [appendLog]);

  /** Persist global RF settings (frequency MHz + repeat count). */
  const saveSettings = useCallback(
    async (frequencyMHz: number, repeatCount: number) => {
      const rc = Math.max(1, Math.min(10, Math.round(repeatCount)));
      await BroadLink.saveSettings(frequencyMHz, rc);
      setState((s) => ({ ...s, rfSettings: { frequencyMHz, repeatCount: rc } }));
      appendLog(`Settings saved: ${frequencyMHz} MHz, repeat x${rc}`);
    },
    [appendLog]
  );

  /** Manually fix the stored device IP (when discovery can't reach it). */
  const updateDeviceIp = useCallback(
    async (ip: string) => {
      await BroadLink.updateDeviceIp(ip);
      setState((s) => (s.device ? { ...s, device: { ...s.device, ip } } : s));
      appendLog(`Device IP updated to ${ip}`);
    },
    [appendLog]
  );

  /** Clear all learned commands (keeps the paired device). */
  const clearLearned = useCallback(async () => {
    await BroadLink.clearLearnedCommands();
    setState((s) => ({ ...s, commands: {} }));
    appendLog('Cleared all learned commands.');
  }, [appendLog]);

  /** Re-learn every button (clears learned commands, keeps device). */
  const relearnAll = useCallback(async () => {
    await BroadLink.clearLearnedCommands();
    setState((s) => ({ ...s, commands: {} }));
    appendLog('Cleared learned commands — re-learn each button from the Remote pad.');
  }, [appendLog]);

  /** Wipe everything and return to the provisioning setup flow. */
  const resetAll = useCallback(async () => {
    await BroadLink.resetSetup();
    setState((s) => ({
      ...s,
      device: null,
      commands: {},
      rfSettings: { frequencyMHz: DEFAULT_FREQUENCY_MHZ, repeatCount: DEFAULT_REPEAT_COUNT },
      remotes: [],
      currentRemote: null,
      isSendingCommand: false,
      activeButtonName: null,
      screen: 'setup',
      step: 'provision',
      provisionPhase: 'ROOM_WIFI_INPUT',
      paired: null,
      irCommand: null,
      rfCommand: null,
      devices: [],
    }));
    appendLog('Setup reset — back to provisioning.');
    await refreshWifi().catch(() => {});
  }, [appendLog, refreshWifi]);

  /** Mark first-time setup complete (after Power learned) and open the Remote. */
  const completeSetup = useCallback(() => {
    setState((s) => ({ ...s, screen: 'remote' }));
    appendLog('Setup complete — opening Remote.');
  }, [appendLog]);

  return {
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
    learnIr,
    learnRf,
    setRfForceFreq,
    setRfRepeat,
    rfStartSweep,
    rfCheckFrequency,
    rfEnterFind,
    rfReadPacket,
    rfForceLearn,
    replay,
    // ---- BedFan persistent remote profile ----
    goRemote,
    goSettings,
    goSetup,
    reconfigure,
    loadProfile,
    learnButton,
    sendButton,
    setVerified,
    refreshRemoteProfiles,
    createRemoteProfile,
    selectRemoteProfile,
    deleteRemoteProfile,
    saveSettings,
    updateDeviceIp,
    clearLearned,
    relearnAll,
    resetAll,
    completeSetup,
  };
}
