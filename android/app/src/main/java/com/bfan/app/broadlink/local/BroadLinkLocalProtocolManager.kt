package com.bfan.app.broadlink.local

import android.content.Context
import android.net.wifi.WifiManager
import android.net.DhcpInfo
import android.util.Base64
import android.util.Log
import com.bfan.app.broadlink.BroadLinkAuthResult
import com.bfan.app.broadlink.BroadLinkCommand
import com.bfan.app.broadlink.BroadLinkDevice
import com.bfan.app.broadlink.BroadLinkException
import com.bfan.app.broadlink.Framing
import com.bfan.app.broadlink.LearnedCommand
import com.bfan.app.broadlink.LocalDeviceStore
import com.bfan.app.broadlink.ProvisionResult
import com.bfan.app.broadlink.RemoteProfile
import com.bfan.app.broadlink.WifiInfoResult
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.Calendar
import java.util.Random
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/**
 * Direct, licence-free BroadLink LAN protocol engine for the bFan MVP (Sprint 1).
 *
 * Talks to a BroadLink RM (RM4 Pro / RM4 mini / RM2 / RM mini) over raw UDP only
 * -- NO BroadLink App SDK, NO licence, NO cloud, NO root. Faithful Kotlin port of
 * the reverse-engineered python-broadlink protocol (protocol.md):
 *
 *   - AES-128-CBC, IV = 562e17996d093d28ddb3ba695a2e6f58 (constant)
 *   - pre-auth key = 097628343fe99e23765c1513accf8b02 (constant)
 *   - packet checksum = (0xBEAF + sum of all bytes) & 0xFFFF
 *   - discovery: 48-byte UDP broadcast to :80 -> devtype@0x34, mac@0x3a
 *   - auth (pair): command 0x65 -> id@decrypted[0:4], key@decrypted[4:20]
 *   - RM control: command 0x6A, sub-commands:
 *        0x02 send, 0x03 enter IR learn, 0x04 read learned,
 *        0x19 RF sweep, 0x1a RF check-freq, 0x1b RF find
 *   - RM4 family uses the "rmminib" framing (2-byte length prefix on the 0x6A
 *     body, 16-bit p_len on the response); older RM2/RM-mini use "rmmini".
 *     Framing is auto-selected from devtype.
 *
 * The methods here are deliberately granular; [com.bfan.app.broadlink
 * .LocalProtocolAdapter] orchestrates them into the higher-level learn/send
 * flows the React bridge expects.
 */
class BroadLinkLocalProtocolManager {

    private val TAG = "BroadLinkLocal"
    private val EMPTY = ByteArray(0)
    private val count = AtomicInteger(Random().nextInt(0x7FFF) + 0x8000)

    private var appContext: Context? = null
    private var store: LocalDeviceStore? = null
    @Volatile private var discoveryCancelled = false
    @Volatile private var discoveryThread: Thread? = null

    private val discovered = LinkedHashMap<String, BroadLinkDevice>() // keyed by did (== mac)
    @Volatile private var activeDevice: BroadLinkDevice? = null

    companion object {
        // ---- protocol constants (literal byte arrays, no runtime hex parsing) ----
        private val INIT_KEY = byteArrayOf(
            0x09.toByte(), 0x76.toByte(), 0x28.toByte(), 0x34.toByte(),
            0x3f.toByte(), 0xe9.toByte(), 0x9e.toByte(), 0x23.toByte(),
            0x76.toByte(), 0x5c.toByte(), 0x15.toByte(), 0x13.toByte(),
            0xac.toByte(), 0xcf.toByte(), 0x8b.toByte(), 0x02.toByte()
        )
        private val IV = byteArrayOf(
            0x56.toByte(), 0x2e.toByte(), 0x17.toByte(), 0x99.toByte(),
            0x6d.toByte(), 0x09.toByte(), 0x3d.toByte(), 0x28.toByte(),
            0xdd.toByte(), 0xb3.toByte(), 0xba.toByte(), 0x69.toByte(),
            0x5a.toByte(), 0x2e.toByte(), 0x6f.toByte(), 0x58.toByte()
        )
        private const val CKSUM_SEED = 0xBEAF
        private const val HEADER_LEN = 0x38
        private const val PORT = 80
        private const val BCAST = "255.255.255.255"

        private const val CMD_AUTH = 0x65
        private const val CMD_RM = 0x6A
        private const val SUB_ENTER_IR = 0x03
        private const val SUB_READ = 0x04
        private const val SUB_RF_SWEEP = 0x19
        private const val SUB_RF_CHECK_FREQ = 0x1a
        private const val SUB_RF_FIND = 0x1b
        private const val SUB_SEND = 0x02

        private const val DISCOVERY_DEFAULT_MS = 12000L
        private const val SEND_TIMEOUT_MS = 2500
        private const val SEND_RETRIES = 3
        private const val RF_POLL_MS = 400L // RF sweep/learn poll interval (req 7: 300-500 ms)
        private const val RF_LEARN_TIMEOUT_MS = 20000L // per-button RF capture
    }

    // ====================================================================
    // lifecycle
    // ====================================================================
    fun initialize(context: Context) {
        appContext = context.applicationContext
        store = LocalDeviceStore(appContext!!)
        store!!.getDevice()?.let {
            activeDevice = it
            discovered[it.did] = it
            Log.i(TAG, "initialize: restored paired device ${it.did} (${it.mac})")
        }
        Log.i(TAG, "initialize: local-protocol adapter ready (no licence required)")
    }

    // ====================================================================
    // discovery
    // ====================================================================
    fun startDiscovery(
        onDeviceFound: (BroadLinkDevice) -> Unit,
        durationMs: Long = DISCOVERY_DEFAULT_MS,
        onComplete: ((List<BroadLinkDevice>) -> Unit)? = null
    ) {
        discoveryCancelled = false
        discoveryThread = thread(name = "bfan-discovery") {
            try {
                runDiscovery(onDeviceFound, durationMs)
            } finally {
                onComplete?.invoke(discovered.values.toList())
            }
        }
        Log.i(TAG, "Discovery started (duration=${durationMs}ms)")
    }

    fun stopDiscovery() {
        discoveryCancelled = true
        discoveryThread?.interrupt()
        Log.i(TAG, "Discovery stopped")
    }

