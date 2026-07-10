package com.bfan.app.broadlink

/**
 * A learned Power command (the proof-of-MVP artefact).
 *
 * The learned IR/RF code is stored both as base64 (compact, JS-friendly) and as
 * hex (human-debuggable). The code bytes are self-describing: they already embed
 * the type byte (0x26 = IR, 0xb2 = RF433, 0xd7 = RF315), repeat count and pulse
 * data, so replay just re-sends the exact bytes -- no re-encoding needed.
 */
data class BroadLinkCommand(
    val buttonName: String,    // "Power"
    val commandType: String,   // "IR" | "RF"
    val rawCodeBase64: String, // base64 of the learned code bytes
    val hexCode: String,       // hex of the learned code bytes
    val frequency: Double,     // MHz; 0.0 for IR
    val repeatCount: Int,      // 1
    val learnedAt: Long        // epoch millis
)
