// Bảng chuỗi nhỏ riêng của app đồng hồ (vi / ja / en), chép từ WearText.kt của Wear OS + vài chuỗi của Apple Watch
// (Cài đặt, Apple Health). Ngôn ngữ = WatchState.lang khi có phiên, không thì prefs.lang của đồng hồ.
// Định dạng quãng đường / thời gian đi qua Formatters (ios/Shared) để giống app iPhone.
import Foundation

struct WatchText {
    let start, resumeSaved, arming, pausedLabel, pause, resume, end, confirmEnd, cancel: String
    let survived, caught, ended, distance, time, pace, zombie, ok, needPhone, rejected: String
    let history, historyEmpty, go, mock, gpsAccuracy: String
    let modeTitle, modeAuto, modeSolo, modePaired, modeAutoDesc, modeSoloDesc, modePairedDesc: String
    let pairedSaving, noPhoneShort, waitPhoneTitle, waitPhoneBody, noPhoneTitle, noPhoneBody, runSolo: String
    let suggestBody, usePaired, later: String
    let items, cooldown, frozen, mockExp: String
    let settings, language, voice, saveHealth, theme, healthDenied, lastRuns: String
    let threatWarning, threatApproach, threatDanger: String
    let noRoads: String
    let roadLoading, roadFailed, retry: String

    static let vi = WatchText(
        start: "Bắt đầu", resumeSaved: "Tiếp tục phiên", arming: "Đang chờ GPS…", pausedLabel: "Tạm dừng",
        pause: "Tạm dừng", resume: "Tiếp tục", end: "Kết thúc", confirmEnd: "Kết thúc phiên chạy?", cancel: "Huỷ",
        survived: "Sống sót!", caught: "Bị bắt!", ended: "Đã kết thúc", distance: "Quãng đường", time: "Thời gian",
        pace: "Pace", zombie: "Zombie", ok: "OK", needPhone: "Không kết nối được điện thoại",
        rejected: "Điện thoại từ chối lệnh",
        history: "Lịch sử", historyEmpty: "Chưa có phiên chạy", go: "Chạy!", mock: "GPS giả", gpsAccuracy: "GPS ±%d m",
        modeTitle: "Chế độ", modeAuto: "Tự động", modeSolo: "Độc lập", modePaired: "Ghép ĐT",
        modeAutoDesc: "Ghép khi điện thoại ở gần, không thì độc lập",
        modeSoloDesc: "Luôn dùng GPS đồng hồ",
        modePairedDesc: "Điện thoại chạy game, đồng hồ hiện radar · tiết kiệm pin nhất",
        pairedSaving: "Ghép điện thoại · tiết kiệm pin", noPhoneShort: "Không thấy điện thoại",
        waitPhoneTitle: "Bấm Bắt đầu trên điện thoại",
        waitPhoneBody: "Mở Run or Rot trên iPhone và bấm Bắt đầu. Radar sẽ hiện ở đây.",
        noPhoneTitle: "Không thấy điện thoại",
        noPhoneBody: "Chế độ Ghép cần điện thoại ở gần. Chạy độc lập lần này (dùng GPS đồng hồ)?",
        runSolo: "Chạy độc lập",
        suggestBody: "Điện thoại ở gần: dùng chế độ Ghép để tiết kiệm pin đồng hồ", usePaired: "Dùng Ghép",
        later: "Để sau",
        items: "Vật phẩm", cooldown: "Hồi chiêu %d s", frozen: "Đóng băng %d s", mockExp: "giả lập",
        settings: "Cài đặt", language: "Ngôn ngữ", voice: "Giọng đọc", saveHealth: "Lưu vào Apple Health",
        theme: "Bảng màu", healthDenied: "Cần quyền Sức khoẻ để chạy độc lập. Bật trong Cài đặt › Sức khoẻ › Ứng dụng › Run or Rot.",
        lastRuns: "Gần đây",
        threatWarning: "Zombie phía trước", threatApproach: "Zombie đang lại gần", threatDanger: "Nguy hiểm!",
        noRoads: "Không có dữ liệu đường",
        roadLoading: "Đang tải dữ liệu đường…", roadFailed: "Không tải được dữ liệu đường", retry: "Thử lại"
    )

    static let ja = WatchText(
        start: "スタート", resumeSaved: "ランを再開", arming: "GPS待機中…", pausedLabel: "一時停止中",
        pause: "一時停止", resume: "再開", end: "終了", confirmEnd: "ランを終了しますか？", cancel: "キャンセル",
        survived: "生き延びた！", caught: "捕まった！", ended: "終了しました", distance: "距離", time: "時間",
        pace: "ペース", zombie: "ゾンビ", ok: "OK", needPhone: "スマホに接続できません",
        rejected: "スマホが操作を拒否しました",
        history: "履歴", historyEmpty: "ランの記録はありません", go: "走れ！", mock: "疑似GPS", gpsAccuracy: "GPS ±%d m",
        modeTitle: "モード", modeAuto: "自動", modeSolo: "単独", modePaired: "スマホ連携",
        modeAutoDesc: "スマホが近くにあれば連携、なければ単独",
        modeSoloDesc: "常に時計のGPSを使用",
        modePairedDesc: "スマホでゲーム、時計はレーダー表示・最も省電力",
        pairedSaving: "スマホ連携・省電力", noPhoneShort: "スマホが見つかりません",
        waitPhoneTitle: "スマホでスタートを押してください",
        waitPhoneBody: "iPhoneでRun or Rotを開き、スタートを押してください。レーダーはここに表示されます。",
        noPhoneTitle: "スマホが見つかりません",
        noPhoneBody: "連携モードには近くのスマホが必要です。今回は時計だけで走りますか？（時計のGPSを使用）",
        runSolo: "時計だけで走る",
        suggestBody: "スマホが近くにあります：連携モードで時計の電池を節約できます", usePaired: "連携にする",
        later: "あとで",
        items: "アイテム", cooldown: "クールダウン %d 秒", frozen: "凍結中 %d 秒", mockExp: "疑似",
        settings: "設定", language: "言語", voice: "音声", saveHealth: "Apple ヘルスケアに保存",
        theme: "テーマ", healthDenied: "単独ランにはヘルスケアの許可が必要です。設定 › ヘルスケア › App › Run or Rot でオンにしてください。",
        lastRuns: "最近のラン",
        threatWarning: "前方にゾンビ", threatApproach: "ゾンビが接近中", threatDanger: "危険！",
        noRoads: "道路データなし",
        roadLoading: "道路データ読み込み中…", roadFailed: "道路データを読み込めません", retry: "再試行"
    )

