package com.bfan.app.broadlink

/**
 * A single learned RF command bound to a BedFan remote button.
 * Persisted in [LocalDeviceStore] (SharedPreferences) keyed by [buttonName].
 *
 * The captured code bytes are stored both as base64 (compact, JS-friendly) and as
 * hex (human-debuggable). They already embed the BroadLink type byte (0xb2 =
 * RF433) and pulse data, so replay just re-sends the exact bytes.
 */
data class LearnedCommand(
    val id: String,
    val buttonName: String,        // POWER | SPEED_PLUS | SPEED_MINUS | TIMER_4H | TIMER_9H | ESC
    val commandType: String,      // "RF"
    val rawCodeBase64: String,
    val rawCodeHex: String,
    val frequencyMHz: Double,     // default 433.92
    val repeatCount: Int,         // default 3
    val learnedAt: Long,
    val lastUsedAt: Long,
    val verified: Boolean         // true only after the user confirms the fan responded
)
