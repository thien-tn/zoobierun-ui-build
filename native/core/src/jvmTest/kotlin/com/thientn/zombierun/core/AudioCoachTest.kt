package com.thientn.zombierun.core

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Port các khẳng định chính của tests/audio_coach.test.ts và phần beep_interval_ms của tests/prefs_i18n.test.ts. */
class AudioCoachTest {
    private lateinit var sched: ManualScheduler
    private lateinit var f: FakeSpeech
    private lateinit var logs: MutableList<AlertLog>
    private lateinit var c: AudioCoach

    @BeforeTest
    fun setup() {
        sched = ManualScheduler(100_000)
        f = FakeSpeech()
        logs = mutableListOf()
        c = AudioCoach(sched)
        c.init_audio(f, now = { sched.now }, onLog = { logs.add(it) })
    }

    private fun texts() = f.spoken.map { it.text }

    @Test
    fun speaks_first_immediately_and_applies_lang_rate_logs() {
        assertTrue(c.enqueue_alert(Alert.INFO, "a"))
        assertEquals(listOf("a"), texts())
        assertEquals(AUDIO_CONFIG.rate, f.spoken[0].rate)
        assertEquals(AUDIO_CONFIG.lang, f.spoken[0].lang)
        assertTrue(AlertLog("alert_spoken", priority = 0, key = "a") in logs)
    }

    @Test
    fun orders_queue_by_priority_then_fifo() {
        c.enqueue_alert(Alert.INFO, "first")
        c.enqueue_alert(Alert.INFO, "i2")
        c.enqueue_alert(Alert.APPROACH, "ap")
        c.enqueue_alert(Alert.INTERSECTION, "in")
        c.enqueue_alert(Alert.APPROACH, "ap2")
        assertEquals(listOf("ap", "ap2", "in", "i2"), c.get_audio_state().queue.map { it.key })
        f.spoken[0].onend!!()
        assertEquals(listOf("first", "ap"), texts())
    }

    @Test
    fun danger_preempts_lower_cancelled_dropped() {
        c.enqueue_alert(Alert.INFO, "low")
        assertTrue(c.enqueue_alert(Alert.DANGER, "danger"))
        assertEquals(1, f.cancels)
        assertEquals(listOf("low", "danger"), texts())
        f.spoken[0].onend!!() // callback cũ bị bỏ qua
        assertEquals("danger", c.get_audio_state().speaking?.message)
        f.spoken[1].onend!!()
        assertNull(c.get_audio_state().speaking)
        assertEquals(emptyList(), c.get_audio_state().queue)
    }

    @Test
    fun approach_does_not_preempt() {
        c.enqueue_alert(Alert.INFO, "low")
        c.enqueue_alert(Alert.APPROACH, "ap")
        assertEquals(0, f.cancels)
        assertEquals(listOf("low"), texts())
        assertEquals(1, c.get_audio_state().queue.size)
    }

    @Test
    fun equal_priority_danger_does_not_preempt() {
        c.enqueue_alert(Alert.DANGER, "d1")
        c.enqueue_alert(Alert.DANGER, "d2")
        assertEquals(0, f.cancels)
    }

    @Test
    fun cooldown_rejects_then_allows() {
        assertTrue(c.enqueue_alert(Alert.APPROACH, "x"))
        f.spoken[0].onend!!()
        sched.advance_by(1000)
        assertFalse(c.enqueue_alert(Alert.APPROACH, "x"))
        sched.advance_by(AUDIO_CONFIG.cooldownMs[2]!!)
        assertTrue(c.enqueue_alert(Alert.APPROACH, "x"))
    }

    @Test
    fun caught_has_no_cooldown() {
        assertTrue(c.enqueue_alert(Alert.CAUGHT, "c"))
        assertTrue(c.enqueue_alert(Alert.CAUGHT, "c"))
    }

    @Test
    fun dedupes_by_key_keeps_higher_priority_replaces_message() {
        // TS tăng đồng hồ giả 100 s mà không chạy hẹn giờ; ở đây đồng hồ chung nên watchdog của "busy"
        // (2 s + 4×120 ms) sẽ chạy và "k" được đọc. Dùng câu dài để giữ "busy" đang đọc trong khoảng đó.
        val busy = "b".repeat(2000)
        c.enqueue_alert(Alert.INFO, busy)
        c.enqueue_alert(Alert.INTERSECTION, "old", "k")
        sched.advance_by(100_000)
        c.enqueue_alert(Alert.APPROACH, "new", "k")
        assertEquals(listOf(QueuedAlert(2, "new", "k")), c.get_audio_state().queue)
        sched.advance_by(100_000)
        c.enqueue_alert(Alert.INFO, "lower", "k")
        assertEquals(listOf(QueuedAlert(2, "lower", "k")), c.get_audio_state().queue)
    }

