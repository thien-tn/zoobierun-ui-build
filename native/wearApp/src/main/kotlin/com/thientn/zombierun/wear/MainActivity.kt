// Màn hình duy nhất của app đồng hồ.
// - Phiên trên điện thoại (companion): khi đang hiển thị, xin quyền nhịp tim + thông báo (một lần) rồi bật
//   WatchRunService (chỉ được bật dịch vụ nền trước loại health khi app đang hiển thị). Lệnh gửi lên điện thoại.
// - Không có phiên trên điện thoại: màn hình chờ có nút Bắt đầu → xin quyền vị trí (+ thông báo, nhịp tim) → bật
//   SoloRunService (phiên độc lập trên đồng hồ). Lệnh đi thẳng vào RunRepository.
// - Cài đặt "Chế độ" (WearSettings: Tự động / Độc lập / Ghép điện thoại) + PhoneProximity quyết định nút Bắt đầu
//   chạy solo hay mở ZoobieRun trên điện thoại (Ghép: GPS đồng hồ tắt, đồng hồ hiện radar của điện thoại).
// Khởi động: khung hình đầu vẽ ngay (radar companion không cần RunRepository); RunRepository.init (đọc prefs, lịch sử,
// phiên dở) chạy ngay SAU khung hình đầu, màn hình chờ hiện khi xong (ensureReady).
// Ambient: không dùng AmbientLifecycleObserver; màn hình tắt/mờ thì hệ thống về mặt đồng hồ, Ongoing Activity
// (biểu tượng trên mặt đồng hồ) đưa người dùng quay lại bằng một chạm. UI chỉ thu thập state khi Activity RESUMED.
package com.thientn.zombierun.wear

import com.thientn.zombierun.theme.ThemeStore
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Choreographer
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.WatchCommand
import com.thientn.zombierun.core.WatchEvent
import com.thientn.zombierun.core.WatchStartPlan
import com.thientn.zombierun.core.WatchState
import com.thientn.zombierun.core.item_result_text
import com.thientn.zombierun.core.plan_watch_start
import com.thientn.zombierun.run.RunRepository
import com.thientn.zombierun.run.RuntimeProfile
import com.thientn.zombierun.wear.ui.WatchActions
import com.thientn.zombierun.wear.ui.WatchApp
import com.thientn.zombierun.wear.ui.ZrTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private const val PAIRED_WAIT_MS = 3 * 60_000L

class MainActivity : ComponentActivity() {

    /** Mỗi lần mở app chỉ hỏi quyền companion một lần (từ chối thì vẫn chạy được, chỉ không có nhịp tim). */
    private var askedPermissions = false

    /** Việc chờ kết quả hỏi quyền: bắt đầu phiên solo (true = khôi phục phiên dở dang). null = luồng companion. */
    private var pendingSolo: Boolean? = null

