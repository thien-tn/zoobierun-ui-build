package com.thientn.zombierun.testing

import android.app.Application
import android.os.Looper
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.LatLng
import com.thientn.zombierun.core.OverpassFetcher
import com.thientn.zombierun.core.OverpassResponse
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.SessionSnapshot
import com.thientn.zombierun.core.default_prefs
import com.thientn.zombierun.run.RunRepository
import org.junit.Assert.assertEquals
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/**
 * RunRepository là `object` của tiến trình: trong JVM test của Robolectric nó sống qua mọi test (cùng sandbox), nên
 * mọi test của :androidApp đi qua đây để init một lần với Overpass giả (không mạng thật) và trả repo về IDLE sau mỗi
 * test. Chỉ dùng RunRepository.store để chuẩn bị dữ liệu (Store mới trên Application của test sau không phải kho của repo).
 */
object TestRepo {
    val start = LatLng(21.0285, 105.8542)

    /**
     * Init RunRepository một lần: Overpass giả trả về vùng không có con đường nào (không mạng thật), không bíp. Phải tải
     * ĐƯỢC: app không cho vào ván khi chưa có dữ liệu đường.
     */
    fun ensureInit(app: Application) {
        // overpassFetcherOverride là `internal` của module :runtime: đặt qua trường tĩnh của object (trước init).
        val f = RunRepository::class.java.getDeclaredField("overpassFetcherOverride")
        f.isAccessible = true
        if (f.get(null) == null) {
            f.set(null, OverpassFetcher { OverpassResponse(ok = true, status = 200) { """{"elements":[]}""" } })
        }
        RunRepository.init(app)
        RunRepository.feedback.sounds = false
    }

    /** Prefs mặc định (tiếng Việt), [onboarded] tuỳ test. */
    fun resetPrefs(onboarded: Boolean, lang: Lang = Lang.VI) {
        RunRepository.updatePrefs { default_prefs(lang = lang).copy(onboarded = onboarded, voice = false) }
    }

    fun idle(d: Duration = Duration.ZERO) {
        val l = shadowOf(Looper.getMainLooper())
        if (d.isZero) l.idle() else l.idleFor(d)
    }

    /** Chờ việc trên luồng khác (Play services giả, IO) đưa kết quả về main thread. */
    fun waitUntil(what: String, timeoutMs: Long = 10_000, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("hết giờ chờ: $what")
            idle(Duration.ofMillis(50))
            Thread.sleep(10)
        }
    }

    /** Ván Mock GPS tới RUNNING (Mock GPS có mẫu ngay → tải dữ liệu đường xong thì tự đếm ngược 3 s). */
    fun startMockRun() {
        RunRepository.startSession(mock = true, mockStart = start)
        idle()
        waitUntil("dữ liệu đường tải xong, bắt đầu đếm ngược") {
            RunRepository.countdown.value != null || RunRepository.view.value?.phase == SessionPhase.RUNNING
        }
        idle(Duration.ofMillis(3_100))
        idle(Duration.ofSeconds(1))
        assertEquals(SessionPhase.RUNNING, RunRepository.view.value!!.phase)
    }

    /**
     * Ảnh chụp phiên Mock GPS còn mới (để khôi phục), repo trở về IDLE. Phiên dùng để chụp được kết thúc và vào lịch sử.
     */
    fun freshSnapshot(id: String): SessionSnapshot {
        startMockRun()
        RunRepository.persistNow()
        val snap = RunRepository.store.load_session()!!
        RunRepository.finish()
        idle()
        RunRepository.resetToIdle()
        idle()
        val s = snap.copy(id = id)
        RunRepository.store.save_session(s)
        return s
    }

    /** Sau mỗi test: không còn phiên, không còn phiên dở dang, về IDLE. */
    fun resetToIdle() {
        when (RunRepository.phase()) {
            SessionPhase.ARMING -> RunRepository.cancelArming()
            SessionPhase.RUNNING, SessionPhase.PAUSED -> RunRepository.finish()
            else -> Unit
        }
        idle()
        if (RunRepository.phase() == SessionPhase.ENDED) RunRepository.resetToIdle()
        RunRepository.store.clear_session()
        RunRepository.discardSaved()
        RunRepository.clearNotice()
        idle(Duration.ofSeconds(1))
    }
}
