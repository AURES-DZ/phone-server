package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** IPCAVOL-R1: named streams, 0-100 validation and index conversions. */
class VolumeCoreTest {
    @Test fun namedStreamsMapToAndroidConstants() {
        assertEquals(3, VolumeCore.stream("music"))
        assertEquals(3, VolumeCore.stream(" MUSIC "))
        assertEquals(5, VolumeCore.stream("notification"))
        assertEquals("music", VolumeCore.streamName(3))
        assertNull(VolumeCore.stream("speaker"))
        assertNull(VolumeCore.stream(null))
        assertNull(VolumeCore.stream(""))
    }

    @Test fun levelsAreBoundedTo0To100() {
        assertTrue(VolumeCore.validLevel(0))
        assertTrue(VolumeCore.validLevel(100))
        assertTrue(VolumeCore.validLevel(55))
        assertFalse(VolumeCore.validLevel(-1))
        assertFalse(VolumeCore.validLevel(101))
        assertFalse(VolumeCore.validLevel(null))
    }

    @Test fun percentAndIndexConvertBothWays() {
        assertEquals(0, VolumeCore.toIndex(0, 15))
        assertEquals(15, VolumeCore.toIndex(100, 15))
        assertEquals(7, VolumeCore.toIndex(50, 15))
        assertEquals(0, VolumeCore.toIndex(50, 0))
        assertEquals(100, VolumeCore.toPercent(15, 15))
        assertEquals(0, VolumeCore.toPercent(0, 15))
        assertEquals(46, VolumeCore.toPercent(7, 15))
        assertNull(VolumeCore.toPercent(null, 15))
        assertNull(VolumeCore.toPercent(7, null))
        assertNull(VolumeCore.toPercent(7, 0))
    }
}
