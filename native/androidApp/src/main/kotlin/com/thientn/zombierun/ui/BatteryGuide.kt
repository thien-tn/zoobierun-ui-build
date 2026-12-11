package com.thientn.zombierun.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.platform.BatteryOptimization
import com.thientn.zombierun.platform.OemFamily

/**
 * Hướng dẫn tắt tối ưu pin theo hãng, để hệ thống/OEM không giết phiên chạy khi tắt màn hình. Hiện trạng thái
 * "không bị tối ưu" (kiểm tra lại mỗi khi quay về app), 2-3 bước ngắn theo hãng và nút mở đúng trang cài đặt
 * (BatteryOptimization.openSettings, có đường lùi an toàn). Chuỗi vi/ja/en ngay trong file (theo thứ tự VI, JA, EN).
 *
 * Đặt trong Cài đặt (mục "Pin"), và có thể hiện một lần trước phiên đầu tiên khi [shouldSuggestBatteryGuide].
 */
@Composable
fun BatteryGuide(lang: Lang, modifier: Modifier = Modifier, onDismiss: (() -> Unit)? = null) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val family = remember { BatteryOptimization.oem() }
    var unrestricted by remember { mutableStateOf(BatteryOptimization.isIgnoringBatteryOptimizations(context)) }
    var openFailed by remember { mutableStateOf(false) }

    // Người dùng đổi cài đặt rồi quay lại: cập nhật trạng thái.
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) unrestricted = BatteryOptimization.isIgnoringBatteryOptimizations(context)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    Column(
        modifier
            .fillMaxWidth()
            .background(SurfaceBg, CardShape)
            .border(1.dp, Outline, CardShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(BatteryText.TITLE.t(lang), color = TextMain, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Text(BatteryText.WHY.t(lang), color = Muted, fontSize = 14.sp)
        Text(
            if (unrestricted) BatteryText.STATUS_OK.t(lang) else BatteryText.STATUS_RESTRICTED.t(lang),
            color = if (unrestricted) Accent else Warning,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
        )
        batterySteps(family).forEachIndexed { i, step ->
            Text("${i + 1}. ${step.t(lang)}", color = TextMain, fontSize = 14.sp)
        }
        if (openFailed) Text(BatteryText.OPEN_FAILED.t(lang), color = Warning, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { openFailed = !BatteryOptimization.openSettings(context, family) }) {
                Text(BatteryText.OPEN.t(lang))
            }
            if (onDismiss != null) {
                OutlinedButton(onClick = onDismiss) { Text(BatteryText.DONE.t(lang)) }
            }
        }
    }
}

/**
 * Nên gợi ý hướng dẫn pin (ví dụ một lần trước phiên đầu tiên)? Có khi app còn bị tối ưu pin, hoặc máy thuộc hãng
 * hay giết app nền (tự khởi động / quản lý nền riêng mà isIgnoringBatteryOptimizations không phản ánh).
 */
fun shouldSuggestBatteryGuide(context: android.content.Context): Boolean =
    !BatteryOptimization.isIgnoringBatteryOptimizations(context) || BatteryOptimization.oem() != OemFamily.OTHER

private fun batterySteps(f: OemFamily): List<BatteryText> = when (f) {
    OemFamily.XIAOMI -> listOf(BatteryText.XIAOMI_1, BatteryText.XIAOMI_2, BatteryText.XIAOMI_3)
    OemFamily.SAMSUNG -> listOf(BatteryText.SAMSUNG_1, BatteryText.SAMSUNG_2)
    OemFamily.OPPO -> listOf(BatteryText.OPPO_1, BatteryText.OPPO_2)
    OemFamily.VIVO -> listOf(BatteryText.VIVO_1, BatteryText.VIVO_2)
    OemFamily.HUAWEI -> listOf(BatteryText.HUAWEI_1, BatteryText.HUAWEI_2)
    OemFamily.OTHER -> listOf(BatteryText.OTHER_1)
}