    fun getDiscovered(did: String): BroadLinkDevice? =
        discovered[did] ?: discovered.values.firstOrNull { it.mac.equals(did, true) }

    private fun runDiscovery(onDeviceFound: (BroadLinkDevice) -> Unit, durationMs: Long) {
        logWifiInfo()
        val socket = DatagramSocket()
        socket.soTimeout = 800
        socket.broadcast = true
        try {
            val localPort = socket.localPort
            val localIp = getLocalIpv4() ?: "0.0.0.0"
            val pkt = buildDiscoveryPacket(localIp, localPort)
            val targets = getBroadcastAddresses()
            val start = System.currentTimeMillis()
            val seen = LinkedHashSet<String>()
            while (!discoveryCancelled && System.currentTimeMillis() - start < durationMs) {
                for (t in targets) {
                    try {
                        socket.send(DatagramPacket(pkt, pkt.size, InetAddress.getByName(t), PORT))
                    } catch (e: Exception) {
                        Log.v(TAG, "discovery send to $t failed: ${e.message}")
                    }
                }
                val roundEnd = System.currentTimeMillis() + 1000L
                while (System.currentTimeMillis() < roundEnd && !discoveryCancelled) {
                    try {
                        val buf = ByteArray(1024)
                        val resp = DatagramPacket(buf, buf.size)
                        socket.receive(resp)
                        val dev = parseDiscoveryResponse(buf, resp.length, resp.address.hostAddress ?: "")
                        if (dev != null && seen.add(dev.did)) {
                            discovered[dev.did] = dev
                            Log.i(TAG, "Device found: ${dev.name} mac=${dev.mac} type=0x%04X ip=${dev.ip}".format(dev.deviceType))
                            onDeviceFound(dev)
                        }
                    } catch (e: SocketTimeoutException) {
                        break
                    } catch (e: Exception) {
                        Log.v(TAG, "discovery recv error: ${e.message}")
                    }
                }
            }
        } finally {
            socket.close()
        }
    }

    private fun buildDiscoveryPacket(localIp: String, localPort: Int): ByteArray {
        val p = ByteArray(0x30)
        val cal = Calendar.getInstance()
        val offMs = TimeZone.getDefault().getOffset(cal.timeInMillis)
        val tzHours = (offMs / 3_600_000).toInt()
        writeLe32(p, 0x08, tzHours)
        writeLe16(p, 0x0c, cal.get(Calendar.YEAR))
        p[0x0e] = (cal.get(Calendar.MINUTE)).toByte()
        p[0x0f] = (cal.get(Calendar.HOUR_OF_DAY)).toByte()
        p[0x10] = (cal.get(Calendar.YEAR) % 100).toByte()
        p[0x11] = ((((cal.get(Calendar.DAY_OF_WEEK)) + 5) % 7) + 1).toByte()
        p[0x12] = (cal.get(Calendar.DAY_OF_MONTH)).toByte()
        p[0x13] = ((cal.get(Calendar.MONTH)) + 1).toByte()
        try {
            val ipBytes = InetAddress.getByName(localIp).address
            for (i in 0..3) p[0x18 + i] = ipBytes[3 - i] // python: inet_aton(ip)[::-1]
        } catch (e: Exception) { /* leave zero */ }
        writeLe16(p, 0x1c, localPort)
        // 0x26 = 6 marks this as a discovery/hello packet and MUST be set before
        // the checksum (python-broadlink sets packet[0x26]=6 then computes checksum).
        p[0x26] = 0x06
        writeLe16(p, 0x20, blChecksum(p))
        return p
    }

    private fun parseDiscoveryResponse(buf: ByteArray, len: Int, sourceIp: String): BroadLinkDevice? {
        if (len < 0x40) return null
        val devtype = (buf[0x34].toInt() and 0xFF) or ((buf[0x35].toInt() and 0xFF) shl 8)
        val mac = blBytesToHex(buf.copyOfRange(0x3A, 0x40).reversedArray())
        val nameBytes = buf.copyOfRange(0x40, len)
        val z = nameBytes.indexOf(0)
        val name = if (z >= 0) String(nameBytes, 0, z, Charsets.UTF_8) else String(nameBytes, Charsets.UTF_8)
        val isLocked = len > 0x7F && buf[0x7F].toInt() != 0
        return BroadLinkDevice(
            did = mac, mac = mac, ip = sourceIp, port = PORT,
            deviceType = devtype, name = name.ifBlank { "BroadLink" }, isLocked = isLocked
        )
    }

    // ====================================================================
    // pairing / local authentication
    // ====================================================================
    fun authenticate(device: BroadLinkDevice): BroadLinkAuthResult {
        Log.i(TAG, "Auth: start for ${device.did} (${device.mac})")
        val payload = buildAuthPayload()
        val resp = blSendCommand(device, CMD_AUTH, payload, INIT_KEY, 0)
        val err = blLe16(resp, 0x22)
        if (err != 0) {
            Log.e(TAG, "Auth: FAILED for ${device.did} err=$err")
            throw BroadLinkException(
                err,
                "Local authentication failed (err=$err). The RM may be locked via the official app, " +
                    "on a different network, behind AP isolation, or running firmware that blocks local auth. " +
                    BroadLinkException.messageFor(err)
            )
        }
        val dec = blDecrypt(resp.copyOfRange(HEADER_LEN, resp.size), INIT_KEY)
        if (dec.size < 20) {
            throw BroadLinkException(BroadLinkException.ERR_AUTH, "Auth response too short (${dec.size} bytes)")
        }
        val id = blLe32(dec, 0)
        val keyBytes = dec.copyOfRange(4, 20)
        val keyHex = blBytesToHex(keyBytes)
        device.controlId = id
        device.controlKey = keyHex
        device.isAuthenticated = true
        activeDevice = device
        store?.saveDevice(device)
        Log.i(TAG, "Auth: SUCCESS for ${device.did} controlId=$id key=$keyHex")
        return BroadLinkAuthResult(
            did = device.did, mac = device.mac, ip = device.ip,
            pid = String.format("0x%04X", device.deviceType),
            controlId = id, controlKey = keyHex, isAuthenticated = true, message = "paired"
        )
    }

