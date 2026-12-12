package com.thientn.zombierun.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.math.floor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Lối chơi phần thưởng: EXP theo quãng đường, ví bền, vật phẩm (ZombieEngine + SessionManager + Store). */
class RewardsTest {
    private val grid = ZombieFixtures.grid()
    private val center = ZombieFixtures.center()
    private val dt = 0.5

    // ------------------------------------------------------------ ZombieEngine
    private fun us(pos: LatLng, t: Double) = UserState(SmoothedFix(pos.lat, pos.lng, 5.0, (t * 1000).toLong(), 0.0, 0.0), false, t)

    /** Động cơ có đúng một zombie tại pos (không sinh thêm), đồng hồ ở t0. */
    private fun one_zombie(pos: LatLng, graph: RoadGraph = grid, speedKmh: Double = 4.5, t0: Double = 100.0, legacy: Boolean = false): ZombieEngine {
        val e = if (legacy) LegacyZombieEngine() else ZombieEngine()
        e.init_engine(rng = ZombieMulberry32(1), graph = graph, hordeSize = 1, baseSpeedKmh = speedKmh)
        val s = e.get_engine_state().copy(
            clockS = t0,
            nextSpawnAtS = 1e9,
            zombies = listOf(Zombie("z1", ZombieKind.WALKER, pos, emptyList(), true, 0.0)),
            spawnedCount = 1,
            levels = mapOf("z1" to AlertLevel.NONE),
            repathAtS = mapOf("z1" to t0),
        )
        assertTrue(e.restore_engine_state(s))
        return e
    }

    private fun node_east(m: Double): LatLng = nearest_node(grid, destination_point(center, 90.0, m))!!.pos

    @Test
    fun freeze_stops_movement_then_resumes() {
        val start = node_east(160.0)
        val e = one_zombie(start)
        e.freeze_all(100.0 + RewardsConfig.freezeS)
        assertEquals(RewardsConfig.freezeS, e.freeze_left_s(100.0))
        var t = 100.0
        while (t < 100.0 + RewardsConfig.freezeS - dt) {
            t += dt
            val r = e.step_simulation(dt, us(center, t))
            assertEquals(start, r.zombies.single().pos, "đứng yên lúc t=$t")
            assertFalse(r.events.any { it is SimEvent.SpeedUp })
        }
        repeat(4) {
            t += dt
            e.step_simulation(dt, us(center, t))
        }
        assertEquals(0.0, e.freeze_left_s(t))
        assertTrue(haversine_distance(center, e.current_zombies().single().pos) < haversine_distance(center, start))
    }

    @Test
    fun freeze_applies_to_zombies_spawning_during_it() {
        val e = ZombieEngine()
        e.init_engine(rng = ZombieMulberry32(3), graph = grid, hordeSize = 3)
        e.freeze_all(60.0)
        val spawnedAt = HashMap<String, LatLng>()
        var t = 0.0
        while (t < 59.0) {
            t += dt
            val r = e.step_simulation(dt, us(center, t))
            for (ev in r.events) if (ev is SimEvent.ZombieSpawned) spawnedAt[ev.zombie.id] = ev.zombie.pos
            for (z in r.zombies) assertEquals(spawnedAt[z.id], z.pos, "${z.id} đứng yên khi đóng băng")
        }
        assertTrue(spawnedAt.size >= 2, "có zombie xuất hiện trong lúc đóng băng")
        repeat(10) {
            t += dt
            e.step_simulation(dt, us(center, t))
        }
        assertTrue(e.current_zombies().any { it.pos != spawnedAt[it.id] }, "hết đóng băng thì di chuyển")
    }

