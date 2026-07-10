package com.bfan.app.broadlink

/**
 * Aggregate result of a discovery pass, used when the scan completes.
 * Individual devices are also streamed one-by-one via the
 * `BroadLinkDeviceFound` React event during the scan.
 */
data class BroadLinkDiscoveryResult(
    val status: String,                 // "complete" | "cancelled" | "error"
    val devices: List<BroadLinkDevice>,
    val message: String
)
