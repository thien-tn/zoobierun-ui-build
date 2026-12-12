package com.thientn.zombierun

import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import com.thientn.zombierun.run.RunRepository
import com.thientn.zombierun.wear.WearRunImportService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.thientn.zombierun.ui.ZoobieApp
import com.thientn.zombierun.theme.ThemeStore
import com.thientn.zombierun.ui.ZoobieTheme

/**
 * Activity duy nhất, chỉ vẽ UI. GPS và mô phỏng nằm trong RunService; tắt màn hình thì Activity dừng,
 * MapView ngừng vẽ, dịch vụ vẫn chạy.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Store/prefs (ngôn ngữ), RoadNetwork, AudioCoach... của core; gọi lại nhiều lần không sao.
        RunRepository.init(applicationContext)
        // Đồng bộ cloud (tùy chọn): chỉ gọi mạng khi người dùng đã đăng nhập.
        com.thientn.zombierun.sync.SyncManager.init(applicationContext)
        // Bảng màu người dùng chọn (một khoá SharedPreferences), cần trước khung hình đầu để không nháy màu.
        ThemeStore.load(applicationContext)
        // MapLibre (thư viện native lớn) không khởi tạo ở đây: ui/App.kt gọi MapLibre.getInstance khi vào màn hình chờ
        // GPS / màn hình chạy, ngay trước khi tạo MapView, nên mở app tới Home không phải trả giá đó.
        // App luôn nền tối (#080b0e): ép biểu tượng thanh hệ thống màu sáng. Mặc định (SystemBarStyle.auto) theo chế độ
        // sáng/tối của máy nên ở chế độ sáng giờ/pin bị vẽ màu tối trên nền tối, gần như không đọc được.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            ZoobieTheme { ZoobieApp() }
        }
        // Sau khung hình đầu, ngoài main thread: nhập các phiên chạy đồng hồ còn đọng trong Data Layer (bị bỏ lỡ, hoặc
        // trước đây bản app này chưa đọc được định dạng). Máy không có Wear OS: thoát ngay.
        if (savedInstanceState == null) {
            window.decorView.post {
                lifecycleScope.launch(Dispatchers.IO) { WearRunImportService.rescan(applicationContext) }
            }
        }
    }
}
