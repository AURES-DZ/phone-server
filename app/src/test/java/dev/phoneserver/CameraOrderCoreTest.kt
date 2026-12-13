package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraOrderCoreTest {
    private val names = listOf("300-c.jpg", "200-b.mp4", "100-a.jpg")

    @Test fun savedOrderComesFirstAndNewCapturesFollowNewestFirst() {
        assertEquals(listOf("100-a.jpg", "300-c.jpg", "200-b.mp4"),
            CameraOrderCore.arrange(names, listOf("100-a.jpg", "300-c.jpg")))
        assertEquals(names, CameraOrderCore.arrange(names, emptyList()))
        // A saved name that no longer exists, or appears twice, is ignored once.
        assertEquals(listOf("200-b.mp4", "300-c.jpg", "100-a.jpg"),
            CameraOrderCore.arrange(names, listOf("gone.jpg", "200-b.mp4", "200-b.mp4")))
    }

    @Test fun movingStaysInsideTheList() {
        val list = listOf("a", "b", "c")
        assertEquals(listOf("b", "a", "c"), CameraOrderCore.move(list, "a", 1))
        assertEquals(listOf("b", "c", "a"), CameraOrderCore.move(list, "a", 9))
        assertEquals(listOf("a", "b", "c"), CameraOrderCore.move(list, "a", -1))
        assertEquals(listOf("a", "c", "b"), CameraOrderCore.move(list, "b", 1))
        assertEquals(listOf("c", "a", "b"), CameraOrderCore.move(list, "c", -9))
        assertEquals(list, CameraOrderCore.move(list, "missing", 1))
    }

    @Test fun deletedCapturesAreDroppedFromTheSavedOrder() {
        assertEquals(listOf("100-a.jpg", "200-b.mp4"),
            CameraOrderCore.keepExisting(listOf("100-a.jpg", "gone.jpg", "200-b.mp4", "100-a.jpg"),
                listOf("300-c.jpg", "200-b.mp4", "100-a.jpg")))
    }
}