    @Test
    fun decoy_walks_200m_away_along_roads_then_chases_again() {
        val start = node_east(160.0)
        val e = one_zombie(start, speedKmh = 12.0)
        val lured = e.lure_zombies(center, RewardsConfig.decoyRadiusM, RewardsConfig.decoyDistM, 100.0 + RewardsConfig.decoyMaxS)
        assertEquals(listOf("z1"), lured)
        assertEquals(setOf("z1"), e.decoy_ids())
        val z0 = e.current_zombies().single()
        assertTrue(z0.snapped && z0.path.size > 1, "đi theo mạng lưới đường")
        val st = e.get_engine_state()
        val target = st.decoys!!.getValue("z1").target
        assertTrue(haversine_distance(start, target) >= RewardsConfig.decoyDistM - 30, "điểm dụ đủ xa")
        assertTrue(haversine_distance(center, target) > haversine_distance(center, start) + 100, "điểm dụ ở phía xa người chạy")
        // Mọi điểm trên đường đi là nút đồ thị hoặc điểm chiếu trên cạnh (không đi xuyên khối nhà)
        for (p in z0.path) assertTrue(nearest_edge_point(grid, p, 1.0) != null)

        var t = 100.0
        var maxFromStart = 0.0
        var ended = emptyList<String>()
        while (ended.isEmpty() && t < 100.0 + RewardsConfig.decoyMaxS + 1) {
            t += dt
            e.step_simulation(dt, us(center, t))
            maxFromStart = maxOf(maxFromStart, haversine_distance(start, e.current_zombies().single().pos))
            ended = e.take_decoy_ended()
        }
        assertEquals(listOf("z1"), ended)
        assertTrue(maxFromStart >= RewardsConfig.decoyDistM - 30, "đi xa ~200 m: $maxFromStart")
        assertTrue(e.decoy_ids().isEmpty())
        assertTrue(e.take_decoy_ended().isEmpty())
        val far = haversine_distance(center, e.current_zombies().single().pos)
        repeat(40) {
            t += dt
            e.step_simulation(dt, us(center, t))
        }
        assertTrue(haversine_distance(center, e.current_zombies().single().pos) < far - 30, "quay lại đuổi")
    }

    @Test
    fun decoy_ends_after_max_time_even_if_not_arrived() {
        val e = one_zombie(node_east(160.0), speedKmh = 1.0)
        e.lure_zombies(center, 400.0, 200.0, 100.0 + RewardsConfig.decoyMaxS)
        var t = 100.0
        var endAt = -1.0
        while (endAt < 0 && t < 300) {
            t += dt
            e.step_simulation(dt, us(center, t))
            if (e.take_decoy_ended().isNotEmpty()) endAt = t
        }
        assertEquals(100.0 + RewardsConfig.decoyMaxS, endAt)
    }

    @Test
    fun decoy_offline_goes_straight_away_and_ignores_far_zombies() {
        // Luật cũ của bản web. App native (luật chặt): lùi theo vệt chạy hoặc đứng yên — xem StrictRoadsRealOsmTest.
        val start = destination_point(center, 90.0, 150.0)
        val e = one_zombie(start, graph = RoadGraph(), legacy = true)
        val target = destination_point(start, bearing(center, start), 200.0)
        assertEquals(listOf("z1"), e.lure_zombies(center, 400.0, 200.0, 190.0))
        assertEquals(listOf(target), e.current_zombies().single().path)
        val far = one_zombie(destination_point(center, 90.0, 450.0), graph = RoadGraph(), legacy = true)
        assertTrue(far.lure_zombies(center, 400.0, 200.0, 190.0).isEmpty())
    }

    @Test
    fun removed_zombies_free_horde_slots() {
        val e = ZombieEngine()
        e.init_engine(rng = ZombieMulberry32(9), graph = grid, hordeSize = 1, baseSpeedKmh = 0.0)
        var t = 0.0
        while (e.current_zombies().isEmpty()) {
            t += dt
            e.step_simulation(dt, us(center, t))
        }
        val id = e.current_zombies().single().id
        assertEquals(listOf(id), e.remove_zombies(listOf(id, "nope")))
        assertTrue(e.current_zombies().isEmpty())
        assertEquals(1, e.get_engine_state().removedCount)
        repeat(200) {
            t += dt
            e.step_simulation(dt, us(center, t))
        }
        assertEquals(1, e.current_zombies().size, "sinh bù sau khi bị tiêu diệt")
        assertEquals(2, e.get_engine_state().spawnedCount)
    }

