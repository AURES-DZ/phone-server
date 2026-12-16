package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject

/**
 * The manifest a whole-server backup carries: which modules were installed and whether they
 * were running. It lets a restore bring the modules back and start them, so the restored phone
 * works as it did without the user installing anything by hand.
 *
 * Pure and Android-free so it is unit-tested directly.
 */
object BackupCore {
    const val FORMAT = 2 // Bumped for the comprehensive backup; 1 is still read
    private const val MIN_FORMAT = 1

    /** What a backup can include. [ALL] keeps the previous whole-server behaviour. */
    val CATEGORIES = listOf("settings", "modules", "media", "databases")
    val ALL = CATEGORIES.toSet()

    /** One module in the backup: its id, and whether it was running (not turned off). */
    class Entry(val id: String, val enabled: Boolean)

    fun manifest(installed: List<Entry>, created: Long, include: Set<String> = ALL): ByteArray {
        val apps = JSONArray()
        for (e in installed) apps.put(JSONObject().put("id", e.id).put("enabled", e.enabled))
        return JSONObject()
            .put("format", FORMAT)
            .put("created", created)
            .put("apps", apps)
            .put("include", JSONArray(include.filter { it in ALL }.sorted()))
            .put("version", "1.0.13")
            .toString()
            .toByteArray(Charsets.UTF_8)
    }

    /** The modules in a manifest, or an empty list if it is missing, not ours, or malformed. */
    fun parse(bytes: ByteArray?): List<Entry> {
        if (bytes == null || bytes.isEmpty()) return emptyList()
        val o = try {
            JSONObject(String(bytes, Charsets.UTF_8))
        } catch (_: Exception) {
            return emptyList()
        }
        if (o.optInt("format", 0) !in MIN_FORMAT..FORMAT) return emptyList()
        val arr = o.optJSONArray("apps") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val e = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = e.optString("id")
            if (id.isEmpty()) null else Entry(id, e.optBoolean("enabled", true))
        }
    }

    /** What a backup includes; a manifest without the field (an older app) means everything. */
    fun selection(bytes: ByteArray?): Set<String> {
        val o = try { JSONObject(String(bytes ?: ByteArray(0), Charsets.UTF_8)) } catch (_: Exception) { return ALL }
        val arr = o.optJSONArray("include") ?: return ALL
        val picked = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { c -> c in ALL } }.toSet()
        return if (picked.isEmpty()) ALL else picked
    }

    // --- Vault migration payload (S1) -------------------------------------------------
    //
    // CredentialVault entries are encrypted under a device Keystore key that an
    // uninstall deletes, so the ciphertext alone cannot survive a reinstall.
    // A backup therefore carries the entries decrypted (the .psbackup already
    // holds SSH/Tailscale keys and password hashes, so it is secret-bearing
    // either way), and a restore re-encrypts them under the current key. This
    // payload mapping is pure so the round-trip is unit-tested directly.

    class VaultEntry(val id: String, val module: String, val label: String, val username: String, val password: String)

    fun vaultPayload(entries: List<VaultEntry>): ByteArray {
        val arr = JSONArray()
        for (e in entries) arr.put(JSONObject()
            .put("id", e.id).put("module", e.module).put("label", e.label)
            .put("username", e.username).put("password", e.password))
        return JSONObject().put("format", 1).put("entries", arr).toString().toByteArray(Charsets.UTF_8)
    }

    /** The vault entries a payload carries; empty when missing or malformed. */
    fun parseVaultPayload(bytes: ByteArray?): List<VaultEntry> {
        if (bytes == null || bytes.isEmpty()) return emptyList()
        val o = try { JSONObject(String(bytes, Charsets.UTF_8)) } catch (_: Exception) { return emptyList() }
        if (o.optInt("format", 0) != 1) return emptyList()
        val arr = o.optJSONArray("entries") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val e = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = e.optString("id")
            if (id.isEmpty()) null else VaultEntry(id, e.optString("module"), e.optString("label"), e.optString("username"), e.optString("password"))
        }
    }
}

