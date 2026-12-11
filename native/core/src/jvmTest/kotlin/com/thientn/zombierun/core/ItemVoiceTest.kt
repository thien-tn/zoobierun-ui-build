package com.thientn.zombierun.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Giọng đọc cho sự kiện vật phẩm / EXP (chỉ bản native): câu, độ ưu tiên, hết đóng băng / hết dụ, ngưỡng EXP. */
class ItemVoiceTest {
    private val grid = ZombieFixtures.grid()
    private val center = ZombieFixtures.center()
    private val dt = 0.5
    private val vi = I18n(Lang.VI)

    /** Backend ghi lại câu đã đọc và đọc xong ngay lập tức. */
    private class Rec : SpeechBackend {
        val spoken = ArrayList<String>()
        override fun speak(u: SpeechUtteranceLike) {
            spoken.add(u.text)
            u.onend?.invoke()
        }
        override fun cancel() = Unit
        override fun makeUtterance(text: String) = SpeechUtteranceLike(text)
    }

    private inner class H(rewards: Boolean = true, val hordeSize: Int = 4, speedKmh: Double = 1.0, seed: Int = 7) {
        var clock = 1_796_713_200_000L
        val events = ArrayList<SessionEvent>()
        val logs = ArrayList<AlertLog>()
        val rec = Rec()
        val sm = SessionManager(
            engine = ZombieEngine(),
            audio = AudioCoach(ManualScheduler()).also { a -> a.init_audio(rec, { clock }) { logs.add(it) } },
            store = Store(MemoryKV()) { clock },
            i18n = I18n(Lang.VI),
            now = { clock },
            loadArea = null,
            scope = CoroutineScope(Dispatchers.Unconfined),
            cfg = SessionConfig(loopMode = LoopMode.MANUAL, rewards = rewards),
            engineOpts = EngineOverrides(rng = ZombieMulberry32(seed), graph = grid, hordeSize = hordeSize, baseSpeedKmh = speedKmh),
            onEvent = { events.add(it) },
        )
        var pos = center

        fun start() {
            sm.start_session(mock = false, mockStart = center, game = GameSettings(PresetId.CUSTOM, Difficulty.NORMAL, hordeSize, 4.5, 30, false))
            feed()
            sm.begin_run()
        }

        fun feed() = sm.ingest_raw(RawFix(pos.lat, pos.lng, 5.0, clock, null, null))

        fun drive(durS: Double, speed: Double = 0.0) {
            var t = 0.0
            while (t < durS - 1e-9) {
                t += dt
                clock += 500
                if (t == floor(t)) {
                    if (speed > 0) pos = destination_point(pos, 0.0, speed)
                    feed()
                }
                sm.sim_tick(dt)
            }
        }

        fun with_zombies(n: Int) {
            var guard = 0
            while (sm.get_view().zombies.size < n && guard++ < 400) drive(1.0)
            assertTrue(sm.get_view().zombies.size >= n)
        }

        fun count(k: StrKey) = rec.spoken.count { it == vi.t(k) }
        fun priority_of(key: String) = logs.first { it.ev == "alert_queued" && it.key == key }.priority
    }

    @Test
    fun freeze_spoken_then_freeze_end_once() {
        val h = H()
        h.sm.set_wallet(100)
        h.start()
        h.with_zombies(1)
        assertEquals(ItemResult.OK, h.sm.use_item(ItemKind.FREEZE))
        assertEquals(1, h.count(StrKey.vItemFreeze))
        assertEquals(Alert.APPROACH, h.priority_of("item"))
        assertTrue(Alert.APPROACH < Alert.DANGER && Alert.APPROACH < PREEMPT_MIN_PRIORITY, "không cắt ngang cảnh báo nguy hiểm")
        h.drive(RewardsConfig.freezeS - 1)
        assertEquals(0, h.events.count { it is SessionEvent.FreezeEnded })
        assertEquals(0, h.count(StrKey.vFreezeEnd))
        h.drive(30.0)
        assertEquals(1, h.events.count { it is SessionEvent.FreezeEnded })
        assertEquals(1, h.count(StrKey.vFreezeEnd))
    }

    @Test
    fun decoy_smite_bomb_lines_and_decoy_end() {
        val h = H(hordeSize = 3, speedKmh = 6.0, seed = 5)
        h.sm.set_wallet(100)
        h.start()
        h.with_zombies(1)
        assertEquals(ItemResult.OK, h.sm.use_item(ItemKind.DECOY))
        assertEquals(1, h.count(StrKey.vItemDecoy))
        h.drive(RewardsConfig.decoyMaxS + 1)
        assertTrue(h.events.any { it is SessionEvent.DecoyEnded })
        assertTrue(h.count(StrKey.vDecoyEnd) >= 1)
        h.with_zombies(1)
        assertEquals(ItemResult.OK, h.sm.use_item(ItemKind.SMITE))
        assertEquals(1, h.count(StrKey.vItemSmite))
        h.drive(RewardsConfig.cooldownS)
        h.with_zombies(1)
        assertEquals(ItemResult.OK, h.sm.use_item(ItemKind.BOMB))
        assertEquals(1, h.count(StrKey.vItemBomb))
    }

    @Test
    fun exp_ready_only_when_crossing_an_item_price() {
        val h = H(hordeSize = 0)
        h.start()
        h.drive(260.0, speed = 3.0) // ~780 m: 7 EXP, vượt giá FREEZE (5) đúng một lần
        assertTrue(h.sm.get_view().rewards.runExp in 5..9)
        assertEquals(1, h.count(StrKey.vExpReady))

        val rich = H(hordeSize = 0)
        rich.sm.set_wallet(25)
        rich.start()
        rich.drive(260.0, speed = 3.0)
        assertEquals(0, rich.count(StrKey.vExpReady), "ví đã đủ mọi giá: không nhắc mỗi 100 m")
    }

    @Test
    fun rewards_off_says_nothing_new() {
        val h = H(rewards = false)
        h.start()
        h.drive(200.0, speed = 3.0)
        val keys = listOf(StrKey.vItemFreeze, StrKey.vFreezeEnd, StrKey.vDecoyEnd, StrKey.vExpReady)
        assertTrue(keys.all { h.count(it) == 0 })
        assertTrue(h.events.none { it is SessionEvent.FreezeEnded })
    }

    @Test
    fun new_lines_are_composable_from_clips() {
        for (l in Lang.entries) {
            val idx = voice_segments(l).withIndex().associate { (i, s) -> normalize_speech(s) to "c$i" }
            val i18n = I18n(l)
            for (k in listOf(StrKey.vItemFreeze, StrKey.vItemDecoy, StrKey.vItemSmite, StrKey.vItemBomb, StrKey.vFreezeEnd, StrKey.vDecoyEnd, StrKey.vExpReady)) {
                assertTrue(parse_speech(i18n.t(k), idx, l) != null, "$l $k")
            }
        }
    }
}
