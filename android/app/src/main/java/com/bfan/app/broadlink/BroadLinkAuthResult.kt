package com.bfan.app.broadlink

/**
 * Outcome of local authentication (pairing). `controlId` + `controlKey` are the
 * credentials the device issues; they must be presented (as id + AES key) on all
 * subsequent encrypted 0x6A commands.
 */
data class BroadLinkAuthResult(
    val did: String,
    val mac: String,
    val ip: String,
    val pid: String,                    // hex device-type, e.g. "0x6026"
    val controlId: Int,
    val controlKey: String,             // hex of 16-byte AES key
    val isAuthenticated: Boolean,
    val message: String
)
