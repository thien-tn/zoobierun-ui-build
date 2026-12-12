package com.thientn.zombierun.run

import android.app.Application
import android.os.Looper
import com.thientn.zombierun.core.ItemKind
import com.thientn.zombierun.core.ItemResult
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.LatLng
import com.thientn.zombierun.core.OverpassFetcher
import com.thientn.zombierun.core.OverpassResponse
import com.thientn.zombierun.core.RunRecord
import com.thientn.zombierun.core.RunResult
import com.thientn.zombierun.core.SessionEvent
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.SessionSnapshot
import com.thientn.zombierun.core.SessionStatus
import com.thientn.zombierun.core.Store
import com.thientn.zombierun.core.StoreConfig
import com.thientn.zombierun.core.default_prefs
import com.thientn.zombierun.platform.SharedPrefsKV
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.IOException
import java.time.Duration

/**
 * RunRepository (singleton của tiến trình) chạy thật trên Robolectric với Mock GPS và Overpass giả (không mạng).
 * Vì RunRepository là `object` (init một lần cho mỗi tiến trình), toàn bộ luồng nằm trong MỘT test theo thứ tự:
 * init (prefs, ví, lịch sử, phiên quá hạn → lịch sử) → vật phẩm khi chưa chạy → ván Mock GPS (đếm ngược, RUNNING) →
 * vật phẩm (thiếu EXP / OK / hồi chiêu, ví lưu bền) → kết thúc (lịch sử) → khôi phục phiên dở dang → phiên quá hạn /
 * hỏng / bỏ / bị thay → nạp lại lịch sử → đổi ngôn ngữ → xoá lịch sử.
 */
