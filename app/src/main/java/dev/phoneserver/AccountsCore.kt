package dev.phoneserver

import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Phone-local account records and their pure logic (unit-tested). Cluster accounts are
 * these same records replicated signed between members (see [merge]); persistence and
 * session wiring live outside this core.
 *
 * Passwords are only ever stored as PBKDF2 hashes with a per-account salt, in the form
 * `pbkdf2:<iterations>:<saltHex>:<hashHex>`. Roles map to MCP scopes via [roleScopes]:
 * admin gets everything, operator gets no shell/firewall/tailscale/device-admin, viewer
 * is read-only.
 */
object AccountsCore {
    const val ROLE_ADMIN = "admin"
    const val ROLE_OPERATOR = "operator"
    const val ROLE_VIEWER = "viewer"
    val ROLES = listOf(ROLE_ADMIN, ROLE_OPERATOR, ROLE_VIEWER)

    const val ITERATIONS = 60_000
    private const val KEY_BITS = 256

    data class Account(
        val id: String, val name: String, val role: String, val secret: String,
        val disabled: Boolean = false, val created: Long = 0, val version: Long = 1,
    ) {
        /** Storage form (includes the password hash). Never exposed over the API. */
        fun toStorageJson() = JSONObject().put("id", id).put("name", name).put("role", role)
            .put("secret", secret).put("disabled", disabled).put("created", created)
            .put("version", version)

        /** Public view: identity and role only. */
        fun json() = JSONObject().put("id", id).put("name", name).put("role", role)
            .put("disabled", disabled).put("created", created).put("version", version)
    }

    fun fromStorageJson(o: JSONObject): Account? {
        val id = o.optString("id")
        val name = o.optString("name")
        val secret = o.optString("secret")
        val role = o.optString("role").takeIf { it in ROLES } ?: return null
        if (id.isEmpty() || name.isEmpty() || secret.isEmpty()) return null
        return Account(id, name, role, secret, o.optBoolean("disabled"),
            o.optLong("created"), o.optLong("version", 1L).takeIf { it > 0 } ?: 1L)
    }

    fun hashPassword(password: String, salt: ByteArray): String {
        val hash = pbkdf2(password, salt, ITERATIONS)
        return "pbkdf2:$ITERATIONS:${salt.toHex()}:${hash.toHex()}"
    }

    fun newAccount(
        id: String, name: String, password: String, role: String,
        now: Long = System.currentTimeMillis(), salt: ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) },
    ): Account {
        require(role in ROLES) { "unknown role: $role" }
        require(id.isNotBlank() && name.isNotBlank()) { "account id and name are required" }
        return Account(id.trim(), name.trim(), role, hashPassword(password, salt), false, now, 1L)
    }

    fun verify(account: Account, password: String): Boolean {
        if (account.disabled || password.isEmpty()) return false
        val parts = account.secret.split(":")
        if (parts.size != 4 || parts[0] != "pbkdf2") return false
        val iterations = parts[1].toIntOrNull() ?: return false
        val salt = parts[2].hexToBytes() ?: return false
        val expected = parts[3].hexToBytes() ?: return false
        val actual = pbkdf2(password, salt, iterations)
        return MessageDigest.isEqual(actual, expected)
    }

    fun authenticate(accounts: List<Account>, name: String, password: String): Account? =
        accounts.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
            ?.takeIf { verify(it, password) }

    fun roleScopes(role: String): List<String> = when (role) {
        ROLE_ADMIN -> McpCore.ALL_SCOPES.sorted()
        ROLE_OPERATOR -> listOf("read", "write", "cluster", "files", "git", "network", "services").sorted()
        else -> listOf("read")
    }

    /**
     * Cluster replication merge for one incoming record: higher version wins; on a version
     * tie a disabled record wins (a revocation must never be undone by a stale enable);
     * otherwise the existing record stands.
     */
    fun merge(existing: List<Account>, incoming: Account): List<Account> {
        val idx = existing.indexOfFirst { it.id == incoming.id }
        if (idx < 0) return existing + incoming
        val cur = existing[idx]
        val incomingWins = incoming.version > cur.version ||
            (incoming.version == cur.version && incoming.disabled && !cur.disabled)
        if (!incomingWins) return existing
        return existing.toMutableList().also { it[idx] = incoming }
    }

    private fun pbkdf2(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_BITS)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun String.hexToBytes(): ByteArray? {
        if (length % 2 != 0) return null
        val out = ByteArray(length / 2)
        for (i in out.indices) {
            val hi = Character.digit(this[2 * i], 16)
            val lo = Character.digit(this[2 * i + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) + lo).toByte()
        }
        return out
    }
}
