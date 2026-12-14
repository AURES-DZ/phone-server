package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class AccountsCoreTest {
    private val salt = ByteArray(16) { (it + 1).toByte() }

    private fun account(
        role: String = AccountsCore.ROLE_OPERATOR, disabled: Boolean = false, version: Long = 1,
        name: String = "sam", id: String = "a-sam",
    ) = AccountsCore.Account(id, name, role,
        AccountsCore.hashPassword("correct horse", salt), disabled, 100L, version)

    @Test fun hashAndVerifyRoundTrip() {
        val a = account()
        assertTrue(AccountsCore.verify(a, "correct horse"))
        assertFalse(AccountsCore.verify(a, "wrong"))
        assertFalse(AccountsCore.verify(a, ""))
        assertTrue(a.secret.startsWith("pbkdf2:60000:"))
        assertFalse(a.secret.contains("correct horse"))
    }

    @Test fun disabledAndMalformedSecretsNeverVerify() {
        assertFalse(AccountsCore.verify(account(disabled = true), "correct horse"))
        val bogus = account().copy(secret = "bogus")
        assertFalse(AccountsCore.verify(bogus, "correct horse"))
        val truncated = account().copy(secret = "pbkdf2:60000:zz:yy")
        assertFalse(AccountsCore.verify(truncated, "correct horse"))
    }

    @Test fun authenticateMatchesNameCaseInsensitively() {
        val accounts = listOf(account())
        assertNotNull(AccountsCore.authenticate(accounts, "SAM", "correct horse"))
        assertNotNull(AccountsCore.authenticate(accounts, " sam ", "correct horse"))
        assertNull(AccountsCore.authenticate(accounts, "sam", "nope"))
        assertNull(AccountsCore.authenticate(accounts, "other", "correct horse"))
    }

    @Test fun roleScopes() {
        val admin = AccountsCore.roleScopes(AccountsCore.ROLE_ADMIN)
        assertTrue(admin.containsAll(listOf("shell", "firewall", "tailscale", "cluster", "device-admin")))
        assertEquals(McpCore.ALL_SCOPES.sorted(), admin)
        val operator = AccountsCore.roleScopes(AccountsCore.ROLE_OPERATOR)
        assertTrue(operator.containsAll(listOf("read", "write", "files", "git", "services", "network", "cluster")))
        assertFalse(operator.contains("shell"))
        assertFalse(operator.contains("firewall"))
        assertFalse(operator.contains("tailscale"))
        assertFalse(operator.contains("device-admin"))
        assertEquals(listOf("read"), AccountsCore.roleScopes(AccountsCore.ROLE_VIEWER))
        assertEquals(listOf("read"), AccountsCore.roleScopes("whatever"))
    }

    @Test fun newAccountValidatesAndTrims() {
        val a = AccountsCore.newAccount(" a1 ", " sam ", "pw", AccountsCore.ROLE_VIEWER, 42L, salt)
        assertEquals("a1", a.id)
        assertEquals("sam", a.name)
        assertEquals(42L, a.created)
        assertTrue(AccountsCore.verify(a, "pw"))
        try {
            AccountsCore.newAccount("a2", "x", "pw", "superuser", 1L, salt)
            fail("unknown role must be rejected")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test fun storageRoundTripAndPublicJsonHidesSecret() {
        val a = account()
        val back = AccountsCore.fromStorageJson(a.toStorageJson())!!
        assertEquals(a, back)
        val pub = a.json()
        assertFalse(pub.has("secret"))
        assertEquals("sam", pub.optString("name"))
        assertNull(AccountsCore.fromStorageJson(a.toStorageJson().put("role", "superuser")))
        assertNull(AccountsCore.fromStorageJson(a.toStorageJson().put("secret", "")))
    }

    @Test fun mergeRules() {
        val base = listOf(account(version = 2))
        // Newer version wins.
        val newer = account(version = 3, role = AccountsCore.ROLE_ADMIN)
        assertEquals(newer, AccountsCore.merge(base, newer).single())
        // Older version is ignored.
        val older = account(version = 1, role = AccountsCore.ROLE_ADMIN)
        assertEquals(base, AccountsCore.merge(base, older))
        // Tie: a disable wins over an enable (revocation safety).
        val disabledTie = account(version = 2, disabled = true)
        assertEquals(disabledTie, AccountsCore.merge(base, disabledTie).single())
        // Tie without disable change keeps the existing record.
        val peerTie = account(version = 2, role = AccountsCore.ROLE_ADMIN)
        assertEquals(base, AccountsCore.merge(base, peerTie))
        // Unknown id appends.
        val other = account(id = "a-other", name = "other")
        assertEquals(2, AccountsCore.merge(base, other).size)
    }
}
