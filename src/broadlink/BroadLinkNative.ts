import { NativeModules, NativeEventEmitter } from 'react-native';

// The native module is registered as "BroadLinkNativeModule" in MainApplication.kt.
const BroadLinkNativeModule = NativeModules.BroadLinkNativeModule;

export type DiscoveredDevice = {
  did: string;
  mac: string;
  ip: string;
  port: number;
  deviceType: number;
  name?: string;
};

export type PairResult = {
  did: string;
  controlId: number;
  controlKey: string;
  mac?: string;
  ip?: string;
};

export type PowerCommand = {
  buttonName: string;
  commandType: 'IR' | 'RF';
  code: string;
  frequency: number;
  strategy?: string;
  // raw RF response hex (for debugging a failed RF learn)
  rawHex?: string;
};

/** Result of an RF frequency-sweep check (command 0x1a). */
export type RfFrequencyResult = {
  found: boolean;
  frequencyMHz: number;
  rawHex: string;
};

/** Result of an RF packet capture (force-learn / read). */
export type RfPacketResult = {
  found: boolean;
  rawHex: string;
  code: string | null; // base64
  codeHex: string;
  frequencyMHz: number;
};

export type CommandType = 'IR' | 'RF';

/** A single learned RF command bound to a BedFan remote button. */
export type LearnedCommand = {
  id: string;
  buttonName: string; // POWER | SPEED_PLUS | SPEED_MINUS | TIMER_4H | TIMER_9H | ESC
  commandType: 'RF';
  rawCodeBase64: string;
  rawCodeHex: string;
  frequencyMHz: number;
  repeatCount: number;
  learnedAt: number;
  lastUsedAt: number;
  verified: boolean;
};

/** Global BedFan RF settings (persisted in SharedPreferences). */
export type RfSettings = {
  frequencyMHz: number; // default 433.92
  repeatCount: number; // default 3
};

export type RemoteProfile = {
  id: string;
  name: string;
  createdAt: number;
  updatedAt: number;
};

/** Combined startup profile returned by loadProfile(). */
export type DeviceProfile = {
  did: string;
  mac: string;
  ip: string;
  port: number;
  deviceType: number;
  name?: string;
  controlId: number;
  controlKey: string;
  isAuthenticated: boolean;
};

export type LoadProfileResult = {
  device: DeviceProfile | null;
  commands: LearnedCommand[];
  settings: RfSettings;
  remotes?: RemoteProfile[];
  currentRemote?: RemoteProfile | null;
};

export type RemoteProfilesResult = {
  remotes: RemoteProfile[];
  currentRemote: RemoteProfile | null;
};

export type RemoteSelectionResult = {
  remote: RemoteProfile | null;
  commands: LearnedCommand[];
};

export type WifiInfo = {
  ssid: string;
  bssid: string;
  ip: string;
  gateway: string;
  isBroadLinkAp: boolean;
  is5GHz: boolean;
  canReadSsid: boolean;
  frequencyMHz: number;
};

export type ProvisionResult = {
  sent: boolean;
  leftAp: boolean;
  ssid: string;
  securityType: string;
};

/** Security modes accepted by provisionBroadLinkWifi(). */
export type SecurityType = 'WPA/WPA2' | 'WPA2' | 'WPA' | 'WEP' | 'None';

/** Detailed sub-state of the AP-mode provisioning screen (Sprint 2 state machine). */
export type ProvisionPhase =
  | 'ROOM_WIFI_INPUT'
  | 'WAITING_FOR_BROADLINK_AP'
  | 'CONNECTED_TO_BROADLINK_AP'
  | 'PROVISIONING_WIFI'
  | 'PROVISION_SENT'
  | 'PROVISION_FAILED'
  | 'WAITING_FOR_ROOM_WIFI'
  | 'READY_TO_DISCOVER';

export const DEVICE_FOUND_EVENT = 'BroadLinkDeviceFound';
export const DISCOVERY_COMPLETE_EVENT = 'BroadLinkDiscoveryComplete';

/**
 * Typed facade over the native BroadLinkNativeModule.
 * Every method returns a Promise (the native side bridges callbacks -> promises).
 */
