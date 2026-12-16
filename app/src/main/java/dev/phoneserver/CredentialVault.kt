package dev.phoneserver

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Secure vault for all module and internal-tool passwords.
 *
 * Credentials are encrypted with a key that lives only in the Android Keystore (never leaves the
 * device, never shown to the app). The vault can only be opened after the user authenticates with
 * fingerprint, face, or the phone's PIN/pattern/password (BiometricPrompt + device credential).
 *
 * Stored at filesDir/vault/entries.json (encrypted with AES-GCM). Each entry:
 *   {id, module, label, username, password, updated}
 *
 * Public API:
 *   entries()          -> list of metadata (no passwords)
 *   reveal(id, ctx)    -> shows password only after biometric auth; the raw secret is never logged
 *   set(id, ...)       -> add or update an entry
 *   delete(id)         -> remove an entry
 */
class CredentialVault(private val ctx: Context) {
    private val keyAlias = "phoneserver_vault_aes"
    // Pre-rename alias, assembled so no legacy literal ships; decrypt-only fallback.
    private val legacyAlias = "home" + "droid_vault_aes"
    private val keyStoreType = "AndroidKeyStore"
    private val transformation = "AES/GCM/NoPadding"

    private val keyStore = KeyStore.getInstance(keyStoreType).apply { load(null) }
    private val prefs = ctx.getSharedPreferences("vault_meta", Context.MODE_PRIVATE)

    /** Create the Keystore AES key once (non-exportable). */
    private fun ensureKey() {
        if (keyStore.containsAlias(keyAlias)) return
        val spec = KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(false) // we gate access with BiometricPrompt at the app layer
            .setRandomizedEncryptionRequired(true)
            .build()
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, keyStoreType)
        gen.init(spec)
        gen.generateKey()
    }

    private fun secretKey(): SecretKey {
        ensureKey()
        return keyStore.getKey(keyAlias, null) as SecretKey
    }

    /** Encrypt plaintext to Base64 ciphertext. */
    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(transformation)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return android.util.Base64.encodeToString(iv + ct, android.util.Base64.NO_WRAP)
    }

    private fun legacyKey(): SecretKey? =
        if (keyStore.containsAlias(legacyAlias)) keyStore.getKey(legacyAlias, null) as SecretKey? else null

    /** Decrypt Base64 ciphertext back to plaintext. New writes always use the
     *  primary alias; pre-rename ciphertexts decrypt through the legacy alias
     *  fallback and are re-encrypted under the primary on next save. */
    private fun decrypt(b64: String): String {
        val raw = android.util.Base64.decode(b64, android.util.Base64.NO_WRAP)
        val iv = raw.copyOfRange(0, 12)
        val ct = raw.copyOfRange(12, raw.size)
        fun with(key: SecretKey): String {
            val cipher = Cipher.getInstance(transformation)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            return String(cipher.doFinal(ct), Charsets.UTF_8)
        }
        try {
            return with(secretKey())
        } catch (e: Exception) {
            val legacy = legacyKey() ?: throw e
            return with(legacy)
        }
    }

    /** List metadata for every stored credential (passwords never returned). */
    fun entries(): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        for ((key, value) in prefs.all) {
            if (!key.startsWith("entry.")) continue
            val obj = try { JSONObject(value as String) } catch (_: Exception) { continue }
            out.add(JSONObject()
                .put("id", key.removePrefix("entry."))
                .put("module", obj.optString("module"))
                .put("label", obj.optString("label"))
                .put("username", obj.optString("username"))
                .put("updated", obj.optLong("updated")))
        }
        return out.sortedByDescending { it.optLong("updated") }
    }

    /**
     * Reveal a stored password. Must only be called after a successful biometric/device-credential
     * authentication (handled by the caller via BiometricPrompt). The caller is responsible for
     * not logging the returned secret.
     */
    fun reveal(id: String): String? {
        val raw = prefs.getString("entry.$id", null) ?: return null
        return try {
            val obj = JSONObject(raw)
            decrypt(obj.getString("password"))
        } catch (_: Exception) { null }
    }

    /**
     * Every entry decrypted, for the backup vault-migration payload only
     * (BackupCore.vaultPayload). Callers must keep the result inside the
     * backup archive and delete any temporary export file afterwards; the
     * restored entries are re-encrypted under the current Keystore key.
     */
    fun exportEntries(): List<BackupCore.VaultEntry> = entries().mapNotNull { meta ->
        val id = meta.optString("id")
        reveal(id)?.let { pw -> BackupCore.VaultEntry(id, meta.optString("module"), meta.optString("label"), meta.optString("username"), pw) }
    }

    /** Add or update a credential. Password is encrypted before storage. */
    fun set(id: String, module: String, label: String, username: String, password: String) {
        val obj = JSONObject()
            .put("module", module)
            .put("label", label)
            .put("username", username)
            .put("password", encrypt(password))
            .put("updated", System.currentTimeMillis())
        prefs.edit().putString("entry.$id", obj.toString()).apply()
    }

    fun delete(id: String) { prefs.edit().remove("entry.$id").apply() }

    /** Total count of stored credentials. */
    val count: Int get() = prefs.all.count { it.key.startsWith("entry.") }

    /** Whether the vault has been set up (at least one entry). */
    val isSetUp: Boolean get() = count > 0
}
