package com.bfan.app.broadlink

import android.content.Intent
import android.provider.Settings
import android.util.Base64
import android.util.Log
import com.bfan.app.broadlink.LearnedCommand
import com.bfan.app.broadlink.local.RfFrequencyResult
import com.bfan.app.broadlink.local.RfPacketResult
import com.bfan.app.broadlink.local.blBytesToHex
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.bridge.WritableArray
import com.facebook.react.bridge.WritableMap
import com.facebook.react.modules.core.DeviceEventManagerModule
import java.util.concurrent.Executors

/**
 * React Native bridge for BroadLink RM control (bFan BedFan RF remote).
 *
 * Exposes provisioning / discovery / pairing / RF-learn / send plus the
 * persistent BedFan remote profile: per-button learned RF commands, global RF
 * settings, and a combined [loadProfile] used at app startup to decide whether
 * to open the Remote screen directly (device + Power already learned) or the
 * Setup flow (no paired device / missing commands).
 *
 * The JS side never sees a BroadLink type: every result is flattened to a plain
 * map, and discovery devices are streamed via the `BroadLinkDeviceFound` event.
 * All work is delegated to a [BroadLinkAdapter] (default [LocalProtocolAdapter],
 * the direct UDP LAN protocol -- no SDK, no licence).
 */
