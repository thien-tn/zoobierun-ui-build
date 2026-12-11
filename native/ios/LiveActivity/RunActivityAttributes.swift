// Dữ liệu của Live Activity phiên chạy (màn hình khoá + Dynamic Island). File này biên dịch vào CẢ app iPhone (bên
// tạo / cập nhật) và extension ZombieRunLiveActivity (bên vẽ), nên chỉ dùng Foundation + ActivityKit, không dùng
// ZombieCore. Mọi chuỗi đã được app dịch sẵn theo ngôn ngữ đang chọn (extension không có bảng chuỗi).
import ActivityKit
import Foundation

struct RunActivityAttributes: ActivityAttributes {
    struct ContentState: Codable, Hashable {
        /// "arming" | "running" | "paused" | "ended"
        var phase: String
        /// Đang chạy: thời điểm hết giờ. Hệ thống tự vẽ đồng hồ đếm ngược, app không phải cập nhật mỗi giây.
        var endsAt: Date?
        /// Không đếm được (chờ GPS, tạm dừng, đã xong): chuỗi thời gian đứng yên, ví dụ "04:12".
        var timeText: String
        /// "1.23 km"
        var distanceText: String
        /// Mức đe doạ: 0 an toàn, 1 cảnh báo, 2 đang lại gần, 3 nguy hiểm / bị bắt.
        var threat: Int
        /// Dòng trạng thái ngắn: "Zombie đang lại gần", "Tạm dừng", "Sống sót!"...
        var headline: String
        /// Dòng phụ: zombie gần nhất ("Zombie 120 m phía sau") hoặc rỗng.
        var detail: String
    }

    /// Tên app hiện trên thẻ.
    var appName: String
}
