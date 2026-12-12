package com.thientn.zombierun.shared

import com.thientn.zombierun.core.ItemKind
import com.thientn.zombierun.core.ItemResult
import com.thientn.zombierun.core.KV
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.MemoryKV
import com.thientn.zombierun.core.PauseReason
import com.thientn.zombierun.core.RunRecord
import com.thientn.zombierun.core.RunResult
import com.thientn.zombierun.core.SessionEvent
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.StoreConfig
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AppControllerTest {
    private fun TestScope.advance(ms: Long) {
        testScheduler.advanceTimeBy(ms)
        testScheduler.runCurrent()
    }

    @Test
    fun mockSessionFlowArmingCountdownRunningFinish() = runTest {
        val h = Harness(this)
        val c = h.controller
        var changes = 0
        val events = ArrayList<SessionEvent>()
        val sub = c.addListener(object : AppListener {
            override fun onStateChanged() {
                changes++
            }

            override fun onEvent(e: SessionEvent) {
                events.add(e)
            }
        })
        testScheduler.runCurrent()
        assertEquals(SessionPhase.IDLE, c.view!!.phase)
        assertNull(c.watchState())
        assertTrue(c.runs.isEmpty())

        c.startSession(mock = true, mockStart = DemoScenarios.START)
        assertEquals(SessionPhase.ARMING, c.view!!.phase)
        assertTrue(c.view!!.mock)
        // Mock GPS có mẫu ngay → tự đếm ngược.
        testScheduler.runCurrent()
        assertEquals(3, c.countdown)
        assertTrue(changes > 0)
        advance(1_000)
        assertEquals(2, c.countdown)
        advance(2_000)
        assertEquals(0, c.countdown)
        assertEquals(SessionPhase.RUNNING, c.view!!.phase)
        assertTrue("beep:go" in h.feedback.log)
        assertTrue(h.feedback.log.count { it == "beep:count" } == 3)
        advance(800)
        assertNull(c.countdown)

        // Tick 1 Hz chạy mô phỏng của Mock GPS (đồng hồ ảo).
        c.mockMoveTo(com.thientn.zombierun.core.LatLng(DemoScenarios.START.lat + 0.01, DemoScenarios.START.lng))
        advance(20_000)
        val v = c.view!!
        assertTrue(v.elapsedS >= 15.0, "elapsed=${v.elapsedS}")
        assertTrue(v.distanceM > 30.0, "dist=${v.distanceM}")
        assertEquals("running", c.watchState()!!.ph)
        // Mock GPS không dùng LocationEngine.
        assertEquals(0, h.location.starts)

        c.pause()
        assertEquals(SessionPhase.PAUSED, c.view!!.phase)
        c.resume()
        assertEquals(SessionPhase.RUNNING, c.view!!.phase)
        c.finish()
        assertEquals(SessionPhase.ENDED, c.view!!.phase)
        assertEquals(1, c.runs.size)
        assertEquals(RunResult.ABORTED, c.runs[0].result)
        assertTrue(events.any { it is SessionEvent.RunEnd })
        assertTrue("vibrate:warning" in h.feedback.log)
        val before = changes
        testScheduler.runCurrent()
        assertTrue(changes > before)

        c.resetToIdle()
        assertEquals(SessionPhase.IDLE, c.view!!.phase)
        // Lịch sử bền: controller mới cùng KV thấy phiên.
        assertEquals(1, Harness(this, kv = h.kv).controller.runs.size)
        sub.cancel()
        c.clearHistory()
        assertTrue(c.runs.isEmpty())
    }

    @Test
    fun realGpsArmingIdleLimitPhoneVsWatch() = runTest {
        for ((profile, limit) in listOf(RuntimeProfile.PHONE to 10 * 60_000L, RuntimeProfile.WATCH to 3 * 60_000L)) {
            val h = Harness(this, profile)
            val c = h.controller
            c.startSession(mock = false, mockStart = null)
            assertEquals(1, h.location.starts)
            assertEquals(LocationMode.REALTIME, h.location.modes.first())
            advance(limit - 5_000)
            assertEquals(SessionPhase.ARMING, c.view!!.phase, profile.name)
            advance(10_000)
            assertEquals(SessionPhase.IDLE, c.view!!.phase, profile.name)
            assertEquals(1, h.location.stops, profile.name)
            assertTrue(c.runs.isEmpty())
            c.onTerminate()
        }
    }

    @Test
    fun userPauseLimitEndsRunAndPolicyUsesPausedLow() = runTest {
        val h = Harness(this, RuntimeProfile.WATCH)
        val c = h.controller
        c.startSession(mock = false, mockStart = null)
        h.fix(21.0285, 105.8542)
        assertTrue(c.view!!.fix != null)
        c.startCountdown()
        advance(3_100)
        assertEquals(SessionPhase.RUNNING, c.view!!.phase)
        c.setScreenOn(false)
        c.pause()
        assertEquals(PauseReason.USER, c.view!!.pauseReason)
        assertEquals(LocationMode.PAUSED_LOW, c.locationMode)
        assertEquals(LocationMode.PAUSED_LOW, h.location.modes.last())
        // applyMode chỉ khi chế độ đổi.
        for (i in 1 until h.location.modes.size) assertTrue(h.location.modes[i] != h.location.modes[i - 1])
        advance(30 * 60_000L + 2_000)
        assertEquals(SessionPhase.ENDED, c.view!!.phase)
        assertEquals(1, c.runs.size)
        assertEquals(1, h.location.stops)
    }

    @Test
    fun stillLowHoldsFixesAndRawSpeedWakesUp() = runTest {
        val h = Harness(this)
        val c = h.controller
        c.updatePrefs(c.prefs.copy(autoPause = true))
        c.startSession(mock = false, mockStart = null)
        h.fix(21.0285, 105.8542)
        c.startCountdown()
        advance(3_100)
        c.setScreenOn(false)
        // Đứng yên 10 s → core tự tạm dừng.
        repeat(15) {
            h.fix(21.0285, 105.8542, speed = 0.0)
            advance(1_000)
        }
        assertEquals(PauseReason.AUTO, c.view!!.pauseReason)
        c.setDeviceStill(true)
        assertEquals(LocationMode.STILL_LOW, c.locationMode)
        val fixBefore = c.view!!.fix
        h.fix(21.0290, 105.8542, speed = 0.2)
        assertTrue(c.view!!.fix === fixBefore, "STILL_LOW: không đưa mẫu vào core")
        // Mẫu thô có tốc độ chạy rõ ràng: thôi coi là đứng yên.
        h.fix(21.0290, 105.8542, acc = 8.0, speed = 3.0)
        assertTrue(c.locationMode != LocationMode.STILL_LOW)
        c.finish()
    }

    @Test
    fun stillLowAutoPauseKeepsWatchLinkAlive() = runTest {
        val h = Harness(this)
        val c = h.controller
        val link = PhoneLinkLogic()
        var sent = 0
        var lastSentMono = 0L
        var maxGap = 0L
        var measuring = false
        // Như WatchBridge.swift: mỗi onStateChanged hỏi PhoneLinkLogic.onState, gói "st" (nếu có) được gửi lên đồng hồ.
        c.addListener(object : AppListener {
            override fun onStateChanged() {
                val out = link.onState(c.watchState(), h.clocks.wallMs(), h.clocks.monotonicMs())
                if (out.st != null) {
                    sent++
                    if (measuring) maxGap = maxOf(maxGap, h.clocks.monotonicMs() - lastSentMono)
                    lastSentMono = h.clocks.monotonicMs()
                }
            }

            override fun onEvent(e: SessionEvent) = Unit
        })
        c.updatePrefs(c.prefs.copy(autoPause = true))
        c.startSession(mock = false, mockStart = null)
        h.fix(21.0285, 105.8542)
        c.startCountdown()
        advance(3_100)
        c.setScreenOn(false)
        repeat(15) {
            h.fix(21.0285, 105.8542, speed = 0.0)
            advance(1_000)
        }
        assertEquals(PauseReason.AUTO, c.view!!.pauseReason)
        c.setDeviceStill(true)
        assertEquals(LocationMode.STILL_LOW, c.locationMode)
        advance(1_000)
        // 5 phút đứng yên, không mẫu GPS nào vào core: đồng hồ (watchdog 120 s) vẫn phải nghe thấy điện thoại.
        val before = sent
        measuring = true
        lastSentMono = h.clocks.monotonicMs()
        advance(300_000)
        assertEquals(LocationMode.STILL_LOW, c.locationMode)
        assertEquals(SessionPhase.PAUSED, c.view!!.phase)
        assertTrue(sent - before >= 8, "số gói st trong 5 phút: ${sent - before}")
        assertTrue(maxGap <= AppController.LINK_KEEPALIVE_MS + 2 * AppController.TICK_MS, "khoảng lặng dài nhất: $maxGap ms")
        assertTrue(maxGap < WatchLinkLogic.WATCHDOG_MS / 2)
        c.finish()
    }

    @Test
    fun heartRateTtlAndPrefsThemeItems() = runTest {
        val h = Harness(this)
        val c = h.controller
        c.setHeartRate(150)
        assertEquals(150, c.heartRate)
        advance(14_000)
        assertEquals(150, c.heartRate)
        advance(1_500)
        assertNull(c.heartRate)
        c.setHeartRate(120)
        c.setHeartRate(0)
        assertNull(c.heartRate)

        c.setLanguage(Lang.JA)
        assertEquals(Lang.JA, c.prefs.lang)
        assertEquals("アイテム", c.text(AppStr.ITEMS_OPEN))
        assertEquals(Lang.JA, Harness(this, kv = h.kv).controller.prefs.lang)
        c.setTheme("mint")
        assertEquals("mint", c.palette.id)
        assertEquals("mint", Harness(this, kv = h.kv).controller.palette.id)
        c.setTheme("nope")
        assertEquals("neon", c.palette.id)

        assertEquals(ItemResult.NOT_RUNNING, c.useItem(ItemKind.FREEZE))
        assertNotNull(c.itemError(ItemResult.NOT_ENOUGH_EXP, ItemKind.BOMB))
        assertNull(c.itemError(ItemResult.OK, ItemKind.BOMB))
        c.debugGrantExp(25)
        assertEquals(25, c.wallet)
        assertEquals(25, Harness(this, kv = h.kv).controller.wallet)
        assertNull(c.gpsMessage())
    }

    @Test
    fun releaseBuildDisablesDebugHooks() = runTest {
        val h = Harness(this, debug = false)
        h.controller.debugGrantExp(10)
        assertEquals(0, h.controller.wallet)
        assertFalse(h.controller.loadDemo("home"))
    }

    @Test
    fun onTerminateKeepsResumableSnapshot() = runTest {
        val h = Harness(this)
        val c = h.controller
        c.startSession(mock = true, mockStart = DemoScenarios.START)
        advance(3_100)
        assertEquals(SessionPhase.RUNNING, c.view!!.phase)
        advance(6_000)
        c.onTerminate()
        val again = Harness(this, kv = h.kv).controller
        assertNotNull(again.saved)
        assertTrue(again.tryResume())
        assertEquals(SessionPhase.PAUSED, again.view!!.phase)
        again.finish()
        assertEquals(1, again.runs.size)
    }
}

