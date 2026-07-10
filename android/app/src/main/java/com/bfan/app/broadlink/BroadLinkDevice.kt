package com.bfan.app.broadlink

/**
 * A discovered / paired BroadLink RM device.
 *
 * `did` is the stable identifier the React layer uses to address the device for
 * pairing and control. We use the MAC (hex, no separators) as the `did` because
 * it is unique and survives reboots (the firmware-assigned control id/key come
 * only after local authentication).
 */
data class BroadLinkDevice(
    val did: String,
    val mac: String,                 // hex, no ':' separators, natural byte order
    val ip: String,                  // last-known LAN IP (from discovery response)
    val port: Int,                   // UDP port, normally 80
    val deviceType: Int,             // devtype from discovery (0x6026 = RM4 Pro, ...)
    val name: String,
    val isLocked: Boolean,
    var controlId: Int = 0,          // assigned by local auth (0 before pairing)
    var controlKey: String = "",     // hex of the 16-byte AES key from local auth
    var isAuthenticated: Boolean = false
) {
    /** RM4 family uses the "rmminib" framing; older RM2/RM-mini use "rmmini". */
    val framing: Framing
        get() = if (RM4_TYPES.contains(deviceType)) Framing.RM4 else Framing.LEGACY

    companion object {
        /** Device types that use the RM4 / rmminib wire framing (2-byte length prefix). */
        val RM4_TYPES = setOf(
            0x51DA, 0x5209, 0x520B, 0x520C, 0x520D, 0x5211, 0x5212, 0x5213, 0x5216, 0x5218,
            0x521C, 0x6026, 0x6070, 0x610E, 0x610F, 0x6184, 0x61A2, 0x62BC, 0x62BE, 0x6364,
            0x648D, 0x649B, 0x6539, 0x653A, 0x653C
        )
    }
}

/** Which wire framing a device expects for 0x6A (RM control) packets. */
enum class Framing {
    /** RM4 / RM4 mini / RM4 Pro: body = u16 length + u32 sub-command + data. */
    RM4,
    /** RM2 / RM mini 3: body = u32 sub-command + data. */
    LEGACY
}