    private fun buildAuthPayload(): ByteArray {
        val p = ByteArray(0x50)
        for (i in 0x04 until 0x14) p[i] = 0x31
        p[0x1e] = 0x01
        p[0x2d] = 0x01
        val name = "Test 1".toByteArray(Charsets.US_ASCII)
        System.arraycopy(name, 0, p, 0x30, minOf(name.size, 6))
        return p
    }

    // ====================================================================
    // IR learning (granular)
    // ====================================================================
    fun enterIrLearningMode(device: BroadLinkDevice) {
        Log.i(TAG, "IR learn: enter learning mode for ${device.did}")
        blRmSend(device, SUB_ENTER_IR, EMPTY)
    }

    /** Returns the captured IR code, or null if not captured yet / transport error. */
    fun readLearnedIrCode(device: BroadLinkDevice): ByteArray? {
        val data = blRmSendSoft(device, SUB_READ, EMPTY) ?: return null
        return if (data.size > 4) {
            Log.i(TAG, "IR learn: code captured (${data.size} bytes)")
            data
        } else null
    }

    // ====================================================================
    // RF learning (granular, with raw-hex logging for debugging)
    // ====================================================================
    private val rfRawLog = mutableListOf<String>()
    fun clearRfRawLog() { rfRawLog.clear() }
    fun getRfRawLog(): List<String> = rfRawLog.toList()
    private fun logRfRaw(label: String, hex: String) {
        val line = "$label = $hex"
        rfRawLog.add(line)
        Log.i(TAG, "RF raw $line")
    }

    /** A. Start the RF frequency sweep (command 0x19). Returns raw response hex. */
    fun startRfFrequencySweep(device: BroadLinkDevice): String {
        Log.i(TAG, "RF learn [A startSweep]: for ${device.did}")
        return try {
            val resp = blSendCommand(device, CMD_RM, blFramed(device, SUB_RF_SWEEP, EMPTY), device.aesKeyBytes(), device.controlId)
            val hex = blBytesToHex(resp)
            logRfRaw("sweep cmd response", hex)
            hex
        } catch (e: Exception) {
            logRfRaw("sweep cmd response", "ERROR: ${e.message}")
            "ERROR: ${e.message}"
        }
    }

    /** B. Check whether the sweep has locked a carrier frequency (command 0x1a). */
    fun checkRfFrequency(device: BroadLinkDevice): RfFrequencyResult {
        Log.i(TAG, "RF learn [B checkFrequency]: for ${device.did}")
        return try {
            val resp = blSendCommand(device, CMD_RM, blFramed(device, SUB_RF_CHECK_FREQ, EMPTY), device.aesKeyBytes(), device.controlId)
            val hex = blBytesToHex(resp)
            logRfRaw("check frequency response", hex)
            val data = blExtractRmData(resp, device.aesKeyBytes(), device.framing)
            if (data.size < 5) return RfFrequencyResult(false, 0.0, hex)
            val found = data[0].toInt() != 0
            val raw = blLe32(data, 1)
            val freq = raw / 1000.0
            if (found) Log.i(TAG, "RF learn: frequency detected ${freq} MHz")
            RfFrequencyResult(found, freq, hex)
        } catch (e: Exception) {
            val hex = "ERROR: ${e.message}"
            logRfRaw("check frequency response", hex)
            RfFrequencyResult(false, 0.0, hex)
        }
    }

    /** C. Enter RF packet-learning at a fixed frequency (command 0x1b). Returns raw find-freq response hex. */
    fun enterRfLearningMode(device: BroadLinkDevice, frequency: Double): String {
        Log.i(TAG, "RF learn [C enterFind] at ${frequency} MHz for ${device.did}")
        return try {
            // find_rf_packet() sends 0x1b ONCE (with the freq), then the RM listens.
            // Do NOT send a read here -- the read (0x04) is polled afterwards.
            val resp = blSendCommand(device, CMD_RM, blFramed(device, SUB_RF_FIND, intToLe32((frequency * 1000).toInt())), device.aesKeyBytes(), device.controlId)
            val hex = blBytesToHex(resp)
            logRfRaw("find frequency response", hex)
            hex
        } catch (e: Exception) {
            logRfRaw("find frequency response", "ERROR: ${e.message}")
            "ERROR: ${e.message}"
        }
    }

    /** Returns the captured RF code, or null if not captured yet / transport error. */
    fun readLearnedRfCode(device: BroadLinkDevice): ByteArray? {
        val data = blRmSendSoft(device, SUB_READ, EMPTY) ?: return null
        return if (data.size > 4) {
            Log.i(TAG, "RF learn: code captured (${data.size} bytes)")
            data
        } else null
    }

    /** C+E combined: enter find at a fixed frequency, then poll-read the packet. */
    fun rfForceLearn(device: BroadLinkDevice, frequency: Double, timeoutMs: Long): RfPacketResult {
        Log.i(TAG, "RF learn: force-learn at ${frequency} MHz for ${device.did} (timeout=${timeoutMs}ms)")
        enterRfLearningMode(device, frequency)
        return rfReadPacket(device, timeoutMs, frequency)
    }

    /** E. Poll-read the captured RF packet (command 0x04 / check_data). Logs every raw response. */
    fun rfReadPacket(device: BroadLinkDevice, timeoutMs: Long, frequency: Double = 0.0): RfPacketResult {
        Log.i(TAG, "RF learn [E readPacket]: timeout=${timeoutMs}ms for ${device.did}")
        val deadline = System.currentTimeMillis() + timeoutMs
        var lastHex = ""
        var first = true
        while (System.currentTimeMillis() < deadline) {
            try {
                // check_data() uses sub 0x04 (NOT 0x1b) to retrieve the captured packet.
                val resp = blSendCommand(device, CMD_RM, blFramed(device, SUB_READ, EMPTY), device.aesKeyBytes(), device.controlId)
                lastHex = blBytesToHex(resp)
                val label = if (first) "packet learn response" else "packet read response"
                first = false
                logRfRaw(label, lastHex)
                val data = blExtractRmData(resp, device.aesKeyBytes(), device.framing)
                if (data.size > 4) {
                    val hex = blBytesToHex(data)
                    val b64 = Base64.encodeToString(data, Base64.NO_WRAP)
                    Log.i(TAG, "RF packet: found=true byteLength=${data.size} hex=$hex base64Len=${b64.length}")
                    logRfRaw("RF packet: found=true byteLength=${data.size} hex=$hex base64Len=${b64.length}", hex)
                    return RfPacketResult(true, lastHex, data, frequency)
                }
            } catch (e: Exception) {
                Log.v(TAG, "RF readPacket error: ${e.message}")
            }
            Thread.sleep(RF_POLL_MS)
        }
        Log.w(TAG, "RF learn [E readPacket] timed out: found=false lastHex=$lastHex")
        logRfRaw("RF packet: found=false (no packet captured)", lastHex)
        return RfPacketResult(false, lastHex, null, frequency)
    }

