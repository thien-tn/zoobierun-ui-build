package com.thientn.zombierun.wear

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ApplicationInfo
import com.thientn.zombierun.core.PhoneReach
import com.thientn.zombierun.core.WatchRunMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Hook zr_demo chỉ chạy trên bản debuggable; bản release bỏ qua hoàn toàn. */
@RunWith(RobolectricTestRunner::class)
class DemoStatesTest {
    private lateinit var ctx: Context

    private fun demo(which: String) = Intent().putExtra(DemoStates.EXTRA, which).putExtra("zr_lang", "en")

    /** Context có cờ FLAG_DEBUGGABLE như bản debug / release (không sửa ApplicationInfo dùng chung). */
    private fun build(debuggable: Boolean): Context {
        val app = RuntimeEnvironment.getApplication()
        val info = ApplicationInfo(app.applicationInfo).apply {
            flags = if (debuggable) flags or ApplicationInfo.FLAG_DEBUGGABLE else flags and ApplicationInfo.FLAG_DEBUGGABLE.inv()
        }
        return object : ContextWrapper(app) {
            override fun getApplicationInfo(): ApplicationInfo = info
        }
    }

    @Before
    fun setUp() {
        ctx = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("zr.wear.settings", Context.MODE_PRIVATE).edit().clear().commit()
        WearSettings.resetForTest()
        WearSettings.load(ctx)
        WatchRepository.clearPhoneState()
        WatchRepository.setPrompt(null)
        PhoneProximity.setDebugOverride(null)
    }

    @After
    fun tearDown() {
        WatchRepository.clearPhoneState()
        WatchRepository.setPrompt(null)
        PhoneProximity.setDebugOverride(null)
        WearSettings.resetForTest()
    }

    @Test
    fun releaseBuildIgnoresEveryDemoAction() {
        val c = build(debuggable = false)
        for (which in listOf("running", "danger", "items", "mode_paired", "phone_near", "press_start", "solo")) {
            assertEquals(which, DemoStates.Action.NONE, DemoStates.apply(c, demo(which)))
        }
        assertNull(WatchRepository.state.value)
        assertEquals(WatchRunMode.AUTO, WearSettings.mode.value)
        assertEquals(PhoneReach.UNKNOWN, PhoneProximity.reach.value)
    }

    @Test
    fun noExtraIsNoop() {
        val c = build(debuggable = true)
        assertEquals(DemoStates.Action.NONE, DemoStates.apply(c, Intent()))
        assertEquals(DemoStates.Action.NONE, DemoStates.apply(c, null))
        assertNull(WatchRepository.state.value)
    }

    @Test
    fun debugBuildAppliesDemoStates() {
        val c = build(debuggable = true)
        DemoStates.apply(c, demo("mode_paired"))
        assertEquals(WatchRunMode.PAIRED, WearSettings.mode.value)

        DemoStates.apply(c, demo("phone_near"))
        assertEquals(PhoneReach.NEARBY, PhoneProximity.reach.value)
        DemoStates.apply(c, demo("phone_real"))
        assertEquals(PhoneReach.UNKNOWN, PhoneProximity.reach.value)

        assertEquals(DemoStates.Action.PRESS_START, DemoStates.apply(c, demo("press_start")))

        DemoStates.apply(c, demo("items"))
        val s = WatchRepository.state.value!!
        assertEquals("running", s.ph)
        assertEquals(listOf("freeze", "decoy", "smite"), s.us)
        assertEquals("en", s.lang)

        DemoStates.apply(c, demo("ended"))
        assertEquals("ended", WatchRepository.state.value?.ph)
        DemoStates.apply(c, demo("idle"))
        assertNull(WatchRepository.state.value)
    }
}