private enum class BatteryText(val vi: String, val ja: String, val en: String) {
    TITLE("Giữ phiên chạy khi tắt màn hình", "画面オフでもランを継続", "Keep runs alive with the screen off"),
    WHY(
        "Một số máy tự tắt app chạy nền để tiết kiệm pin, làm zombie ngừng đuổi. Run or Rot đã tự tiết kiệm pin (GPS thích ứng, không wake lock).",
        "一部の端末は節電のためバックグラウンドのアプリを停止し、ゾンビの追跡が止まります。Run or Rot 自体も省電力設計です（適応 GPS、ウェイクロックなし）。",
        "Some phones kill background apps to save battery, which stops the zombie chase. Run or Rot already saves power itself (adaptive GPS, no wake locks).",
    ),
    STATUS_OK("✓ Pin: không bị hạn chế", "✓ バッテリー: 制限なし", "✓ Battery: unrestricted"),
    STATUS_RESTRICTED("Pin: đang bị tối ưu hoá", "バッテリー: 最適化されています", "Battery: optimized (restricted)"),
    OPEN("Mở cài đặt", "設定を開く", "Open settings"),
    DONE("Xong", "完了", "Done"),
    OPEN_FAILED(
        "Không mở được trang này. Hãy vào Cài đặt > Ứng dụng > Run or Rot > Pin.",
        "このページを開けませんでした。設定 > アプリ > Run or Rot > バッテリー から変更してください。",
        "Couldn't open that page. Go to Settings > Apps > Run or Rot > Battery.",
    ),
    XIAOMI_1("Tiết kiệm pin: chọn \"Không hạn chế\".", "バッテリーセーバー: 「制限なし」を選択。", "Battery saver: choose \"No restrictions\"."),
    XIAOMI_2("Bật \"Tự khởi động\" cho Run or Rot.", "Run or Rot の「自動起動」をオン。", "Turn on \"Autostart\" for Run or Rot."),
    XIAOMI_3(
        "Trong Gần đây, giữ thẻ Run or Rot và bấm biểu tượng khoá.",
        "最近のアプリで Run or Rot を長押しし、ロックアイコンをタップ。",
        "In Recents, long-press Run or Rot and tap the lock icon.",
    ),
    SAMSUNG_1("Pin: chọn \"Không hạn chế\".", "バッテリー: 「制限なし」を選択。", "Battery: choose \"Unrestricted\"."),
    SAMSUNG_2(
        "Cài đặt > Pin > Giới hạn sử dụng nền: bỏ Run or Rot khỏi \"Ứng dụng ngủ\".",
        "設定 > バッテリー > バックグラウンドの使用制限: Run or Rot を「スリープ中のアプリ」から外す。",
        "Settings > Battery > Background usage limits: remove Run or Rot from \"Sleeping apps\".",
    ),
    OPPO_1(
        "Bật \"Cho phép tự khởi động\" / \"Chạy nền\" cho Run or Rot.",
        "Run or Rot の「自動起動」「バックグラウンド実行」を許可。",
        "Allow \"Auto launch\" / \"Background activity\" for Run or Rot.",
    ),
    OPPO_2(
        "Thông tin app > Mức sử dụng pin: \"Cho phép hoạt động nền\".",
        "アプリ情報 > バッテリー使用量: 「バックグラウンド動作を許可」。",
        "App info > Battery usage: \"Allow background activity\".",
    ),
    VIVO_1("Bật \"Khởi động nền\" cho Run or Rot.", "Run or Rot の「バックグラウンド起動」をオン。", "Turn on \"Background startup\" for Run or Rot."),
    VIVO_2(
        "Pin > Mức tiêu thụ nền cao: cho phép Run or Rot.",
        "バッテリー > 高いバックグラウンド消費: Run or Rot を許可。",
        "Battery > High background power consumption: allow Run or Rot.",
    ),
    HUAWEI_1(
        "Khởi chạy ứng dụng: tắt \"Quản lý tự động\" cho Run or Rot.",
        "アプリ起動: Run or Rot の「自動管理」をオフ。",
        "App launch: turn off \"Manage automatically\" for Run or Rot.",
    ),
    HUAWEI_2(
        "Bật cả 3: Tự khởi chạy, Khởi chạy phụ, Chạy nền.",
        "自動起動・関連起動・バックグラウンド実行をすべてオン。",
        "Enable all three: Auto-launch, Secondary launch, Run in background.",
    ),
    OTHER_1(
        "Tìm Run or Rot trong danh sách và chọn \"Không tối ưu hoá\" / \"Không hạn chế\".",
        "一覧で Run or Rot を探し、「最適化しない」/「制限なし」を選択。",
        "Find Run or Rot in the list and choose \"Don't optimize\" / \"Unrestricted\".",
    ),
    ;

    fun t(lang: Lang): String = when (lang) {
        Lang.VI -> vi
        Lang.JA -> ja
        Lang.EN -> en
    }
}
