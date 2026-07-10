package com.bfan.app.broadlink

import android.content.Context
import android.util.Base64
import android.util.Log
import com.bfan.app.broadlink.local.BroadLinkLocalProtocolManager
import com.bfan.app.broadlink.local.RfFrequencyResult
import com.bfan.app.broadlink.local.RfPacketResult

/**
 * ACTIVE adapter for the bFan MVP.
 *
 * Implements [BroadLinkAdapter] by delegating discovery/auth to
 * [BroadLinkLocalProtocolManager] (the direct UDP LAN protocol -- no SDK, no
 * licence) and orchestrating the learn/send flows from its granular methods:
 *
 *   learnPowerIr -> enterIrLearningMode + poll readLearnedIrCode
 *   learnPowerRf -> startRfFrequencySweep + poll checkRfFrequency
 *                   + enterRfLearningMode + poll readLearnedRfCode
 *   sendPower    -> sendIrCode / sendRfCode
 */
class LocalProtocolAdapter : BroadLinkAdapter {

    private val manager = BroadLinkLocalProtocolManager()
    private val TAG = "LocalProtocolAdapter"

    private val IR_TIMEOUT_MS = 30000L
    private val RF_SWEEP_TIMEOUT_MS = 30000L // req 6: increase sweep timeout to 30s
    private val RF_CAPTURE_TIMEOUT_MS = 20000L
    private val POLL_MS = 1000L
    private val RF_POLL_MS = 400L // req 7: check every 300-500 ms

    override fun initialize(context: Context) = manager.initialize(context)

    override fun startDiscovery(
        durationMs: Long,
        onDeviceFound: (BroadLinkDevice) -> Unit,
        onComplete: ((List<BroadLinkDevice>) -> Unit)?
    ) = manager.startDiscovery(onDeviceFound, durationMs, onComplete)

    override fun stopDiscovery() = manager.stopDiscovery()

    override fun pair(did: String): BroadLinkAuthResult {
        val device = manager.getDiscovered(did)
            ?: throw BroadLinkException(
                BroadLinkException.ERR_NO_DEVICE,
                "Device '$did' was not found in discovery results. Run startDiscovery() and wait for it to appear first."
            )
        return manager.authenticate(device)
    }

    override fun learnPowerIr(): BroadLinkCommand {
        val device = manager.requireActive()
        Log.i(TAG, "learnPowerIr: started for ${device.did}")
        manager.enterIrLearningMode(device)
        val code = poll({ manager.readLearnedIrCode(device) }, IR_TIMEOUT_MS)
            ?: throw BroadLinkException(
                BroadLinkException.ERR_LEARN_TIMEOUT,
                "IR learn timed out (no signal captured). Point the fan's IR remote at the RM and press POWER."
            )
        Log.i(TAG, "learnPowerIr: captured ${code.size} bytes")
        return manager.makeCommand(device, "Power", "IR", code, 0.0)
    }

    override fun learnPowerRf(): BroadLinkCommand {
        val device = manager.requireActive()
        Log.i(TAG, "learnPowerRf: started for ${device.did}")
        manager.clearRfRawLog()
        // 1) Auto sweep up to 30s, polling every ~400ms (req 6 & 7).
        manager.startRfFrequencySweep(device)
        var freq = 0.0
        var locked = false
        val sweepDeadline = System.currentTimeMillis() + RF_SWEEP_TIMEOUT_MS
        while (System.currentTimeMillis() < sweepDeadline) {
            Thread.sleep(RF_POLL_MS)
            val r = manager.checkRfFrequency(device)
            if (r.found) { freq = r.frequencyMHz; locked = true; break }
        }
        if (locked) {
            // Capture at the swept frequency (req 2: do not rely only on auto sweep).
            val p = manager.rfForceLearn(device, freq, RF_CAPTURE_TIMEOUT_MS)
            if (p.found && p.code != null) {
                Log.i(TAG, "learnPowerRf: captured at swept freq ${freq} MHz")
                return manager.makeCommand(device, "Power", "RF", p.code, freq)
            }
            Log.w(TAG, "learnPowerRf: swept freq ${freq} MHz locked but capture failed; falling back to forced")
        } else {
            Log.w(TAG, "learnPowerRf: auto sweep did not lock; forcing 433.92 MHz")
        }
        // 2) Force 433.92 MHz (primary forced path, req 1).
        var p = manager.rfForceLearn(device, 433.92, RF_CAPTURE_TIMEOUT_MS)
        if (p.found && p.code != null) {
            Log.i(TAG, "learnPowerRf: captured at forced 433.92 MHz")
            return manager.makeCommand(device, "Power", "RF", p.code, 433.92)
        }
        // 3) Manual 315 MHz test only as secondary (req 9).
        Log.w(TAG, "learnPowerRf: 433.92 force failed; trying 315 MHz (secondary)")
        p = manager.rfForceLearn(device, 315.0, RF_CAPTURE_TIMEOUT_MS)
        if (p.found && p.code != null) {
            Log.i(TAG, "learnPowerRf: captured at forced 315 MHz")
            return manager.makeCommand(device, "Power", "RF", p.code, 315.0)
        }
        throw BroadLinkException(
            BroadLinkException.ERR_LEARN_TIMEOUT,
            "RF learn failed: auto sweep did not lock and forced 433.92/315 MHz capture returned no packet. " +
                "Compare with the official BroadLink app -- if it also cannot learn this remote, it is unsupported by RM4 Pro. " +
                "RF raw log: ${manager.getRfRawLog().joinToString(" | ")}"
        )
    }

