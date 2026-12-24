package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** REQ-20261223-076: casting is reachable only through per-session consent. */
class MirrorCastCoreTest {
    @Test fun castingRequiresConsentFirst() {
        val s = MirrorCastCore.State.IDLE
        assertNull(MirrorCastCore.next(s, MirrorCastCore.Event.CONSENT_GRANTED))
        assertEquals(MirrorCastCore.State.AWAITING_CONSENT, MirrorCastCore.next(s, MirrorCastCore.Event.REQUEST))
        assertEquals(
            MirrorCastCore.State.CASTING,
            MirrorCastCore.next(MirrorCastCore.State.AWAITING_CONSENT, MirrorCastCore.Event.CONSENT_GRANTED),
        )
        assertFalse(MirrorCastCore.canCast(MirrorCastCore.State.AWAITING_CONSENT))
        assertFalse(MirrorCastCore.canCast(MirrorCastCore.State.IDLE))
        assertTrue(MirrorCastCore.canCast(MirrorCastCore.State.CASTING))
    }

    @Test fun everyStopPathLandsStoppedAndClearsTheSize() {
        for (event in listOf(
            MirrorCastCore.Event.STOP_REQUESTED,
            MirrorCastCore.Event.SERVER_STOPPED,
            MirrorCastCore.Event.REVOKED,
        )) {
            val casting = MirrorCastCore.Session(MirrorCastCore.State.CASTING, 1080, 2400, 30)
            val stopping = MirrorCastCore.transition(casting, event)
            assertEquals(event.name, MirrorCastCore.State.STOPPING, stopping?.state)
            val stopped = MirrorCastCore.transition(stopping!!, MirrorCastCore.Event.SERVER_STOPPED)
            assertEquals(MirrorCastCore.State.STOPPED, stopped?.state)
            assertEquals(0, stopped?.width)
            assertEquals(0, stopped?.fps)
        }
        assertEquals(
            MirrorCastCore.State.STOPPED,
            MirrorCastCore.next(MirrorCastCore.State.AWAITING_CONSENT, MirrorCastCore.Event.CONSENT_DENIED),
        )
    }

    @Test fun aStoppedSessionCanAskAgainButNeverJumpToCasting() {
        assertEquals(
            MirrorCastCore.State.AWAITING_CONSENT,
            MirrorCastCore.next(MirrorCastCore.State.STOPPED, MirrorCastCore.Event.REQUEST),
        )
        assertNull(MirrorCastCore.next(MirrorCastCore.State.STOPPED, MirrorCastCore.Event.CONSENT_GRANTED))
        assertNull(MirrorCastCore.next(MirrorCastCore.State.CASTING, MirrorCastCore.Event.CONSENT_GRANTED))
    }

    @Test fun sizesAreBoundedBeforeConsent() {
        assertTrue(MirrorCastCore.validSize(1080, 2400, 30))
        assertFalse(MirrorCastCore.validSize(0, 1080, 30))
        assertFalse(MirrorCastCore.validSize(1080, 2400, 0))
        assertFalse(MirrorCastCore.validSize(1080, 2400, 120))
        try {
            MirrorCastCore.sized(MirrorCastCore.Session(), 100, 100, 30)
            fail("an unusable size must be refused")
        } catch (expected: IllegalArgumentException) {
            // expected
        }
        val sized = MirrorCastCore.sized(MirrorCastCore.Session(MirrorCastCore.State.CASTING), 720, 1600, 30)
        assertEquals(720, sized.width)
    }
}
