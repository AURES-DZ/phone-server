package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Test

class DashboardWebPermissionCoreTest {
    private val port = 8800
    private val audio = DashboardWebPermissionCore.AUDIO_CAPTURE
    private val origin = "http://127.0.0.1:$port/"

    @Test fun grantsAudioOnlyForPanelOriginWhenRuntimePermissionIsHeld() {
        assertEquals(DashboardWebPermissionCore.Action.GRANT,
            DashboardWebPermissionCore.decide(origin, port, setOf(audio), audioGranted = true))
    }

    @Test fun asksForRuntimePermissionBeforeGrantingAudio() {
        assertEquals(DashboardWebPermissionCore.Action.REQUEST,
            DashboardWebPermissionCore.decide(origin, port, setOf(audio), audioGranted = false))
    }

    @Test fun deniesForeignOriginsAndUserinfoTricks() {
        assertEquals(DashboardWebPermissionCore.Action.DENY,
            DashboardWebPermissionCore.decide("http://192.168.1.20:$port/", port, setOf(audio), true))
        assertEquals(DashboardWebPermissionCore.Action.DENY,
            DashboardWebPermissionCore.decide("https://127.0.0.1:$port/", port, setOf(audio), true))
        assertEquals(DashboardWebPermissionCore.Action.DENY,
            DashboardWebPermissionCore.decide("http://user:pass@127.0.0.1:$port/", port, setOf(audio), true))
        assertEquals(DashboardWebPermissionCore.Action.DENY,
            DashboardWebPermissionCore.decide("http://127.0.0.1:9999/", port, setOf(audio), true))
        assertEquals(DashboardWebPermissionCore.Action.DENY,
            DashboardWebPermissionCore.decide(null, port, setOf(audio), true))
    }

    @Test fun deniesVideoMixedOrEmptyRequests() {
        assertEquals(DashboardWebPermissionCore.Action.DENY,
            DashboardWebPermissionCore.decide(origin, port, setOf("android.webkit.resource.VIDEO_CAPTURE"), true))
        assertEquals(DashboardWebPermissionCore.Action.DENY,
            DashboardWebPermissionCore.decide(origin, port, setOf(audio, "android.webkit.resource.VIDEO_CAPTURE"), true))
        assertEquals(DashboardWebPermissionCore.Action.DENY,
            DashboardWebPermissionCore.decide(origin, port, emptySet(), true))
    }
}
