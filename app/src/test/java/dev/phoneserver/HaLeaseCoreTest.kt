package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HaLeaseCoreTest {
    private fun members(vararg pairs: Pair<String, Boolean>) =
        pairs.map { HaLeaseCore.Member(it.first, it.second) }

    private fun input(
        self: String,
        primary: String?,
        held: Long,
        mode: HaLeaseCore.Mode = HaLeaseCore.Mode.AUTOMATIC,
        witness: Long = 0L,
        vararg pairs: Pair<String, Boolean>
    ) = HaLeaseCore.Input(self, primary, members(*pairs), held, mode, witness)

    @Test fun aStrictMajorityIsNeeded() {
        assertEquals(0, HaLeaseCore.quorum(0))
        assertEquals(1, HaLeaseCore.quorum(1))
        assertEquals(2, HaLeaseCore.quorum(2))
        assertEquals(2, HaLeaseCore.quorum(3))
        assertEquals(3, HaLeaseCore.quorum(4))
        assertEquals(3, HaLeaseCore.quorum(5))
        assertEquals(4, HaLeaseCore.quorum(7))
    }

    @Test fun thePrimaryKeepsTheAppWhileItAnswers() {
        val d = HaLeaseCore.decide(input("b", "b", 4, HaLeaseCore.Mode.AUTOMATIC, 0,
            "a" to true, "b" to true, "c" to true))
        assertEquals("b", d.owner)
        assertEquals(4, d.term)
        assertEquals("primary", d.role)
        assertTrue(d.quorum)
        assertEquals(2, d.needed)
    }

    @Test fun aFollowerDoesNotPromoteItselfWhileThePrimaryAnswers() {
        val d = HaLeaseCore.decide(input("a", "b", 4, HaLeaseCore.Mode.AUTOMATIC, 0,
            "a" to true, "b" to true, "c" to true))
        assertEquals("b", d.owner)
        assertEquals("follower", d.role)
        assertEquals(4, d.term)
    }

    @Test fun aMajorityPromotesTheNextPhoneAndMovesTheTermForward() {
        val promoted = HaLeaseCore.decide(input("a", "b", 7, HaLeaseCore.Mode.AUTOMATIC, 0,
            "a" to true, "b" to false, "c" to true))
        assertEquals("a", promoted.owner)
        assertEquals(8, promoted.term)
        assertEquals("promoted", promoted.role)
        assertEquals("follower", HaLeaseCore.decide(input("c", "b", 7, HaLeaseCore.Mode.AUTOMATIC, 0,
            "a" to true, "b" to false, "c" to true)).role)
    }

    @Test fun twoPhonesNeverPromoteWithoutAWitness() {
        val d = HaLeaseCore.decide(input("a", "b", 3, HaLeaseCore.Mode.AUTOMATIC, 0,
            "a" to true, "b" to false))
        assertNull(d.owner)
        assertEquals("none", d.role)
        assertEquals(3, d.term)
        assertFalse(d.quorum)
        assertEquals(2, d.needed)
        assertTrue(d.reason.contains("1 of 2"))
    }

    @Test fun aWitnessGrantAllowsTheTwoPhoneFailover() {
        val d = HaLeaseCore.decide(input("a", "b", 3, HaLeaseCore.Mode.WITNESS, 4,
            "a" to true, "b" to false))
        assertEquals("a", d.owner)
        assertEquals(4, d.term)
        assertEquals("promoted", d.role)
        assertTrue(d.reason.contains("witness"))
    }

    @Test fun anOldWitnessGrantIsNotEnough() {
        val d = HaLeaseCore.decide(input("a", "b", 5, HaLeaseCore.Mode.WITNESS, 5,
            "a" to true, "b" to false))
        assertNull(d.owner)
        assertEquals(5, d.term)
    }

    @Test fun manualModeWaitsForTheUserButKeepsThePrimaryServing() {
        val down = HaLeaseCore.decide(input("a", "b", 1, HaLeaseCore.Mode.MANUAL, 0,
            "a" to true, "b" to false, "c" to true))
        assertNull(down.owner)
        assertTrue(down.reason.contains("manual"))

        val up = HaLeaseCore.decide(input("a", "a", 1, HaLeaseCore.Mode.MANUAL, 0,
            "a" to true, "b" to true, "c" to true))
        assertEquals("a", up.owner)
        assertEquals("primary", up.role)
    }

    @Test fun anIsolatedPrimaryStopsInsteadOfServingASplitBrain() {
        // Four members, only two answer: the chosen primary must not act without a majority.
        val d = HaLeaseCore.decide(input("a", "a", 9, HaLeaseCore.Mode.AUTOMATIC, 0,
            "a" to true, "b" to true, "c" to false, "d" to false))
        assertNull(d.owner)
        assertEquals(9, d.term)
        assertEquals("none", d.role)
        assertFalse(d.quorum)
    }

    @Test fun staleTermsAreFenced() {
        assertTrue(HaLeaseCore.accepts(4, 4))
        assertTrue(HaLeaseCore.accepts(5, 4))
        assertFalse(HaLeaseCore.accepts(3, 4))
        assertTrue(HaLeaseCore.isStale(3, 4))
        assertFalse(HaLeaseCore.isStale(4, 4))
        assertFalse(HaLeaseCore.isStale(5, 4))
    }

    @Test fun duplicatesBlanksAndAMissingSelfAreCountedOnce() {
        val d = HaLeaseCore.decide(HaLeaseCore.Input(
            selfId = "a",
            primary = null,
            members = listOf(
                HaLeaseCore.Member("b", true),
                HaLeaseCore.Member("b", true),
                HaLeaseCore.Member("", true),
                HaLeaseCore.Member("  ", false)
            ),
            heldTerm = 0
        ))
        assertEquals(2, d.needed)
        assertEquals("a", d.owner)
        assertEquals(1, d.term)
    }

    @Test fun everyPhoneAgreesOnTheOwnerWhateverTheOrder() {
        val forward = HaLeaseCore.decide(input("a", "b", 2, HaLeaseCore.Mode.AUTOMATIC, 0,
            "a" to true, "b" to false, "c" to true, "d" to true))
        val reverse = HaLeaseCore.decide(input("a", "b", 2, HaLeaseCore.Mode.AUTOMATIC, 0,
            "d" to true, "c" to true, "b" to false, "a" to true))
        assertEquals("a", forward.owner)
        assertEquals(forward.owner, reverse.owner)
        assertEquals(forward.term, reverse.term)
        assertEquals(3, forward.term)
    }

    @Test fun aLonePhoneOwnsItsApps() {
        val d = HaLeaseCore.decide(input("a", null, 0))
        assertEquals("a", d.owner)
        assertEquals("promoted", d.role)
        assertEquals(1, d.term)
        assertTrue(d.quorum)
    }

    @Test fun theTermMovesOnlyWhenOwnershipMoves() {
        val first = HaLeaseCore.decide(HaLeaseCore.Input("a", "b", members("a" to true, "b" to true, "c" to true), 4))
        assertEquals(4, first.term)
        val repeated = HaLeaseCore.decide(HaLeaseCore.Input("a", "b", members("a" to true, "b" to true, "c" to true), 4,
            currentOwner = "b"))
        assertEquals(4, repeated.term)
        val takeover = HaLeaseCore.decide(HaLeaseCore.Input("a", "b", members("a" to true, "b" to false, "c" to true), 4,
            currentOwner = "b"))
        assertEquals(5, takeover.term)
        assertEquals("a", takeover.owner)
        val handover = HaLeaseCore.decide(HaLeaseCore.Input("a", "b", members("a" to true, "b" to true, "c" to true), 5,
            currentOwner = "a"))
        assertEquals("b", handover.owner)
        assertEquals(6, handover.term)
    }

    @Test fun aReturningPrimaryWaitsUntilItIsReady() {
        val catchingUp = HaLeaseCore.decide(HaLeaseCore.Input(
            "a", "b", members("a" to true, "b" to true, "c" to true), 6,
            currentOwner = "a", primaryReady = false
        ))
        assertEquals("a", catchingUp.owner)
        assertEquals(6, catchingUp.term)
        assertEquals("promoted", catchingUp.role)
        assertTrue(catchingUp.reason.contains("catching up"))

        val ready = HaLeaseCore.decide(HaLeaseCore.Input(
            "a", "b", members("a" to true, "b" to true, "c" to true), 6,
            currentOwner = "a", primaryReady = true
        ))
        assertEquals("b", ready.owner)
        assertEquals(7, ready.term)
    }

    @Test fun aPromotedOwnerKeepsTheSameTermWhileItServes() {
        val promoted = HaLeaseCore.decide(HaLeaseCore.Input("a", "b", members("a" to true, "b" to false, "c" to true), 6,
            currentOwner = "b"))
        assertEquals("a", promoted.owner)
        assertEquals(7, promoted.term)
        val again = HaLeaseCore.decide(HaLeaseCore.Input("a", "b", members("a" to true, "b" to false, "c" to true), 7,
            currentOwner = "a"))
        assertEquals(7, again.term)
    }
}
