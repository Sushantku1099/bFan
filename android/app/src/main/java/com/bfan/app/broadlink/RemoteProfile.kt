package com.bfan.app.broadlink

/**
 * A saved logical BedFan remote profile.
 * Multiple remotes can share the same BroadLink RM device, but each profile has
 * its own learned RF button set.
 */
data class RemoteProfile(
    val id: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long
)
