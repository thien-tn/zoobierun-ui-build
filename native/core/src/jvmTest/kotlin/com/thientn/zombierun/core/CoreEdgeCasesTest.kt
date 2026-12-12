package com.thientn.zombierun.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Trường hợp biên của các module lõi chưa có ở test theo module (i18n, store, road_network, gps, wear, phần thưởng). */
class CoreEdgeCasesTest {
    // ------------------------------------------------------------ I18n
    private val placeholder = Regex("\\{(\\w+)\\}")

    @Test
    fun every_key_is_translated_in_all_languages_with_same_placeholders() {
        val vi = I18n(Lang.VI)
        val ja = I18n(Lang.JA)
        val en = I18n(Lang.EN)
        val problems = ArrayList<String>()
        for (k in StrKey.entries) {
            val texts = listOf(vi.t(k), ja.t(k), en.t(k))
            if (texts.any { it.isBlank() }) problems.add("$k trống")
            val ph = texts.map { t -> placeholder.findAll(t).map { it.groupValues[1] }.toSortedSet() }
            if (ph.distinct().size != 1) problems.add("$k tham số lệch: $ph")
        }
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
        // ngôn ngữ hiển thị theo thứ tự VI, JA, EN
        assertEquals(listOf(Lang.VI, Lang.JA, Lang.EN), I18nStrings.langs.map { it.first })
    }

    @Test
    fun i18n_lang_switch_tags_and_param_types() {
        val i = I18n()
        assertEquals(Lang.VI, i.get_lang())
        assertEquals("vi-VN", i.lang_tag())
        i.set_lang(Lang.JA)
        assertEquals(Lang.JA, i.get_lang())
        assertEquals("ja-JP", i.lang_tag())
        assertEquals("en-US", i.lang_tag(Lang.EN))
        // số nguyên / Float / Long / chuỗi đều đổi ra chữ như String(x) của JS
        val en = I18n(Lang.EN)
        assertEquals(en.t(StrKey.vMeters, mapOf("n" to 5.0)), en.t(StrKey.vMeters, mapOf("n" to 5)))
        assertEquals(en.t(StrKey.vMeters, mapOf("n" to 5.0)), en.t(StrKey.vMeters, mapOf("n" to 5L)))
        assertEquals(en.t(StrKey.vMeters, mapOf("n" to 2.5)), en.t(StrKey.vMeters, mapOf("n" to 2.5f)))
        assertEquals(en.t(StrKey.vMeters, mapOf("n" to "7")), en.t(StrKey.vMeters, mapOf("n" to 7)))
        // không tham số: chuỗi giữ nguyên placeholder
        assertTrue(en.t(StrKey.vMeters).contains("{n}"))
        assertEquals("in 1 second", en.spoken_s(0.2))
        assertEquals("1 minute left", en.spoken_min(0.4))
        for (d in RelDir.entries) for (l in Lang.entries) assertTrue(I18n(l).dir_text(d).isNotBlank())
        assertTrue(I18n(Lang.VI).spoken_dist(1234.0).contains("1,23"))
        assertTrue(en.spoken_dist(1234.0).contains("1.23"))
    }

    // ------------------------------------------------------------ Store
    private class ThrowingKV(var throwGet: Boolean = false, var throwSet: Boolean = false) : KV {
        val m = MemoryKV()
        override fun getItem(k: String): String? = if (throwGet) throw IllegalStateException("io") else m.getItem(k)
        override fun setItem(k: String, v: String) = if (throwSet) throw IllegalStateException("quota") else m.setItem(k, v)
        override fun removeItem(k: String) = if (throwSet) throw IllegalStateException("io") else m.removeItem(k)
    }

    private fun run(id: String, at: Long = 0) = RunRecord(id, at, at + 1, 1.0, 1.0, 1.0, RunResult.SURVIVED, false)

    @Test
    fun store_survives_storage_errors() {
        val kv = ThrowingKV()
        val store = Store(kv) { 0L }
        store.append_run(run("a"))
        store.write_exp_wallet(7)
        assertTrue(store.save_prefs(prefs_to_json(default_prefs(Lang.EN))))
        kv.throwGet = true
        assertEquals(emptyList(), store.list_runs())
        assertEquals(emptyList(), store.list_runs_raw())
        assertNull(store.load_session())
        assertNull(store.load_prefs())
        assertEquals(0, store.read_exp_wallet())
        assertEquals(Lang.EN, store.read_saved_prefs("en-US").lang, "prefs đọc lỗi → mặc định theo ngôn ngữ máy")
        kv.throwGet = false
        kv.throwSet = true
        store.append_run(run("b")) // không ném
        store.write_exp_wallet(9)
        store.clear_session()
        store.clear_runs()
        assertFalse(store.save_prefs(default_prefs()))
        kv.throwSet = false
        assertEquals(listOf("a"), store.list_runs().map { it.id })
        assertEquals(7, store.read_exp_wallet())
        store.clear_runs()
        assertEquals(emptyList(), store.list_runs())
    }