    static let en = WatchText(
        start: "Start", resumeSaved: "Continue run", arming: "Waiting for GPS…", pausedLabel: "Paused",
        pause: "Pause", resume: "Resume", end: "End", confirmEnd: "End this run?", cancel: "Cancel",
        survived: "Survived!", caught: "Caught!", ended: "Run ended", distance: "Distance", time: "Time",
        pace: "Pace", zombie: "Zombie", ok: "OK", needPhone: "Can't reach your phone",
        rejected: "Phone rejected the command",
        history: "History", historyEmpty: "No runs yet", go: "Run!", mock: "Mock GPS", gpsAccuracy: "GPS ±%d m",
        modeTitle: "Mode", modeAuto: "Auto", modeSolo: "Solo", modePaired: "Paired",
        modeAutoDesc: "Paired when your phone is near, otherwise solo",
        modeSoloDesc: "Always use the watch GPS",
        modePairedDesc: "Phone runs the game, watch shows the radar · best battery",
        pairedSaving: "Paired with phone · saves battery", noPhoneShort: "Phone not found",
        waitPhoneTitle: "Press Start on your phone",
        waitPhoneBody: "Open Run or Rot on your iPhone and press Start. The radar will show here.",
        noPhoneTitle: "Phone not found",
        noPhoneBody: "Paired mode needs your phone nearby. Run solo this time (watch GPS)?",
        runSolo: "Run solo",
        suggestBody: "Phone nearby: use Paired mode to save watch battery", usePaired: "Use Paired",
        later: "Later",
        items: "Items", cooldown: "Cooldown %d s", frozen: "Frozen %d s", mockExp: "mock",
        settings: "Settings", language: "Language", voice: "Voice", saveHealth: "Save to Apple Health",
        theme: "Theme", healthDenied: "Solo runs need Health access. Turn it on in Settings › Health › Apps › Run or Rot.",
        lastRuns: "Recent",
        threatWarning: "Zombie ahead", threatApproach: "Zombie approaching", threatDanger: "Danger!",
        noRoads: "No street data",
        roadLoading: "Loading street data…", roadFailed: "Couldn't load street data", retry: "Retry"
    )

    /** Theo id ngôn ngữ (vi/ja/en); null / lạ → theo ngôn ngữ của đồng hồ. */
    static func of(_ langId: String?) -> WatchText {
        switch langId ?? deviceLang() {
        case "vi": return vi
        case "ja": return ja
        default: return en
        }
    }

    static func deviceLang() -> String {
        let code = Locale.preferredLanguages.first.map { String($0.prefix(2)) } ?? "en"
        return code == "vi" || code == "ja" ? code : "en"
    }

    func format(_ pattern: String, _ n: Int) -> String { String(format: pattern, n) }

    /** Tên chế độ (nhãn ngắn). */
    func modeName(_ id: String) -> String {
        switch id {
        case "solo": return modeSolo
        case "paired": return modePaired
        default: return modeAuto
        }
    }

    func modeDescription(_ id: String) -> String {
        switch id {
        case "solo": return modeSoloDesc
        case "paired": return modePairedDesc
        default: return modeAutoDesc
        }
    }

    /** Câu ngắn khi mức nguy hiểm tăng (phiên solo; phiên ghép nhận câu đã dịch từ điện thoại). */
    func threatMessage(_ th: String) -> String? {
        switch th {
        case "warning": return threatWarning
        case "approach": return threatApproach
        case "danger": return threatDanger
        default: return nil
        }
    }
}

/** Định dạng số liệu: quãng đường / thời gian đi qua Formatters (ios/Shared) để đồng hồ và iPhone hiện giống nhau. */
enum Fmt {
    static func distance(_ m: Int) -> String { Formatters.distance(Double(m)) }

    /** Pace từ WatchState.pace (giây/km): "5:42 /km" như Formatters.pace; nil / quá chậm → "--". */
    static func pace(_ secPerKm: Int?) -> String {
        guard let s = secPerKm, s > 0, s <= 3600 else { return "--" }
        return String(format: "%d:%02d /km", s / 60, s % 60)
    }

    /** "mm:ss" hoặc "h:mm:ss". */
    static func clock(_ s: Int) -> String { Formatters.duration(Double(max(0, s))) }

    static func runDate(_ ms: Int64) -> String {
        let f = DateFormatter()
        f.dateFormat = "dd/MM HH:mm"
        return f.string(from: Date(timeIntervalSince1970: Double(ms) / 1000))
    }
}
