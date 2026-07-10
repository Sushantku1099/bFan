package com.bfan.app.broadlink

import android.content.Context
import com.bfan.app.broadlink.local.RfFrequencyResult
import com.bfan.app.broadlink.local.RfPacketResult

/**
 * Abstraction over "how bFan talks to a BroadLink RM".
 *
 * Two implementations exist:
 *  - [LocalProtocolAdapter]  -> ACTIVE in the MVP. Direct UDP LAN protocol,
 *    no BroadLink SDK, no licence, no cloud.
 *  - [OfficialSdkAdapter]     -> reserved for a FUTURE BroadLink App SDK
 *    integration; intentionally disabled in the MVP (throws on use).
 *
 * The React Native [BroadLinkNativeModule] talks only to this interface, so the
 * backend can be swapped without touching the JS contract.
 */
interface BroadLinkAdapter {
    fun initialize(context: Context)
    fun startDiscovery(
        durationMs: Long,
        onDeviceFound: (BroadLinkDevice) -> Unit,
        onComplete: ((List<BroadLinkDevice>) -> Unit)? = null
    )
    fun stopDiscovery()
    fun pair(did: String): BroadLinkAuthResult
    fun learnPowerIr(): BroadLinkCommand
    fun learnPowerRf(): BroadLinkCommand
    // granular RF learn steps (A-E) + raw-hex logging
    fun rfStartSweep(): String
    fun rfCheckFrequency(): RfFrequencyResult
    fun rfEnterFind(frequency: Double): String
    fun rfReadPacket(timeoutMs: Long): RfPacketResult
    fun rfForceLearn(frequency: Double, timeoutMs: Long): RfPacketResult
    fun clearRfRawLog()
    fun getRfRawLog(): List<String>
    // repeated RF replay (req 8)
    fun sendRfRepeated(code: String, frequency: Double, repeat: Int, gapMs: Int): Boolean
    // ---- BedFan remote profile (per-button RF commands + settings) ----
    fun learnRfCommand(buttonName: String, frequency: Double): BroadLinkCommand
    fun sendRfCommandForButton(buttonName: String): Boolean
    fun getLearnedCommands(): List<LearnedCommand>
    fun getLearnedCommand(buttonName: String): LearnedCommand?
    fun getSettings(): Pair<Double, Int>
    fun saveSettings(frequency: Double, repeatCount: Int)
    fun setCommandVerified(buttonName: String, verified: Boolean)
    fun updateDeviceIp(ip: String)
    fun clearLearnedCommands()
    fun getRemoteProfiles(): List<RemoteProfile>
    fun getCurrentRemoteProfile(): RemoteProfile
    fun createRemoteProfile(name: String): RemoteProfile
    fun selectRemoteProfile(remoteId: String): RemoteProfile?
    fun renameRemoteProfile(remoteId: String, name: String): RemoteProfile?
    fun deleteRemoteProfile(remoteId: String): Boolean
    fun sendPower(code: String, commandType: String, frequency: Double): Boolean
    fun getCurrentWifi(context: Context): WifiInfoResult
    fun isConnectedToBroadLinkAp(context: Context): Boolean
    fun provisionWifi(ssid: String, password: String, securityType: String): ProvisionResult
    fun waitForRoomNetwork(targetSsid: String): Boolean
    fun discoverAfterProvisioning(): BroadLinkDevice?
    fun discoverAtIp(ip: String): BroadLinkDevice?
    fun getStoredDevice(): BroadLinkDevice?
    fun getStoredPowerCommand(): BroadLinkCommand?
    fun reset()
    fun debugKeyInfo(): String
}