    // ---- granular RF learn steps (req 4: A-E split, req 5: raw hex logging) ----
    override fun rfStartSweep(): String = manager.startRfFrequencySweep(manager.requireActive())
    override fun rfCheckFrequency(): RfFrequencyResult = manager.checkRfFrequency(manager.requireActive())
    override fun rfEnterFind(frequency: Double): String =
        manager.enterRfLearningMode(manager.requireActive(), frequency)
    override fun rfReadPacket(timeoutMs: Long): RfPacketResult =
        manager.rfReadPacket(manager.requireActive(), timeoutMs)
    override fun rfForceLearn(frequency: Double, timeoutMs: Long): RfPacketResult =
        manager.rfForceLearn(manager.requireActive(), frequency, timeoutMs)
    override fun clearRfRawLog() = manager.clearRfRawLog()
    override fun getRfRawLog(): List<String> = manager.getRfRawLog()

    /** Send an RF command repeatedly (req 8): same code N times with a gap. */
    override fun sendRfRepeated(code: String, frequency: Double, repeat: Int, gapMs: Int): Boolean {
        val device = manager.requireActive()
        val bytes = try {
            Base64.decode(code, Base64.NO_WRAP)
        } catch (e: Exception) {
            throw BroadLinkException(BroadLinkException.ERR_SEND, "RF code is not valid base64: ${e.message}")
        }
        if (bytes.isEmpty()) throw BroadLinkException(BroadLinkException.ERR_SEND, "RF code is empty")
        val n = if (repeat < 1) 1 else repeat
        Log.i(TAG, "sendRfRepeated: count=$n gapMs=$gapMs freq=$frequency")
        repeat(times = n) { i ->
            manager.sendRfCode(device, bytes, frequency)
            if (i < n - 1) Thread.sleep(gapMs.toLong())
        }
        return true
    }

    // ---- BedFan remote profile (per-button RF commands + settings) ----
    override fun learnRfCommand(buttonName: String, frequency: Double): BroadLinkCommand =
        manager.learnRfCommand(buttonName, frequency)
    override fun sendRfCommandForButton(buttonName: String): Boolean = manager.sendRfCommandForButton(buttonName)
    override fun getLearnedCommands(): List<LearnedCommand> = manager.getLearnedCommands()
    override fun getLearnedCommand(buttonName: String): LearnedCommand? = manager.getLearnedCommand(buttonName)
    override fun getSettings(): Pair<Double, Int> = manager.getSettings()
    override fun saveSettings(frequency: Double, repeatCount: Int) {
        manager.saveSettings(frequency, repeatCount)
    }
    override fun setCommandVerified(buttonName: String, verified: Boolean) {
        manager.setCommandVerified(buttonName, verified)
    }
    override fun updateDeviceIp(ip: String) {
        manager.updateDeviceIp(ip)
    }
    override fun clearLearnedCommands() {
        manager.clearLearnedCommands()
    }

    override fun getRemoteProfiles(): List<RemoteProfile> = manager.getRemoteProfiles()
    override fun getCurrentRemoteProfile(): RemoteProfile = manager.getCurrentRemoteProfile()
    override fun createRemoteProfile(name: String): RemoteProfile = manager.createRemoteProfile(name)
    override fun selectRemoteProfile(remoteId: String): RemoteProfile? = manager.selectRemoteProfile(remoteId)
    override fun renameRemoteProfile(remoteId: String, name: String): RemoteProfile? = manager.renameRemoteProfile(remoteId, name)
    override fun deleteRemoteProfile(remoteId: String): Boolean = manager.deleteRemoteProfile(remoteId)

    override fun sendPower(code: String, commandType: String, frequency: Double): Boolean {
        val device = manager.requireActive()
        val bytes = try {
            Base64.decode(code, Base64.NO_WRAP)
        } catch (e: Exception) {
            throw BroadLinkException(BroadLinkException.ERR_SEND, "Power code is not valid base64: ${e.message}")
        }
        if (bytes.isEmpty()) throw BroadLinkException(BroadLinkException.ERR_SEND, "Power code is empty")
        Log.i(TAG, "sendPower: started (commandType=$commandType)")
        return try {
            if (commandType.equals("RF", true)) manager.sendRfCode(device, bytes, frequency)
            else manager.sendIrCode(device, bytes)
            Log.i(TAG, "sendPower: success")
            true
        } catch (e: Exception) {
            Log.e(TAG, "sendPower: failed: ${e.message}")
            throw e
        }
    }

    override fun getCurrentWifi(context: Context): WifiInfoResult = manager.getCurrentWifiInfo(context)
    override fun isConnectedToBroadLinkAp(context: Context): Boolean = manager.isConnectedToBroadLinkSetupAp(context)
    override fun provisionWifi(ssid: String, password: String, securityType: String): ProvisionResult =
        manager.provisionWifiApMode(ssid, password, securityType)
    override fun waitForRoomNetwork(targetSsid: String): Boolean = manager.waitForRoomNetwork(targetSsid)
    override fun discoverAfterProvisioning(): BroadLinkDevice? = manager.discoverAfterProvisioning()
    override fun discoverAtIp(ip: String): BroadLinkDevice? = manager.discoverAtIp(ip)

    override fun getStoredDevice(): BroadLinkDevice? = manager.getStoredDevice()
    override fun getStoredPowerCommand(): BroadLinkCommand? = manager.getStoredPowerCommand()
    override fun reset() = manager.reset()
    override fun debugKeyInfo(): String = manager.debugKeyInfo()

    private fun poll(produce: () -> ByteArray?, timeoutMs: Long): ByteArray? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(POLL_MS)
            val got = produce()
            if (got != null && got.size > 4) return got
        }
        return null
    }
}