    @Test
    fun queue_cap_drops_lowest_oldest_rejects_lowest_new() {
        c.enqueue_alert(Alert.APPROACH, "busy")
        val max = AUDIO_CONFIG.maxQueue
        for (i in 0 until max) c.enqueue_alert(Alert.INTERSECTION, "q$i")
        assertEquals(max, c.get_audio_state().queue.size)
        assertFalse(c.enqueue_alert(Alert.INFO, "tiny"))
        assertTrue(c.enqueue_alert(Alert.APPROACH, "hi"))
        val q = c.get_audio_state().queue.map { it.key }
        assertEquals(max, q.size)
        assertEquals("hi", q[0])
        assertFalse("q0" in q)
        assertTrue("q1" in q)
    }

    @Test
    fun onerror_advances() {
        c.enqueue_alert(Alert.INFO, "a")
        c.enqueue_alert(Alert.INFO, "b")
        f.spoken[0].onerror!!()
        assertEquals(listOf("a", "b"), texts())
    }

    @Test
    fun watchdog_advances_when_onend_never_fires() {
        c.enqueue_alert(Alert.INFO, "a")
        c.enqueue_alert(Alert.INFO, "b")
        sched.advance_by(1000)
        assertEquals(listOf("a"), texts())
        sched.advance_by(2000 + 120 * 1)
        assertEquals(listOf("a", "b"), texts())
        assertTrue(AlertLog("alert_watchdog", priority = 0, key = "a") in logs)
    }

    @Test
    fun mute_rejects_and_clears_unmute_works() {
        c.enqueue_alert(Alert.INFO, "a")
        c.set_muted(true)
        assertNull(c.get_audio_state().speaking)
        assertEquals(1, f.cancels)
        assertFalse(c.enqueue_alert(Alert.CAUGHT, "z"))
        c.set_muted(false)
        assertTrue(c.enqueue_alert(Alert.CAUGHT, "z"))
    }

    @Test
    fun null_backend_returns_false_without_throwing() {
        logs.clear()
        c.init_audio(null, now = { sched.now }, onLog = { logs.add(it) })
        assertFalse(c.enqueue_alert(Alert.CAUGHT, "a"))
        assertEquals(listOf(AlertLog("alert_rejected", priority = 4, key = "a", reason = "no_backend")), logs)
    }

    @Test
    fun flush_cancels_and_clears() {
        c.enqueue_alert(Alert.INFO, "a")
        c.enqueue_alert(Alert.INFO, "b")
        c.flush_alerts()
        assertEquals(1, f.cancels)
        assertEquals(AudioState(null, emptyList()), c.get_audio_state())
        sched.advance_by(60_000)
        assertEquals(listOf("a"), texts())
        assertEquals(0, sched.pending)
    }

    @Test
    fun speak_throw_logs_error_and_moves_on() {
        c.enqueue_alert(Alert.INFO, "x !throw")
        c.enqueue_alert(Alert.INFO, "y")
        assertEquals(listOf("x !throw", "y"), texts()) // "x" lỗi nên kết thúc ngay, "y" được đọc luôn
        val err = logs.firstOrNull { it.ev == "alert_error" }
        assertNotNull(err)
        assertEquals("x !throw", err.key)
        assertEquals("y", c.get_audio_state().speaking?.message)
    }

    @Test
    fun beep_interval_bounds() {
        val z = FEEDBACK_CONFIG
        assertNull(beep_interval_ms(null))
        assertNull(beep_interval_ms(z.approachM + 1))
        val far = beep_interval_ms(z.approachM)!!
        val near = beep_interval_ms(z.catchRadiusM)!!
        assertEquals(z.beepFarMs, far)
        assertEquals(z.beepNearMs, near)
        assertTrue(beep_interval_ms(50.0)!! < far)
        assertTrue(beep_interval_ms(50.0)!! > near)
    }

    @Test
    fun radar_tick_paces_beeps() {
        val r = Radar()
        assertNull(r.radar_tick(10_000, null, false))
        assertEquals(FEEDBACK_CONFIG.beepFreqHz.approach, r.radar_tick(10_000, 90.0, false))
        assertNull(r.radar_tick(10_100, 90.0, false))
        assertNull(r.radar_tick(20_000, 20.0, true)) // giọng đang đọc
        assertEquals(FEEDBACK_CONFIG.beepFreqHz.danger, r.radar_tick(20_000, 20.0, false))
        assertEquals(listOf(1_000L), vibration_pattern("caught"))
        assertNull(vibration_pattern("nope"))
    }
}
