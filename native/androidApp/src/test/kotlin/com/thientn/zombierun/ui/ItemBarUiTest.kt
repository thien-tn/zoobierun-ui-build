package com.thientn.zombierun.ui

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.thientn.zombierun.core.I18n
import com.thientn.zombierun.core.ItemKind
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.RewardsView
import com.thientn.zombierun.i18n.AppStr
import com.thientn.zombierun.i18n.app
import com.thientn.zombierun.i18n.itemName
import com.thientn.zombierun.run.RunRepository
import com.thientn.zombierun.testing.TestRepo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.time.Duration

/**
 * Thanh vật phẩm của màn hình chạy (ItemBar nhận RewardsView, bấm nút gọi RunRepository.useItem thật): mọi nút luôn
 * bấm được (kể cả khi không dùng được, để báo lý do), toast đúng lý do (chưa chạy / thiếu EXP: giá và số EXP đang có).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class ItemBarUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val app: Application = RuntimeEnvironment.getApplication()
    private val vi = I18n(Lang.VI)

    private fun rewards(wallet: Int, usable: Set<ItemKind> = emptySet(), mock: Boolean = false, runExp: Int = 0) =
        RewardsView(
            wallet = wallet,
            runExp = runExp,
            mockExp = mock,
            toNextExpM = 40.0,
            freezeLeftS = 0.0,
            decoyIds = emptySet(),
            cooldownLeftS = 0.0,
            bombUsed = false,
            usable = usable,
        )

    private fun show(r: RewardsView) {
        compose.setContent {
            ZoobieTheme { CompositionLocalProvider(LocalI18n provides vi) { ItemBar(r) } }
        }
        compose.waitForIdle()
        // Bộ chặn bấm đúp so với SystemClock.uptimeMillis (đồng hồ giả của Robolectric bắt đầu gần 0).
        TestRepo.idle(Duration.ofSeconds(1))
    }

    private fun item(k: ItemKind) =
        compose.onNodeWithContentDescription(vi.app(AppStr.ITEM_DESC, mapOf("name" to vi.itemName(k), "cost" to k.cost)))

    @Before
    fun setUp() {
        TestRepo.ensureInit(app)
        TestRepo.resetToIdle()
        TestRepo.resetPrefs(onboarded = true)
    }

    @After
    fun tearDown() {
        TestRepo.resetToIdle()
        RunRepository.clearHistory()
    }

    @Test
    fun showsWalletAllItemsAndMockExp() {
        show(rewards(wallet = 7, usable = setOf(ItemKind.FREEZE), mock = true, runExp = 3))
        compose.onNodeWithText("EXP 7").assertExists()
        compose.onNodeWithText("+3 EXP (${vi.app(AppStr.EXP_MOCK_SHORT)})").assertExists()
        // Dùng được hay không, mọi nút đều bấm được (nút không dùng được báo lý do).
        for (k in ItemKind.entries) item(k).assertExists().assertHasClickAction()
    }

    @Test
    fun tapWhenNotRunningShowsReason() {
        show(rewards(wallet = 0))
        item(ItemKind.FREEZE).performClick()
        compose.waitForIdle()
        assertEquals(vi.app(AppStr.ITEM_ERR_NOT_RUNNING), ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun notEnoughExpShowsCostAndBalance() {
        TestRepo.startMockRun()
        RunRepository.session.set_wallet(0)
        show(rewards(wallet = 0))
        val before = ShadowToast.shownToastCount()
        item(ItemKind.BOMB).performClick()
        compose.waitForIdle()
        assertEquals(
            vi.app(AppStr.ITEM_ERR_EXP, mapOf("cost" to ItemKind.BOMB.cost, "have" to 0)),
            ShadowToast.getTextOfLatestToast(),
        )
        assertEquals(before + 1, ShadowToast.shownToastCount())
        // Lần bấm sau (quá 800 ms chặn bấm đúp): báo theo giá của vật phẩm đó.
        TestRepo.idle(Duration.ofSeconds(1))
        item(ItemKind.FREEZE).performClick()
        compose.waitForIdle()
        assertEquals(before + 2, ShadowToast.shownToastCount())
        assertEquals(
            vi.app(AppStr.ITEM_ERR_EXP, mapOf("cost" to ItemKind.FREEZE.cost, "have" to 0)),
            ShadowToast.getTextOfLatestToast(),
        )
        assertEquals("không trừ EXP khi bị từ chối", 0, RunRepository.session.get_wallet())
    }
}