const BroadLink = {
  DEVICE_FOUND_EVENT,
  DISCOVERY_COMPLETE_EVENT,
  initializeSdk: (): Promise<void> => BroadLinkNativeModule.initializeSdk(),
  startDiscovery: (): Promise<void> => BroadLinkNativeModule.startDiscovery(),
  stopDiscovery: (): Promise<void> => BroadLinkNativeModule.stopDiscovery(),
  pairDevice: (did: string): Promise<PairResult> =>
    BroadLinkNativeModule.pairDevice(did),
  learnPowerIr: (): Promise<PowerCommand> => BroadLinkNativeModule.learnPowerIr(),
  learnPowerRf: (): Promise<PowerCommand> => BroadLinkNativeModule.learnPowerRf(),
  // ---- granular RF learn steps (A-E) ----
  rfStartSweep: (): Promise<string> => BroadLinkNativeModule.rfStartSweep(),
  rfCheckFrequency: (): Promise<RfFrequencyResult> => BroadLinkNativeModule.rfCheckFrequency(),
  rfEnterFind: (frequency: number): Promise<string> => BroadLinkNativeModule.rfEnterFind(frequency),
  rfReadPacket: (timeoutMs: number): Promise<RfPacketResult> =>
    BroadLinkNativeModule.rfReadPacket(timeoutMs),
  rfForceLearn: (frequency: number, timeoutMs: number): Promise<RfPacketResult> =>
    BroadLinkNativeModule.rfForceLearn(frequency, timeoutMs),
  getRfRawLog: (): Promise<string> => BroadLinkNativeModule.getRfRawLog(),
  clearRfRawLog: (): Promise<void> => BroadLinkNativeModule.clearRfRawLog(),
  sendRfRepeated: (
    code: string,
    frequency: number,
    repeat: number,
    gapMs: number
  ): Promise<boolean> => BroadLinkNativeModule.sendRfRepeated(code, frequency, repeat, gapMs),
  sendPowerCommand: (
    code: string,
    commandType: CommandType,
    frequency: number
  ): Promise<boolean> =>
    BroadLinkNativeModule.sendPowerCommand(code, commandType, frequency),
  getStoredDeviceInfo: (): Promise<PairResult | null> =>
    BroadLinkNativeModule.getStoredDeviceInfo(),
  getStoredPowerCommand: (): Promise<PowerCommand | null> =>
    BroadLinkNativeModule.getStoredPowerCommand(),
  setStrategy: (s: 'script' | 'raw'): Promise<string> =>
    BroadLinkNativeModule.setStrategy(s),
  debugKeyInfo: (): Promise<string> => BroadLinkNativeModule.debugKeyInfo(),
  resetSetup: (): Promise<void> => BroadLinkNativeModule.resetSetup(),
  // ---- Wi-Fi provisioning (AP mode) ----
  getCurrentWifiInfo: (): Promise<WifiInfo> =>
    BroadLinkNativeModule.getCurrentWifiInfo(),
  openWifiSettings: (): Promise<void> => BroadLinkNativeModule.openWifiSettings(),
  isConnectedToBroadLinkAp: (): Promise<boolean> =>
    BroadLinkNativeModule.isConnectedToBroadLinkAp(),
  provisionBroadLinkWifi: (
    ssid: string,
    password: string,
    securityType: string
  ): Promise<ProvisionResult> =>
    BroadLinkNativeModule.provisionBroadLinkWifi(ssid, password, securityType),
  waitForRoomWifiReconnect: (targetSsid: string): Promise<boolean> =>
    BroadLinkNativeModule.waitForRoomWifiReconnect(targetSsid),
  discoverAfterProvisioning: (): Promise<DiscoveredDevice | null> =>
    BroadLinkNativeModule.discoverAfterProvisioning(),
  discoverAtIp: (ip: string): Promise<DiscoveredDevice | null> =>
    BroadLinkNativeModule.discoverAtIp(ip),
  // ---- BedFan remote profile: per-button learned RF commands + settings ----
  learnRfCommand: (
    buttonName: string,
    frequency: number
  ): Promise<LearnedCommand> => BroadLinkNativeModule.learnRfCommand(buttonName, frequency),
  sendRfCommandForButton: (buttonName: string): Promise<boolean> =>
    BroadLinkNativeModule.sendRfCommandForButton(buttonName),
  getLearnedCommands: (): Promise<LearnedCommand[]> =>
    BroadLinkNativeModule.getLearnedCommands(),
  getSettings: (): Promise<RfSettings> => BroadLinkNativeModule.getSettings(),
  saveSettings: (frequency: number, repeatCount: number): Promise<void> =>
    BroadLinkNativeModule.saveSettings(frequency, repeatCount),
  setCommandVerified: (buttonName: string, verified: boolean): Promise<void> =>
    BroadLinkNativeModule.setCommandVerified(buttonName, verified),
  updateDeviceIp: (ip: string): Promise<void> =>
    BroadLinkNativeModule.updateDeviceIp(ip),
  clearLearnedCommands: (): Promise<void> =>
    BroadLinkNativeModule.clearLearnedCommands(),
  loadProfile: (): Promise<LoadProfileResult> =>
    BroadLinkNativeModule.loadProfile(),
  getRemoteProfiles: (): Promise<RemoteProfilesResult> =>
    BroadLinkNativeModule.getRemoteProfiles(),
  createRemoteProfile: (name: string): Promise<RemoteSelectionResult> =>
    BroadLinkNativeModule.createRemoteProfile(name),
  selectRemoteProfile: (remoteId: string): Promise<RemoteSelectionResult> =>
    BroadLinkNativeModule.selectRemoteProfile(remoteId),
  renameRemoteProfile: (remoteId: string, name: string): Promise<RemoteProfile | null> =>
    BroadLinkNativeModule.renameRemoteProfile(remoteId, name),
  deleteRemoteProfile: (remoteId: string): Promise<RemoteProfilesResult & { deleted: boolean; commands: LearnedCommand[] }> =>
    BroadLinkNativeModule.deleteRemoteProfile(remoteId),
};

export const broadLinkEmitter = new NativeEventEmitter(BroadLinkNativeModule);

export default BroadLink;
