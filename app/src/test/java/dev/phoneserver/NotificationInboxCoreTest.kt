package dev.phoneserver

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