    // ====================================================================
    // send (granular)
    // ====================================================================
    fun sendIrCode(device: BroadLinkDevice, code: ByteArray) {
        Log.i(TAG, "Send: IR code (${code.size} bytes) to ${device.did}")
        blRmSend(device, SUB_SEND, code)
        Log.i(TAG, "Send: IR success")
    }

    fun sendRfCode(device: BroadLinkDevice, code: ByteArray, frequency: Double) {
        Log.i(TAG, "Send: RF code (${code.size} bytes, ${frequency} MHz) to ${device.did}")
        blRmSend(device, SUB_SEND, code)
        Log.i(TAG, "Send: RF success")
    }

    // ====================================================================
    // orchestration helpers used by LocalProtocolAdapter
    // ====================================================================
    fun requireActive(): BroadLinkDevice =
        activeDevice ?: throw BroadLinkException(
            BroadLinkException.ERR_NO_DEVICE,
            "No paired device. Call pairDevice(did) first."
        )

    /**
     * Build a [BroadLinkCommand] for the React layer AND persist it as a
     * [LearnedCommand] (keyed by [button]) in the local store, so the remote
     * screen can reload it without re-learning.
     */
    fun makeCommand(device: BroadLinkDevice, button: String, type: String, code: ByteArray, freq: Double, repeatCount: Int = 3): BroadLinkCommand {
        val b64 = Base64.encodeToString(code, Base64.NO_WRAP)
        val hex = blBytesToHex(code)
        val now = System.currentTimeMillis()
        val cmd = BroadLinkCommand(button, type, b64, hex, freq, repeatCount, now)
        val lc = LearnedCommand(
            id = UUID.randomUUID().toString(),
            buttonName = button,
            commandType = type,
            rawCodeBase64 = b64,
            rawCodeHex = hex,
            frequencyMHz = freq,
            repeatCount = repeatCount,
            learnedAt = now,
            lastUsedAt = 0L,
            verified = false
        )
        store?.saveLearnedCommand(lc)
        Log.i(TAG, "Learned $type $button (${code.size} bytes, freq=$freq MHz)")
        return cmd
    }

    fun getStoredDevice(): BroadLinkDevice? = store?.getDevice()
    fun getStoredPowerCommand(): BroadLinkCommand? {
        val lc = getLearnedCommand("POWER") ?: getLearnedCommand("Power") ?: return null
        return BroadLinkCommand(
            buttonName = lc.buttonName,
            commandType = lc.commandType,
            rawCodeBase64 = lc.rawCodeBase64,
            hexCode = lc.rawCodeHex,
            frequency = lc.frequencyMHz,
            repeatCount = lc.repeatCount,
            learnedAt = lc.learnedAt
        )
    }

    // ---- BedFan remote profile: per-button learned commands + settings ----
    fun getLearnedCommands(): List<LearnedCommand> = store?.getLearnedCommands() ?: emptyList()
    fun getLearnedCommand(buttonName: String): LearnedCommand? = store?.getLearnedCommand(buttonName)
    fun getSettings(): Pair<Double, Int> = store?.getSettings() ?: Pair(433.92, 3)
    fun saveSettings(frequencyMHz: Double, repeatCount: Int) {
        store?.saveSettings(frequencyMHz, repeatCount)
    }
    fun setCommandVerified(buttonName: String, verified: Boolean) {
        store?.setCommandVerified(buttonName, verified)
    }
    fun clearLearnedCommands() {
        store?.clearLearnedCommands()
    }

    fun getRemoteProfiles(): List<RemoteProfile> = store?.getRemoteProfiles() ?: emptyList()
    fun getCurrentRemoteProfile(): RemoteProfile = store?.getCurrentRemoteProfile()
        ?: RemoteProfile("bedfan_default", "BedFan", System.currentTimeMillis(), System.currentTimeMillis())
    fun createRemoteProfile(name: String): RemoteProfile = store?.createRemoteProfile(name)
        ?: RemoteProfile("bedfan_default", name, System.currentTimeMillis(), System.currentTimeMillis())
    fun selectRemoteProfile(remoteId: String): RemoteProfile? = store?.selectRemoteProfile(remoteId)
    fun renameRemoteProfile(remoteId: String, name: String): RemoteProfile? = store?.renameRemoteProfile(remoteId, name)
    fun deleteRemoteProfile(remoteId: String): Boolean = store?.deleteRemoteProfile(remoteId) ?: false

    /** Update the stored device IP (manual fix when discovery can't reach it). */
    fun updateDeviceIp(ip: String) {
        val d = getStoredDevice()
        if (d != null) {
            val updated = d.copy(ip = ip)
            store?.saveDevice(updated)
            activeDevice = updated
        }
    }

    /** Learn a named RF button at a fixed frequency (enter find + auto read). */
    fun learnRfCommand(buttonName: String, frequency: Double): BroadLinkCommand {
        val device = requireActive()
        clearRfRawLog()
        Log.i(TAG, "learnRfCommand: $buttonName @ $frequency MHz")
        val p = rfForceLearn(device, frequency, RF_LEARN_TIMEOUT_MS)
        if (!p.found || p.code == null) {
            throw BroadLinkException(BroadLinkException.ERR_LEARN_TIMEOUT, "RF learn failed for $buttonName at ${frequency} MHz")
        }
        val repeat = getSettings().second
        return makeCommand(device, buttonName, "RF", p.code, frequency, repeat)
    }

