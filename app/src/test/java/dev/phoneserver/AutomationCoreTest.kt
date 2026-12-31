package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure automation rules (v1.3 W2, CM-01): schemas, validation, parsing and matching. */
class AutomationCoreTest {

    private fun rule(id: String = "r1", name: String = "Night", trigger: Boolean = true, action: Boolean = true): JSONObject {
        val r = JSONObject().put("id", id).put("name", name).put("enabled", true)
        if (trigger) r.put("triggers", JSONArray().put(JSONObject().put("type", AutomationCore.TRIGGER_TIME)))
        if (action) r.put("actions", JSONArray().put(JSONObject().put("type", AutomationCore.ACTION_SET_VARIABLE)))
        return r
    }

    @Test fun validateRuleAcceptsACompleteRule() {
        assertEquals(Pair(true, "Valid"), AutomationCore.validateRule(rule()))
    }

    @Test fun validateRuleRejectsMissingParts() {
        assertFalse(AutomationCore.validateRule(rule(id = " ")).first)
        assertFalse(AutomationCore.validateRule(rule(name = "")).first)
        assertFalse(AutomationCore.validateRule(rule(trigger = false)).first)
        assertFalse(AutomationCore.validateRule(rule(action = false)).first)
    }

    @Test fun schemaEnumsCarryEveryTriggerConditionAndAction() {
        val triggers = AutomationCore.triggerSchema().getJSONObject("properties").getJSONObject("type").getJSONArray("enum")
        assertTrue(triggers.length() >= 15)
        val conditions = AutomationCore.conditionSchema().getJSONObject("properties").getJSONObject("type").getJSONArray("enum")
        assertEquals(9, conditions.length())
        val actions = AutomationCore.actionSchema().getJSONObject("properties").getJSONObject("type").getJSONArray("enum")
        assertEquals(27, actions.length())
        assertTrue(AutomationCore.ruleSchema().getJSONArray("required").toString().contains("triggers"))
    }

    @Test fun parseRulesSkipsGarbageAndRoundTrips() {
        assertTrue(AutomationCore.parseRules("").isEmpty())
        assertTrue(AutomationCore.parseRules("not json").isEmpty())
        val rules = listOf(rule("a"), rule("b"))
        val parsed = AutomationCore.parseRules(AutomationCore.serializeRules(rules))
        assertEquals(listOf("a", "b"), parsed.map { it.getString("id") })
        // A non-object entry is dropped instead of throwing.
        assertEquals(1, AutomationCore.parseRules("""[1,{"id":"x"}]""").size)
    }

    @Test fun batteryMatchingHonoursTheOperatorAndUnreadableLevel() {
        assertTrue(AutomationCore.batteryMatches(20, 30, "<="))
        assertFalse(AutomationCore.batteryMatches(40, 30, "<="))
        assertTrue(AutomationCore.batteryMatches(30, 30, "=="))
        assertTrue(AutomationCore.batteryMatches(50, 30, ">="))
        assertFalse(AutomationCore.batteryMatches(-1, 100, "<="))
        assertFalse(AutomationCore.batteryMatches(50, 30, "~"))
    }

    @Test fun timeRangeMatchesNormalAndOvernightWindows() {
        assertTrue(AutomationCore.timeRangeMatches("09:30", "08:00", "17:00"))
        assertFalse(AutomationCore.timeRangeMatches("18:00", "08:00", "17:00"))
        // Overnight window 22:00–06:00: the old plain comparison never matched it.
        assertTrue(AutomationCore.timeRangeMatches("23:15", "22:00", "06:00"))
        assertTrue(AutomationCore.timeRangeMatches("05:59", "22:00", "06:00"))
        assertFalse(AutomationCore.timeRangeMatches("12:00", "22:00", "06:00"))
    }

    @Test fun wifiMatchingUsesTheRequestedSsidOrAnyConnection() {
        assertTrue(AutomationCore.wifiMatches(true, "Home", true, ""))
        assertFalse(AutomationCore.wifiMatches(false, "", true, ""))
        assertTrue(AutomationCore.wifiMatches(true, "Home", true, "Home"))
        assertFalse(AutomationCore.wifiMatches(true, "Cafe", true, "Home"))
        assertTrue(AutomationCore.wifiMatches(false, "", false, "Home"))
        assertFalse(AutomationCore.wifiMatches(true, "Home", false, ""))
    }
}