    @Test
    fun engine_state_round_trip_keeps_item_state_and_is_unchanged_without_items() {
        val plain = one_zombie(node_east(160.0)).get_engine_state_json()
        val keys = Json.parseToJsonElement(plain).jsonObject.keys
        assertFalse(keys.any { it in setOf("removedCount", "freezeUntilS", "decoys") }, "không dùng vật phẩm: định dạng như bản TS")

        val e = one_zombie(node_east(160.0), speedKmh = 12.0)
        e.lure_zombies(center, 400.0, 200.0, 190.0)
        e.freeze_all(105.0)
        val json = e.get_engine_state_json()
        val b = ZombieEngine()
        b.init_engine(rng = ZombieMulberry32(1), graph = grid)
        assertTrue(b.restore_engine_state(json))
        assertEquals(json, b.get_engine_state_json())
        assertEquals(setOf("z1"), b.decoy_ids())
        assertEquals(5.0, b.freeze_left_s(100.0))
        var t = 100.0
        repeat(60) {
            t += dt
            assertEquals(e.step_simulation(dt, us(center, t)), b.step_simulation(dt, us(center, t)))
        }
    }

    // ------------------------------------------------------------ SessionManager
    private inner class H(
        val kv: KV = MemoryKV(),
        rewards: Boolean = true,
        val hordeSize: Int? = 4,
        speedKmh: Double? = 1.0,
        seed: Int = 7,
    ) {
        var clock = 1_796_713_200_000L
        val events = ArrayList<SessionEvent>()
        val store = Store(kv) { clock }
        val engine = ZombieEngine()
        val sm = SessionManager(
            engine = engine,
            audio = AudioCoach(ManualScheduler()).also { a -> a.init_audio(null, { clock }) },
            store = store,
            i18n = I18n(),
            now = { clock },
            loadArea = null,
            scope = CoroutineScope(Dispatchers.Unconfined),
            cfg = SessionConfig(loopMode = LoopMode.MANUAL, rewards = rewards),
            engineOpts = EngineOverrides(rng = ZombieMulberry32(seed), graph = grid, hordeSize = hordeSize, baseSpeedKmh = speedKmh),
            onEvent = { events.add(it) },
        )
        var pos = center

        fun start(mock: Boolean = false, durationMin: Int = 30) {
            sm.start_session(mock = mock, mockStart = center, game = GameSettings(PresetId.CUSTOM, Difficulty.NORMAL, hordeSize ?: 15, 4.5, durationMin, false))
            if (!mock) feed()
            sm.begin_run()
        }

        fun feed() {
            sm.ingest_raw(RawFix(pos.lat, pos.lng, 5.0, clock, null, null))
        }

        /** durS giây; mỗi giây một mẫu GPS, đi speed m/s theo hướng brg. */
        fun drive(durS: Double, speed: Double = 0.0, brg: Double = 0.0) {
            var t = 0.0
            while (t < durS - 1e-9) {
                t += dt
                clock += 500
                if (t == floor(t)) {
                    if (speed > 0) pos = destination_point(pos, brg, speed)
                    feed()
                }
                sm.sim_tick(dt)
            }
        }

        fun view() = sm.get_view()
        fun exp_events() = events.filterIsInstance<SessionEvent.ExpGained>()
    }

    @Test
    fun exp_every_100m_real_gps_goes_to_wallet() {
        val h = H(hordeSize = 0)
        h.start()
        h.drive(130.0, speed = 3.0)
        val v = h.view()
        val expected = floor(v.distanceM / 100).toInt()
        assertTrue(expected >= 3, "quãng đường ${v.distanceM}")
        assertEquals(expected, v.rewards.runExp)
        assertEquals(expected, v.rewards.wallet)
        assertFalse(v.rewards.mockExp)
        assertEquals((expected + 1) * 100.0 - v.distanceM, v.rewards.toNextExpM, 1e-9)
        assertEquals((1..expected).toList(), h.exp_events().map { it.runExp })
        assertEquals((1..expected).toList(), h.exp_events().map { it.wallet })
        assertEquals(expected.toString(), h.kv.getItem(RewardsConfig.walletKey))
        assertEquals(expected, h.store.read_exp_wallet())
    }

    @Test
    fun pause_earns_nothing() {
        val h = H(hordeSize = 0)
        h.start()
        h.drive(40.0, speed = 3.0)
        val before = h.view().rewards.runExp
        h.sm.pause_session()
        h.drive(120.0, speed = 3.0) // di chuyển lúc tạm dừng
        assertEquals(before, h.view().rewards.runExp)
        h.sm.resume_running()
        h.drive(3.0)
        assertEquals(before, h.view().rewards.runExp, "đoạn đi lúc tạm dừng không được tính sau khi chạy lại")
        assertEquals(floor(h.view().distanceM / 100).toInt(), h.view().rewards.runExp)
    }

