package com.thientn.zombierun.shared

import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.StoreConfig
import com.thientn.zombierun.core.ThreatLevel
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DemoScenariosTest {
    @Test
    fun everyNameLoadsAndRealDataIsUntouched() = runTest {
        for (name in DemoScenarios.NAMES) {
            val h = Harness(this)
            assertTrue(h.controller.loadDemo(name), name)
            assertEquals(name, h.controller.demoName)
            assertNull(h.kv.getItem(StoreConfig.runsKey), "$name: lịch sử thật không bị ghi")
            assertNull(h.kv.getItem(StoreConfig.sessionKey), name)
            assertTrue(h.controller.runs.isNotEmpty(), name)
            assertTrue(h.feedback.log.isEmpty(), "$name: không rung khi dựng cảnh")
            assertTrue(h.http.calls.isEmpty(), "$name: không gọi Overpass")
        }
        assertFalse(Harness(this).controller.loadDemo("nope"))
    }

    @Test
    fun scenesHaveExpectedState() = runTest {
        fun load(name: String) = Harness(this).controller.also { it.loadDemo(name) }
        assertEquals(SessionPhase.IDLE, load("home").view!!.phase)
        assertEquals(SessionPhase.ARMING, load("arming").view!!.phase)
        assertEquals(3, load("countdown").countdown)
        val start = load("run_start").view!!
        assertEquals(SessionPhase.RUNNING, start.phase)
        assertTrue(start.elapsedS in 4.0..8.0, "elapsed=${start.elapsedS}")
        val z = load("run_zombies").view!!
        assertEquals(SessionPhase.RUNNING, z.phase)
        assertTrue(z.zombies.isNotEmpty(), "có zombie")
        val items = load("run_items").view!!
        assertTrue(items.rewards.usable.isNotEmpty(), "có vật phẩm dùng được")
        assertTrue(load("run_freeze").view!!.rewards.freezeLeftS > 0)
        assertEquals(SessionPhase.ENDED, load("results").view!!.phase)
        assertEquals(ThreatLevel.DANGER, load("watch_danger").view!!.threat)
        assertEquals("running", load("watch_paired_run").watchState()!!.ph)
    }

    @Test
    fun deterministic() = runTest {
        val a = Harness(this).controller.also { it.loadDemo("run_zombies") }.view!!
        val b = Harness(this).controller.also { it.loadDemo("run_zombies") }.view!!
        assertEquals(a.zombies.map { it.kind to it.pos }, b.zombies.map { it.kind to it.pos })
        assertEquals(a.distanceM, b.distanceM)
    }

    @Test
    fun demoSessionStaysInteractive() = runTest {
        val c = Harness(this).controller
        c.loadDemo("run_zombies")
        c.pause()
        assertEquals(SessionPhase.PAUSED, c.view!!.phase)
        c.finish()
        assertEquals(SessionPhase.ENDED, c.view!!.phase)
    }
}