/** Nhập phiên từ đồng hồ: trùng, chèn đúng thứ tự, cách ly (không bao giờ bỏ dữ liệu). */
class ImportWatchRunTest {
    private fun rec(id: String, start: Long) = RunRecord(id, start, start + 60_000, 300.0, 60.0, 5.0, RunResult.SURVIVED, false)

    @Test
    fun importDuplicateAndOrder() = runTest {
        val h = Harness(this)
        val c = h.controller
        assertEquals(ImportStatus.IMPORTED, c.importWatchRun(runRecordToJson(rec("r2", 2_000))))
        assertEquals(ImportStatus.DUPLICATE, c.importWatchRun(runRecordToJson(rec("r2", 2_000))))
        assertEquals(ImportStatus.IMPORTED, c.importWatchRun(LinkCodec.encode(LinkMsg.Run(runRecordToJson(rec("r3", 3_000))))))
        // Cũ hơn phiên mới nhất: chèn theo startedAt, giữ phần tử thô không đọc được trong lịch sử.
        val raw = Json.parseToJsonElement(h.kv.getItem(StoreConfig.runsKey)!!) as JsonArray
        h.kv.setItem(StoreConfig.runsKey, JsonArray(raw + Json.parseToJsonElement("""{"bogus":1}""")).toString())
        assertEquals(ImportStatus.IMPORTED, c.importWatchRun(runRecordToJson(rec("r1", 1_000))))
        assertEquals(listOf("r3", "r2", "r1"), c.runs.map { it.id })
        val after = Json.parseToJsonElement(h.kv.getItem(StoreConfig.runsKey)!!) as JsonArray
        assertEquals(4, after.size)
        assertTrue(after.any { it.toString().contains("bogus") })
        assertTrue(c.quarantinedRuns().isEmpty())
    }

