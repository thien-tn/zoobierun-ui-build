// Bảng chuỗi nhỏ riêng của app đồng hồ (vi / ja / en). Ngôn ngữ = WatchState.lang (phiên trên điện thoại: ngôn ngữ của
// app điện thoại; phiên solo: RunRepository.prefs.lang của đồng hồ), màn hình chờ theo prefs.lang của đồng hồ.
package com.thientn.zombierun.wear

import com.thientn.zombierun.core.Lang
import java.util.Locale
import kotlin.math.roundToInt

class WearText private constructor(
    val arming: String,
    val pausedLabel: String,
    val runningLabel: String,
    val pause: String,
    val resume: String,
    val end: String,
    val confirmEnd: String,
    val cancel: String,
    val survived: String,
    val caught: String,
    val ended: String,
    val left: String,
    val distance: String,
    val time: String,
    val pace: String,
    val zombie: String,
    val ok: String,
    val channelName: String,
    val needPhone: String,
    val start: String,
    val resumeSaved: String,
    val easy: String,
    val normal: String,
    val hard: String,
    val voice: String,
    val history: String,
    val historyEmpty: String,
    val gpsAccuracy: String,
    val go: String,
    val needLocation: String,
    val mock: String,
    val interruptedTitle: String,
    val interruptedBody: String,
    val modeAuto: String,
    val modeSolo: String,
    val modePaired: String,
    val pairedSaving: String,
    val noPhoneShort: String,
    val waitPhoneTitle: String,
    val waitPhoneOpening: String,
    val waitPhoneOpened: String,
    val waitPhoneManual: String,
    val noPhoneTitle: String,
    val noPhoneBody: String,
    val runSolo: String,
    val suggestBody: String,
    val usePaired: String,
    val later: String,
    val items: String,
    val itemFreeze: String,
    val itemDecoy: String,
    val itemSmite: String,
    val itemBomb: String,
    val cooldown: String,
    val frozen: String,
    val mockExp: String,
    val noRoads: String,
) {
    companion object {
        private val VI = WearText(
            arming = "Đang chờ GPS…",
            pausedLabel = "Tạm dừng",
            runningLabel = "Đang chạy",
            pause = "Tạm dừng",
            resume = "Tiếp tục",
            end = "Kết thúc",
            confirmEnd = "Kết thúc phiên chạy?",
            cancel = "Huỷ",
            survived = "Sống sót!",
            caught = "Bị bắt!",
            ended = "Đã kết thúc",
            left = "còn lại",
            distance = "Quãng đường",
            time = "Thời gian",
            pace = "Pace",
            zombie = "Zombie",
            ok = "OK",
            channelName = "Phiên chạy",
            needPhone = "Không kết nối được điện thoại",
            start = "Bắt đầu",
            resumeSaved = "Tiếp tục phiên",
            easy = "Dễ",
            normal = "Vừa",
            hard = "Khó",
            voice = "Giọng đọc",
            history = "Lịch sử",
            historyEmpty = "Chưa có phiên chạy",
            gpsAccuracy = "GPS ±%d m",
            go = "Chạy!",
            needLocation = "Cần quyền vị trí để chạy",
            mock = "GPS giả",
            interruptedTitle = "Phiên chạy bị gián đoạn",
            interruptedBody = "Đã lưu. Chạm để mở và chọn Tiếp tục.",
            modeAuto = "Tự động",
            modeSolo = "Độc lập",
            modePaired = "Ghép ĐT",
            pairedSaving = "Ghép điện thoại · tiết kiệm pin",
            noPhoneShort = "Không thấy điện thoại",
            waitPhoneTitle = "Bấm Bắt đầu trên điện thoại",
            waitPhoneOpening = "Đang mở Run or Rot trên điện thoại…",
            waitPhoneOpened = "Đã mở Run or Rot trên điện thoại. Radar sẽ hiện ở đây.",
            waitPhoneManual = "Mở Run or Rot trên điện thoại. Radar sẽ hiện ở đây.",
            noPhoneTitle = "Không thấy điện thoại",
            noPhoneBody = "Chế độ Ghép cần điện thoại ở gần. Chạy độc lập lần này (dùng GPS đồng hồ)?",
            runSolo = "Chạy độc lập",
            suggestBody = "Điện thoại ở gần: dùng chế độ Ghép để tiết kiệm pin đồng hồ",
            usePaired = "Dùng Ghép",
            later = "Để sau",
            items = "Vật phẩm",
            itemFreeze = "Đóng băng",
            itemDecoy = "Mồi nhử",
            itemSmite = "Tiêu diệt",
            itemBomb = "Bom",
            cooldown = "Hồi chiêu %d s",
            frozen = "Đóng băng %d s",
            mockExp = "giả lập",
            noRoads = "Không có dữ liệu đường",
        )
        private val JA = WearText(
            arming = "GPS待機中…",
            pausedLabel = "一時停止中",
            runningLabel = "ラン中",
            pause = "一時停止",
            resume = "再開",
            end = "終了",
            confirmEnd = "ランを終了しますか？",
            cancel = "キャンセル",
            survived = "生き延びた！",
            caught = "捕まった！",
            ended = "終了しました",
            left = "残り",
            distance = "距離",
            time = "時間",
            pace = "ペース",
            zombie = "ゾンビ",
            ok = "OK",
            channelName = "ラン",
            needPhone = "スマホに接続できません",
            start = "スタート",
            resumeSaved = "ランを再開",
            easy = "かんたん",
            normal = "ふつう",
            hard = "むずかしい",
            voice = "音声",
            history = "履歴",
            historyEmpty = "ランの記録はありません",
            gpsAccuracy = "GPS ±%d m",
            go = "走れ！",
            needLocation = "ランには位置情報の許可が必要です",
            mock = "疑似GPS",
            interruptedTitle = "ランが中断されました",
            interruptedBody = "保存済み。タップして「再開」を選んでください。",
            modeAuto = "自動",
            modeSolo = "単独",
            modePaired = "スマホ連携",
            pairedSaving = "スマホ連携・省電力",
            noPhoneShort = "スマホが見つかりません",
            waitPhoneTitle = "スマホでスタートを押してください",
            waitPhoneOpening = "スマホでRun or Rotを開いています…",
            waitPhoneOpened = "スマホでRun or Rotを開きました。レーダーはここに表示されます。",
            waitPhoneManual = "スマホでRun or Rotを開いてください。レーダーはここに表示されます。",
            noPhoneTitle = "スマホが見つかりません",
            noPhoneBody = "連携モードには近くのスマホが必要です。今回は時計だけで走りますか？（時計のGPSを使用）",
            runSolo = "時計だけで走る",
            suggestBody = "スマホが近くにあります：連携モードで時計の電池を節約できます",
            usePaired = "連携にする",
            later = "あとで",
            items = "アイテム",
            itemFreeze = "凍結",
            itemDecoy = "おとり",
            itemSmite = "撃破",
            itemBomb = "爆弾",
            cooldown = "クールダウン %d 秒",
            frozen = "凍結中 %d 秒",
            mockExp = "疑似",
            noRoads = "道路データなし",
        )
        private val EN = WearText(
            arming = "Waiting for GPS…",
            pausedLabel = "Paused",
            runningLabel = "Running",
            pause = "Pause",
            resume = "Resume",
            end = "End",
            confirmEnd = "End this run?",
            cancel = "Cancel",
            survived = "Survived!",
            caught = "Caught!",
            ended = "Run ended",
            left = "left",
            distance = "Distance",
            time = "Time",
            pace = "Pace",
            zombie = "Zombie",
            ok = "OK",
            channelName = "Run session",
            needPhone = "Can't reach your phone",
            start = "Start",
            resumeSaved = "Continue run",
            easy = "Easy",
            normal = "Normal",
            hard = "Hard",
            voice = "Voice",
            history = "History",
            historyEmpty = "No runs yet",
            gpsAccuracy = "GPS ±%d m",
            go = "Run!",
            needLocation = "Location permission is needed to run",
            mock = "Mock GPS",
            interruptedTitle = "Run interrupted",
            interruptedBody = "Saved. Tap to open and choose Continue.",
            modeAuto = "Auto",
            modeSolo = "Solo",
            modePaired = "Paired",
            pairedSaving = "Paired with phone · saves battery",
            noPhoneShort = "Phone not found",
            waitPhoneTitle = "Press Start on your phone",
            waitPhoneOpening = "Opening Run or Rot on your phone…",
            waitPhoneOpened = "Run or Rot is open on your phone. The radar will show here.",
            waitPhoneManual = "Open Run or Rot on your phone. The radar will show here.",
            noPhoneTitle = "Phone not found",
            noPhoneBody = "Paired mode needs your phone nearby. Run solo this time (watch GPS)?",
            runSolo = "Run solo",
            suggestBody = "Phone nearby: use Paired mode to save watch battery",
            usePaired = "Use Paired",
            later = "Later",
            items = "Items",
            itemFreeze = "Freeze",
            itemDecoy = "Decoy",
            itemSmite = "Smite",
            itemBomb = "Bomb",
            cooldown = "Cooldown %d s",
            frozen = "Frozen %d s",
            mockExp = "mock",
            noRoads = "No street data",
        )

        /** Ngôn ngữ của locale đồng hồ (vi / ja, còn lại en). */
        fun deviceLang(): Lang = when (Locale.getDefault().language) {
            "vi" -> Lang.VI
            "ja" -> Lang.JA
            else -> Lang.EN
        }

        fun forLang(lang: Lang): WearText = when (lang) {
            Lang.VI -> VI
            Lang.JA -> JA
            Lang.EN -> EN
        }

        /** Theo WatchState.lang (id), không hợp lệ / null thì theo locale đồng hồ. */
        fun forId(langId: String?): WearText = forLang(Lang.from_id(langId) ?: deviceLang())
    }
}

/** m:ss (hoặc h:mm:ss). */
fun formatClock(totalS: Int): String {
    val s = totalS.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec) else String.format(Locale.US, "%d:%02d", m, sec)
}

/** 850 m / 1.23 km. */
fun formatDistance(m: Int): String =
    if (m < 1000) "$m m" else String.format(Locale.US, "%.2f km", m / 1000.0)

/** Pace giây/km → 5'30". null → –'––". */
fun formatPace(secPerKm: Int?): String {
    if (secPerKm == null || secPerKm <= 0 || secPerKm >= 60 * 60) return "–'––\""
    val m = secPerKm / 60
    val s = (secPerKm % 60.0).roundToInt().coerceAtMost(59)
    return String.format(Locale.US, "%d'%02d\"", m, s)
}
