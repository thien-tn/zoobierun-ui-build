package com.thientn.zombierun.platform

import android.app.Application
import android.content.Context
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.RunRecord
import com.thientn.zombierun.core.RunResult
import com.thientn.zombierun.core.SessionSnapshot
import com.thientn.zombierun.core.SessionStatus
import com.thientn.zombierun.core.Store
import com.thientn.zombierun.core.StoreConfig
import com.thientn.zombierun.core.default_prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** SharedPrefsKV trên SharedPreferences thật (Robolectric) + core Store: tách file, chuyển dữ liệu cũ, đọc lịch sử. */
@RunWith(RobolectricTestRunner::class)
class SharedPrefsKVRobolectricTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val now = 1_750_000_000_000L

    private fun sp(name: String) = app.getSharedPreferences(name, Context.MODE_PRIVATE)

    private fun run(id: String, startedAt: Long, result: RunResult = RunResult.SURVIVED) = RunRecord(
        id = id,
        startedAt = startedAt,
        endedAt = startedAt + 300_000,
        distanceM = 900.0,
        durationS = 300.0,
        avgSpeedMps = 3.0,
        result = result,
        mock = false,
    )

    private fun snapshot(id: String) = SessionSnapshot(
        schemaVersion = StoreConfig.schemaVersion,
        id = id,
        status = SessionStatus.RUNNING,
        startedAt = now - 60_000,
        savedAt = now,
        elapsedS = 60.0,
        distanceM = 150.0,
        lastFix = null,
        track = emptyList(),
        mock = false,
    )

    @Test
    fun storeWritesEachKeyToItsFile() {
        val store = Store(SharedPrefsKV(app)) { now }
        store.save_prefs(default_prefs(lang = Lang.JA))
        assertTrue(store.save_session(snapshot("s1")))
        store.append_run(run("r1", now - 10_000))
        store.write_exp_wallet(7)
        assertNotNull(sp("zr.store.prefs").getString(StoreConfig.prefsKey, null))
        assertNotNull(sp("zr.store.session").getString(StoreConfig.sessionKey, null))
        assertNotNull(sp(SharedPrefsKV.FILE).getString(StoreConfig.runsKey, null))
        assertEquals("7", sp("zr.store.prefs").getString("zr.exp", null))
        assertFalse(sp(SharedPrefsKV.FILE).contains("zr.exp"))
        assertFalse(sp(SharedPrefsKV.FILE).contains(StoreConfig.prefsKey))
        assertFalse(sp(SharedPrefsKV.FILE).contains(StoreConfig.sessionKey))
        // Kho mới (tiến trình mới) đọc lại được tất cả.
        val again = Store(SharedPrefsKV(app)) { now }
        assertEquals(Lang.JA, again.read_saved_prefs().lang)
        assertEquals("s1", again.load_session()!!.id)
        assertEquals(listOf("r1"), again.list_runs().map { it.id })
        assertEquals(7, again.read_exp_wallet())
    }

    @Test
    fun migratesDataWrittenByOldSingleFileVersion() {
        // Bản cũ: mọi thứ trong "zr.store".
        val old = Store(SharedPrefsKV(sp(SharedPrefsKV.FILE))) { now }
        old.save_prefs(default_prefs(lang = Lang.EN))
        old.save_session(snapshot("old-session"))
        old.append_run(run("old-run", now - 1_000))
        assertTrue(sp(SharedPrefsKV.FILE).contains(StoreConfig.prefsKey))

        val store = Store(SharedPrefsKV(app)) { now }
        assertEquals(Lang.EN, store.read_saved_prefs().lang)
        assertEquals("old-session", store.load_session()!!.id)
        assertEquals(listOf("old-run"), store.list_runs().map { it.id })
        assertTrue(sp("zr.store.prefs").contains(StoreConfig.prefsKey))
        assertTrue(sp("zr.store.session").contains(StoreConfig.sessionKey))
        assertFalse(sp(SharedPrefsKV.FILE).contains(StoreConfig.prefsKey))
        assertFalse(sp(SharedPrefsKV.FILE).contains(StoreConfig.sessionKey))
        // clear_session xoá ở file mới; lịch sử vẫn ở file chính.
        store.clear_session()
        assertNull(store.load_session())
        assertTrue(sp(SharedPrefsKV.FILE).contains(StoreConfig.runsKey))
    }

    @Test
    fun historyLoadsNewestFirstSkipsCorruptEntriesAndCaps() {
        val store = Store(SharedPrefsKV(app)) { now }
        for (i in 0 until StoreConfig.maxRuns + 5) store.append_run(run("r$i", now - 1_000_000 + i))
        val runs = store.list_runs()
        assertEquals(StoreConfig.maxRuns, runs.size)
        assertEquals("r${StoreConfig.maxRuns + 4}", runs.first().id)
        // Phần tử hỏng (bản cũ / ghi dở) bị bỏ riêng, phần còn lại vẫn đọc được.
        val raw = sp(SharedPrefsKV.FILE).getString(StoreConfig.runsKey, null)!!
        val corrupt = "[{\"id\":\"bad\"}," + raw.substring(1)
        sp(SharedPrefsKV.FILE).edit().putString(StoreConfig.runsKey, corrupt).commit()
        val loaded = Store(SharedPrefsKV(app)) { now }.list_runs()
        assertEquals(StoreConfig.maxRuns, loaded.size)
        assertTrue(loaded.none { it.id == "bad" })
        // Không phải JSON: lịch sử rỗng, không crash.
        sp(SharedPrefsKV.FILE).edit().putString(StoreConfig.runsKey, "{not json").commit()
        assertTrue(Store(SharedPrefsKV(app)) { now }.list_runs().isEmpty())
    }

    @Test
    fun walletIgnoresGarbage() {
        val store = Store(SharedPrefsKV(app)) { now }
        assertEquals(0, store.read_exp_wallet())
        sp("zr.store.prefs").edit().putString("zr.exp", "abc").commit()
        assertEquals(0, store.read_exp_wallet())
        store.write_exp_wallet(-5)
        assertEquals(0, store.read_exp_wallet())
        store.write_exp_wallet(42)
        assertEquals(42, Store(SharedPrefsKV(app)) { now }.read_exp_wallet())
    }
}
