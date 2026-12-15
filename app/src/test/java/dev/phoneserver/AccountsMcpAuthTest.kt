package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Test

class AccountsMcpAuthTest {
    private val salt = ByteArray(16) { (it + 1).toByte() }

    private fun account(
        name: String = "sam", role: String = AccountsCore.ROLE_OPERATOR,
        disabled: Boolean = false, version: Long = 1,
    ) = AccountsCore.Account("a-$name", name, role,
        AccountsCore.hashPassword("correct horse battery", salt), disabled, 100L, version)

    @Test fun credentialParseValidAndPasswordMayContainColons() {
        assertEquals("sam" to "correct horse",
            AccountsCore.parseAccountCredential("account:sam:correct horse"))
        assertEquals("sam" to "p:a:ss",
            AccountsCore.parseAccountCredential("account:sam:p:a:ss"))
    }

    @Test fun credentialParseRejectsMissingPrefixAndMalformed() {
        assertEquals(null, AccountsCore.parseAccountCredential(null))
        assertEquals(null, AccountsCore.parseAccountCredential(""))
        assertEquals(null, AccountsCore.parseAccountCredential("ps_0123456789abcdef"))
        assertEquals(null, AccountsCore.parseAccountCredential("account:sam"))
        assertEquals(null, AccountsCore.parseAccountCredential("account:"))
        assertEquals(null, AccountsCore.parseAccountCredential("account::correct horse"))
        assertEquals(null, AccountsCore.parseAccountCredential("account:sam:"))
        assertEquals(null, AccountsCore.parseAccountCredential("account: :correct horse"))
        assertEquals(null, AccountsCore.parseAccountCredential("account:sam:" + "x".repeat(200)))
    }

    @Test fun storedCredentialAuthenticatesWithRoleScopes() {
        val stored = AccountsCore.accountsToJson(listOf(account()))
        val cred = AccountsCore.parseAccountCredential("account:SAM:correct horse battery")!!
        val authed = AccountsCore.authenticate(AccountsCore.parseAccounts(stored), cred.first, cred.second)
        assertEquals(AccountsCore.ROLE_OPERATOR, authed?.role)
        assertEquals(AccountsCore.roleScopes(AccountsCore.ROLE_OPERATOR),
            authed?.role?.let { AccountsCore.roleScopes(it) })
        assertEquals(null, AccountsCore.authenticate(
            AccountsCore.parseAccounts(stored), "sam", "wrong horse battery"))
        val disabled = AccountsCore.accountsToJson(listOf(account(disabled = true)))
        assertEquals(null, AccountsCore.authenticate(
            AccountsCore.parseAccounts(disabled), "sam", "correct horse battery"))
        val viewerCred = AccountsCore.parseAccountCredential("account:lee:correct horse battery")!!
        val viewer = AccountsCore.authenticate(
            AccountsCore.parseAccounts(AccountsCore.accountsToJson(
                listOf(account(name = "lee", role = AccountsCore.ROLE_VIEWER)))),
            viewerCred.first, viewerCred.second)
        assertEquals(listOf("read"), viewer?.role?.let { AccountsCore.roleScopes(it) })
    }

    @Test fun accountsJsonRoundTripHidesPlaintext() {
        val accounts = listOf(
            account(),
            account(name = "lee", role = AccountsCore.ROLE_VIEWER, disabled = true, version = 3),
        )
        val json = AccountsCore.accountsToJson(accounts)
        assertEquals(accounts, AccountsCore.parseAccounts(json))
        assertEquals(true, json.contains("pbkdf2:60000:"))
        assertEquals(false, json.contains("correct horse battery"))
        assertEquals("[]", AccountsCore.accountsToJson(emptyList()))
        assertEquals(emptyList<AccountsCore.Account>(), AccountsCore.parseAccounts("[]"))
        assertEquals(emptyList<AccountsCore.Account>(), AccountsCore.parseAccounts(""))
        assertEquals(emptyList<AccountsCore.Account>(), AccountsCore.parseAccounts("not json"))
    }

    @Test fun parseAccountsSkipsMalformedEntries() {
        val json = """[{"id":"a1","name":"sam","role":"viewer","secret":"pbkdf2:1:00:00","created":5,"version":2},{"id":"","name":"bad","role":"viewer","secret":"x"},{"id":"a2","name":"eve","role":"superuser","secret":"x"},42]"""
        val parsed = AccountsCore.parseAccounts(json)
        assertEquals(1, parsed.size)
        assertEquals("sam", parsed[0].name)
        assertEquals(2L, parsed[0].version)
    }
}
