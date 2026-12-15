package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class FirewallPresetCoreTest {
    private fun ip(s: String) = FirewallCore.parseIp(s)!!
    private fun rulesOf(p: FirewallCore.Preset) = p.rules
    private fun cidrs(p: FirewallCore.Preset) = p.rules.map { it.cidr.toString() }

    @Test fun catalogHasTheNamedPresetsInOrder() {
        val catalog = FirewallPresetCore.catalog(emptyList())
        assertEquals(
            listOf("lockdown", "home", "tailnet-only", "home-tailnet", "custom"),
            catalog.map { it.id },
        )
        assertEquals(FirewallPresetCore.IDS, catalog.map { it.id })
        assertTrue(catalog.all { it.name.isNotBlank() && it.note.isNotBlank() })
        // Custom carries the current rules verbatim.
        val current = FirewallPresetCore.plan("home", emptyList()).getOrThrow().rules
        assertEquals(current.map { it.toJson().toString() },
            FirewallPresetCore.catalog(current).last().rules.map { it.toJson().toString() })
    }

    @Test fun presetsCompileDownToExistingRules() {
        val byId = FirewallPresetCore.catalog(emptyList()).associateBy { it.id }
        assertEquals(listOf("0.0.0.0/0", "::/0"), cidrs(byId.getValue("lockdown")))
        assertTrue(byId.getValue("lockdown").rules.all { it.action == "deny" && it.scope == "all" })
        assertEquals(listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16"), cidrs(byId.getValue("home")))
        assertEquals(listOf("100.64.0.0/10"), cidrs(byId.getValue("tailnet-only")))
        assertEquals(listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "100.64.0.0/10"), cidrs(byId.getValue("home-tailnet")))
        for (p in byId.values) {
            assertTrue(p.id, p.rules.all { it.scope == "all" })
            // Round-trip through the existing rule parser: presets are ordinary rules.
            val round = FirewallCore.rules(JSONObject().put("rules", JSONArray(p.rules.map { it.toJson() }))).getOrThrow()
            assertEquals(p.id, cidrs(p), round.map { it.cidr.toString() })
            assertEquals(p.id, p.rules.map { it.action }, round.map { it.action })
        }
    }

    @Test fun noPresetOpensPublicExposureByDefault() {
        // MISSION-003 default-deny: no allow rule may cover the whole internet, and every
        // fixed preset refuses a public address unknown to any private range.
        for (p in FirewallPresetCore.catalog(emptyList())) {
            if (p.id == "custom") continue // the user's own rules; applying it changes nothing
            assertFalse(p.id, p.rules.any { it.action == "allow" && (it.cidr.toString() == "0.0.0.0/0" || it.cidr.toString() == "::/0") })
            assertFalse(p.id, FirewallCore.allows(p.rules, "dashboard", ip("8.8.8.8")))
            assertFalse(p.id, FirewallCore.allows(p.rules, "dashboard", ip("2001:db8::1")))
            assertFalse(p.id, FirewallCore.allows(p.rules, "web", ip("198.51.100.7")))
        }
    }

    @Test fun presetVerdictsMatchTheirNames() {
        val byId = FirewallPresetCore.catalog(emptyList()).associateBy { it.id }
        val home = rulesOf(byId.getValue("home"))
        assertTrue(FirewallCore.allows(home, "dashboard", ip("192.168.1.20")))
        assertTrue(FirewallCore.allows(home, "dashboard", ip("172.20.1.2")))
        assertFalse(FirewallCore.allows(home, "dashboard", ip("100.101.102.103")))
        val tailnet = rulesOf(byId.getValue("tailnet-only"))
        assertTrue(FirewallCore.allows(tailnet, "dashboard", ip("100.101.102.103")))
        assertFalse(FirewallCore.allows(tailnet, "dashboard", ip("192.168.1.20")))
        val both = rulesOf(byId.getValue("home-tailnet"))
        assertTrue(FirewallCore.allows(both, "dashboard", ip("192.168.1.20")))
        assertTrue(FirewallCore.allows(both, "dashboard", ip("100.101.102.103")))
        assertFalse(FirewallCore.allows(both, "dashboard", ip("8.8.8.8")))
        val lockdown = rulesOf(byId.getValue("lockdown"))
        assertFalse(FirewallCore.allows(lockdown, "dashboard", ip("192.168.1.20")))
        assertFalse(FirewallCore.allows(lockdown, "dashboard", ip("100.101.102.103")))
        // The phone itself is always allowed, so lockdown cannot strand the owner on-device.
        assertTrue(FirewallCore.allows(lockdown, "dashboard", ip("127.0.0.1")))
        assertTrue(FirewallCore.allows(lockdown, "dashboard", ip("::1")))
    }

    @Test fun unknownAndBlankPresetsAreRejected() {
        for (bad in listOf("", "  ", "open", "public", "home-tailnet-only", "lock-down")) {
            val r = FirewallPresetCore.plan(bad, emptyList())
            assertTrue(bad, r.isFailure)
        }
        val msg = FirewallPresetCore.plan("open", emptyList()).exceptionOrNull()?.message ?: ""
        assertTrue(msg, msg.contains("lockdown") && msg.contains("tailnet-only") && msg.contains("custom"))
        // Case and surrounding space do not matter.
        assertEquals("home", FirewallPresetCore.plan(" HOME ", emptyList()).getOrThrow().id)
        assertEquals("tailnet-only", FirewallPresetCore.plan("Tailnet-Only", emptyList()).getOrThrow().id)
    }

    @Test fun activeDetectionIgnoresNotesButNotRules() {
        val home = FirewallPresetCore.plan("home", emptyList()).getOrThrow().rules
        assertEquals("home", FirewallPresetCore.activeId(home))
        // Same ranges under different labels are still the home preset.
        val relabelled = home.map { FirewallCore.Rule(it.action, it.cidr, it.scope, "mine") }
        assertEquals("home", FirewallPresetCore.activeId(relabelled))
        assertEquals("lockdown", FirewallPresetCore.activeId(
            FirewallPresetCore.plan("lockdown", emptyList()).getOrThrow().rules))
        assertEquals("tailnet-only", FirewallPresetCore.activeId(
            FirewallPresetCore.plan("tailnet-only", emptyList()).getOrThrow().rules))
        // Anything else — including no rules at all — is the user's custom set.
        assertEquals("custom", FirewallPresetCore.activeId(emptyList()))
        val bespoke = home + FirewallCore.Rule("deny", FirewallCore.parseCidr("192.168.1.66")!!, "all", "one host")
        assertEquals("custom", FirewallPresetCore.activeId(bespoke))
        // The catalog JSON flags exactly the active preset.
        val json = FirewallPresetCore.catalogJson(home)
        val flags = (0 until json.length()).map { json.getJSONObject(it).getString("id") to json.getJSONObject(it).getBoolean("active") }
        assertEquals(listOf("lockdown" to false, "home" to true, "tailnet-only" to false, "home-tailnet" to false, "custom" to false), flags)
        val customJson = FirewallPresetCore.catalogJson(bespoke)
        assertTrue(customJson.getJSONObject(customJson.length() - 1).getBoolean("active"))
        assertEquals(bespoke.size, customJson.getJSONObject(customJson.length() - 1).getJSONArray("rules").length())
    }
}