    /** Send a named, already-learned RF button (repeatCount x, 150 ms gap). */
    fun sendRfCommandForButton(buttonName: String): Boolean {
        val lc = getLearnedCommand(buttonName)
            ?: throw BroadLinkException(BroadLinkException.ERR_NO_COMMAND, "No learned command for $buttonName")
        val device = requireActive()
        val bytes = try {
            Base64.decode(lc.rawCodeBase64, Base64.NO_WRAP)
        } catch (e: Exception) {
            throw BroadLinkException(BroadLinkException.ERR_SEND, "Bad RF code for $buttonName: ${e.message}")
        }
        if (bytes.isEmpty()) throw BroadLinkException(BroadLinkException.ERR_SEND, "Empty RF code for $buttonName")
        // Send count comes from the GLOBAL RF setting so "Change repeat count"
        // in Settings takes effect immediately for every button.
        val n = maxOf(1, getSettings().second)
        Log.i(TAG, "sendRfCommandForButton: $buttonName x$n gap=150 freq=${lc.frequencyMHz}")
        repeat(times = n) { i ->
            sendRfCode(device, bytes, lc.frequencyMHz)
            if (i < n - 1) Thread.sleep(150)
        }
        store?.touchCommandLastUsed(buttonName)
        return true
    }

    fun reset() {
        store?.clear()
        activeDevice = null
        discovered.clear()
        Log.i(TAG, "reset: cleared local storage")
    }
    fun debugKeyInfo(): String {
        val d = activeDevice ?: return "no active device"
        return "did=${d.did} mac=${d.mac} devtype=0x%04x ip=${d.ip} framing=${d.framing} " +
            "controlId=${d.controlId} keyLen=${d.controlKey.length} key=${d.controlKey}".format(d.deviceType)
    }

    // ====================================================================
    // low-level RM command send/receive (with retries)
    // ====================================================================
    private fun blRmSend(device: BroadLinkDevice, sub: Int, data: ByteArray) {
        val resp = blSendCommand(device, CMD_RM, blFramed(device, sub, data), device.aesKeyBytes(), device.controlId)
        val err = blLe16(resp, 0x22)
        if (err != 0) {
            throw BroadLinkException(
                err,
                "RM command 0x%02x failed (err=%d). %s".format(sub, err, BroadLinkException.messageFor(err))
            )
        }
    }

    private fun blRmSendSoft(device: BroadLinkDevice, sub: Int, data: ByteArray): ByteArray? {
        return try {
            val resp = blSendCommand(device, CMD_RM, blFramed(device, sub, data), device.aesKeyBytes(), device.controlId)
            val err = blLe16(resp, 0x22)
            if (err != 0) {
                Log.v(TAG, "blRmSendSoft 0x%02x pending err=$err".format(sub))
                return null
            }
            blExtractRmData(resp, device.aesKeyBytes(), device.framing)
        } catch (e: Exception) {
            Log.v(TAG, "blRmSendSoft 0x%02x error: ${e.message}".format(sub))
            null
        }
    }

    private fun blFramed(device: BroadLinkDevice, sub: Int, data: ByteArray): ByteArray {
        return when (device.framing) {
            Framing.RM4 -> intToLe16(data.size + 4) + intToLe32(sub) + data
            Framing.LEGACY -> intToLe32(sub) + data
        }
    }

    private fun blExtractRmData(resp: ByteArray, key: ByteArray, framing: Framing): ByteArray {
        val dec = blDecrypt(resp.copyOfRange(HEADER_LEN, resp.size), key)
        return when (framing) {
            Framing.RM4 -> {
                val pLen = blLe16(dec, 0)
                val end = minOf(pLen + 2, dec.size)
                dec.copyOfRange(6, end)
            }
            Framing.LEGACY -> dec.copyOfRange(4, dec.size)
        }
    }

    private fun blSendCommand(device: BroadLinkDevice, packetType: Int, payload: ByteArray, key: ByteArray, id: Int): ByteArray {
        val packet = blBuildCommandPacket(device, packetType, payload, key, id)
        var lastErr: Exception? = null
        for (attempt in 0 until SEND_RETRIES) {
            val socket = DatagramSocket()
            socket.soTimeout = SEND_TIMEOUT_MS
            try {
                socket.send(DatagramPacket(packet, packet.size, InetAddress.getByName(device.ip), device.port))
                val buf = ByteArray(2048)
                val resp = DatagramPacket(buf, buf.size)
                socket.receive(resp)
                if (resp.length < HEADER_LEN) {
                    throw BroadLinkException(BroadLinkException.ERR_TRANSPORT, "Response too short (${resp.length} bytes)")
                }
                return buf.copyOf(resp.length)
            } catch (e: Exception) {
                lastErr = e
                Log.v(TAG, "blSendCommand attempt $attempt failed: ${e.message}")
            } finally {
                socket.close()
            }
        }
        throw BroadLinkException(
            BroadLinkException.ERR_TRANSPORT,
            "No response from ${device.ip}:${device.port} after $SEND_RETRIES attempts. " +
                "Phone and RM must be on the same 2.4 GHz Wi-Fi; disable AP/guest isolation. ${lastErr?.message ?: ""}"
        )
    }

    private fun blBuildCommandPacket(device: BroadLinkDevice, packetType: Int, payload: ByteArray, key: ByteArray, id: Int): ByteArray {
        val header = ByteArray(HEADER_LEN)
        val magic = blHexToBytes("5aa5aa555aa5aa55")
        System.arraycopy(magic, 0, header, 0, 8)
        writeLe16(header, 0x24, device.deviceType and 0xFFFF)
        writeLe16(header, 0x26, packetType and 0xFFFF)
        val c = (count.incrementAndGet() or 0x8000) and 0xFFFF
        writeLe16(header, 0x28, c)
        val macRev = blHexToBytes(device.mac).reversedArray()
        if (macRev.size == 6) System.arraycopy(macRev, 0, header, 0x2A, 6)
        writeLe32(header, 0x30, id)
        writeLe16(header, 0x34, blChecksum(payload))
        val enc = blEncrypt(payload, key)
        val full = header + enc
        writeLe16(full, 0x20, blChecksum(full))
        return full
    }

    // ====================================================================
    // crypto (AES-128-CBC, NoPadding)
    // ====================================================================
    private fun blAes(mode: Int, key: ByteArray): Cipher {
        val c = Cipher.getInstance("AES/CBC/NoPadding")
        c.init(mode, SecretKeySpec(key.copyOf(16), "AES"), IvParameterSpec(IV))
        return c
    }

