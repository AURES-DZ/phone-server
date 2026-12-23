package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** CLUSTERCALL-R1: call state parsing/merging is state-only, never a number or contact. */
class ClusterCoreTest {
    @Test fun normalizesAndroidCallStateCodes() {
        assertEquals(CallStateCore.IDLE, CallStateCore.fromCode(0))
        assertEquals(CallStateCore.RINGING, CallStateCore.fromCode(1))
        assertEquals(CallStateCore.OFFHOOK, CallStateCore.fromCode(2))
        assertEquals(CallStateCore.UNKNOWN, CallStateCore.fromCode(9))
    }

    @Test fun memberCallStateParsesEveryKnownState() {
        assertEquals(CallStateCore.IDLE, memberCallState(JSONObject().put("telephonyCallState", "idle")))
        assertEquals(CallStateCore.RINGING, memberCallState(JSONObject().put("telephonyCallState", "ringing")))
        assertEquals(CallStateCore.OFFHOOK, memberCallState(JSONObject().put("telephonyCallState", "offhook")))
        assertEquals(CallStateCore.UNKNOWN, memberCallState(JSONObject().put("telephonyCallState", "unknown")))
    }

    @Test fun absentOrGarbledStateMergesAsUnknown() {
        assertEquals(CallStateCore.UNKNOWN, memberCallState(null))
        assertEquals(CallStateCore.UNKNOWN, memberCallState(JSONObject()))
        assertEquals(CallStateCore.UNKNOWN, memberCallState(JSONObject().put("telephonyCallState", "")))
        assertEquals(CallStateCore.UNKNOWN, memberCallState(JSONObject().put("telephonyCallState", "1234567890")))
        assertEquals(CallStateCore.UNKNOWN, memberCallState(JSONObject().put("telephonyCallState", JSONObject.NULL)))
    }

    @Test fun aMemberStatusNeverLeaksANumberOrContactIntoTheCallState() {
        val status = JSONObject()
            .put("telephonyCallState", "ringing")
            .put("number", "+213555000000")
            .put("contact", "Someone")
        val state = memberCallState(status)
        assertEquals(CallStateCore.RINGING, state)
        assertFalse(state.contains("213"))
        assertFalse(state.contains("Someone"))
    }

    @Test fun busyCoversRingingAndOffhookOnly() {
        assertTrue(CallStateCore.busy("ringing"))
        assertTrue(CallStateCore.busy("OFFHOOK"))
        assertFalse(CallStateCore.busy("idle"))
        assertFalse(CallStateCore.busy("unknown"))
        assertFalse(CallStateCore.busy(null))
    }
}