    @Test
    fun mock_exp_goes_to_separate_bucket_but_can_be_spent() {
        val kv = MemoryKV().also { it.setItem(RewardsConfig.walletKey, "2") }
        val h = H(kv = kv, hordeSize = 3, seed = 11)
        h.start(mock = true)
        h.drive(130.0, speed = 3.0, brg = 180.0)
        val v = h.view()
        assertTrue(v.rewards.mockExp)
        assertTrue(v.rewards.runExp >= 3)
        assertEquals(2, v.rewards.wallet, "EXP giả lập không vào ví")
        assertEquals("2", kv.getItem(RewardsConfig.walletKey))
        assertTrue(h.exp_events().all { it.wallet == 2 })
        // quỹ giả lập + ví đủ 5 → đóng băng: tiêu quỹ giả lập trước
        val mockExp = v.rewards.runExp
        assertTrue(mockExp in 3..4 && (v.zombies.isNotEmpty() || v.pending.isNotEmpty()), "exp=$mockExp")
        assertEquals(ItemResult.OK, h.sm.use_item(ItemKind.FREEZE))
        assertEquals(2 - (5 - mockExp), h.sm.get_wallet(), "tiêu quỹ giả lập trước, phần thiếu lấy từ ví")
        assertEquals((2 - (5 - mockExp)).toString(), kv.getItem(RewardsConfig.walletKey))
    }

    @Test
    fun wallet_persists_via_store_and_set_wallet() {
        val kv = MemoryKV()
        val h = H(kv = kv, hordeSize = 0)
        h.start()
        h.drive(80.0, speed = 3.0)
        val w = h.sm.get_wallet()
        assertTrue(w >= 2)
        h.sm.end_session(RunResult.ABORTED)
        val h2 = H(kv = kv, hordeSize = 0)
        assertEquals(w, h2.sm.get_wallet(), "đọc lười từ store")
        h2.sm.set_wallet(42)
        assertEquals(42, h2.sm.get_wallet())
        assertEquals(42, h2.view().rewards.wallet)
        assertEquals(0, Store(MemoryKV().also { it.setItem(RewardsConfig.walletKey, "rác") }) { 0L }.read_exp_wallet())
        h2.store.write_exp_wallet(-5)
        assertEquals(0, h2.store.read_exp_wallet())
    }

    /** Chạy đứng yên tới khi có ít nhất n zombie (zombie chậm, không bắt kịp). */
    private fun with_zombies(h: H, n: Int) {
        var guard = 0
        while (h.view().zombies.size < n && guard++ < 400) h.drive(1.0)
        assertTrue(h.view().zombies.size >= n, "có ${h.view().zombies.size} zombie")
        assertEquals(SessionPhase.RUNNING, h.view().phase)
    }

