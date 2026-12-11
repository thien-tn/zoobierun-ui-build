package com.thientn.zombierun.ui

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import android.Manifest
import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.thientn.zombierun.core.Difficulty
import com.thientn.zombierun.core.I18n
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.PresetId
import com.thientn.zombierun.core.RunRecord
import com.thientn.zombierun.core.RunResult
import com.thientn.zombierun.core.StrKey
import com.thientn.zombierun.i18n.AppStr
import com.thientn.zombierun.run.RunRepository
import com.thientn.zombierun.run.RunService
import com.thientn.zombierun.testing.TestRepo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Giao diện Compose của app (ZoobieApp thật, RunRepository thật, Robolectric): onboarding, Home (preset / độ khó /
 * chế độ GPS / nút Bắt đầu), Cài đặt (công tắc, đổi ngôn ngữ, xem lại hướng dẫn), Lịch sử. Màn hình cao (891 dp) để
 * hầu hết nút nằm trong khung; nút trong cột cuộn được cuộn tới trước khi bấm.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class AppUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val app: Application = RuntimeEnvironment.getApplication()
    private val vi = I18n(Lang.VI)
    private val en = I18n(Lang.EN)

    private fun show(onboarded: Boolean) {
        TestRepo.resetPrefs(onboarded = onboarded)
        compose.setContent { ZoobieTheme { ZoobieApp() } }
        compose.waitForIdle()
    }

    private fun text(s: String) = compose.onNodeWithText(s)

    /** Nút chỉ có biểu tượng (Lịch sử, Cài đặt, Quay lại, chấm chọn chế độ...): tìm theo mô tả cho TalkBack. */
    private fun desc(s: String) = compose.onNodeWithContentDescription(s)

    private fun clickDesc(s: String) {
        desc(s).performClick()
        compose.waitForIdle()
    }

    private fun click(s: String, scroll: Boolean = false) {
        val n = text(s)
        if (scroll) n.performScrollTo()
        n.performClick()
        compose.waitForIdle()
    }

    @Before
    fun setUp() {
        TestRepo.ensureInit(app)
        TestRepo.resetToIdle()
    }

    @After
    fun tearDown() {
        TestRepo.resetToIdle()
        RunRepository.clearHistory()
        TestRepo.resetPrefs(onboarded = false)
    }

    // ------------------------------------------------------------------------------------------ onboarding

    @Test
    fun onboardingNextBackAndFinishOnLastStep() {
        show(onboarded = false)
        text(vi.t(StrKey.ob1Title)).assertIsDisplayed()
        click(vi.t(StrKey.next))
        text(vi.t(StrKey.ob2Title)).assertIsDisplayed()
        click(vi.t(StrKey.back))
        text(vi.t(StrKey.ob1Title)).assertIsDisplayed()

        click(vi.t(StrKey.next))
        click(vi.t(StrKey.next))
        // Bước 3: cảnh báo an toàn giao thông.
        text("⚠️ " + vi.t(StrKey.ob3Safety)).assertExists()
        click(vi.t(StrKey.next))
        compose.onAllNodesWithText(vi.t(StrKey.ob4Title))[0].assertIsDisplayed() // tiêu đề trùng chữ với nút
        click(vi.t(StrKey.next))
        text(vi.t(StrKey.ob5Title)).assertIsDisplayed()
        // Bước cuối: không còn "Bỏ qua", nút chính là "Bắt đầu chơi".
        text(vi.t(StrKey.skip)).assertDoesNotExist()
        assertFalse(RunRepository.prefs.value.onboarded)
        click(vi.t(StrKey.done))

        assertTrue(RunRepository.prefs.value.onboarded)
        assertTrue("lưu bền", RunRepository.store.read_saved_prefs().onboarded)
        text(vi.t(StrKey.start)).assertExists() // Home
        text(vi.t(StrKey.ob5Title)).assertDoesNotExist()
    }

    @Test
    fun onboardingSkipGoesHome() {
        show(onboarded = false)
        click(vi.t(StrKey.skip))
        assertTrue(RunRepository.prefs.value.onboarded)
        text(vi.t(StrKey.tagline)).assertIsDisplayed()
    }

    @Test
    fun onboardingLanguageSwitchOnFirstStep() {
        show(onboarded = false)
        click("English")
        assertEquals(Lang.EN, RunRepository.prefs.value.lang)
        assertEquals(Lang.EN, RunRepository.i18n.get_lang())
        text(en.t(StrKey.ob1Title)).assertIsDisplayed()
        text("English").assertIsSelected()
        text("Tiếng Việt").assertIsNotSelected()
        click(en.t(StrKey.next))
        // Hàng chọn ngôn ngữ chỉ ở bước đầu.
        text("English").assertDoesNotExist()
    }

    @Test
    fun onboardingPermissionStepReflectsGrantedLocation() {
        show(onboarded = false)
        repeat(3) { click(vi.t(StrKey.next)) }
        compose.onNode(hasText(vi.t(StrKey.ob4Allow)) and hasClickAction()).assertIsEnabled()
    }

    @Test
    fun onboardingPermissionStepWhenAlreadyGranted() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        show(onboarded = false)
        repeat(3) { click(vi.t(StrKey.next)) }
        compose.onNode(hasText(vi.t(StrKey.ob4Allowed)) and hasClickAction()).assertIsNotEnabled()
    }

    // ------------------------------------------------------------------------------------------ Home

    @Test
    fun homePresetDifficultyAndModeSelection() {
        show(onboarded = true)
        text(vi.t(StrKey.presetJog)).assertIsSelected()
        clickDesc(vi.t(StrKey.presetRun)) // chấm chỉ trang; vuốt thẻ cũng chọn chế độ
        assertEquals(PresetId.RUN, RunRepository.prefs.value.preset)
        text(vi.t(StrKey.presetRun)).assertIsSelected()
        text(vi.t(StrKey.presetJog)).assertIsNotSelected()

        // Tuỳ chỉnh: hiện bộ chỉnh số zombie / tốc độ / thời lượng.
        clickDesc(vi.t(StrKey.presetCustom))
        assertEquals(PresetId.CUSTOM, RunRepository.prefs.value.preset)
        text("${vi.t(StrKey.hordeSize)}: ${RunRepository.prefs.value.custom.hordeSize}").assertExists()

        text(vi.t(StrKey.diffNormal)).performScrollTo().assertIsSelected()
        click(vi.t(StrKey.diffHard), scroll = true)
        assertEquals(Difficulty.HARD, RunRepository.prefs.value.difficulty)
        text(vi.t(StrKey.diffHard)).assertIsSelected()
        text(vi.t(StrKey.diffNormal)).assertIsNotSelected()
        text(vi.t(StrKey.diffHardDesc)).assertExists()

        // Công tắc Giả lập cạnh nút BẮT ĐẦU: tắt = GPS thật (mặc định).
        text(vi.t(StrKey.modeMock)).assertIsOff()
        click(vi.t(StrKey.modeMock))
        assertTrue(RunRepository.prefs.value.mock)
        text(vi.t(StrKey.modeMock)).assertIsOn()
        // Lưu bền.
        val saved = RunRepository.store.read_saved_prefs()
        assertEquals(PresetId.CUSTOM, saved.preset)
        assertEquals(Difficulty.HARD, saved.difficulty)
        assertTrue(saved.mock)
    }

    @Test
    fun homeStartWithPermissionStartsMockService() {
        shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.ACTIVITY_RECOGNITION,
        )
        show(onboarded = true)
        click(vi.t(StrKey.modeMock))
        while (shadowOf(app).nextStartedService != null) Unit // bỏ dịch vụ khởi động trước đó (nếu có)
        click(vi.t(StrKey.start))
        val intent = shadowOf(app).nextStartedService
        assertNotNull("bấm Bắt đầu khởi động RunService", intent)
        assertEquals(RunService::class.java.name, intent!!.component!!.className)
        assertEquals(RunService.ACTION_START, intent.action)
        assertTrue(intent.getBooleanExtra(RunService.EXTRA_MOCK, false))
    }

    @Test
    fun homeShowsWalletAndNoRunsYet() {
        show(onboarded = true)
        desc("${AppStr.EXP_WALLET.vi}: ${RunRepository.wallet.value}").assertExists()
        text(vi.t(StrKey.homeNoRuns)).assertExists()
    }

    // ------------------------------------------------------------------------------------------ Cài đặt

    @Test
    fun settingsTogglesPersist() {
        show(onboarded = true)
        clickDesc(vi.t(StrKey.settings))
        text(vi.t(StrKey.language)).assertExists()

        val auto = text(vi.t(StrKey.autoPause)).performScrollTo()
        auto.assertIsOff()
        auto.performClick()
        compose.waitForIdle()
        text(vi.t(StrKey.autoPause)).assertIsOn()
        assertTrue(RunRepository.prefs.value.autoPause)

        text(vi.t(StrKey.beep)).performScrollTo().assertIsOn()
        click(vi.t(StrKey.beep), scroll = true)
        text(vi.t(StrKey.beep)).assertIsOff()
        assertFalse(RunRepository.prefs.value.beep)

        click(vi.t(StrKey.vibrate), scroll = true)
        assertFalse(RunRepository.prefs.value.vibrate)

        // Giọng đọc: bật thì hiện bộ chọn gói giọng.
        text(vi.t(StrKey.voicePick)).assertDoesNotExist()
        click(vi.t(StrKey.voice), scroll = true)
        assertTrue(RunRepository.prefs.value.voice)
        text(vi.t(StrKey.voicePick)).assertExists()

        val saved = RunRepository.store.read_saved_prefs()
        assertTrue(saved.autoPause)
        assertFalse(saved.beep)
        assertFalse(saved.vibrate)
        assertTrue(saved.voice)

        clickDesc(vi.t(StrKey.back))
        text(vi.t(StrKey.tagline)).assertIsDisplayed()
    }

    @Test
    fun settingsLanguageSwitchChangesUiAndService() {
        show(onboarded = true)
        clickDesc(vi.t(StrKey.settings))
        click("English", scroll = true)
        assertEquals(Lang.EN, RunRepository.prefs.value.lang)
        assertEquals(Lang.EN, RunRepository.i18n.get_lang())
        assertEquals(Lang.EN, RunRepository.store.read_saved_prefs().lang)
        text(en.t(StrKey.autoPause)).assertExists()
        text("English").assertIsSelected()

        click("日本語", scroll = true)
        assertEquals(Lang.JA, RunRepository.prefs.value.lang)
        text(I18n(Lang.JA).t(StrKey.autoPause)).assertExists()

        click("Tiếng Việt", scroll = true)
        assertEquals(Lang.VI, RunRepository.prefs.value.lang)
        text(vi.t(StrKey.autoPause)).assertExists()
    }

    @Test
    fun settingsReplayOnboarding() {
        show(onboarded = true)
        clickDesc(vi.t(StrKey.settings))
        click(vi.t(StrKey.replayOnboarding), scroll = true)
        assertFalse(RunRepository.prefs.value.onboarded)
        text(vi.t(StrKey.ob1Title)).assertIsDisplayed()
    }

    // ------------------------------------------------------------------------------------------ Lịch sử

    @Test
    fun historyEmptyThenListThenClear() {
        show(onboarded = true)
        clickDesc(vi.t(StrKey.history))
        text(vi.t(StrKey.historyEmpty)).assertIsDisplayed()
        click(vi.t(StrKey.close))
        text(vi.t(StrKey.tagline)).assertIsDisplayed()

        val now = System.currentTimeMillis()
        RunRepository.store.append_run(
            RunRecord("ui-1", now - 600_000, now, 1_000.0, 600.0, 1.6, RunResult.SURVIVED, mock = false),
        )
        RunRepository.reloadRuns()
        compose.waitForIdle()
        clickDesc(vi.t(StrKey.history))
        text(vi.t(StrKey.historyEmpty)).assertDoesNotExist()
        click(vi.t(StrKey.historyClear))
        text(vi.t(StrKey.historyClearConfirm)).assertIsDisplayed()
        click(vi.t(StrKey.confirm))
        assertTrue(RunRepository.runs.value.isEmpty())
        text(vi.t(StrKey.historyEmpty)).assertIsDisplayed()
    }
}