    @Test
    fun store_wallet_parsing_and_history_cap() {
        val kv = MemoryKV()
        val store = Store(kv) { 0L }
        for ((raw, want) in listOf("12" to 12, " 3 " to 3, "4.9" to 4, "-5" to 0, "NaN" to 0, "abc" to 0, "" to 0, "Infinity" to 0)) {
            kv.setItem(RewardsConfig.walletKey, raw)
            assertEquals(want, store.read_exp_wallet(), "ví '$raw'")
        }
        store.write_exp_wallet(-3)
        assertEquals("0", kv.getItem(RewardsConfig.walletKey))
        repeat(StoreConfig.maxRuns + 5) { store.append_run(run("r$it", it.toLong())) }
        val runs = store.list_runs()
        assertEquals(StoreConfig.maxRuns, runs.size)
        assertEquals("r${StoreConfig.maxRuns + 4}", runs.first().id, "mới nhất trước")
    }

    // ------------------------------------------------------------ Rewards
    @Test
    fun item_catalog_costs_and_ids() {
        assertEquals(listOf(5, 10, 15, 20), ItemKind.entries.map { it.cost })
        for (k in ItemKind.entries) {
            assertEquals(k, ItemKind.from_id(k.id))
            assertEquals(k, WatchCommand.use(k).item)
        }
        assertNull(ItemKind.from_id(null))
        assertNull(ItemKind.from_id("nuke"))
        assertEquals(100.0, RewardsConfig.expStepM)
        assertEquals(60.0, RewardsConfig.freezeS)
        assertEquals(1, RewardsConfig.bombsPerRun)
    }

    @Test
    fun item_result_text_for_every_result_and_language() {
        for (l in Lang.entries) {
            assertNull(item_result_text(ItemResult.OK, l))
            val texts = ItemResult.entries.filter { it != ItemResult.OK }.map { item_result_text(it, l)!! }
            assertTrue(texts.all { it.isNotBlank() })
            assertEquals(texts.size, texts.toSet().size)
        }
    }

    // ------------------------------------------------------------ WearProtocol
    @Test
    fun wear_decoders_reject_garbage() {
        for (b in listOf("", "nope", "[]", "{\"t\":", "\u0000").map { it.encodeToByteArray() }) {
            assertNull(decode_watch_state(b))
            assertNull(decode_watch_event(b))
            assertNull(decode_run_record(b))
        }
        val e = WatchEvent("danger", "x")
        assertEquals(e, decode_watch_event(encode_watch_event(e)))
        assertEquals(WatchEvent("caught"), decode_watch_event("{\"t\":\"caught\",\"extra\":1}".encodeToByteArray()))
        assertNull(run_id_from_path(null))
        assertNull(WatchCommand.from_id("bogus"))
        assertEquals(WatchRunMode.AUTO, WatchRunMode.from_id(null))
    }

    @Test
    fun watch_state_without_fix_and_paused_throttle() {
        val v = SessionView(
            phase = SessionPhase.PAUSED, pauseReason = PauseReason.USER, mock = true, game = default_game(), gps = GpsStatus.WAITING,
            rawAccuracy = null, elapsedS = 0.0, remainingS = -3.0, durationS = 300.0, distanceM = 10.0, speedMps = 0.0, avgSpeedMps = 0.0,
            fix = null, track = emptyList(), zombies = listOf(Zombie("z", ZombieKind.WALKER, LatLng(0.0, 0.0), emptyList(), true, 0.0)),
            pending = emptyList(), nearest = null, threat = ThreatLevel.NONE, lastMessage = null, result = null, roadOffline = true,
        )
        val s = watch_state_from_view(v, Lang.JA)
        assertTrue(s.zs.isEmpty(), "không có vị trí thì không vẽ radar")
        assertEquals(0, s.rem)
        assertNull(s.pace)
        assertNull(s.exp)
        assertFalse(s.hd)
        assertEquals("ja", s.lang)
        assertTrue(s.mock)
        assertFalse(should_send_watch_state(s, s.copy(el = 1), 0, 9_999))
        assertTrue(should_send_watch_state(s, s.copy(el = 1), 0, 10_000))
        assertFalse(should_send_watch_state(s, s, 0, 9_999))
        assertTrue(should_send_watch_state(s, s, 0, 10_000))
    }

