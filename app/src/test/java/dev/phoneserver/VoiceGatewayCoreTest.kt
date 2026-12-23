package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class VoiceGatewayCoreTest {
    private val hw = VoiceGatewayCore.detect("aarch64", 8, 8_192, 20_000, gpu = false, thermal = "nominal", load = 0.2)

    @Test fun lifecycleMovesOneStepAtATime() {
        var s = "stopped"
        assertEquals("stopped", VoiceGatewayCore.transition(s, "ready"))
        s = VoiceGatewayCore.transition(s, "start"); assertEquals("starting", s)
        s = VoiceGatewayCore.transition(s, "ready"); assertEquals("running", s)
        assertTrue(VoiceGatewayCore.healthy(s))
        s = VoiceGatewayCore.transition(s, "stop"); assertEquals("stopping", s)
        assertFalse(VoiceGatewayCore.healthy(s))
        s = VoiceGatewayCore.transition(s, "stopped"); assertEquals("stopped", s)
        assertEquals("stopped", VoiceGatewayCore.transition(s, "fail"))
        assertEquals("error", VoiceGatewayCore.transition("running", "fail"))
        assertEquals("starting", VoiceGatewayCore.transition("error", "start"))
        assertEquals("running", VoiceGatewayCore.transition("running", "nonsense"))
    }

    @Test fun hardwareReadingsAreClampedAndProfiled() {
        val odd = VoiceGatewayCore.detect("AARCH64 ", 200, -5, -1, gpu = true, gpuMemMb = -2, thermal = "bogus", load = 2.0)
        assertEquals("aarch64", odd.arch)
        assertEquals(64, odd.cores)
        assertEquals(0L, odd.ramMb)
        assertEquals(0L, odd.storageFreeMb)
        assertEquals(0L, odd.gpuMemMb)
        assertEquals("nominal", odd.thermal)
        assertEquals(1.0, odd.load, 0.0)
        assertTrue(odd.arm64)
        assertEquals("ultra", VoiceGatewayCore.profileFor(odd))
        assertEquals("quality", VoiceGatewayCore.profileFor(hw))
        assertEquals("high", VoiceGatewayCore.profileFor(hw.copy(gpu = true, ramMb = 12_000)))
        assertEquals("ultra", VoiceGatewayCore.profileFor(hw.copy(thermal = "severe")))
        assertEquals("ultra", VoiceGatewayCore.profileFor(hw.copy(arch = "x86_64")))
        assertEquals("balanced", VoiceGatewayCore.profileFor(hw.copy(ramMb = 4_000)))
    }

    @Test fun governorProtectsThePhone() {
        val lim = VoiceGatewayCore.limitsFor(hw, "balanced")
        assertEquals(1, lim.maxJobs)
        assertEquals(2_048L, lim.ramMb) // 8 GB -> capped 4 GB budget -> half for balanced
        assertEquals(512L, lim.minFreeStorageMb)
        assertTrue(VoiceGatewayCore.admit(hw, lim, 0, 1_000).getBoolean("allowed"))
        assertEquals("busy", VoiceGatewayCore.admit(hw, lim, 1, 1_000).getString("reason"))
        assertEquals("ram", VoiceGatewayCore.admit(hw, lim, 0, lim.ramMb + 1).getString("reason"))
        assertEquals("thermal", VoiceGatewayCore.admit(hw.copy(thermal = "severe"), lim, 0, 100).getString("reason"))
        assertEquals("phone-busy", VoiceGatewayCore.admit(hw.copy(load = 0.9), lim, 0, 100).getString("reason"))
        assertEquals("storage", VoiceGatewayCore.admit(hw.copy(storageFreeMb = 10), lim, 0, 100).getString("reason"))
        // A high-performance profile allows more parallel jobs and heat.
        val high = VoiceGatewayCore.limitsFor(hw.copy(gpu = true, ramMb = 12_000), "high")
        assertEquals(3, high.maxJobs)
        assertEquals(0.9, high.maxLoad, 0.0)
        assertEquals("severe", high.thermalCap)
    }

    @Test fun queueOrdersByPriorityThenAge() {
        val a = VoiceGatewayCore.Job("a", "tts", priority = 5, createdAt = 10)
        val b = VoiceGatewayCore.Job("b", "tts", priority = 1, createdAt = 20)
        val c = VoiceGatewayCore.Job("c", "asr", priority = 5, createdAt = 5)
        val jobs = listOf(a, b, c)
        assertEquals("b", VoiceGatewayCore.next(jobs, 0, 1)?.id)
        val running = VoiceGatewayCore.start(jobs, "b", 30)
        assertEquals("c", VoiceGatewayCore.next(running, 1, 2)?.id)
        assertNull(VoiceGatewayCore.next(running, 2, 2))
    }

    @Test fun enqueueIsBoundedAndIdempotent() {
        val one = VoiceGatewayCore.enqueue(emptyList(), VoiceGatewayCore.Job("j1", "tts"))
        assertEquals(listOf("j1"), one.map { it.id })
        assertEquals(listOf("j1"), VoiceGatewayCore.enqueue(one, VoiceGatewayCore.Job("j1", "asr")).map { it.id })
        assertThrows(IllegalArgumentException::class.java) {
            VoiceGatewayCore.enqueue(emptyList(), VoiceGatewayCore.Job("bad", "video"))
        }
        var many = emptyList<VoiceGatewayCore.Job>()
        repeat(VoiceGatewayCore.MAX_QUEUED + 5) { many = VoiceGatewayCore.enqueue(many, VoiceGatewayCore.Job("k$it", "tts")) }
        assertEquals(VoiceGatewayCore.MAX_QUEUED, many.size)
    }

    @Test fun aJobRunsReportsAndFinishes() {
        var jobs = listOf(VoiceGatewayCore.Job("j", "tts", createdAt = 1))
        assertEquals("queued", VoiceGatewayCore.progress(jobs, "j", 50)[0].state)
        jobs = VoiceGatewayCore.start(jobs, "j", 2)
        assertEquals("running", jobs[0].state)
        jobs = VoiceGatewayCore.progress(jobs, "j", 140, JSONObject().put("part", 2), 3)
        assertEquals(100, jobs[0].progress)
        assertEquals(2, jobs[0].checkpoint?.getInt("part"))
        jobs = VoiceGatewayCore.succeed(jobs, "j", 4)
        assertEquals("done", jobs[0].state)
        assertEquals(100, jobs[0].progress)
        assertTrue(jobs[0].terminal)
        assertNull(jobs[0].error)
    }

    @Test fun failureRetriesThenFails() {
        var jobs = listOf(VoiceGatewayCore.Job("j", "tts", state = "running", maxAttempts = 3))
        jobs = VoiceGatewayCore.fail(jobs, "j", "boom", 1)
        assertEquals("queued", jobs[0].state)
        assertEquals(1, jobs[0].attempts)
        assertEquals("boom", jobs[0].error)
        jobs = VoiceGatewayCore.start(jobs, "j", 2)
        jobs = VoiceGatewayCore.fail(jobs, "j", "boom2", 3)
        assertEquals("queued", jobs[0].state)
        assertEquals(2, jobs[0].attempts)
        jobs = VoiceGatewayCore.start(jobs, "j", 4)
        jobs = VoiceGatewayCore.fail(jobs, "j", "boom3", 5)
        assertEquals("failed", jobs[0].state)
        assertEquals(3, jobs[0].attempts)
        assertEquals("boom3", jobs[0].error)
    }

    @Test fun cancelAndRetryAreExplicit() {
        var jobs = VoiceGatewayCore.cancel(listOf(VoiceGatewayCore.Job("j", "tts")), "j", 1)
        assertEquals("cancelled", jobs[0].state)
        jobs = VoiceGatewayCore.retry(jobs, "j", 2)
        assertEquals("queued", jobs[0].state)
        val done = VoiceGatewayCore.succeed(listOf(VoiceGatewayCore.Job("d", "tts", state = "running")), "d", 3)
        assertEquals("done", VoiceGatewayCore.retry(done, "d", 4)[0].state)
    }

    @Test fun recoveryRequeuesInterruptedJobsWithTheirCheckpoint() {
        val jobs = VoiceGatewayCore.recover(listOf(
            VoiceGatewayCore.Job("r", "tts", state = "running", checkpoint = JSONObject().put("offset", 9)),
            VoiceGatewayCore.Job("q", "tts"),
        ), 10)
        assertEquals("queued", jobs[0].state)
        assertEquals("interrupted", jobs[0].error)
        assertEquals(9, jobs[0].checkpoint?.getInt("offset"))
        assertEquals("queued", jobs[1].state)
        assertNull(jobs[1].error)
    }

    @Test fun jobsRoundTripThroughJson() {
        val jobs = listOf(
            VoiceGatewayCore.Job("a", "tts", priority = 2, progress = 40,
                checkpoint = JSONObject().put("x", 1), params = JSONObject().put("text", "hi")),
            VoiceGatewayCore.Job("b", "asr", state = "failed", attempts = 3, error = "bad"),
        )
        val back = VoiceGatewayCore.fromJson(VoiceGatewayCore.toJson(jobs))
        assertEquals(listOf("a", "b"), back.map { it.id })
        assertEquals(2, back[0].priority)
        assertEquals(40, back[0].progress)
        assertEquals(1, back[0].checkpoint?.getInt("x"))
        assertEquals("hi", back[0].params.getString("text"))
        assertEquals("failed", back[1].state)
        assertEquals("bad", back[1].error)
        val stats = VoiceGatewayCore.stats(jobs + VoiceGatewayCore.Job("c", "tts"))
        assertEquals(2, stats.getInt("queued"))
        assertEquals(1, stats.getInt("failed"))
        assertEquals(3, stats.getInt("total"))
    }

    @Test fun modelsMustFitThePhone() {
        val ttsSmall = VoiceGatewayCore.Model("tts-small", "tts", "piper", 64_000_000, 200, "MIT", commercialUse = true)
        val ttsBig = VoiceGatewayCore.Model("tts-big", "tts", "piper", 512_000_000, 900, "CC-BY", commercialUse = true)
        val asr = VoiceGatewayCore.Model("asr", "asr", "whisper", 128_000_000, 400, "MIT", commercialUse = true)
        val models = listOf(ttsSmall, ttsBig, asr)
        assertEquals("tts-big", VoiceGatewayCore.chooseModel(models, "tts", hw, "quality")?.id)
        assertEquals("tts-small", VoiceGatewayCore.chooseModel(models, "tts", hw.copy(ramMb = 3_000), "ultra")?.id)
        assertEquals("arch", VoiceGatewayCore.incompatible(ttsSmall, hw.copy(arch = "x86_64"), "balanced"))
        assertEquals("license", VoiceGatewayCore.incompatible(ttsSmall.copy(license = ""), hw, "balanced"))
        assertEquals("storage", VoiceGatewayCore.incompatible(ttsSmall.copy(bytes = 100L shl 30), hw, "balanced"))
        assertEquals("kind", VoiceGatewayCore.incompatible(ttsSmall.copy(kind = "video"), hw, "balanced"))
        assertEquals("ram", VoiceGatewayCore.incompatible(ttsBig, hw.copy(ramMb = 1_500), "balanced"))
        assertEquals("", VoiceGatewayCore.incompatible(ttsSmall, hw, "balanced"))
    }

    @Test fun installRemoveAndIdleUnload() {
        val ttsSmall = VoiceGatewayCore.Model("tts-small", "tts", "piper", 64_000_000, 200, "MIT", commercialUse = true)
        val ttsBig = VoiceGatewayCore.Model("tts-big", "tts", "piper", 512_000_000, 900, "CC-BY", commercialUse = true)
        val asr = VoiceGatewayCore.Model("asr", "asr", "whisper", 128_000_000, 400, "MIT", commercialUse = true)
        var models = listOf(ttsSmall, ttsBig, asr)
        val first = VoiceGatewayCore.install(models, "tts-small", hw, "balanced")
        assertEquals("", first.second)
        models = first.first
        assertTrue(models.first { it.id == "tts-small" }.installed)
        val busy = VoiceGatewayCore.install(models, "tts-big", hw, "balanced")
        assertEquals("engine-busy", busy.second)
        assertFalse(busy.first.first { it.id == "tts-big" }.installed)
        val other = VoiceGatewayCore.install(busy.first, "asr", hw, "balanced")
        assertEquals("", other.second)
        models = other.first
        assertTrue(models.first { it.id == "asr" }.installed)
        val unknown = VoiceGatewayCore.install(models, "nope", hw, "balanced")
        assertEquals("unknown-model", unknown.second)
        val used = VoiceGatewayCore.remove(models, "tts-small", inUse = true)
        assertEquals("in-use", used.second)
        assertTrue(used.first.first { it.id == "tts-small" }.installed)
        val removed = VoiceGatewayCore.remove(used.first, "tts-small", inUse = false)
        assertEquals("", removed.second)
        assertFalse(removed.first.first { it.id == "tts-small" }.installed)
        assertEquals(listOf("asr"), VoiceGatewayCore.idleToUnload(mapOf("asr" to 1_000L, "tts-big" to 9_000L), 10_000, 5_000))
    }
}