@RunWith(RobolectricTestRunner::class)
class RunRepositoryFlowTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val repo = RunRepository
    private val start = LatLng(21.0285, 105.8542)

    private fun idle(d: Duration = Duration.ZERO) {
        val l = shadowOf(Looper.getMainLooper())
        if (d.isZero) l.idle() else l.idleFor(d)
    }

    /** Chờ việc nền (Dispatchers.IO → main) xong. */
    private fun waitUntil(what: String, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!cond()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("hết giờ chờ: $what")
            idle()
            Thread.sleep(10)
        }
    }

    private fun record(id: String, startedAt: Long) = RunRecord(
        id = id,
        startedAt = startedAt,
        endedAt = startedAt + 600_000,
        distanceM = 1_000.0,
        durationS = 600.0,
        avgSpeedMps = 1.6,
        result = RunResult.SURVIVED,
        mock = false,
    )

    private fun ids() = repo.runs.value.map { it.id }

    private fun runOf(id: String) = repo.runs.value.first { it.id == id }

    @Test
    fun fullLifecycle() {
        val now = System.currentTimeMillis()
        // ---------------------------------------------------------- dữ liệu có sẵn trước khi mở app
        val pre = Store(SharedPrefsKV(app)) { now }
        pre.save_prefs(default_prefs(lang = Lang.JA).copy(autoPause = false))
        pre.write_exp_wallet(3)
        pre.append_run(record("run-a", now - 86_400_000))
        // Phiên dở dang lưu lần cuối 2 giờ trước (quá hạn khôi phục 60 phút).
        val oldStore = Store(SharedPrefsKV(app)) { now - 2 * 3_600_000 }
        assertTrue(
            oldStore.save_session(
                SessionSnapshot(
                    schemaVersion = StoreConfig.schemaVersion,
                    id = "run-old",
                    status = SessionStatus.RUNNING,
                    startedAt = now - 2 * 3_600_000 - 600_000,
                    savedAt = 0,
                    elapsedS = 120.0,
                    distanceM = 300.0,
                    lastFix = null,
                    track = emptyList(),
                    mock = false,
                ),
            ),
        )

        // ---------------------------------------------------------- init
        var roadsDown = true
        repo.overpassFetcherOverride = OverpassFetcher {
            if (roadsDown) throw IOException("offline (test)")
            OverpassResponse(ok = true, status = 200) { """{"elements":[]}""" } // vùng không có con đường nào
        }
        assertEquals(ItemResult.NOT_RUNNING, repo.useItem(ItemKind.FREEZE)) // trước init: không crash
        repo.init(app)
        repo.init(app) // gọi lại: không làm gì
        repo.feedback.sounds = false
        assertEquals(Lang.JA, repo.prefs.value.lang)
        assertEquals(Lang.JA, repo.i18n.get_lang())
        assertEquals(3, repo.wallet.value)
        assertNull("phiên quá hạn không được đề nghị khôi phục", repo.saved.value)
        assertNull(repo.store.load_session())
        assertEquals(SessionPhase.IDLE, repo.view.value!!.phase)
        assertEquals(SessionPhase.IDLE, repo.phase())
        // Lịch sử đọc nền (điện thoại); phiên quá hạn đã vào lịch sử dạng ABORTED.
        waitUntil("lịch sử") { repo.runs.value.size == 2 }
        assertEquals(listOf("run-old", "run-a"), ids())
        assertEquals(RunResult.ABORTED, runOf("run-old").result)
        assertEquals(300.0, runOf("run-old").distanceM, 0.0)

        val events = ArrayList<SessionEvent>()
        val collector = repo.appScope.launch { repo.events.collect { events.add(it) } }
        idle()

        // ---------------------------------------------------------- vật phẩm khi chưa chạy
        assertEquals(ItemResult.NOT_RUNNING, repo.useItem(ItemKind.FREEZE))
        assertEquals(3, repo.wallet.value)

        // ---------------------------------------------------------- ván Mock GPS: ARMING → đếm ngược → RUNNING
        repo.startSession(mock = true, mockStart = start)
        idle()
        assertEquals(SessionPhase.ARMING, repo.view.value!!.phase)
        assertTrue(repo.view.value!!.mock)
        assertEquals(LocationMode.REALTIME, repo.locationMode)
        // Không tải được dữ liệu đường: báo lỗi ở màn hình chuẩn bị, KHÔNG vào ván (kể cả khi bấm Bắt đầu).
        waitUntil("báo lỗi dữ liệu đường") { repo.view.value!!.let { !it.roadReady && it.roadOffline } }
        assertNull(repo.countdown.value)
        repo.startCountdown()
        idle(Duration.ofSeconds(4))
        assertNull(repo.countdown.value)
        assertEquals(SessionPhase.ARMING, repo.view.value!!.phase)
        // Có mạng lại + bấm Thử lại → tải được → Mock GPS tự đếm ngược.
        roadsDown = false
        repo.retryRoads()
        waitUntil("đếm ngược sau khi có dữ liệu đường") { repo.countdown.value != null }
        assertTrue(repo.view.value!!.roadReady)
        idle(Duration.ofMillis(3_100))
        assertEquals(SessionPhase.RUNNING, repo.view.value!!.phase)
        idle(Duration.ofSeconds(1))
        assertNull(repo.countdown.value)
        repo.applyLocationPolicy(screenOn = false, deviceStill = false) // Mock: bỏ qua
        assertEquals(LocationMode.REALTIME, repo.locationMode)

        // ---------------------------------------------------------- vật phẩm khi đang chạy
        assertEquals(ItemResult.NOT_ENOUGH_EXP, repo.useItem(ItemKind.FREEZE)) // ví 3 < 5
        // Chạy mô phỏng tới khi có zombie / cảnh báo sắp xuất hiện. Đường offline + luật chặt: zombie chỉ xuất hiện trên
        // vệt người chạy đã đi (phía sau ≥ spawnMinM), nên người chạy giả lập phải thật sự di chuyển. Mock GPS chỉ bước
        // khi có nhịp đồng hồ (RunService, không chạy trong test), nên test tự gõ nhịp 1 s/bước: mỗi nhịp người chạy đi
        // 3 m và mô phỏng tiến 1 s.
        repo.mockMoveTo(com.thientn.zombierun.core.destination_point(start, 0.0, 2_000.0))
        val t0 = repo.clock()
        var target = false
        for (i in 0 until 400) {
            repo.session.tick(t0 + (i + 1) * 1_000L)
            idle()
            val v = repo.view.value!!
            assertEquals("ván không được kết thúc sớm ở bước $i", SessionPhase.RUNNING, v.phase)
            if (v.zombies.isNotEmpty() || v.pending.isNotEmpty()) {
                target = true
                break
            }
        }
        assertTrue("có zombie để đóng băng", target)
        // Người chạy giả lập đã đi được một đoạn nên có EXP giả lập (tiêu trước, không vào ví bền): đặt ví sao cho sau
        // khi mua FREEZE (5) ví bền còn đúng 7.
        val mockExp = repo.view.value!!.rewards.runExp
        assertTrue("EXP giả lập phải nhỏ hơn giá FREEZE: $mockExp", mockExp < ItemKind.FREEZE.cost)
        repo.session.set_wallet(12 - mockExp)
        assertEquals(ItemResult.OK, repo.useItem(ItemKind.FREEZE))
        idle()
        assertEquals(7, repo.wallet.value)
        assertEquals(7, repo.store.read_exp_wallet())
        assertTrue(events.any { it is SessionEvent.ItemUsed && it.kind == ItemKind.FREEZE })
        assertTrue(repo.view.value!!.rewards.cooldownLeftS > 0)
        assertEquals(ItemResult.COOLDOWN, repo.useItem(ItemKind.FREEZE))
        assertEquals(ItemResult.COOLDOWN, repo.useItem(ItemKind.BOMB))
        assertEquals(7, repo.wallet.value)

        // Tạm dừng tay / tiếp tục.
        repo.pause()
        assertEquals(SessionPhase.PAUSED, repo.view.value!!.phase)
        assertEquals(ItemResult.NOT_RUNNING, repo.useItem(ItemKind.FREEZE))
        repo.resume()
        assertEquals(SessionPhase.RUNNING, repo.view.value!!.phase)

        // Ảnh chụp phiên để thử khôi phục sau.
        repo.persistNow()
        val snap = repo.store.load_session()
        assertNotNull(snap)
        assertTrue(snap!!.elapsedS > 0)
        val runId = snap.id

        // ---------------------------------------------------------- kết thúc → lịch sử
        repo.finish()
        idle()
        val ended = repo.view.value!!
        assertEquals(SessionPhase.ENDED, ended.phase)
        assertEquals(RunResult.ABORTED, ended.result!!.result)
        assertEquals(runId, ids().first())
        assertEquals(1, runOf(runId).itemsUsed)
        assertTrue(runOf(runId).mock)
        assertNull(repo.store.load_session())
        assertNull(repo.saved.value)
        assertEquals(7, repo.store.read_exp_wallet())
        assertTrue(events.any { it is SessionEvent.RunEnd && it.result == RunResult.ABORTED })
        repo.resetToIdle()
        assertEquals(SessionPhase.IDLE, repo.view.value!!.phase)

        // ---------------------------------------------------------- khôi phục phiên dở dang (vào PAUSED)
        repo.store.save_session(snap.copy(id = "run-resume"))
        assertTrue(repo.tryResume())
        idle()
        val resumed = repo.view.value!!
        assertEquals(SessionPhase.PAUSED, resumed.phase)
        assertTrue(resumed.mock)
        assertEquals(snap.elapsedS, resumed.elapsedS, 1e-9)
        // Phần thưởng của ván được khôi phục (hồi chiêu sau khi dùng FREEZE còn chạy).
        assertTrue(resumed.rewards.cooldownLeftS > 0)
        repo.resume()
        assertEquals(SessionPhase.RUNNING, repo.view.value!!.phase)
        repo.finish()
        idle()
        assertEquals("run-resume", ids().first())
        repo.resetToIdle()

        // ---------------------------------------------------------- phiên quá hạn: không khôi phục, vào lịch sử
        Store(SharedPrefsKV(app)) { System.currentTimeMillis() - 3 * 3_600_000 }.save_session(snap.copy(id = "run-expired"))
        assertFalse(repo.tryResume())
        assertNotNull(repo.notice.value)
        repo.clearNotice()
        assertNull(repo.notice.value)
        assertEquals(RunResult.ABORTED, runOf("run-expired").result)
        assertNull(repo.store.load_session())
        assertEquals(SessionPhase.IDLE, repo.view.value!!.phase)

        // ---------------------------------------------------------- phiên hỏng (trạng thái engine không hợp lệ)
        repo.store.save_session(snap.copy(id = "run-broken", engine = JsonNull))
        assertFalse(repo.tryResume())
        assertNotNull(repo.notice.value)
        assertEquals(RunResult.ABORTED, runOf("run-broken").result)
        repo.clearNotice()

        // ---------------------------------------------------------- bỏ phiên dở dang: vẫn vào lịch sử, một lần
        repo.store.save_session(snap.copy(id = "run-discard"))
        repo.discardSaved()
        assertNull(repo.store.load_session())
        assertEquals(1, ids().count { it == "run-discard" })

        // ---------------------------------------------------------- ván mới thay phiên dở dang
        repo.store.save_session(snap.copy(id = "run-replaced"))
        repo.startSession(mock = true, mockStart = start)
        assertTrue("run-replaced" in ids())
        repo.cancelArming()
        idle(Duration.ofSeconds(5))
        assertEquals(SessionPhase.IDLE, repo.view.value!!.phase)

        // ---------------------------------------------------------- lịch sử ghi từ nơi khác (đồng hồ) → reloadRuns
        Store(SharedPrefsKV(app)) { now }.append_run(record("run-watch", System.currentTimeMillis()))
        assertFalse("run-watch" in ids())
        repo.reloadRuns()
        assertEquals("run-watch", ids().first())

        // ---------------------------------------------------------- ngôn ngữ
        repo.setLanguage(Lang.EN)
        assertEquals(Lang.EN, repo.prefs.value.lang)
        assertEquals(Lang.EN, repo.i18n.get_lang())
        assertEquals(Lang.EN, Store(SharedPrefsKV(app)) { now }.read_saved_prefs().lang)
        repo.updatePrefs { it } // không đổi: không ghi
        repo.updatePrefs { it.copy(voice = false) }
        assertFalse(Store(SharedPrefsKV(app)) { now }.read_saved_prefs().voice)

        // ---------------------------------------------------------- xoá lịch sử
        repo.clearHistory()
        assertTrue(repo.runs.value.isEmpty())
        assertTrue(repo.store.list_runs().isEmpty())
        // Ví EXP không bị xoá cùng lịch sử.
        assertEquals(7, Store(SharedPrefsKV(app)) { now }.read_exp_wallet())

        collector.cancel()
    }
}