    // ------------------------------------------------------------ GpsTracker
    @Test
    fun gps_filter_rejects_teleport_stale_and_nan_samples() {
        var t = 1_000_000L
        val fixes = ArrayList<SmoothedFix>()
        val logs = ArrayList<Map<String, Any?>>()
        val g = GpsTracker(onFix = { fixes.add(it) }, now = { t }, locationSource = { _, _, _ -> Cancellable { } }, onLog = { logs.add(it) })
        g.start_real()
        val p = LatLng(21.0, 105.0)
        assertNotNull(g.feed_raw(RawFix(p.lat, p.lng, 5.0, t, 90.0, 2.0)))
        assertEquals(2.0, fixes[0].speedMps, "mẫu đầu dùng speed/heading của nền tảng")
        assertEquals(90.0, fixes[0].headingDeg)
        // cùng timestamp (mẫu lặp) → bỏ
        assertNull(g.feed_raw(RawFix(p.lat, p.lng, 5.0, t, null, null)))
        // nhảy 500 m trong 1 s (> maxSpeedMps) → bỏ
        t += 1000
        val far = destination_point(p, 0.0, 500.0)
        assertNull(g.feed_raw(RawFix(far.lat, far.lng, 5.0, t, null, null)))
        // NaN: bỏ, giữ độ chính xác thô cũ
        assertNull(g.feed_raw(RawFix(Double.NaN, p.lng, 5.0, t, null, null)))
        assertNull(g.feed_raw(RawFix(p.lat, p.lng, Double.NaN, t, null, null)))
        assertEquals(5.0, g.raw_accuracy())
        assertEquals(4, g.rejected())
        assertEquals(GpsStatus.OK, g.status(), "mẫu xấu không làm rơi trạng thái OK")
        assertEquals(1, fixes.size)
        assertTrue(logs.count { it["ev"] == "gps_rejected" } == 4)
        // mẫu tốt sau đó: tốc độ làm mượt (EMA), hướng giữ nguyên khi đi < minMoveForHeadingM
        t += 1000
        val near = destination_point(p, 0.0, 1.0)
        val f = g.feed_raw(RawFix(near.lat, near.lng, 5.0, t, null, null))!!
        assertEquals(90.0, f.headingDeg)
        assertTrue(f.speedMps < 2.0)
        assertEquals(f, g.last())
        g.stop()
        assertEquals(GpsStatus.IDLE, g.status())
    }

    @Test
    fun gps_mock_without_target_or_with_zero_speed_stays_put() {
        var t = 0L
        val fixes = ArrayList<SmoothedFix>()
        val g = GpsTracker(onFix = { fixes.add(it) }, now = { t })
        val p = LatLng(10.0, 100.0)
        g.start_mock(p)
        assertEquals(GpsStatus.MOCK, g.status())
        repeat(3) {
            t += 1000
            g.tick()
        }
        assertEquals(4, fixes.size)
        assertTrue(haversine_distance(p, fixes.last().pos()) < 0.01)
        g.mock_set_speed(-2.0) // âm → 0
        g.mock_move_to(destination_point(p, 0.0, 50.0))
        t += 1000
        g.tick()
        assertTrue(haversine_distance(p, fixes.last().pos()) < 0.01)
        g.mock_set_speed(4.5) // nhanh nhất trong GpsMockConfig.speedOptionsMps
        repeat(20) {
            t += 1000
            g.tick()
        }
        // tới đích rồi dừng (đích bị xoá), mẫu vẫn đều mỗi giây
        assertTrue(haversine_distance(destination_point(p, 0.0, 50.0), fixes.last().pos()) < 5)
        assertEquals(GpsStatus.MOCK, g.status())
    }

    // ------------------------------------------------------------ RoadNetwork
    private val center = LatLng(21.035, 105.855)