    /** Bản debug: zr_demo=solo → bắt đầu phiên Mock GPS khi Activity đã RESUMED. */
    private var pendingDemoSolo = false

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            val solo = pendingSolo
            pendingSolo = null
            if (solo != null) startSolo(resume = solo, mock = false, ask = false) else onVisibleState(WatchRepository.state.value)
        }

    /** RunRepository + cài đặt đồng hồ đã nạp (màn hình chờ cần chúng). Compose state: UI đổi khi xong. */
    private val ready = mutableStateOf(false)
    private val hasSpeaker = mutableStateOf(false)
    private var pushHistoryOnReady = false
    private var promptTimeoutJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Gửi bù lên điện thoại các phiên solo chưa gửi được (lịch sử cũ, Play Services lỗi lúc phiên kết thúc).
        pushHistoryOnReady = savedInstanceState == null
        // Bảng màu (một khoá SharedPreferences) nạp trước khung hình đầu để không nháy màu.
        ThemeStore.load(applicationContext)
        setContent {
            ZrTheme {
                WatchApp(
                    actions = WatchActions(
                        onCommand = ::sendCommand,
                        onDismissResult = ::dismissResult,
                        onStart = ::onStartPressed,
                        onResumeSaved = { startSolo(resume = true, mock = false, ask = true) },
                        onCycleMode = { WearSettings.setMode(this, WearSettings.mode.value.next()) },
                        onPrompt = ::onPrompt,
                    ),
                    hasSpeaker = hasSpeaker.value,
                    ready = ready.value,
                )
            }
        }
        if (RunRepository.view.value != null || intent?.hasExtra(DemoStates.EXTRA) == true) {
            // Tiến trình đã có RunRepository (SoloRunService đang chạy) hoặc bản debug cần ngay: nạp luôn.
            ensureReady()
        } else {
            // Nạp ngay sau khung hình đầu: callback khung hình chạy trước lượt vẽ đầu tiên, post() chạy sau nó.
            Choreographer.getInstance().postFrameCallback { window.decorView.post { ensureReady() } }
        }
        handleDemo(intent)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                WatchRepository.state.collect { onVisibleState(it) }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Đang hiện phiên của điện thoại: mỗi giây kiểm tra STATE cuối có quá cũ không (mất Bluetooth), kể cả khi
                // WatchRunService không chạy (thiếu quyền nhịp tim) → bỏ trạng thái cũ thay vì hiện radar như đang sống.
                WatchRepository.state.collectLatest { s ->
                    if (s == null || !isActivePhase(s.ph)) return@collectLatest
                    while (true) {
                        delay(1_000L)
                        WatchRepository.dropStalePhoneState()
                    }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Chỉ nghe capability điện thoại khi đang ở màn hình chờ (không có phiên nào): không tốn gì lúc chạy.
                try {
                    combine(WatchRepository.state, WatchRepository.solo) { phone, solo ->
                        !isActivePhase(phone?.ph) && !isActivePhase(solo?.ph)
                    }.distinctUntilChanged().collect { idle ->
                        if (idle) PhoneProximity.start(this@MainActivity) else PhoneProximity.stop()
                    }
                } finally {
                    PhoneProximity.stop()
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(WearSettings.mode, PhoneProximity.reach) { m, r -> m to r }.collect { (m, r) ->
                    val p = WatchRepository.prompt.value
                    val next = nextSuggestPrompt(p, m, r, WearSettings.suggestDismissed, idleNow())
                    if (next != p) WatchRepository.setPrompt(next)
                }
            }
        }
    }

    /**
     * Nạp RunRepository (prefs, lịch sử, phiên dở dang: đọc đĩa + giải mã JSON trên main thread), cài đặt đồng hồ, loa.
     * Gọi lại không sao. Mọi đường dùng RunRepository từ Activity gọi hàm này trước.
     */
    private fun ensureReady() {
        if (ready.value || isDestroyed) return
        RunRepository.init(this, RuntimeProfile.WATCH)
        RunRepository.feedback.sounds = false
        WearSettings.load(this)
        hasSpeaker.value = AudioOut.available(this)
        ready.value = true
        if (pushHistoryOnReady) {
            pushHistoryOnReady = false
            val runs = RunRepository.runs.value
            if (runs.isNotEmpty()) {
                // Đọc prefs id đã gửi + mã hoá JSON ngoài main thread; listener Task vẫn về main thread.
                val app = applicationContext
                lifecycleScope.launch(Dispatchers.IO) { RunSync.push(app, null, runs) }
            }
        }
    }

    private fun idleNow(): Boolean =
        !isActivePhase(WatchRepository.state.value?.ph) && WatchRepository.solo.value == null

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleDemo(intent)
    }

    private fun handleDemo(intent: android.content.Intent?) {
        if (intent?.hasExtra(DemoStates.EXTRA) != true) return
        ensureReady()
        when (DemoStates.apply(this, intent)) {
            DemoStates.Action.START_SOLO_MOCK -> pendingDemoSolo = true
            DemoStates.Action.PRESS_START -> onStartPressed()
            DemoStates.Action.NONE -> Unit
        }
    }

    override fun onStart() {
        super.onStart()
        WatchRepository.uiVisible = true
        WatchRepository.dropStalePhoneState()
    }

    override fun onResume() {
        super.onResume()
        if (pendingDemoSolo) {
            pendingDemoSolo = false
            startSolo(resume = false, mock = true, ask = false)
        }
    }

    override fun onStop() {
        WatchRepository.uiVisible = false
        super.onStop()
    }

    // ------------------------------------------------------------------ companion (phiên trên điện thoại)

    private fun onVisibleState(s: WatchState?) {
        if (s == null || !isActivePhase(s.ph)) return
        if (WatchRepository.soloLive()) return
        if (!askedPermissions) {
            val missing = missing(companionPermissions())
            if (missing.isNotEmpty()) {
                askedPermissions = true
                permissionLauncher.launch(missing.toTypedArray())
                return
            }
        }
        RunController.onState(this, s)
    }

    private fun companionPermissions(): List<String> = buildList {
        add(RunController.heartRatePermission)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun missing(perms: List<String>): List<String> =
        perms.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }

    // ------------------------------------------------------------------ phiên độc lập trên đồng hồ

    /**
     * Người dùng bấm Bắt đầu / Tiếp tục: lần đầu hỏi quyền vị trí (bắt buộc) + thông báo + nhịp tim (tuỳ chọn), rồi
     * bật SoloRunService. Activity đang hiển thị nên được phép bật dịch vụ nền trước loại location.
     */
    private fun startSolo(resume: Boolean, mock: Boolean, ask: Boolean) {
        ensureReady()
        val phone = WatchRepository.state.value
        if (phone != null && isActivePhase(phone.ph)) return // điện thoại đang có phiên: đồng hồ là màn hình phụ
        if (ask) {
            val wanted = buildList {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
                add(RunController.heartRatePermission)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
            }
            val miss = missing(wanted)
            if (miss.isNotEmpty() && !SoloRunService.hasLocationPermission(this)) {
                // Thiếu vị trí: phải hỏi. Thiếu quyền khác mà đã có vị trí: hỏi một lần mỗi lần mở app.
                pendingSolo = resume
                permissionLauncher.launch(miss.toTypedArray())
                return
            }
            if (miss.isNotEmpty() && !askedPermissions) {
                askedPermissions = true
                pendingSolo = resume
                permissionLauncher.launch(miss.toTypedArray())
                return
            }
        }
        if (!SoloRunService.hasLocationPermission(this)) {
            Toast.makeText(this, WearText.forLang(RunRepository.prefs.value.lang).needLocation, Toast.LENGTH_LONG).show()
            return
        }
        RunNotifier.cancelResult(this)
        clearPrompt()
        if (resume) SoloRunService.resumeSaved(this) else SoloRunService.start(this, mock)
    }

    // ------------------------------------------------------------------ chế độ Ghép (điện thoại chạy game)

    /** Nút Bắt đầu: theo cài đặt "Chế độ" và điện thoại có ở gần không (core plan_watch_start). */
    private fun onStartPressed() {
        ensureReady()
        when (plan_watch_start(WearSettings.mode.value, PhoneProximity.reach.value)) {
            WatchStartPlan.SOLO -> startSolo(resume = false, mock = false, ask = true)
            WatchStartPlan.PAIRED -> startPaired()
            WatchStartPlan.ASK_SOLO -> WatchRepository.setPrompt(StartPrompt.NO_PHONE)
        }
    }

    /**
     * Ghép: không bật GPS / dịch vụ nào trên đồng hồ. Mở ZoobieRun trên điện thoại (RemoteActivityHelper) và chờ người
     * dùng bấm Bắt đầu ở đó (Android không cho đồng hồ bật dịch vụ vị trí của điện thoại từ nền). STATE đầu tiên của
     * phiên điện thoại xoá thẻ chờ (WatchRepository.onState) và màn hình radar companion hiện ra.
     */
    private fun startPaired() {
        WatchRepository.setPrompt(StartPrompt.WAIT_PHONE_OPENING)
        PhoneLink.openOnPhone(this) { ok ->
            if (WatchRepository.prompt.value == StartPrompt.WAIT_PHONE_OPENING) {
                WatchRepository.setPrompt(if (ok) StartPrompt.WAIT_PHONE_OPENED else StartPrompt.WAIT_PHONE_MANUAL)
            }
        }
        promptTimeoutJob?.cancel()
        promptTimeoutJob = lifecycleScope.launch {
            // Không chờ mãi: quá lâu mà điện thoại chưa bắt đầu thì về màn hình chờ.
            delay(PAIRED_WAIT_MS)
            if (WatchRepository.prompt.value.isWaitPhone()) WatchRepository.setPrompt(null)
        }
    }

    private fun StartPrompt?.isWaitPhone(): Boolean = this == StartPrompt.WAIT_PHONE_OPENING ||
        this == StartPrompt.WAIT_PHONE_OPENED || this == StartPrompt.WAIT_PHONE_MANUAL

    /** Nút trên thẻ: primary = hành động chính (Chạy độc lập / Dùng Ghép), không thì Huỷ / Để sau. */
    private fun onPrompt(p: StartPrompt, primary: Boolean) {
        clearPrompt()
        when (p) {
            StartPrompt.NO_PHONE -> if (primary) startSolo(resume = false, mock = false, ask = true)
            StartPrompt.SUGGEST_PAIRED -> {
                WearSettings.suggestDismissed = true
                if (primary) WearSettings.setMode(this, com.thientn.zombierun.core.WatchRunMode.PAIRED)
            }
            else -> Unit
        }
    }

    private fun clearPrompt() {
        promptTimeoutJob?.cancel()
        promptTimeoutJob = null
        WatchRepository.setPrompt(null)
    }

    private fun dismissResult() {
        // Phiên solo đã chốt: core về IDLE (dịch vụ đang chờ đọc xong câu cuối thì bỏ qua view mới, không sao).
        if (WatchRepository.solo.value != null && RunRepository.phase() == SessionPhase.ENDED) RunRepository.resetToIdle()
        WatchRepository.clearFinished()
        RunNotifier.cancelResult(this)
    }

    /**
     * Solo: thẳng vào RunRepository. Vật phẩm (USE_*): thành công → cú chạm mạnh xác nhận; thất bại → rung "warning" +
     * lý do ngắn ở đáy màn hình. Companion: gửi lên điện thoại; vật phẩm gửi được → chạm xác nhận (điện thoại trả
     * WatchEvent "warning" nếu core từ chối).
     */
    private fun sendCommand(cmd: WatchCommand) {
        val item = cmd.item
        when (commandRoute(cmd, WatchRepository.soloLive())) {
            CommandRoute.SOLO_ITEM -> {
                val r = RunRepository.useItem(item ?: return)
                val msg = item_result_text(r, RunRepository.prefs.value.lang)
                if (msg == null) {
                    Haptics.tick(this, strong = true)
                } else {
                    Haptics.vibrate(this, "warning")
                    WatchRepository.onEvent(WatchEvent("warning", msg))
                }
                return
            }
            CommandRoute.SOLO_PAUSE -> {
                RunRepository.pause()
                return
            }
            CommandRoute.SOLO_RESUME -> {
                RunRepository.resume()
                return
            }
            CommandRoute.SOLO_END -> {
                RunRepository.finish() // đang ARMING: chỉ huỷ
                return
            }
            CommandRoute.PHONE -> Unit
        }
        lifecycleScope.launch {
            val ok = PhoneLink.sendCommand(applicationContext, cmd)
            if (ok && item != null) Haptics.tick(this@MainActivity, strong = true)
            if (!ok) {
                val t = WearText.forId(WatchRepository.state.value?.lang)
                Toast.makeText(this@MainActivity, t.needPhone, Toast.LENGTH_SHORT).show()
            }
        }
    }
}