    private fun blEncrypt(payload: ByteArray, key: ByteArray): ByteArray {
        val pad = (16 - (payload.size % 16)) % 16
        val padded = payload + ByteArray(pad)
        return blAes(Cipher.ENCRYPT_MODE, key).doFinal(padded)
    }

    private fun blDecrypt(data: ByteArray, key: ByteArray): ByteArray =
        blAes(Cipher.DECRYPT_MODE, key).doFinal(data)

    // ====================================================================
    // network utilities
    // ====================================================================
    private fun logWifiInfo() {
        try {
            val ctx = appContext ?: return
            val wm = ctx.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            val info = wm.connectionInfo ?: return
            val ssid = info.ssid ?: "?"
            val ipInt = info.ipAddress
            val ip = if (ipInt != 0) {
                InetAddress.getByAddress(ByteBuffer.allocate(4).putInt(ipInt).array()).hostAddress
            } else "?"
            Log.i(TAG, "Wi-Fi: SSID=$ssid IP=$ip")
        } catch (e: Exception) {
            Log.v(TAG, "logWifiInfo failed: ${e.message}")
        }
    }

    private fun getLocalIpv4(): String? {
        try {
            val nis = NetworkInterface.getNetworkInterfaces()
            while (nis.hasMoreElements()) {
                val ni = nis.nextElement()
                if (ni.isLoopback || !ni.isUp) continue
                for (ia in ni.interfaceAddresses) {
                    val a = ia.address
                    if (a is Inet4Address && !a.isLoopbackAddress) return a.hostAddress
                }
            }
        } catch (e: Exception) {
            Log.v(TAG, "getLocalIpv4: ${e.message}")
        }
        return null
    }

    private fun getBroadcastAddresses(): List<String> {
        val set = LinkedHashSet<String>()
        set.add(BCAST)
        try {
            val nis = NetworkInterface.getNetworkInterfaces()
            while (nis.hasMoreElements()) {
                val ni = nis.nextElement()
                if (ni.isLoopback || !ni.isUp) continue
                for (ia in ni.interfaceAddresses) {
                    val b = ia.broadcast
                    if (b is Inet4Address) set.add(b.hostAddress)
                }
            }
        } catch (e: Exception) {
            Log.v(TAG, "getBroadcastAddresses: ${e.message}")
        }
        return set.toList()
    }

