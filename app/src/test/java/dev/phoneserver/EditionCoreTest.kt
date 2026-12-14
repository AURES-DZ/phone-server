package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditionCoreTest {
    @Test fun normalizesModes() {
        assertEquals("full", EditionCore.normalize("full"))
        assertEquals("lite", EditionCore.normalize(" Lite "))
        assertEquals("full", EditionCore.normalize(""))
        assertEquals("full", EditionCore.normalize(null))
        assertEquals("full", EditionCore.normalize("banana"))
        assertTrue(EditionCore.isLite("LITE"))
        assertFalse(EditionCore.isLite("full"))
    }

    @Test fun fullEditionAppsAreHiddenInLite() {
        assertTrue(EditionCore.isCoreApp(null))
        assertTrue(EditionCore.isCoreApp("any"))
        assertTrue(EditionCore.isCoreApp("core"))
        assertFalse(EditionCore.isCoreApp("full"))
        assertFalse(EditionCore.isCoreApp(" Full "))
    }

    @Test fun clusterPlanCallsEveryMemberExceptSelf() {
        assertEquals(listOf("a", "b"), EditionCore.clusterApplyPlan(listOf("self", "a", "b"), "self"))
        assertEquals(emptyList<String>(), EditionCore.clusterApplyPlan(listOf("self"), "self"))
        assertEquals(emptyList<String>(), EditionCore.clusterApplyPlan(emptyList(), "self"))
        // Duplicates and blanks never produce a call.
        assertEquals(listOf("a"), EditionCore.clusterApplyPlan(listOf("a", "a", "", "self"), "self"))
    }

    @Test fun switchPlanPairsLocalModeWithMemberCalls() {
        val (mode, members) = EditionCore.switchPlan("lite", listOf("self", "x"), "self")
        assertEquals("lite", mode)
        assertEquals(listOf("x"), members)
    }
}