class BroadLinkNativeModule(private val reactContext: ReactApplicationContext) :
    ReactContextBaseJavaModule(reactContext) {

    private val executor = Executors.newSingleThreadExecutor()
    private var adapter: BroadLinkAdapter = LocalProtocolAdapter()

    override fun getName(): String = "BroadLinkNativeModule"

    private fun sendEvent(eventName: String, params: WritableMap) {
        reactContext
            .getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
            .emit(eventName, params)
    }

    /** Discovery event payload: { did, mac, ip, port, deviceType, name }. */
    private fun deviceToMap(d: BroadLinkDevice): WritableMap {
        val m = Arguments.createMap()
        m.putString("did", d.did)
        m.putString("mac", d.mac)
        m.putString("ip", d.ip)
        m.putInt("port", d.port)
        m.putInt("deviceType", d.deviceType)
        m.putString("name", d.name)
        return m
    }

    private fun commandToMap(c: BroadLinkCommand): WritableMap {
        val m = Arguments.createMap()
        m.putString("buttonName", c.buttonName)
        m.putString("commandType", c.commandType)
        m.putString("code", c.rawCodeBase64)
        m.putString("rawCodeHex", c.hexCode)
        m.putDouble("frequency", c.frequency)
        m.putInt("repeatCount", c.repeatCount)
        m.putString("strategy", "local")
        m.putString("rawHex", adapter.getRfRawLog().joinToString("\n"))
        return m
    }

    /** Map a persisted [LearnedCommand] (per-button remote command) to JS. */
    private fun learnedCommandToMap(c: LearnedCommand): WritableMap {
        val m = Arguments.createMap()
        m.putString("id", c.id)
        m.putString("buttonName", c.buttonName)
        m.putString("commandType", c.commandType)
        m.putString("rawCodeBase64", c.rawCodeBase64)
        m.putString("rawCodeHex", c.rawCodeHex)
        m.putDouble("frequencyMHz", c.frequencyMHz)
        m.putInt("repeatCount", c.repeatCount)
        m.putDouble("learnedAt", c.learnedAt.toDouble())
        m.putDouble("lastUsedAt", c.lastUsedAt.toDouble())
        m.putBoolean("verified", c.verified)
        return m
    }

    private fun commandListToArray(list: List<LearnedCommand>): WritableArray {
        val a = Arguments.createArray()
        list.forEach { a.pushMap(learnedCommandToMap(it)) }
        return a
    }


    private fun remoteProfileToMap(p: RemoteProfile): WritableMap {
        val m = Arguments.createMap()
        m.putString("id", p.id)
        m.putString("name", p.name)
        m.putDouble("createdAt", p.createdAt.toDouble())
        m.putDouble("updatedAt", p.updatedAt.toDouble())
        return m
    }

    private fun remoteProfileListToArray(list: List<RemoteProfile>): WritableArray {
        val a = Arguments.createArray()
        list.forEach { a.pushMap(remoteProfileToMap(it)) }
        return a
    }

    private fun rfFreqToMap(r: RfFrequencyResult): WritableMap {
        val m = Arguments.createMap()
        m.putBoolean("found", r.found)
        m.putDouble("frequencyMHz", r.frequencyMHz)
        m.putString("rawHex", r.rawHex)
        return m
    }

    private fun rfPacketToMap(r: RfPacketResult): WritableMap {
        val m = Arguments.createMap()
        m.putBoolean("found", r.found)
        m.putString("rawHex", r.rawHex)
        m.putString("code", if (r.code != null) Base64.encodeToString(r.code, Base64.NO_WRAP) else "")
        m.putString("codeHex", if (r.code != null) blBytesToHex(r.code) else "")
        m.putDouble("frequencyMHz", r.frequencyMHz)
        return m
    }

    @ReactMethod
    fun initializeSdk(promise: Promise) {
        executor.execute {
            try {
                adapter.initialize(reactContext)
                promise.resolve(null)
            } catch (e: Exception) {
                promise.reject("INIT_FAILED", e.message ?: "initializeSdk failed", e)
            }
        }
    }

    @ReactMethod
    fun startDiscovery(promise: Promise) {
        executor.execute {
            try {
                val m = Arguments.createMap()
                m.putString("status", "discovering")
                promise.resolve(m)
            } catch (e: Exception) {
                promise.reject("DISCOVERY_FAILED", e.message ?: "startDiscovery failed", e)
            }
        }
        val onDevice: (BroadLinkDevice) -> Unit = { d -> sendEvent(EVENT_DEVICE_FOUND, deviceToMap(d)) }
        val onComplete: (List<BroadLinkDevice>) -> Unit = { list ->
            val m = Arguments.createMap()
            m.putString("status", "complete")
            m.putInt("count", list.size)
            sendEvent(EVENT_DISCOVERY_COMPLETE, m)
        }
        try {
            adapter.startDiscovery(DISCOVERY_MS, onDevice, onComplete)
        } catch (e: Exception) {
            Log.e(TAG, "startDiscovery launch failed: ${e.message}")
        }
    }

    @ReactMethod
    fun stopDiscovery(promise: Promise) {
        executor.execute {
            try {
                adapter.stopDiscovery()
                promise.resolve(null)
            } catch (e: Exception) {
                promise.reject("STOP_FAILED", e.message ?: "stopDiscovery failed", e)
            }
        }
    }

    @ReactMethod
    fun pairDevice(did: String, promise: Promise) {
        executor.execute {
            try {
                val a = adapter.pair(did)
                val m = Arguments.createMap()
                m.putString("did", a.did)
                m.putString("mac", a.mac)
                m.putString("ip", a.ip)
                m.putInt("controlId", a.controlId)
                m.putString("controlKey", a.controlKey)
                promise.resolve(m)
            } catch (e: Exception) {
                promise.reject("PAIR_FAILED", e.message ?: "pairDevice failed", e)
            }
        }
    }

    @ReactMethod
    fun learnPowerIr(promise: Promise) {
        executor.execute {
            try {
                promise.resolve(commandToMap(adapter.learnPowerIr()))
            } catch (e: Exception) {
                promise.reject("LEARN_IR_FAILED", e.message ?: "learnPowerIr failed", e)
            }
        }
    }

    @ReactMethod
    fun learnPowerRf(promise: Promise) {
        executor.execute {
            try {
                promise.resolve(commandToMap(adapter.learnPowerRf()))
            } catch (e: Exception) {
                promise.reject("LEARN_RF_FAILED", e.message ?: "learnPowerRf failed", e)
            }
        }
    }

    // ---- granular RF learn steps (A-E) ----
    @ReactMethod
    fun rfStartSweep(promise: Promise) {
        executor.execute {
            try {
                promise.resolve(adapter.rfStartSweep())
            } catch (e: Exception) {
                promise.reject("RF_SWEEP_FAILED", e.message ?: "rfStartSweep failed", e)
            }
        }
    }

    @ReactMethod
    fun rfCheckFrequency(promise: Promise) {
        executor.execute {
            try {
                promise.resolve(rfFreqToMap(adapter.rfCheckFrequency()))
            } catch (e: Exception) {
                promise.reject("RF_CHECK_FAILED", e.message ?: "rfCheckFrequency failed", e)
            }
        }
    }

    @ReactMethod
    fun rfEnterFind(frequency: Double, promise: Promise) {
        executor.execute {
            try {
                promise.resolve(adapter.rfEnterFind(frequency))
            } catch (e: Exception) {
                promise.reject("RF_ENTER_FIND_FAILED", e.message ?: "rfEnterFind failed", e)
            }
        }
    }

    @ReactMethod
    fun rfReadPacket(timeoutMs: Int, promise: Promise) {
        executor.execute {
            try {
                promise.resolve(rfPacketToMap(adapter.rfReadPacket(timeoutMs.toLong())))
            } catch (e: Exception) {
                promise.reject("RF_READ_FAILED", e.message ?: "rfReadPacket failed", e)
            }
        }
    }

    @ReactMethod
    fun rfForceLearn(frequency: Double, timeoutMs: Int, promise: Promise) {
        executor.execute {
            try {
                promise.resolve(rfPacketToMap(adapter.rfForceLearn(frequency, timeoutMs.toLong())))
            } catch (e: Exception) {
                promise.reject("RF_FORCE_FAILED", e.message ?: "rfForceLearn failed", e)
            }
        }
    }

    @ReactMethod
    fun sendRfRepeated(code: String, frequency: Double, repeat: Int, gapMs: Int, promise: Promise) {
        executor.execute {
            try {
                promise.resolve(adapter.sendRfRepeated(code, frequency, repeat, gapMs))
            } catch (e: Exception) {
                promise.reject("RF_SEND_REPEATED_FAILED", e.message ?: "sendRfRepeated failed", e)
            }
        }
    }

    @ReactMethod
    fun getRfRawLog(promise: Promise) {
        executor.execute {
            try {
                promise.resolve(adapter.getRfRawLog().joinToString("\n"))
            } catch (e: Exception) {
                promise.reject("RF_RAW_LOG_FAILED", e.message ?: "getRfRawLog failed", e)
            }
        }
    }

    @ReactMethod
    fun clearRfRawLog(promise: Promise) {
        executor.execute {
            try {
                adapter.clearRfRawLog()
                promise.resolve(null)
            } catch (e: Exception) {
                promise.reject("RF_CLEAR_LOG_FAILED", e.message ?: "clearRfRawLog failed", e)
            }
        }
    }

    // ---- BedFan remote profile: per-button learned RF commands + settings ----

    /** Learn a named RF button at a fixed frequency; returns the persisted LearnedCommand map. */
    @ReactMethod
    fun learnRfCommand(buttonName: String, frequency: Double, promise: Promise) {
        executor.execute {
            try {
                adapter.learnRfCommand(buttonName, frequency)
                val lc = adapter.getLearnedCommand(buttonName)
                promise.resolve(if (lc != null) learnedCommandToMap(lc) else null)
            } catch (e: Exception) {
                promise.reject("LEARN_RF_CMD_FAILED", e.message ?: "learnRfCommand failed", e)
            }
        }
    }

    /** Send an already-learned named RF button (repeatCount x, 150 ms gap). Returns true on success. */
    @ReactMethod
    fun sendRfCommandForButton(buttonName: String, promise: Promise) {
        executor.execute {
            try {
                promise.resolve(adapter.sendRfCommandForButton(buttonName))
            } catch (e: Exception) {
                promise.reject("SEND_RF_CMD_FAILED", e.message ?: "sendRfCommandForButton failed", e)
            }
        }
    }

    @ReactMethod
    fun getLearnedCommands(promise: Promise) {
        executor.execute {
            try {
                promise.resolve(commandListToArray(adapter.getLearnedCommands()))
            } catch (e: Exception) {
                promise.reject("GET_CMDS_FAILED", e.message ?: "getLearnedCommands failed", e)
            }
        }
    }

    @ReactMethod
    fun getSettings(promise: Promise) {
        executor.execute {
            try {
                val (freq, repeat) = adapter.getSettings()
                val m = Arguments.createMap()
                m.putDouble("frequencyMHz", freq)
                m.putInt("repeatCount", repeat)
                promise.resolve(m)
            } catch (e: Exception) {
                promise.reject("GET_SETTINGS_FAILED", e.message ?: "getSettings failed", e)
            }
        }
    }

    @ReactMethod
    fun saveSettings(frequency: Double, repeatCount: Int, promise: Promise) {
        executor.execute {
            try {
                adapter.saveSettings(frequency, repeatCount)
                promise.resolve(null)
            } catch (e: Exception) {
                promise.reject("SAVE_SETTINGS_FAILED", e.message ?: "saveSettings failed", e)
            }
        }
    }

    @ReactMethod
    fun setCommandVerified(buttonName: String, verified: Boolean, promise: Promise) {
        executor.execute {
            try {
                adapter.setCommandVerified(buttonName, verified)
                promise.resolve(null)
            } catch (e: Exception) {
                promise.reject("SET_VERIFIED_FAILED", e.message ?: "setCommandVerified failed", e)
            }
        }
    }

    @ReactMethod
    fun updateDeviceIp(ip: String, promise: Promise) {
        executor.execute {
            try {
                adapter.updateDeviceIp(ip)
                promise.resolve(null)
            } catch (e: Exception) {
                promise.reject("UPDATE_IP_FAILED", e.message ?: "updateDeviceIp failed", e)
            }
        }
    }

    @ReactMethod
    fun clearLearnedCommands(promise: Promise) {
        executor.execute {
            try {
                adapter.clearLearnedCommands()
                promise.resolve(null)
            } catch (e: Exception) {
                promise.reject("CLEAR_CMDS_FAILED", e.message ?: "clearLearnedCommands failed", e)
            }
        }
    }

    /**
     * Combined startup profile. Returns { device, commands[], settings } so the
     * app can open the Remote screen directly when a device + Power command are
     * already persisted, or fall back to Setup otherwise -- without re-pairing
     * or re-learning.
     */
    @ReactMethod
    fun loadProfile(promise: Promise) {
        executor.execute {
            try {
                val m = Arguments.createMap()
                val d = adapter.getStoredDevice()
                if (d == null) {
                    m.putNull("device")
                } else {
                    val dm = Arguments.createMap()
                    dm.putString("did", d.did)
                    dm.putString("mac", d.mac)
                    dm.putString("ip", d.ip)
                    dm.putInt("port", d.port)
                    dm.putInt("deviceType", d.deviceType)
                    dm.putString("name", d.name)
                    dm.putInt("controlId", d.controlId)
                    dm.putString("controlKey", d.controlKey)
                    dm.putBoolean("isAuthenticated", d.isAuthenticated)
                    m.putMap("device", dm)
                }
                m.putArray("commands", commandListToArray(adapter.getLearnedCommands()))
                val (freq, repeat) = adapter.getSettings()
                val sm = Arguments.createMap()
                sm.putDouble("frequencyMHz", freq)
                sm.putInt("repeatCount", repeat)
                m.putMap("settings", sm)
                m.putArray("remotes", remoteProfileListToArray(adapter.getRemoteProfiles()))
                m.putMap("currentRemote", remoteProfileToMap(adapter.getCurrentRemoteProfile()))
                promise.resolve(m)
            } catch (e: Exception) {
                promise.reject("LOAD_PROFILE_FAILED", e.message ?: "loadProfile failed", e)
            }
        }
    }

    @ReactMethod
    fun getRemoteProfiles(promise: Promise) {
        executor.execute {
            try {
                val m = Arguments.createMap()
                m.putArray("remotes", remoteProfileListToArray(adapter.getRemoteProfiles()))
                m.putMap("currentRemote", remoteProfileToMap(adapter.getCurrentRemoteProfile()))
                promise.resolve(m)
            } catch (e: Exception) {
                promise.reject("GET_REMOTES_FAILED", e.message ?: "getRemoteProfiles failed", e)
            }
        }
    }

    @ReactMethod
    fun createRemoteProfile(name: String, promise: Promise) {
        executor.execute {
            try {
                val p = adapter.createRemoteProfile(name)
                val m = Arguments.createMap()
                m.putMap("remote", remoteProfileToMap(p))
                m.putArray("commands", commandListToArray(adapter.getLearnedCommands()))
                promise.resolve(m)
            } catch (e: Exception) {
                promise.reject("CREATE_REMOTE_FAILED", e.message ?: "createRemoteProfile failed", e)
            }
        }
    }

    @ReactMethod
    fun selectRemoteProfile(remoteId: String, promise: Promise) {
        executor.execute {
            try {
                val p = adapter.selectRemoteProfile(remoteId)
                if (p == null) {
                    promise.resolve(null)
                    return@execute
                }
                val m = Arguments.createMap()
                m.putMap("remote", remoteProfileToMap(p))
                m.putArray("commands", commandListToArray(adapter.getLearnedCommands()))
                promise.resolve(m)
            } catch (e: Exception) {
                promise.reject("SELECT_REMOTE_FAILED", e.message ?: "selectRemoteProfile failed", e)
            }
        }
    }

    @ReactMethod
    fun renameRemoteProfile(remoteId: String, name: String, promise: Promise) {
        executor.execute {
            try {
                val p = adapter.renameRemoteProfile(remoteId, name)
                promise.resolve(if (p != null) remoteProfileToMap(p) else null)
            } catch (e: Exception) {
                promise.reject("RENAME_REMOTE_FAILED", e.message ?: "renameRemoteProfile failed", e)
            }
        }
    }

    @ReactMethod
    fun deleteRemoteProfile(remoteId: String, promise: Promise) {
        executor.execute {
            try {
                val ok = adapter.deleteRemoteProfile(remoteId)
                val m = Arguments.createMap()
                m.putBoolean("deleted", ok)
                m.putArray("remotes", remoteProfileListToArray(adapter.getRemoteProfiles()))
                m.putMap("currentRemote", remoteProfileToMap(adapter.getCurrentRemoteProfile()))
                m.putArray("commands", commandListToArray(adapter.getLearnedCommands()))
                promise.resolve(m)
            } catch (e: Exception) {
                promise.reject("DELETE_REMOTE_FAILED", e.message ?: "deleteRemoteProfile failed", e)
            }
        }
    }

    @ReactMethod
    fun sendPowerCommand(code: String, commandType: String, frequency: Double, promise: Promise) {
        executor.execute {
            try {
                val ok = adapter.sendPower(code, commandType, frequency)
                promise.resolve(ok)
            } catch (e: Exception) {
                promise.reject("SEND_FAILED", e.message ?: "sendPowerCommand failed", e)
            }
        }
    }

    @ReactMethod
    fun getStoredDeviceInfo(promise: Promise) {
        executor.execute {
            try {
                val d = adapter.getStoredDevice()
                if (d == null) {
                    promise.resolve(null)
                    return@execute
                }
                val m = Arguments.createMap()
                m.putString("did", d.did)
                m.putString("mac", d.mac)
                m.putString("ip", d.ip)
                m.putInt("port", d.port)
                m.putInt("deviceType", d.deviceType)
                m.putString("name", d.name)
                m.putInt("controlId", d.controlId)
                m.putString("controlKey", d.controlKey)
                promise.resolve(m)
            } catch (e: Exception) {
                promise.reject("GET_STORED_FAILED", e.message ?: "getStoredDeviceInfo failed", e)
            }
        }
    }

    @ReactMethod
    fun getStoredPowerCommand(promise: Promise) {
        executor.execute {
            try {
                val c = adapter.getStoredPowerCommand()
                if (c == null) {
                    promise.resolve(null)
                    return@execute
                }
                promise.resolve(commandToMap(c))
            } catch (e: Exception) {
                promise.reject("GET_POWER_FAILED", e.message ?: "getStoredPowerCommand failed", e)
            }
        }
    }

    @ReactMethod
    fun setStrategy(strategy: String, promise: Promise) {
        try {
            when (strategy.lowercase()) {
                "local", "raw" -> { adapter = LocalProtocolAdapter(); promise.resolve("local") }
                "official", "script", "sdk" -> { adapter = OfficialSdkAdapter(); promise.resolve("official") }
                else -> { adapter = LocalProtocolAdapter(); promise.resolve("local") }
            }
        } catch (e: Exception) {
            promise.reject("SET_STRATEGY_FAILED", e.message, e)
        }
    }

    @ReactMethod
    fun debugKeyInfo(promise: Promise) {
        executor.execute {
            try {
                promise.resolve(adapter.debugKeyInfo())
            } catch (e: Exception) {
                promise.reject("DEBUG_FAILED", e.message, e)
            }
        }
    }

    @ReactMethod
    fun resetSetup(promise: Promise) {
        executor.execute {
            try {
                adapter.reset()
                promise.resolve(null)
            } catch (e: Exception) {
                promise.reject("RESET_FAILED", e.message ?: "resetSetup failed", e)
            }
        }
    }

    // ---- Wi-Fi provisioning (AP mode) -- no SDK, no licence ----

    @ReactMethod
    fun getCurrentWifiInfo(promise: Promise) {
        executor.execute {
            try {
                val info = adapter.getCurrentWifi(reactContext)
                val m = Arguments.createMap()
                m.putString("ssid", info.ssid)
                m.putString("bssid", info.bssid)
                m.putString("ip", info.ip)
                m.putString("gateway", info.gateway)
                m.putBoolean("isBroadLinkAp", info.isBroadLinkAp)
                m.putBoolean("is5GHz", info.is5GHz)
                m.putBoolean("canReadSsid", info.canReadSsid)
                m.putInt("frequencyMHz", info.frequencyMHz)
                promise.resolve(m)
            } catch (e: Exception) {
                promise.reject("WIFI_INFO_FAILED", e.message ?: "getCurrentWifiInfo failed", e)
            }
        }
    }

    @ReactMethod
    fun openWifiSettings(promise: Promise) {
        try {
            val intent = Intent(Settings.ACTION_WIFI_SETTINGS)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val activity = reactContext.currentActivity
            if (activity != null) {
                activity.startActivity(intent)
            } else {
                reactContext.applicationContext.startActivity(intent)
            }
            promise.resolve(null)
        } catch (e: Exception) {
            promise.reject("WIFI_SETTINGS_FAILED", e.message ?: "openWifiSettings failed", e)
        }
    }

    @ReactMethod
    fun isConnectedToBroadLinkAp(promise: Promise) {
        executor.execute {
            try {
                promise.resolve(adapter.isConnectedToBroadLinkAp(reactContext))
            } catch (e: Exception) {
                promise.reject("AP_CHECK_FAILED", e.message ?: "isConnectedToBroadLinkAp failed", e)
            }
        }
    }

    @ReactMethod
    fun provisionBroadLinkWifi(ssid: String, password: String, securityType: String, promise: Promise) {
        executor.execute {
            try {
                val r = adapter.provisionWifi(ssid, password, securityType)
                val m = Arguments.createMap()
                m.putBoolean("sent", r.sent)
                m.putBoolean("leftAp", r.leftAp)
                m.putString("ssid", r.ssid)            // password is intentionally NOT returned
                m.putString("securityType", r.securityType)
                Log.i(TAG, "Provisioning completed for SSID '${r.ssid}' (password not logged)")
                promise.resolve(m)
            } catch (e: Exception) {
                promise.reject("PROVISION_FAILED", e.message ?: "provisionBroadLinkWifi failed", e)
            }
        }
    }

    @ReactMethod
    fun waitForRoomWifiReconnect(targetSsid: String, promise: Promise) {
        executor.execute {
            try {
                promise.resolve(adapter.waitForRoomNetwork(targetSsid))
            } catch (e: Exception) {
                promise.reject("ROOM_WAIT_FAILED", e.message ?: "waitForRoomWifiReconnect failed", e)
            }
        }
    }

    @ReactMethod
    fun discoverAfterProvisioning(promise: Promise) {
        executor.execute {
            try {
                val d = adapter.discoverAfterProvisioning()
                if (d == null) {
                    promise.resolve(null)
                    return@execute
                }
                promise.resolve(deviceToMap(d))
            } catch (e: Exception) {
                promise.reject("DISCOVER_AFTER_PROV_FAILED", e.message ?: "discoverAfterProvisioning failed", e)
            }
        }
    }

    @ReactMethod
    fun discoverAtIp(ip: String, promise: Promise) {
        executor.execute {
            try {
                val d = adapter.discoverAtIp(ip)
                if (d == null) {
                    promise.resolve(null)
                    return@execute
                }
                promise.resolve(deviceToMap(d))
            } catch (e: Exception) {
                promise.reject("DISCOVER_AT_IP_FAILED", e.message ?: "discoverAtIp failed", e)
            }
        }
    }

    // Required by the new React Native architecture event system.
    @ReactMethod
    fun addListener(eventName: String) {}

    @ReactMethod
    fun removeListeners(count: Int) {}

    companion object {
        const val EVENT_DEVICE_FOUND = "BroadLinkDeviceFound"
        const val EVENT_DISCOVERY_COMPLETE = "BroadLinkDiscoveryComplete"
        const val DISCOVERY_MS = 12000L
        private const val TAG = "BroadLinkNativeModule"
    }
}
