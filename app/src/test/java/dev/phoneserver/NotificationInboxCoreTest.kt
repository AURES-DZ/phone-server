package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationInboxCoreTest {
    @Test fun validPackageAcceptsAndroidNamesAndRejectsInjection() {
        assertTrue(NotificationInboxCore.validPackage("com.whatsapp"))
        assertTrue(NotificationInboxCore.validPackage("org.telegram.messenger"))
        assertFalse(NotificationInboxCore.validPackage(""))
        assertFalse(NotificationInboxCore.validPackage("nodots"))
        assertFalse(NotificationInboxCore.validPackage("com.bad;rm -rf /"))
        assertFalse(NotificationInboxCore.validPackage("../evil.pkg"))
    }

    @Test fun defaultCaptureIsAllowAndMuteStopsCapture() {
        val policies = mutableMapOf<String, NotificationInboxCore.AppMode>()
        assertTrue(NotificationInboxCore.shouldCapture(policies, "com.whatsapp"))
        NotificationInboxCore.setPolicy(policies, "com.whatsapp", NotificationInboxCore.AppMode.MUTE)
        assertFalse(NotificationInboxCore.shouldCapture(policies, "com.whatsapp"))
        assertTrue(NotificationInboxCore.shouldCapture(policies, "org.telegram.messenger"))
        assertEquals(NotificationInboxCore.AppMode.MUTE, NotificationInboxCore.modeFor(policies, "com.whatsapp"))
    }

    @Test fun allowRemovesTheOverrideAndInvalidPackagesAreIgnored() {
        val policies = mutableMapOf("com.whatsapp" to NotificationInboxCore.AppMode.MUTE)
        NotificationInboxCore.setPolicy(policies, "com.whatsapp", NotificationInboxCore.AppMode.ALLOW)
        assertTrue(policies.isEmpty())
        NotificationInboxCore.setPolicy(policies, "bad;name", NotificationInboxCore.AppMode.MUTE)
        assertTrue(policies.isEmpty())
    }

    @Test fun notifyPolicyMappingUsesExistingNotifyPolicyCore() {
        val policies = mapOf("com.whatsapp" to NotificationInboxCore.AppMode.MUTE)
        assertEquals(NotifyPolicyCore.Policy.NEVER, NotificationInboxCore.notifyPolicyFor(policies, "com.whatsapp"))
        assertEquals(NotifyPolicyCore.Policy.ALL, NotificationInboxCore.notifyPolicyFor(policies, "com.other.app"))
    }

    @Test fun retentionConfigValidatesBoundsAndKeepsBase() {
        val base = NotificationInboxCore.DEFAULT_CONFIG
        val updated = NotificationInboxCore.retentionConfig(
            JSONObject().put("notificationsDays", 14).put("notificationsMax", 800).put("perAppMax", 60), base)
        assertEquals(14, updated.maxAgeDays)
        assertEquals(800, updated.maxEntries)
        assertEquals(60, updated.maxPerPackage)
        // Absent keys keep the existing values.
        val kept = NotificationInboxCore.retentionConfig(JSONObject().put("notificationsDays", 7), updated)
        assertEquals(7, kept.maxAgeDays)
        assertEquals(800, kept.maxEntries)
        // Out-of-range or inconsistent values are rejected loudly.
        for (bad in listOf(
            JSONObject().put("notificationsDays", 0),
            JSONObject().put("notificationsDays", 366),
            JSONObject().put("notificationsMax", 49),
            JSONObject().put("notificationsMax", 2001),
            JSONObject().put("perAppMax", 4),
            JSONObject().put("perAppMax", 501),
            JSONObject().put("notificationsMax", 100).put("perAppMax", 200),
        )) {
            var threw = false
            try { NotificationInboxCore.retentionConfig(bad, base) } catch (e: IllegalArgumentException) { threw = true }
            assertTrue(bad.toString(), threw)
        }
    }

    private fun entry(key: String, text: String, time: Long = System.currentTimeMillis()) =
        NotificationInboxCore.Entry(
            key = key, packageName = "com.whatsapp", title = "Chat", text = text,
            time = time, category = "message",
        )

    @Test fun addingSameKeyUpdatesInPlaceInsteadOfDuplicating() {
        val inbox = mutableListOf<NotificationInboxCore.Entry>()
        NotificationInboxCore.add(inbox, entry("com.whatsapp|0|1", "first"))
        NotificationInboxCore.add(inbox, entry("com.whatsapp|0|1", "updated"))
        assertEquals(1, inbox.size)
        assertEquals("updated", inbox[0].text)
        // A different key is a different notification and is kept separately.
        NotificationInboxCore.add(inbox, entry("com.whatsapp|0|2", "other"))
        assertEquals(2, inbox.size)
    }

    @Test fun blankKeysAreNeverDeduped() {
        val inbox = mutableListOf<NotificationInboxCore.Entry>()
        NotificationInboxCore.add(inbox, entry("", "one"))
        NotificationInboxCore.add(inbox, entry("", "two"))
        assertEquals(2, inbox.size)
    }

    @Test fun policiesRoundTripThroughJsonAndIgnoreGarbage() {
        val policies = mapOf("com.whatsapp" to NotificationInboxCore.AppMode.MUTE)
        val json = NotificationInboxCore.policiesJson(policies).toString()
        assertTrue(json.contains("\"default\":\"allow\""))
        assertEquals(policies, NotificationInboxCore.parsePolicies(json))
        assertEquals(emptyMap<String, NotificationInboxCore.AppMode>(), NotificationInboxCore.parsePolicies("not json"))
        assertEquals(
            mapOf("com.ok.app" to NotificationInboxCore.AppMode.MUTE),
            NotificationInboxCore.parsePolicies("{\"com.ok.app\":\"mute\",\"bad\":\"mute\"}"),
        )
    }
}