    @Test
    fun overpass_null_or_invalid_body_and_reader_failure() = runTest {
        val logs = mutableListOf<RoadLog>()
        val net = RoadNetwork(scope = backgroundScope)
        net.init_road_network({ OverpassResponse(true, 200) { "null" } }) { logs.add(it) }
        assertEquals(LoadOutcome(ok = false, offline = false), net.load_area(center))
        assertTrue(logs.all { it is RoadLog.OverpassError && it.reason == "http" && it.status == 200 })
        logs.clear()
        net.init_road_network({ OverpassResponse(true, 200) { "<html>rate limited</html>" } }) { logs.add(it) }
        assertEquals(LoadOutcome(ok = false, offline = true), net.load_area(center))
        assertTrue(logs.isNotEmpty() && logs.all { it is RoadLog.OverpassError && it.reason == "network" })
        net.init_road_network({ OverpassResponse(true, 200) { throw RuntimeException("reset") } })
        assertEquals(LoadOutcome(ok = false, offline = true), net.load_area(center))
        // "elements" rỗng: tải được nhưng không có đường (đồng / biển) → ok, đồ thị rỗng
        net.init_road_network({ OverpassResponse(true, 200) { "{\"elements\":[]}" } })
        assertEquals(LoadOutcome(ok = true, offline = false), net.load_area(center))
        assertEquals(0, net.get_graph().nodes.size)
    }

    @Test
    fun reinit_while_loading_discards_stale_result() = runTest {
        val gate = CompletableDeferred<Unit>()
        val body = "{\"elements\":[{\"type\":\"node\",\"id\":1,\"lat\":21.035,\"lon\":105.855},{\"type\":\"node\",\"id\":2,\"lat\":21.036,\"lon\":105.855}," +
            "{\"type\":\"way\",\"id\":9,\"nodes\":[1,2],\"tags\":{\"highway\":\"residential\"}}]}"
        val net = RoadNetwork(scope = backgroundScope)
        net.init_road_network({ gate.await(); OverpassResponse(true, 200) { body } })
        val p = async { net.load_area(center) }
        runCurrent()
        net.init_road_network({ OverpassResponse(true, 200) { "{\"elements\":[]}" } }) // đổi phiên (ví dụ app khởi động lại tải)
        gate.complete(Unit)
        assertFalse(p.await().ok, "kết quả của lượt cũ bị bỏ")
        assertEquals(0, net.get_graph().nodes.size)
    }

    @Test
    fun set_graph_keeps_base_and_merges_loaded_cells() = runTest {
        val body = "{\"elements\":[{\"type\":\"node\",\"id\":1,\"lat\":21.035,\"lon\":105.855},{\"type\":\"node\",\"id\":2,\"lat\":21.036,\"lon\":105.855}," +
            "{\"type\":\"way\",\"id\":9,\"nodes\":[1,2],\"tags\":{\"highway\":\"residential\"}}]}"
        val net = RoadNetwork(scope = backgroundScope)
        net.init_road_network({ OverpassResponse(true, 200) { body } })
        val base = build_graph(kotlinx.serialization.json.Json.parseToJsonElement(
            "{\"elements\":[{\"type\":\"node\",\"id\":100,\"lat\":1.0,\"lon\":1.0},{\"type\":\"node\",\"id\":101,\"lat\":1.001,\"lon\":1.0}," +
                "{\"type\":\"way\",\"id\":7,\"nodes\":[100,101],\"tags\":{\"highway\":\"service\"}}]}",
        ))
        net.set_graph(base)
        assertEquals(setOf("100", "101"), net.get_graph().nodes.keys)
        assertTrue(net.load_area(center).ok)
        assertEquals(setOf("100", "101", "1", "2"), net.get_graph().nodes.keys)
        assertEquals("1", nearest_node(net.get_graph(), center)!!.id)
        assertNull(nearest_node(net.get_graph(), center, maxDistM = -1.0))
        assertNull(nearest_node(empty_graph(), center))
    }

    // ------------------------------------------------------------ ZombieEngine
    @Test
    fun engine_restore_rejects_non_object_and_set_graph_is_used() {
        val e = LegacyZombieEngine()
        e.init_engine(rng = ZombieMulberry32(1), graph = ZombieFixtures.grid(), hordeSize = 0)
        val before = e.get_engine_state()
        assertFalse(e.restore_engine_state(JsonNull))
        assertFalse(e.restore_engine_state(null as kotlinx.serialization.json.JsonElement?))
        assertFalse(e.restore_engine_state("{not json"))
        assertFalse(e.restore_engine_state(JsonObject(emptyMap())))
        assertEquals(before, e.get_engine_state())
        e.set_engine_graph(empty_graph())
        val center = ZombieFixtures.center()
        // đồ thị rỗng → zombie xuất hiện kiểu dự phòng (không theo nút giao)
        e.init_engine(rng = ZombieMulberry32(2), hordeSize = 1, graph = empty_graph())
        val fix = SmoothedFix(center.lat, center.lng, 5.0, 0, 0.0, null)
        var spawned: SimEvent.ZombieSpawned? = null
        var t = 0.0
        while (spawned == null && t < 120) {
            t += 0.5
            spawned = e.step_simulation(0.5, UserState(fix, paused = false, elapsedS = t)).events.filterIsInstance<SimEvent.ZombieSpawned>().firstOrNull()
        }
        assertNotNull(spawned)
    }

