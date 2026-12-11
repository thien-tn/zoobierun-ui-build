// Vài chuỗi riêng của app iPhone (quyền iOS, Apple Watch) chưa có trong core I18n / AppText. Thứ tự vi, ja, en.
import Foundation

enum IOSStr {
    case permNote
    case permContinue
    case permDeniedTitle
    case watchCompanion
    case watchCompanionDesc
    case watchSoloWarning
    case debugTitle
    case shareImageTitle
    case mockDesc

    private var table: (String, String, String) {
        switch self {
        case .permNote:
            return (
                "iOS sẽ hỏi quyền vị trí \"Khi dùng ứng dụng\". Khi đang chạy, thanh trạng thái hiện biểu tượng vị trí; GPS tắt ngay khi bạn kết thúc. Bạn cũng có thể cho phép dữ liệu chuyển động để tiết kiệm pin khi đứng yên.",
                "iOS が「アプリの使用中」の位置情報を確認します。ラン中はステータスバーに位置情報アイコンが表示され、終了するとすぐに GPS はオフになります。モーションを許可すると停止中の電池消費を抑えられます。",
                "iOS will ask for location \"While Using the App\". During a run the status bar shows the location icon; GPS turns off as soon as you finish. Allowing Motion data also saves battery while you stand still."
            )
        case .permContinue:
            return ("Tiếp tục", "続ける", "Continue")
        case .permDeniedTitle:
            return ("Chưa có quyền vị trí", "位置情報が許可されていません", "Location not allowed")
        case .watchCompanion:
            return ("Apple Watch đi kèm", "Apple Watch 連携", "Apple Watch companion")
        case .watchCompanionDesc:
            return (
                "Mở app trên Apple Watch khi bắt đầu chạy: radar, rung cảnh báo, nhịp tim.",
                "ラン開始時に Apple Watch のアプリを起動：レーダー、振動、心拍数。",
                "Open the Apple Watch app when a run starts: radar, alert haptics, heart rate."
            )
        case .watchSoloWarning:
            return (
                "Apple Watch đang chạy một phiên độc lập. Kết thúc trên đồng hồ trước để tránh chạy hai phiên.",
                "Apple Watch で単独ランが進行中です。二重ランを避けるため、先にウォッチで終了してください。",
                "Your Apple Watch is running a solo session. End it on the watch first to avoid two runs."
            )
        case .debugTitle:
            return ("Gỡ lỗi", "デバッグ", "Debug")
        case .shareImageTitle:
            return ("Kết quả Run or Rot", "Run or Rot の結果", "Run or Rot result")
        case .mockDesc:
            return (
                "Giả lập: thử trong nhà, chạm bản đồ để \"chạy\" tới đó. EXP không cộng vào ví.",
                "シミュレーション：屋内で試せます。地図をタップしてそこへ「走る」。EXP はウォレットに加算されません。",
                "Simulation: try it indoors, tap the map to \"run\" there. EXP is not added to your wallet."
            )
        }
    }

    func text(_ lang: String) -> String {
        let t = table
        switch lang {
        case "ja": return t.1
        case "en": return t.2
        default: return t.0
        }
    }
}

extension AppModel {
    func ios(_ s: IOSStr) -> String {
        return s.text(langId)
    }
}