    @Test
    fun item_result_codes_cost_and_cooldown() {
        val h = H(hordeSize = 4)
        h.sm.set_wallet(100)
        assertEquals(ItemResult.NOT_RUNNING, h.sm.use_item(ItemKind.FREEZE))
        h.start()
        for (k in ItemKind.entries) assertEquals(ItemResult.NO_TARGET, h.sm.use_item(k), "$k khi chưa có zombie")
        assertTrue(h.view().rewards.usable.isEmpty())
        assertEquals(100, h.sm.get_wallet(), "NO_TARGET không trừ EXP")
        with_zombies(h, 3)
        assertEquals(ItemKind.entries.toSet(), h.view().rewards.usable)

        h.sm.set_wallet(4)
        assertEquals(ItemResult.NOT_ENOUGH_EXP, h.sm.use_item(ItemKind.FREEZE))
        assertEquals(setOf<ItemKind>(), h.view().rewards.usable)
        h.sm.set_wallet(100)

        h.events.clear()
        assertEquals(ItemResult.OK, h.sm.use_item(ItemKind.FREEZE))
        assertEquals(95, h.sm.get_wallet())
        assertEquals("95", h.kv.getItem(RewardsConfig.walletKey))
        val used = h.events.filterIsInstance<SessionEvent.ItemUsed>().single()
        assertEquals(ItemKind.FREEZE, used.kind)
        assertEquals(h.view().zombies.map { it.id }, used.affected)
        assertNotNull(used.at)
        assertEquals(RewardsConfig.freezeS, h.view().rewards.freezeLeftS)
        assertEquals(RewardsConfig.cooldownS, h.view().rewards.cooldownLeftS)
        assertEquals(ItemResult.COOLDOWN, h.sm.use_item(ItemKind.SMITE))
        assertTrue(h.view().rewards.usable.isEmpty())
        h.drive(RewardsConfig.cooldownS)
        assertEquals(0.0, h.view().rewards.cooldownLeftS)

        val before = h.view().zombies
        val nearest = h.view().nearest!!.id
        assertEquals(ItemResult.OK, h.sm.use_item(ItemKind.SMITE))
        assertEquals(80, h.sm.get_wallet())
        assertEquals(before.map { it.id } - nearest, h.view().zombies.map { it.id })
        assertEquals(listOf(nearest), h.events.filterIsInstance<SessionEvent.ItemUsed>().last().affected)

        h.drive(RewardsConfig.cooldownS)
        val alive = h.view().zombies.size
        assertTrue(alive >= 1)
        assertEquals(ItemResult.OK, h.sm.use_item(ItemKind.BOMB))
        assertEquals(alive, h.events.filterIsInstance<SessionEvent.ItemUsed>().last().affected.size)
        assertEquals(60, h.sm.get_wallet())
        assertTrue(h.view().zombies.isEmpty(), "trên lưới fixture mọi zombie đều trong 1 km")
        assertTrue(h.view().rewards.bombUsed)
        h.drive(RewardsConfig.cooldownS)
        assertEquals(ItemResult.LIMIT, h.sm.use_item(ItemKind.BOMB))
        assertFalse(ItemKind.BOMB in h.view().rewards.usable)

        val rec = h.sm.end_session(RunResult.ABORTED)!!
        assertEquals(3, rec.itemsUsed)
        assertEquals(1 + alive, rec.defeated)
        assertEquals(ItemResult.NOT_RUNNING, h.sm.use_item(ItemKind.SMITE))
    }

    @Test
    fun decoy_via_session_and_decoy_end_event() {
        val h = H(hordeSize = 3, speedKmh = 6.0, seed = 5)
        h.sm.set_wallet(100)
        h.start()
        with_zombies(h, 1)
        val near = h.view().zombies.filter { haversine_distance(center, it.pos) <= RewardsConfig.decoyRadiusM }.map { it.id }
        assertTrue(near.isNotEmpty())
        assertEquals(ItemResult.OK, h.sm.use_item(ItemKind.DECOY))
        assertEquals(90, h.sm.get_wallet())
        assertEquals(near.toSet(), h.view().rewards.decoyIds)
        assertEquals(near, h.events.filterIsInstance<SessionEvent.ItemUsed>().single().affected)
        h.drive(RewardsConfig.decoyMaxS + 1)
        val ended = h.events.filterIsInstance<SessionEvent.DecoyEnded>().map { it.id }
        assertTrue(ended.containsAll(near), "hết bị dụ: $ended")
        assertTrue(h.view().rewards.decoyIds.isEmpty())
    }

    @Test
    fun snapshot_round_trip_with_rewards_state() {
        val kv = MemoryKV()
        val h = H(kv = kv, hordeSize = 4, speedKmh = 6.0)
        h.sm.set_wallet(100)
        h.start()
        h.drive(60.0, speed = 3.0)
        with_zombies(h, 2)
        assertEquals(ItemResult.OK, h.sm.use_item(ItemKind.FREEZE))
        h.drive(5.0)
        h.sm.pause_session()
        val a = h.view().rewards
        assertTrue(a.runExp >= 1 && a.freezeLeftS > 0 && a.cooldownLeftS > 0)
        assertNotNull(store_snapshot(kv).rewards)

        val h2 = H(kv = kv, hordeSize = 4, speedKmh = 6.0)
        h2.clock = h.clock
        assertNotNull(h2.sm.try_resume())
        val b = h2.view().rewards
        assertEquals(a, b)
        assertEquals(h.view().distanceM, h2.view().distanceM)
        h2.sm.resume_running()
        h2.drive(3.0)
        assertEquals(ItemResult.COOLDOWN, h2.sm.use_item(ItemKind.SMITE))
    }

