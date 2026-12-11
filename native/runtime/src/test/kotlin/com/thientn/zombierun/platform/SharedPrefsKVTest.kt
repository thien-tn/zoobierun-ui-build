package com.thientn.zombierun.platform

import com.thientn.zombierun.core.StoreConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** SharedPrefsKV: tách file theo khoá + chuyển dữ liệu cũ một lần, thứ tự ghi an toàn (SharedPreferences giả). */
class SharedPrefsKVTest {
    private val journal = ArrayList<String>()
    private val main = FakeSharedPreferences("zr.store", journal)
    private val prefs = FakeSharedPreferences("zr.store.prefs", journal)
    private val session = FakeSharedPreferences("zr.store.session", journal)

    private fun kv() = SharedPrefsKV(main, prefs, session)

    @Test
    fun keysGoToTheirOwnFiles() {
        val kv = kv()
        kv.setItem(StoreConfig.prefsKey, "{\"lang\":\"ja\"}")
        kv.setItem(StoreConfig.sessionKey, "{\"id\":\"s\"}")
        kv.setItem(StoreConfig.runsKey, "[]")
        kv.setItem("zr.exp", "12")
        assertEquals("{\"lang\":\"ja\"}", prefs.data[StoreConfig.prefsKey])
        assertEquals("{\"id\":\"s\"}", session.data[StoreConfig.sessionKey])
        assertEquals("[]", main.data[StoreConfig.runsKey])
        assertEquals("12", main.data["zr.exp"])
        assertFalse(main.data.containsKey(StoreConfig.prefsKey))
        assertFalse(main.data.containsKey(StoreConfig.sessionKey))
        assertEquals("12", kv.getItem("zr.exp"))
        assertEquals("{\"id\":\"s\"}", kv.getItem(StoreConfig.sessionKey))
        kv.removeItem(StoreConfig.sessionKey)
        assertNull(kv.getItem(StoreConfig.sessionKey))
        assertFalse(session.data.containsKey(StoreConfig.sessionKey))
        kv.removeItem("zr.exp")
        assertNull(kv.getItem("zr.exp"))
    }

    @Test
    fun oldDataIsMigratedOnceCommitBeforeRemove() {
        main.data[StoreConfig.prefsKey] = "P"
        main.data[StoreConfig.sessionKey] = "S"
        main.data[StoreConfig.runsKey] = "R"
        val kv = kv()
        assertEquals("P", kv.getItem(StoreConfig.prefsKey))
        assertEquals("S", kv.getItem(StoreConfig.sessionKey))
        assertEquals("R", kv.getItem(StoreConfig.runsKey))
        assertEquals("P", prefs.data[StoreConfig.prefsKey])
        assertEquals("S", session.data[StoreConfig.sessionKey])
        assertFalse(main.data.containsKey(StoreConfig.prefsKey))
        assertFalse(main.data.containsKey(StoreConfig.sessionKey))
        assertEquals("R", main.data[StoreConfig.runsKey])
        // File mới được ghi đồng bộ (commit) TRƯỚC khi xoá khỏi file cũ.
        val iPrefsCommit = journal.indexOfFirst { it.startsWith("commit zr.store.prefs ") && "+${StoreConfig.prefsKey}" in it }
        val iPrefsRemove = journal.indexOfFirst { it.startsWith("apply zr.store ") && "-${StoreConfig.prefsKey}" in it }
        assertTrue(journal.toString(), iPrefsCommit in 0 until iPrefsRemove)
        val iSesCommit = journal.indexOfFirst { it.startsWith("commit zr.store.session ") && "+${StoreConfig.sessionKey}" in it }
        val iSesRemove = journal.indexOfFirst { it.startsWith("apply zr.store ") && "-${StoreConfig.sessionKey}" in it }
        assertTrue(journal.toString(), iSesCommit in 0 until iSesRemove)

        // Chỉ chuyển một lần: dữ liệu lạ xuất hiện lại ở file cũ (bản app cũ ghi?) không đè file mới.
        main.data[StoreConfig.prefsKey] = "OLD"
        journal.clear()
        assertEquals("P", kv().getItem(StoreConfig.prefsKey))
        assertTrue(journal.toString(), journal.isEmpty())
    }

    @Test
    fun freshInstallMarksMigratedWithoutBlockingCommit() {
        val kv = kv()
        assertNull(kv.getItem(StoreConfig.prefsKey))
        assertTrue(prefs.data["_migrated"] == true)
        assertTrue(journal.toString(), journal.none { it.startsWith("commit") })
    }

    @Test
    fun failedCommitKeepsOldFileAndRetriesLater() {
        main.data[StoreConfig.sessionKey] = "S"
        session.failCommit = true
        val kv = kv()
        // Không chuyển được: đọc/ghi tạm ở file cũ, không mất dữ liệu.
        assertEquals("S", kv.getItem(StoreConfig.sessionKey))
        assertEquals("S", main.data[StoreConfig.sessionKey])
        assertFalse(session.data.containsKey(StoreConfig.sessionKey))
        kv.setItem(StoreConfig.sessionKey, "S2")
        assertEquals("S2", main.data[StoreConfig.sessionKey])
        // Đĩa hết lỗi: lần sau chuyển giá trị mới nhất.
        session.failCommit = false
        assertEquals("S2", kv.getItem(StoreConfig.sessionKey))
        assertEquals("S2", session.data[StoreConfig.sessionKey])
        assertFalse(main.data.containsKey(StoreConfig.sessionKey))
    }

    @Test
    fun singleFileConstructorKeepsEverythingInOneFile() {
        val kv = SharedPrefsKV(main)
        kv.setItem(StoreConfig.prefsKey, "P")
        kv.setItem(StoreConfig.sessionKey, "S")
        assertEquals("P", main.data[StoreConfig.prefsKey])
        assertEquals("S", main.data[StoreConfig.sessionKey])
        assertFalse(main.data.containsKey("_migrated"))
    }
}