    @Test
    fun undecodableIsQuarantinedNeverDropped() = runTest {
        val h = Harness(this)
        val c = h.controller
        assertEquals(ImportStatus.QUARANTINED, c.importWatchRun("{not json"))
        assertEquals(ImportStatus.QUARANTINED, c.importWatchRun("""{"id":"x","startedAt":"soon"}"""))
        assertEquals(ImportStatus.QUARANTINED, c.importWatchRun("{not json")) // trùng nguyên văn: không thêm lần hai
        assertEquals(listOf("{not json", """{"id":"x","startedAt":"soon"}"""), c.quarantinedRuns())
        assertTrue(c.runs.isEmpty())
        // Bền qua khởi động lại.
        assertEquals(2, Harness(this, kv = h.kv).controller.quarantinedRuns().size)
        // Trần 20: chỉ khi vượt mới bỏ bản cũ nhất.
        for (i in 0 until 25) c.importWatchRun("garbage-$i")
        val q = c.quarantinedRuns()
        assertEquals(AppController.QUARANTINE_MAX, q.size)
        assertEquals("garbage-24", q.last())
        assertEquals("garbage-5", q.first())
        assertEquals(0, c.retryQuarantined())
        assertEquals(20, c.quarantinedRuns().size)
    }

    @Test
    fun writeFailureIsQuarantined() = runTest {
        val inner = MemoryKV()
        val failing = object : KV {
            override fun getItem(k: String): String? = inner.getItem(k)
            override fun setItem(k: String, v: String) {
                if (k == StoreConfig.runsKey) error("disk full")
                inner.setItem(k, v)
            }

            override fun removeItem(k: String) = inner.removeItem(k)
        }
        val h = Harness(this)
        val c = AppController(
            Platform(failing, h.clocks, h.logger, h.files, h.http, h.location, h.feedback, h.clips, h.resources, "en", RuntimeProfile.PHONE, true),
            backgroundScope.coroutineContext,
            kotlin.coroutines.EmptyCoroutineContext,
        )
        val json = runRecordToJson(rec("r1", 1_000))
        assertEquals(ImportStatus.QUARANTINED, c.importWatchRun(json))
        assertEquals(listOf(json), c.quarantinedRuns())
    }

    @Test
    fun retryQuarantinedImportsWhenReadable() = runTest {
        val h = Harness(this)
        val good = runRecordToJson(rec("r7", 7_000))
        h.kv.setItem(AppController.QUARANTINE_KEY, JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive(good), kotlinx.serialization.json.JsonPrimitive("bad"))).toString())
        val c = h.controller
        assertEquals(1, c.retryQuarantined())
        assertEquals(listOf("bad"), c.quarantinedRuns())
        assertEquals("r7", c.runs.single().id)
    }
}