    private fun store_snapshot(kv: KV): SessionSnapshot = decode_snapshot(Json.parseToJsonElement(kv.getItem(StoreConfig.sessionKey)!!))!!

    @Test
    fun old_snapshot_without_rewards_does_not_credit_previous_distance() {
        val kv = MemoryKV()
        val h = H(kv = kv, hordeSize = 0)
        h.start()
        h.drive(80.0, speed = 3.0)
        h.sm.pause_session()
        val raw = Json.parseToJsonElement(kv.getItem(StoreConfig.sessionKey)!!).jsonObject
        kv.setItem(StoreConfig.sessionKey, kotlinx.serialization.json.JsonObject(raw - "rewards").toString())
        val h2 = H(kv = kv, hordeSize = 0)
        h2.clock = h.clock
        h2.pos = h.pos
        assertNotNull(h2.sm.try_resume())
        assertEquals(0, h2.view().rewards.runExp)
        h2.sm.resume_running()
        h2.drive(40.0, speed = 3.0)
        val gained = h2.view().distanceM - h.view().distanceM
        assertEquals(floor(gained / 100).toInt(), h2.view().rewards.runExp)
    }

    @Test
    fun run_record_optional_fields_round_trip_and_old_json_decodes() {
        val h = H(hordeSize = 0)
        h.start()
        h.drive(80.0, speed = 3.0)
        val rec = h.sm.end_session(RunResult.SURVIVED)!!
        assertEquals(h.view().rewards.runExp, rec.exp)
        assertEquals(0, rec.itemsUsed)
        assertEquals(0, rec.defeated)
        assertEquals(rec, h.store.list_runs().single())

        val old = """{"id":"r","startedAt":1,"endedAt":2,"distanceM":3,"durationS":4,"avgSpeedMps":0.5,"result":"caught","mock":false}"""
        val r = STORE_JSON.decodeFromString(RunRecord.serializer(), old)
        assertNull(r.exp)
        assertNull(r.itemsUsed)
        assertNull(r.defeated)
        val enc = STORE_JSON.encodeToString(RunRecord.serializer(), r)
        assertFalse(enc.contains("exp") || enc.contains("itemsUsed") || enc.contains("defeated"), enc)
        val snap = SessionSnapshot(1, "x", SessionStatus.PAUSED, 1, 2, 0.0, 0.0, null, emptyList(), mock = false)
        assertFalse(STORE_JSON.encodeToString(SessionSnapshot.serializer(), snap).contains("rewards"))
        // phần thưởng hỏng trong snapshot: bỏ phần thưởng, giữ snapshot
        val bad = Json.parseToJsonElement(STORE_JSON.encodeToString(SessionSnapshot.serializer(), snap)).jsonObject
        val withBad = kotlinx.serialization.json.JsonObject(bad + ("rewards" to kotlinx.serialization.json.JsonPrimitive("x")))
        assertNull(decode_snapshot(withBad)!!.rewards)
    }

    @Test
    fun rewards_off_behaves_like_web() {
        val h = H(rewards = false, hordeSize = 2)
        h.sm.set_wallet(100)
        h.start()
        h.drive(80.0, speed = 3.0)
        assertTrue(h.exp_events().isEmpty())
        assertEquals(RewardsView.EMPTY, h.view().rewards)
        assertEquals(ItemResult.NOT_RUNNING, h.sm.use_item(ItemKind.FREEZE))
        h.sm.persist_now()
        assertFalse(h.kv.getItem(StoreConfig.sessionKey)!!.contains("rewards"))
        val rec = h.sm.end_session(RunResult.ABORTED)!!
        assertNull(rec.exp)
        assertFalse(h.kv.getItem(StoreConfig.runsKey)!!.contains("\"exp\""))
        assertNull(h.kv.getItem(RewardsConfig.walletKey))
    }

    @Test
    fun rewards_without_items_do_not_change_simulation() {
        fun trace(rewards: Boolean): List<Any> {
            val h = H(rewards = rewards, hordeSize = 6, speedKmh = 4.5, seed = 21)
            h.start()
            h.drive(150.0, speed = 2.0, brg = 45.0)
            return h.events.filterIsInstance<SessionEvent.Sim>() + h.view().zombies + listOf(h.view().distanceM, h.view().phase)
        }
        assertEquals(trace(false), trace(true))
    }
}
