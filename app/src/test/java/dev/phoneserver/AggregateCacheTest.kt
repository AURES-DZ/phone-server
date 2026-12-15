package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** The 3s status/overview freeze behind Dashboard: window edges, invalidation, one build. */
class AggregateCacheTest {
    @Test fun aggregateWindowIsThreeSeconds() {
        assertEquals(3_000L, Dashboard.AGGREGATE_CACHE_WINDOW_MS)
    }

    @Test fun twoCallsInsideTheWindowReturnTheSameBytes() {
        val now = AtomicLong(1_000)
        val cache = Dashboard.AggregateCache<ByteArray>(3_000) { now.get() }
        val builds = AtomicInteger(0)
        val first = cache.getOrBuild { builds.incrementAndGet().toString().toByteArray() }
        now.set(3_999)
        val second = cache.getOrBuild { builds.incrementAndGet().toString().toByteArray() }
        assertEquals(first, second)
        assertEquals(1, builds.get())
    }

    @Test fun cacheExpiresExactlyAtTheWindowEdge() {
        val now = AtomicLong(0)
        val cache = Dashboard.AggregateCache<Int>(3_000) { now.get() }
        val builds = AtomicInteger(0)
        assertEquals(1, cache.getOrBuild { builds.incrementAndGet() })
        now.set(2_999)
        assertEquals(1, cache.getOrBuild { builds.incrementAndGet() })
        now.set(3_000)
        assertEquals(2, cache.getOrBuild { builds.incrementAndGet() })
        assertEquals(2, builds.get())
    }

    @Test fun invalidateForcesARebuildInsideTheWindow() {
        val now = AtomicLong(5_000)
        val cache = Dashboard.AggregateCache<Int>(3_000) { now.get() }
        val builds = AtomicInteger(0)
        assertEquals(1, cache.getOrBuild { builds.incrementAndGet() })
        cache.invalidate()
        assertEquals(2, cache.getOrBuild { builds.incrementAndGet() })
        assertEquals(2, builds.get())
    }

    @Test fun invalidateBeforeAnyBuildIsHarmless() {
        val cache = Dashboard.AggregateCache<Int>(3_000) { 0L }
        cache.invalidate()
        assertEquals(7, cache.getOrBuild { 7 })
        assertEquals(7, cache.getOrBuild { 9 })
    }

    @Test fun backwardsClockRebuildsInsteadOfServingForever() {
        val now = AtomicLong(10_000)
        val cache = Dashboard.AggregateCache<Int>(3_000) { now.get() }
        val builds = AtomicInteger(0)
        assertEquals(1, cache.getOrBuild { builds.incrementAndGet() })
        now.set(9_000)
        assertEquals(2, cache.getOrBuild { builds.incrementAndGet() })
    }

    @Test fun builderFailureIsNotCached() {
        val cache = Dashboard.AggregateCache<Int>(3_000) { 0L }
        val builds = AtomicInteger(0)
        try {
            cache.getOrBuild {
                builds.incrementAndGet()
                throw IllegalStateException("boom")
            }
        } catch (_: IllegalStateException) {
            // Expected: nothing is cached, so the retry below builds again.
        }
        assertEquals(2, cache.getOrBuild { builds.incrementAndGet() })
        assertEquals(2, builds.get())
    }

    @Test fun concurrentCallersBuildExactlyOnce() {
        val cache = Dashboard.AggregateCache<ByteArray>(3_000) { 0L }
        val builds = AtomicInteger(0)
        val results = ConcurrentLinkedQueue<ByteArray>()
        val start = CountDownLatch(1)
        val threads = (1..16).map {
            Thread {
                start.await()
                results.add(cache.getOrBuild {
                    builds.incrementAndGet()
                    ByteArray(1) { 42 }
                })
            }
        }
        threads.forEach { it.start() }
        start.countDown()
        threads.forEach { it.join() }
        assertEquals(1, builds.get())
        assertEquals(16, results.size)
        val first = results.peek()
        results.forEach { assertEquals(first, it) }
    }
}