    @Test
    fun run_blocking_smoke_for_sync_loader() = runBlocking {
        // RoadNetwork mặc định (không fetcher) không treo khi gọi từ runBlocking
        assertEquals(LoadOutcome(ok = false, offline = true), RoadNetwork().load_area(center))
    }
    // ------------------------------------------------------------ AudioCoach
    @Test
    fun audio_keeps_backend_language_and_rate_and_survives_faulty_backend_and_logger() {
        val spoken = ArrayList<SpeechUtteranceLike>()
        var lang = "ja-JP"
        var rate = 1.3
        var cancelThrows = true
        val b = object : SpeechBackend {
            override fun speak(u: SpeechUtteranceLike) {
                spoken.add(u)
            }
            override fun cancel() {
                if (cancelThrows) throw IllegalStateException("engine gone")
            }
            override fun makeUtterance(text: String) = SpeechUtteranceLike(text, lang = lang, rate = rate)
        }
        val sched = ManualScheduler(0)
        val c = AudioCoach(sched)
        c.init_audio(b, { sched.now }) { throw RuntimeException("logger") }
        assertTrue(c.enqueue_alert(Alert.INFO, "a"))
        assertEquals("ja-JP", spoken[0].lang, "giọng do backend chọn theo ngôn ngữ app được giữ")
        assertEquals(1.3, spoken[0].rate, "tốc độ người dùng chọn được giữ")
        // preempt khi cancel() ném lỗi: vẫn đọc câu nguy hiểm
        assertTrue(c.enqueue_alert(Alert.DANGER, "d"))
        assertEquals("d", c.get_audio_state().speaking?.message)
        lang = ""
        rate = Double.NaN
        spoken.last().onend!!()
        assertTrue(c.enqueue_alert(Alert.INFO, "b"))
        assertEquals(AUDIO_CONFIG.lang, spoken.last().lang)
        assertEquals(AUDIO_CONFIG.rate, spoken.last().rate)
        assertTrue(c.is_speaking)
        c.flush_alerts() // cancel() ném lỗi: không lan ra ngoài
        assertFalse(c.is_speaking)
        cancelThrows = false
        // muted: từ chối và không đọc; bỏ mute đọc lại được
        c.set_muted(true)
        assertFalse(c.enqueue_alert(Alert.CAUGHT, "c"))
        c.set_muted(false)
        assertTrue(c.enqueue_alert(Alert.CAUGHT, "c"))
        // câu bị treo: watchdog tự giải phóng theo độ dài câu
        sched.advance_by(WATCHDOG_BASE_MS + WATCHDOG_MS_PER_CHAR * 1 + 1)
        assertFalse(c.is_speaking)
    }
    @Test
    fun snapped_zombies_only_move_along_roads_until_catch() {
        val grid = ZombieFixtures.grid()
        val user = ZombieFixtures.center() // người chạy đứng ở một nút giao
        val e = ZombieEngine()
        e.init_engine(rng = ZombieMulberry32(5), graph = grid, hordeSize = 3, difficulty = Difficulty.HARD)
        val fix = SmoothedFix(user.lat, user.lng, 5.0, 0, 0.0, 0.0)
        var t = 0.0
        var checked = 0
        var caught = false
        while (!caught && t < 900) {
            t += 0.5
            val r = e.step_simulation(0.5, UserState(fix, paused = false, elapsedS = t))
            for (z in r.zombies.filter { it.snapped }) {
                val off = nearest_edge_point(grid, z.pos)!!.distM
                assertTrue(off < 1.0, "zombie ${z.id} lệch khỏi đường ${off} m lúc t=$t")
                checked++
            }
            caught = r.events.any { it is SimEvent.Caught }
        }
        assertTrue(caught, "đứng yên thì bị bắt")
        assertTrue(checked > 50)
    }
}
