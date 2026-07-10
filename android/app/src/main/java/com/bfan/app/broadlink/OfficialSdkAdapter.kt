package com.bfan.app.broadlink

import android.content.Context
import com.bfan.app.broadlink.local.RfFrequencyResult
import com.bfan.app.broadlink.local.RfPacketResult

/**
 * RESERVED adapter -- intentionally DISABLED in the bFan MVP.
 *
 * This is the seam where a future BroadLink App SDK (BLLetCore) integration
 * would live, should the project ever choose to use it. Per the current decision
 * we do NOT use the official SDK (no licence, no JitPack token, no modification
 * / bypass): the MVP talks to the RM directly via [LocalProtocolAdapter].
 *
 * Every method therefore throws [BroadLinkException.ERR_NOT_SUPPORTED] so that
 * any accidental use surfaces a clear, actionable error instead of a silent no-op.
 */
class OfficialSdkAdapter : BroadLinkAdapter {
    private fun unsupported(): Nothing = throw BroadLinkException(
        BroadLinkException.ERR_NOT_SUPPORTED,
        "OfficialSdkAdapter is reserved for a FUTURE BroadLink App SDK integration and is DISABLED in " +
            "the bFan MVP. The MVP uses LocalProtocolAdapter (direct UDP LAN protocol, no licence)."
    )
    override fun initialize(context: Context) = unsupported()
    override fun startDiscovery(durationMs: Long, onDeviceFound: (BroadLinkDevice) -> Unit, onComplete: ((List<BroadLinkDevice>) -> Unit)?) = unsupported()
    override fun stopDiscovery() = unsupported()
    override fun pair(did: String): BroadLinkAuthResult = unsupported()
    override fun learnPowerIr(): BroadLinkCommand = unsupported()
    override fun learnPowerRf(): BroadLinkCommand = unsupported()
    override fun rfStartSweep(): String = unsupported()
    override fun rfCheckFrequency(): RfFrequencyResult = unsupported()
    override fun rfEnterFind(frequency: Double): String = unsupported()
    override fun rfReadPacket(timeoutMs: Long): RfPacketResult = unsupported()
    override fun rfForceLearn(frequency: Double, timeoutMs: Long): RfPacketResult = unsupported()
    override fun clearRfRawLog() = unsupported()
    override fun getRfRawLog(): List<String> = unsupported()
    override fun sendRfRepeated(code: String, frequency: Double, repeat: Int, gapMs: Int): Boolean = unsupported()
    override fun sendPower(code: String, commandType: String, frequency: Double): Boolean = unsupported()
    override fun getCurrentWifi(context: Context): WifiInfoResult = unsupported()
    override fun isConnectedToBroadLinkAp(context: Context): Boolean = unsupported()
    override fun provisionWifi(ssid: String, password: String, securityType: String): ProvisionResult = unsupported()
    override fun waitForRoomNetwork(targetSsid: String): Boolean = unsupported()
    override fun discoverAfterProvisioning(): BroadLinkDevice? = unsupported()
    override fun discoverAtIp(ip: String): BroadLinkDevice? = unsupported()
    override fun getStoredDevice(): BroadLinkDevice? = unsupported()
    override fun getStoredPowerCommand(): BroadLinkCommand? = unsupported()
    // ---- BedFan remote profile (per-button RF commands + settings) ----
    override fun learnRfCommand(buttonName: String, frequency: Double): BroadLinkCommand = unsupported()
    override fun sendRfCommandForButton(buttonName: String): Boolean = unsupported()
    override fun getLearnedCommands(): List<LearnedCommand> = unsupported()
    override fun getLearnedCommand(buttonName: String): LearnedCommand? = unsupported()
    override fun getSettings(): Pair<Double, Int> = unsupported()
    override fun saveSettings(frequency: Double, repeatCount: Int) = unsupported()
    override fun setCommandVerified(buttonName: String, verified: Boolean) = unsupported()
    override fun updateDeviceIp(ip: String) = unsupported()
    override fun clearLearnedCommands() = unsupported()
    override fun getRemoteProfiles(): List<RemoteProfile> = unsupported()
    override fun getCurrentRemoteProfile(): RemoteProfile = unsupported()
    override fun createRemoteProfile(name: String): RemoteProfile = unsupported()
    override fun selectRemoteProfile(remoteId: String): RemoteProfile? = unsupported()
    override fun renameRemoteProfile(remoteId: String, name: String): RemoteProfile? = unsupported()
    override fun deleteRemoteProfile(remoteId: String): Boolean = unsupported()
    override fun reset() = unsupported()
    override fun debugKeyInfo(): String = unsupported()
}