    // ====================================================================
    // byte utilities (private helpers)
    // ====================================================================
    private fun writeLe16(buf: ByteArray, off: Int, v: Int) {
        buf[off] = (v and 0xFF).toByte()
        buf[off + 1] = ((v shr 8) and 0xFF).toByte()
    }
    private fun writeLe32(buf: ByteArray, off: Int, v: Int) {
        buf[off] = (v and 0xFF).toByte()
        buf[off + 1] = ((v shr 8) and 0xFF).toByte()
        buf[off + 2] = ((v shr 16) and 0xFF).toByte()
        buf[off + 3] = ((v shr 24) and 0xFF).toByte()
    }
    private fun blLe16(buf: ByteArray, off: Int): Int =
        (buf[off].toInt() and 0xFF) or ((buf[off + 1].toInt() and 0xFF) shl 8)
    private fun blLe32(buf: ByteArray, off: Int): Int =
        (buf[off].toInt() and 0xFF) or
            ((buf[off + 1].toInt() and 0xFF) shl 8) or
            ((buf[off + 2].toInt() and 0xFF) shl 16) or
            ((buf[off + 3].toInt() and 0xFF) shl 24)
    private fun intToLe16(v: Int): ByteArray = byteArrayOf((v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte())
    private fun intToLe32(v: Int): ByteArray = byteArrayOf(
        (v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte(),
        ((v shr 16) and 0xFF).toByte(), ((v shr 24) and 0xFF).toByte()
    )

    // ====================================================================
    // Wi-Fi provisioning (AP mode) -- no SDK, no licence, direct UDP.
    // Faithful Kotlin port of python-broadlink's setup(): a 136-byte (0x88)
    // UDP packet to :80 carrying the room SSID / password / security mode.
    // The device must be in setup/AP mode and the phone joined to its
    // temporary hotspot for this to succeed.
    // ====================================================================

    /** Snapshot of the phone's current Wi-Fi association (drives the provisioning UI/logs). */
    fun getCurrentWifiInfo(context: Context): WifiInfoResult {
        val ctx = context.applicationContext
        val wm = ctx.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val info = wm?.connectionInfo
        val ssidRaw = info?.ssid ?: ""
        val ssid = normalizeSsid(ssidRaw)
        val bssid = info?.bssid ?: ""
        val freq = info?.frequency ?: 0
        val ip = ipToIntString(info?.ipAddress ?: 0)
        val gateway = wm?.dhcpInfo?.let { intToInetLE(it.gateway).hostAddress ?: "" } ?: ""
        val is5G = freq >= 4900
        val canRead = ssid.isNotEmpty()
        val isAp = isConnectedToBroadLinkSetupAp(ctx)
        Log.i(TAG, "Wi-Fi info: ssid=\"$ssidRaw\" bssid=$bssid ip=$ip gateway=$gateway freq=${freq}MHz isAP=$isAp canRead=$canRead")
        return WifiInfoResult(
            ssid = ssid,
            bssid = bssid,
            ip = ip,
            gateway = gateway,
            isBroadLinkAp = isAp,
            is5GHz = is5G,
            canReadSsid = canRead,
            frequencyMHz = freq
        )
    }

    /** True when the phone is associated with the BroadLink temporary setup AP. */
    fun isConnectedToBroadLinkSetupAp(context: Context): Boolean {
        val ssid = normalizeSsid(currentRawSsid(context))
        val onApSsid = ssid.contains("broadlink")
        Log.v(TAG, "AP check: ssid='$ssid' isAp=$onApSsid")
        return onApSsid
    }

    /** Build the 136-byte AP-mode provisioning payload (room SSID/password/security). */
    fun buildWifiProvisionPayload(ssid: String, password: String, securityType: String): ByteArray {
        val mode = mapSecurityType(securityType)
        val payload = ByteArray(0x88)
        payload[0x26] = 0x14 // always 0x14 for setup packets
        val ssidBytes = ssid.toByteArray(Charsets.UTF_8)
        val ssidLen = minOf(ssidBytes.size, 32)
        System.arraycopy(ssidBytes, 0, payload, 0x44, ssidLen)
        // Copy the password through a char array so we can zero it afterwards
        // (it is never logged and never persisted).
        val pwChars = password.toCharArray()
        try {
            val pwBytes = pwChars.concatToString().toByteArray(Charsets.UTF_8)
            val pwLen = minOf(pwBytes.size, 32)
            System.arraycopy(pwBytes, 0, payload, 0x64, pwLen)
            payload[0x84] = ssidLen.toByte()
            payload[0x85] = pwLen.toByte()
            payload[0x86] = mode.toByte()
            val checksum = blChecksum(payload)
            payload[0x20] = (checksum and 0xFF).toByte()
            payload[0x21] = ((checksum shr 8) and 0xFF).toByte()
            Log.i(TAG, "Provisioning payload built: ssid='$ssid' ssidLen=$ssidLen pwLen=${minOf(password.length, 32)} securityMode=$mode (password NOT logged)")
            return payload
        } finally {
            pwChars.fill(' ')
        }
    }

    /**
     * Send the provisioning packet to the RM while it is in AP mode (listening on :80).
     * python-broadlink sends to the global broadcast by default; we also target the two
     * well-known BroadLink AP IPs so the packet arrives even when subnet broadcast is
     * filtered by the phone/router.
     */
    fun sendWifiProvisionPacket(payload: ByteArray): Boolean {
        val ctx = appContext ?: return false
        val wm = ctx.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val dhcp = wm?.dhcpInfo
        val targets = LinkedHashSet<InetAddress>()
        // Derive the AP targets from the current Wi-Fi DHCP lease (gateway + subnet broadcast).
        if (dhcp != null && dhcp.gateway != 0) {
            val gateway = intToInetLE(dhcp.gateway)
            val broadcastInt = (dhcp.ipAddress and dhcp.netmask) or dhcp.netmask.inv()
            val subnetBroadcast = intToInetLE(broadcastInt)
            targets.add(gateway)
            targets.add(subnetBroadcast)
        }
        // Robust fallbacks (used only when dhcpInfo is unavailable).
        for (ip in arrayOf("192.168.10.1", "10.10.123.1", "255.255.255.255")) {
            try { targets.add(InetAddress.getByName(ip)) } catch (_: Exception) {}
        }
        // Live Wi-Fi details for the pre-send log.
        val ci = wm?.connectionInfo
        val ssidRaw = ci?.ssid ?: ""
        val bssid = ci?.bssid ?: ""
        val ip = ipToIntString(ci?.ipAddress ?: 0)
        val mode = payload[0x86].toInt() and 0xFF
        val gwStr = if (dhcp != null && dhcp.gateway != 0) intToInetLE(dhcp.gateway).hostAddress ?: "" else ""
        val bcastStr = if (dhcp != null && dhcp.gateway != 0)
            intToInetLE((dhcp.ipAddress and dhcp.netmask) or dhcp.netmask.inv()).hostAddress ?: "" else ""
        Log.i(
            TAG,
            "Provisioning send: ssid=\"$ssidRaw\" bssid=$bssid ip=$ip gateway=$gwStr " +
                "subnetBcast=$bcastStr isAP=${isConnectedToBroadLinkSetupAp(ctx)} " +
                "secMode=0x%02x payloadLen=${payload.size} targets=${targets.map { it.hostAddress }}"
        )
        DatagramSocket().use { socket ->
            socket.broadcast = true
            socket.soTimeout = 2000
            repeat(10) { attempt ->
                for (target in targets) {
                    try {
                        socket.send(DatagramPacket(payload, payload.size, target, 80))
                        Log.i(TAG, "Provision packet sent to ${target.hostAddress}:80 attempt=$attempt len=${payload.size}")
                    } catch (e: Exception) {
                        Log.v(TAG, "Provision send -> ${target.hostAddress} failed: ${e.message}")
                    }
                }
                Thread.sleep(500)
            }
        }
        return true
    }

    /** Orchestrates the full AP provisioning flow and waits for the device to drop its AP. */
    fun provisionWifiApMode(ssid: String, password: String, securityType: String): ProvisionResult {
        val ctx = appContext
            ?: throw BroadLinkException(BroadLinkException.ERR_NOT_INITIALIZED, "Call initializeSdk() before provisioning.")
        Log.i(TAG, "Provisioning start: room SSID='$ssid' security=$securityType")
        // Exact, unmodified target SSID for debugging case-sensitivity / typo issues.
        Log.i(TAG, "Target SSID = \"$ssid\"")
        if (!isConnectedToBroadLinkSetupAp(ctx)) {
            Log.w(TAG, "Provisioning aborted: phone not on BroadLink setup AP")
            throw BroadLinkException(
                BroadLinkException.ERR_PROVISION_AP_NOT_FOUND,
                "Please connect your phone to the BroadLink setup Wi-Fi/hotspot, then return to bFan."
            )
        }
        val payload = buildWifiProvisionPayload(ssid, password, securityType)
        Log.i(TAG, "Provisioning: sending packet (AP gateway + broadcast)...")
        val sent = sendWifiProvisionPacket(payload)
        if (!sent) {
            throw BroadLinkException(BroadLinkException.ERR_PROVISION_SEND, "Failed to send provisioning UDP packet (no socket?).")
        }
        Log.i(TAG, "Provisioning: packet sent. Waiting for device to leave AP mode (<=30s)...")
        val left = waitForDeviceToLeaveAp(30000)
        Log.i(TAG, "Provisioning: device left AP = $left")
        return ProvisionResult(sent = true, leftAp = left, ssid = ssid, securityType = securityType)
    }

    /** Poll until the phone is no longer on the BroadLink AP (device has joined room Wi-Fi). */
    fun waitForDeviceToLeaveAp(timeoutMs: Long = 30000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (!isConnectedToBroadLinkSetupAp(appContext ?: return false)) {
                Log.i(TAG, "Device left AP mode (phone no longer on BroadLink setup Wi-Fi)")
                return true
            }
            Thread.sleep(1000)
        }
        Log.w(TAG, "waitForDeviceToLeaveAp timed out (still on AP / AP still broadcasting)")
        return false
    }

    /** Poll until the phone reconnects to the target room SSID (user may switch manually). */
    fun waitForRoomNetwork(targetSsid: String, timeoutMs: Long = 60000): Boolean {
        val norm = normalizeSsid(targetSsid)
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val cur = normalizeSsid(currentRawSsid(appContext ?: return false))
            if (norm.isNotEmpty() && cur == norm) {
                Log.i(TAG, "Room Wi-Fi reconnect detected: '$cur'")
                return true
            }
            Thread.sleep(1000)
        }
        Log.w(TAG, "waitForRoomNetwork timed out waiting for '$targetSsid'")
        return false
    }

