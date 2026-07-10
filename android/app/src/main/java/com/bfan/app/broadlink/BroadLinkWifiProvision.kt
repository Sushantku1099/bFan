package com.bfan.app.broadlink

/**
 * Shared data models for the BroadLink AP-mode Wi-Fi provisioning flow
 * (Sprint 2). These are plain Kotlin data classes living in the [com.bfan.app
 * .broadlink] package so the [BroadLinkLocalProtocolManager] (sub-package
 * `local`), the [LocalProtocolAdapter], and the [BroadLinkNativeModule] can all
 * reference them without extra imports.
 *
 * Security note: neither type ever carries the room Wi-Fi password. The password
 * is used only transiently inside [BroadLinkLocalProtocolManager] to build the
 * provisioning UDP payload and is zeroed immediately afterwards; it is never
 * logged and never persisted.
 */

/** Snapshot of the phone's current Wi-Fi association, surfaced to the React UI. */
data class WifiInfoResult(
    val ssid: String,           // cleaned SSID (quotes stripped); empty if unreadable
    val bssid: String,
    val ip: String,             // phone IP on the current network
    val gateway: String,        // DHCP gateway (== the BroadLink AP IP when on its hotspot)
    val isBroadLinkAp: Boolean, // true when associated with the BroadLink setup hotspot
    val is5GHz: Boolean,        // true on a 5 GHz association (RM needs 2.4 GHz)
    val canReadSsid: Boolean,   // false when OS blocks SSID read (missing perm / location off)
    val frequencyMHz: Int
)

/** Outcome of a BroadLink AP-mode Wi-Fi provisioning attempt. */
data class ProvisionResult(
    val sent: Boolean,          // provisioning UDP packet was dispatched
    val leftAp: Boolean,        // device appears to have dropped its setup AP
    val ssid: String,           // room SSID (for display only -- NOT the password)
    val securityType: String
)
