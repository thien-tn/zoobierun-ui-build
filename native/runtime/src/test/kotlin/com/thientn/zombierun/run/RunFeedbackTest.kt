package com.thientn.zombierun.run

import com.thientn.zombierun.core.AlertLevel
import com.thientn.zombierun.core.FEEDBACK_CONFIG
import com.thientn.zombierun.core.GpsStatus
import com.thientn.zombierun.core.ItemKind
import com.thientn.zombierun.core.LatLng
import com.thientn.zombierun.core.PendingSpawn
import com.thientn.zombierun.core.RelDir
import com.thientn.zombierun.core.RunResult
import com.thientn.zombierun.core.SessionEvent
import com.thientn.zombierun.core.SimEvent
import com.thientn.zombierun.core.Zombie
import com.thientn.zombierun.core.ZombieKind
import com.thientn.zombierun.core.vibration_pattern
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ánh xạ sự kiện phiên → kiểu rung (vibrationKind) và rung phần thưởng (rewardVibration). Thuần Kotlin. */
class RunFeedbackTest {
    private val p = LatLng(21.0, 105.0)
    private val zombie = Zombie("z1", ZombieKind.RUNNER, p, emptyList(), true, 3.0)

    private fun sim(e: SimEvent) = SessionEvent.Sim(e)

    @Test
    fun simEventsMapToWebPatterns() {
        assertEquals("warning", vibrationKind(sim(SimEvent.IntersectionWarning(PendingSpawn("p", ZombieKind.WALKER, p, "n1", 9.0), 6.0, 120.0, RelDir.LEFT))))
        assertEquals("approach", vibrationKind(sim(SimEvent.ZombieNear("z1", 60.0, RelDir.BACK, AlertLevel.APPROACH))))
        assertEquals("danger", vibrationKind(sim(SimEvent.ZombieNear("z1", 20.0, RelDir.BACK, AlertLevel.DANGER))))
        // Mức NONE không được core phát, nhưng không phải DANGER thì là approach.
        assertEquals("approach", vibrationKind(sim(SimEvent.ZombieNear("z1", 20.0, RelDir.BACK, AlertLevel.NONE))))
        assertEquals("danger", vibrationKind(sim(SimEvent.SpeedUp(30.0, 3.0))))
        assertNull(vibrationKind(sim(SimEvent.ZombieSpawned(zombie, 200.0, RelDir.FRONT))))
        // Bị bắt rung ở RunEnd(CAUGHT), không rung hai lần.
        assertNull(vibrationKind(sim(SimEvent.Caught("z1"))))
    }

    @Test
    fun runEndMapsEachResult() {
        assertEquals("survived", vibrationKind(SessionEvent.RunEnd(RunResult.SURVIVED)))
        assertEquals("caught", vibrationKind(SessionEvent.RunEnd(RunResult.CAUGHT)))
        assertEquals("warning", vibrationKind(SessionEvent.RunEnd(RunResult.ABORTED)))
    }

    @Test
    fun locationLostWarns() {
        assertEquals("warning", vibrationKind(SessionEvent.LocationLost(GpsStatus.DENIED)))
    }

    @Test
    fun nonAlertEventsDoNotUseAlertPatterns() {
        val events = listOf(
            SessionEvent.AutoPause,
            SessionEvent.AutoResume,
            SessionEvent.ExpGained(1, 1),
            SessionEvent.ItemUsed(ItemKind.BOMB, listOf("z1"), p),
            SessionEvent.DecoyEnded("z1"),
        )
        for (e in events) assertNull(e.type, vibrationKind(e))
    }

    @Test
    fun everyAlertKindHasACorePattern() {
        val kinds = listOf(
            sim(SimEvent.IntersectionWarning(PendingSpawn("p", ZombieKind.WALKER, p, null, 9.0), 6.0, 120.0, RelDir.LEFT)),
            sim(SimEvent.ZombieNear("z1", 60.0, RelDir.BACK, AlertLevel.APPROACH)),
            sim(SimEvent.ZombieNear("z1", 20.0, RelDir.BACK, AlertLevel.DANGER)),
            sim(SimEvent.SpeedUp(30.0, 3.0)),
        ).map { vibrationKind(it)!! } + RunResult.entries.map { vibrationKind(SessionEvent.RunEnd(it))!! }
        for (k in kinds) assertNotNull(k, vibration_pattern(k))
        assertEquals(FEEDBACK_CONFIG.vibrate.keys, kinds.toSet())
    }

    @Test
    fun rewardVibrationPerEvent() {
        assertArrayEquals(longArrayOf(18), rewardVibration(SessionEvent.ExpGained(3, 10)))
        assertArrayEquals(longArrayOf(40, 60, 40), rewardVibration(SessionEvent.ItemUsed(ItemKind.FREEZE, emptyList(), null)))
        assertArrayEquals(longArrayOf(25, 45, 25, 45, 25), rewardVibration(SessionEvent.ItemUsed(ItemKind.DECOY, listOf("a"), p)))
        assertArrayEquals(longArrayOf(90), rewardVibration(SessionEvent.ItemUsed(ItemKind.SMITE, listOf("a"), p)))
        assertArrayEquals(longArrayOf(60, 50, 320), rewardVibration(SessionEvent.ItemUsed(ItemKind.BOMB, listOf("a", "b"), p)))
        assertNull(rewardVibration(SessionEvent.AutoPause))
        assertNull(rewardVibration(SessionEvent.AutoResume))
        assertNull(rewardVibration(SessionEvent.DecoyEnded("a")))
        assertNull(rewardVibration(SessionEvent.RunEnd(RunResult.SURVIVED)))
        assertNull(rewardVibration(sim(SimEvent.SpeedUp(1.0, 1.0))))
    }

    @Test
    fun rewardPatternsAreShortAndDistinct() {
        val patterns = ItemKind.entries.map { rewardVibration(SessionEvent.ItemUsed(it, emptyList(), null))!!.toList() }
        assertEquals(patterns.size, patterns.toSet().size)
        // Mỗi rung phần thưởng ngắn hơn cảnh báo "danger" để không lẫn với cảnh báo zombie.
        val danger = vibration_pattern("danger")!!.sum()
        for (pt in patterns + listOf(rewardVibration(SessionEvent.ExpGained(1, 1))!!.toList())) {
            assertTrue(pt.toString(), pt.sum() < danger)
            assertTrue(pt.all { it > 0 })
        }
    }

    @Test
    fun everyEventTypeIsHandledByOneMappingAtMost() {
        // RunRepository: vibrationKind trước, rồi mới rewardVibration; không sự kiện nào có cả hai.
        val all = listOf(
            sim(SimEvent.SpeedUp(1.0, 1.0)),
            SessionEvent.RunEnd(RunResult.CAUGHT),
            SessionEvent.ExpGained(1, 1),
            SessionEvent.ItemUsed(ItemKind.SMITE, emptyList(), null),
        )
        for (e in all) assertTrue(e.type, (vibrationKind(e) == null) || (rewardVibration(e) == null))
    }
}