    /** Run discovery and return the first BroadLink device found (or null on timeout). */
    fun discoverAfterProvisioning(timeoutMs: Long = DISCOVERY_DEFAULT_MS): BroadLinkDevice? {
        Log.i(TAG, "Discovery started after provisioning (timeout=${timeoutMs}ms)")
        val latch = CountDownLatch(1)
        var found: BroadLinkDevice? = null
        startDiscovery(
            onDeviceFound = { d ->
                if (found == null) {
                    found = d
                    Log.i(TAG, "Device found after provisioning: ${d.name} mac=${d.mac}")
                    latch.countDown()
                }
            },
            durationMs = timeoutMs,
            onComplete = { latch.countDown() }
        )
        latch.await(timeoutMs + 3000, TimeUnit.MILLISECONDS)
        return found
    }

    /**
     * Unicast discovery fallback: send a discovery packet directly to a specific
     * IP (e.g. the address the router's DHCP lease page shows for the BroadLink)
     * and wait for its single response. Used when broadcast discovery cannot find
     * the device (AP isolation, VLAN, or the provisioning left it unresponsive to
     * broadcast). Returns the device, or null on timeout / transport error.
     */
    fun discoverAtIp(ip: String, timeoutMs: Long = 8000): BroadLinkDevice? {
        Log.i(TAG, "Manual discovery: targeting $ip")
        val socket = DatagramSocket()
        socket.soTimeout = 1000
        socket.broadcast = true
        return try {
            val localPort = socket.localPort
            val localIp = getLocalIpv4() ?: "0.0.0.0"
            val pkt = buildDiscoveryPacket(localIp, localPort)
            val addr = InetAddress.getByName(ip)
            val deadline = System.currentTimeMillis() + timeoutMs
            var found: BroadLinkDevice? = null
            while (System.currentTimeMillis() < deadline && found == null) {
                try {
                    socket.send(DatagramPacket(pkt, pkt.size, addr, PORT))
                    Log.v(TAG, "Manual discovery: probe sent to $ip:80")
                } catch (e: Exception) {
                    Log.v(TAG, "Manual discovery send to $ip failed: ${e.message}")
                }
                try {
                    val buf = ByteArray(1024)
                    val resp = DatagramPacket(buf, buf.size)
                    socket.receive(resp)
                    val dev = parseDiscoveryResponse(buf, resp.length, resp.address.hostAddress ?: ip)
                    if (dev != null) {
                        discovered[dev.did] = dev
                        found = dev
                        Log.i(TAG, "Manual discovery: device found at $ip -> ${dev.name} mac=${dev.mac}")
                    }
                } catch (e: SocketTimeoutException) {
                    // no response this round; retry until deadline
                } catch (e: Exception) {
                    Log.v(TAG, "Manual discovery recv error: ${e.message}")
                }
            }
            found
        } finally {
            socket.close()
        }
    }

    // ---- provisioning helpers ----

    private fun currentRawSsid(context: Context): String {
        return try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            wm?.connectionInfo?.ssid ?: ""
        } catch (e: Exception) {
            ""
        }
    }

    private fun ipToIntString(ip: Int): String {
        if (ip == 0) return ""
        return "%d.%d.%d.%d".format(ip and 0xFF, (ip shr 8) and 0xFF, (ip shr 16) and 0xFF, (ip shr 24) and 0xFF)
    }

    /** little-endian Int -> InetAddress (matches the WifiManager/DhcpInfo int layout). */
    private fun intToInetLE(v: Int): InetAddress =
        InetAddress.getByAddress(
            byteArrayOf(
                (v and 0xFF).toByte(),
                ((v shr 8) and 0xFF).toByte(),
                ((v shr 16) and 0xFF).toByte(),
                ((v shr 24) and 0xFF).toByte()
            )
        )

    private fun normalizeSsid(ssid: String?): String {
        if (ssid == null) return ""
        var s = ssid.trim()
        if (s.startsWith("\"") && s.endsWith("\"") && s.length >= 2) s = s.substring(1, s.length - 1)
        s = s.lowercase().trim()
        if (s == "<unknown ssid>" || s == "0x" || s.isEmpty()) return ""
        return s
    }

    private fun mapSecurityType(securityType: String): Int {
        return when (securityType.lowercase()) {
            "none" -> 0
            "wep" -> 1
            "wpa", "wpa1" -> 2
            "wpa2" -> 3
            "wpa/wpa2", "wpa1/2", "wpa2/wpa3", "auto" -> 4
            else -> 3
        }
    }
}

/** RF sweep result: whether a carrier frequency has been locked, its value (MHz), and the raw response hex. */
data class RfFrequencyResult(val found: Boolean, val frequencyMHz: Double, val rawHex: String = "")

/** RF captured-packet result: raw response hex, decoded packet (base64 + hex), and frequency. */
data class RfPacketResult(
    val found: Boolean,
    val rawHex: String,
    val code: ByteArray?,
    val frequencyMHz: Double
)

/** 16-byte AES key derived from a device's persisted controlKey hex. */
private fun BroadLinkDevice.aesKeyBytes(): ByteArray =
    blHexToBytes(this.controlKey).copyOf(16)

/** File-level hex helpers shared by the engine (no SDK dependency). */
internal fun blHexToBytes(hex: String): ByteArray {
    val h = hex.replace(":", "").replace("-", "").filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    val out = ByteArray(h.length / 2)
    for (i in out.indices) out[i] = h.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    return out
}

internal fun blBytesToHex(bytes: ByteArray): String =
    bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

/** Packet checksum: (0xBEAF + sum of all bytes) & 0xFFFF. */
internal fun blChecksum(bytes: ByteArray): Int {
    var sum = 0xBEAF
    for (b in bytes) sum += (b.toInt() and 0xFF)
    return sum and 0xFFFF
}
