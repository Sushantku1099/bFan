package com.bfan.app.broadlink

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Local persistence for the BedFan app:
 * - one paired BroadLink RM device and local auth credentials
 * - multiple logical BedFan remote profiles
 * - one learned RF-command list per remote profile
 * - global RF settings
 */
class LocalDeviceStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    init {
        ensureDefaultRemote()
        migrateLegacyCommandsIfNeeded()
    }

    // ---- device ----
    fun saveDevice(d: BroadLinkDevice) {
        val json = JSONObject().apply {
            put("did", d.did)
            put("mac", d.mac)
            put("ip", d.ip)
            put("port", d.port)
            put("deviceType", d.deviceType)
            put("name", d.name)
            put("isLocked", d.isLocked)
            put("controlId", d.controlId)
            put("controlKey", d.controlKey)
            put("isAuthenticated", d.isAuthenticated)
        }.toString()
        prefs.edit().putString(KEY_DEVICE, json).apply()
    }

    fun getDevice(): BroadLinkDevice? {
        val raw = prefs.getString(KEY_DEVICE, null) ?: return null
        return try {
            val j = JSONObject(raw)
            BroadLinkDevice(
                did = j.getString("did"),
                mac = j.getString("mac"),
                ip = j.optString("ip", ""),
                port = j.optInt("port", 80),
                deviceType = j.optInt("deviceType", 0),
                name = j.optString("name", ""),
                isLocked = j.optBoolean("isLocked", false),
                controlId = j.optInt("controlId", 0),
                controlKey = j.optString("controlKey", ""),
                isAuthenticated = j.optBoolean("isAuthenticated", false)
            )
        } catch (e: Exception) {
            null
        }
    }

    // ---- remote profiles ----
    fun getRemoteProfiles(): List<RemoteProfile> {
        val raw = prefs.getString(KEY_REMOTES, null) ?: return listOf(createDefaultRemoteInternal())
        return try {
            val arr = JSONArray(raw)
            val out = (0 until arr.length()).mapNotNull { i ->
                val j = arr.getJSONObject(i)
                RemoteProfile(
                    id = j.optString("id", ""),
                    name = j.optString("name", "BedFan"),
                    createdAt = j.optLong("createdAt", 0L),
                    updatedAt = j.optLong("updatedAt", 0L)
                )
            }.filter { it.id.isNotBlank() }
            out.ifEmpty { listOf(createDefaultRemoteInternal()) }
        } catch (e: Exception) {
            listOf(createDefaultRemoteInternal())
        }
    }

    fun getCurrentRemoteId(): String {
        ensureDefaultRemote()
        val current = prefs.getString(KEY_CURRENT_REMOTE_ID, null)
        val ids = getRemoteProfiles().map { it.id }.toSet()
        if (current != null && ids.contains(current)) return current
        val first = getRemoteProfiles().first()
        prefs.edit().putString(KEY_CURRENT_REMOTE_ID, first.id).apply()
        return first.id
    }

    fun getCurrentRemoteProfile(): RemoteProfile {
        val id = getCurrentRemoteId()
        return getRemoteProfiles().firstOrNull { it.id == id } ?: createDefaultRemoteInternal()
    }

    fun createRemoteProfile(name: String): RemoteProfile {
        val now = System.currentTimeMillis()
        val cleanName = name.trim().ifBlank { "BedFan ${getRemoteProfiles().size + 1}" }
        val profile = RemoteProfile(
            id = UUID.randomUUID().toString(),
            name = cleanName,
            createdAt = now,
            updatedAt = now
        )
        val list = getRemoteProfiles().toMutableList()
        list.add(profile)
        writeRemoteProfiles(list)
        prefs.edit().putString(KEY_CURRENT_REMOTE_ID, profile.id).apply()
        return profile
    }

    fun selectRemoteProfile(remoteId: String): RemoteProfile? {
        val p = getRemoteProfiles().firstOrNull { it.id == remoteId } ?: return null
        prefs.edit().putString(KEY_CURRENT_REMOTE_ID, p.id).apply()
        return p
    }

    fun renameRemoteProfile(remoteId: String, name: String): RemoteProfile? {
        val list = getRemoteProfiles().toMutableList()
        val idx = list.indexOfFirst { it.id == remoteId }
        if (idx < 0) return null
        val updated = list[idx].copy(name = name.trim().ifBlank { list[idx].name }, updatedAt = System.currentTimeMillis())
        list[idx] = updated
        writeRemoteProfiles(list)
        return updated
    }

    fun deleteRemoteProfile(remoteId: String): Boolean {
        val list = getRemoteProfiles().toMutableList()
        if (list.size <= 1) return false
        val removed = list.removeAll { it.id == remoteId }
        if (!removed) return false
        writeRemoteProfiles(list)
        prefs.edit().remove(commandsKey(remoteId)).apply()
        val current = prefs.getString(KEY_CURRENT_REMOTE_ID, null)
        if (current == remoteId) prefs.edit().putString(KEY_CURRENT_REMOTE_ID, list.first().id).apply()
        return true
    }

    private fun ensureDefaultRemote() {
        if (prefs.getString(KEY_REMOTES, null) == null) {
            val p = RemoteProfile(DEFAULT_REMOTE_ID, "BedFan", System.currentTimeMillis(), System.currentTimeMillis())
            writeRemoteProfiles(listOf(p))
            prefs.edit().putString(KEY_CURRENT_REMOTE_ID, p.id).apply()
        }
    }

    private fun createDefaultRemoteInternal(): RemoteProfile {
        val p = RemoteProfile(DEFAULT_REMOTE_ID, "BedFan", System.currentTimeMillis(), System.currentTimeMillis())
        writeRemoteProfiles(listOf(p))
        prefs.edit().putString(KEY_CURRENT_REMOTE_ID, p.id).apply()
        return p
    }

    private fun writeRemoteProfiles(list: List<RemoteProfile>) {
        val arr = JSONArray()
        for (p in list) {
            arr.put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("createdAt", p.createdAt)
                put("updatedAt", p.updatedAt)
            })
        }
        prefs.edit().putString(KEY_REMOTES, arr.toString()).apply()
    }

    // ---- global RF settings ----
    fun saveSettings(frequencyMHz: Double, repeatCount: Int) {
        val json = JSONObject().apply {
            put("frequencyMHz", frequencyMHz)
            put("repeatCount", repeatCount)
        }.toString()
        prefs.edit().putString(KEY_SETTINGS, json).apply()
    }

    fun getSettings(): Pair<Double, Int> {
        val raw = prefs.getString(KEY_SETTINGS, null)
        return if (raw == null) {
            Pair(433.92, 3)
        } else try {
            val j = JSONObject(raw)
            Pair(j.optDouble("frequencyMHz", 433.92), j.optInt("repeatCount", 3))
        } catch (e: Exception) {
            Pair(433.92, 3)
        }
    }

    // ---- learned commands for the selected remote ----
    fun saveLearnedCommand(c: LearnedCommand) {
        val list = getLearnedCommands().toMutableList()
        val idx = list.indexOfFirst { it.buttonName == c.buttonName }
        if (idx >= 0) list[idx] = c else list.add(c)
        writeCommands(getCurrentRemoteId(), list)
    }

    fun getLearnedCommands(): List<LearnedCommand> = getLearnedCommandsForRemote(getCurrentRemoteId())

    fun getLearnedCommandsForRemote(remoteId: String): List<LearnedCommand> {
        val raw = prefs.getString(commandsKey(remoteId), null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val j = arr.getJSONObject(i)
                LearnedCommand(
                    id = j.optString("id", ""),
                    buttonName = j.optString("buttonName", ""),
                    commandType = j.optString("commandType", "RF"),
                    rawCodeBase64 = j.optString("rawCodeBase64", ""),
                    rawCodeHex = j.optString("rawCodeHex", ""),
                    frequencyMHz = j.optDouble("frequencyMHz", 433.92),
                    repeatCount = j.optInt("repeatCount", 3),
                    learnedAt = j.optLong("learnedAt", 0L),
                    lastUsedAt = j.optLong("lastUsedAt", 0L),
                    verified = j.optBoolean("verified", false)
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun getLearnedCommand(buttonName: String): LearnedCommand? =
        getLearnedCommands().firstOrNull { it.buttonName == buttonName }

    fun setCommandVerified(buttonName: String, verified: Boolean) {
        val c = getLearnedCommand(buttonName) ?: return
        saveLearnedCommand(c.copy(verified = verified))
    }

    fun touchCommandLastUsed(buttonName: String) {
        val c = getLearnedCommand(buttonName) ?: return
        saveLearnedCommand(c.copy(lastUsedAt = System.currentTimeMillis()))
    }

    fun clearLearnedCommands() {
        prefs.edit().remove(commandsKey(getCurrentRemoteId())).apply()
    }

    private fun writeCommands(remoteId: String, list: List<LearnedCommand>) {
        val arr = JSONArray()
        for (c in list) {
            arr.put(JSONObject().apply {
                put("id", c.id)
                put("buttonName", c.buttonName)
                put("commandType", c.commandType)
                put("rawCodeBase64", c.rawCodeBase64)
                put("rawCodeHex", c.rawCodeHex)
                put("frequencyMHz", c.frequencyMHz)
                put("repeatCount", c.repeatCount)
                put("learnedAt", c.learnedAt)
                put("lastUsedAt", c.lastUsedAt)
                put("verified", c.verified)
            })
        }
        prefs.edit().putString(commandsKey(remoteId), arr.toString()).apply()
    }

    private fun migrateLegacyCommandsIfNeeded() {
        val legacy = prefs.getString(KEY_COMMANDS_LEGACY, null) ?: return
        val defaultKey = commandsKey(getCurrentRemoteId())
        if (prefs.getString(defaultKey, null) == null) {
            prefs.edit().putString(defaultKey, legacy).remove(KEY_COMMANDS_LEGACY).apply()
        }
    }

    fun clear() = prefs.edit().clear().apply()

    companion object {
        private const val PREFS_FILE = "bfan_local"
        private const val KEY_DEVICE = "device"
        private const val KEY_SETTINGS = "settings"
        private const val KEY_REMOTES = "remotes"
        private const val KEY_CURRENT_REMOTE_ID = "currentRemoteId"
        private const val KEY_COMMANDS_LEGACY = "commands"
        private const val DEFAULT_REMOTE_ID = "bedfan_default"
        private fun commandsKey(remoteId: String) = "commands_$remoteId"
    }
}
