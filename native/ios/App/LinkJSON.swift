// Bọc / mở gói tin liên kết đồng hồ cho WatchConnectivity. Mã hoá / giải mã JSON do :shared (LinkCodec,
// PhoneLinkLogic) làm; từ điển WCSession chỉ chứa chuỗi JSON dưới khoá LINK_PAYLOAD_KEY ("j") ở cả hai chiều.
import Foundation
import ZombieCore

enum LinkPayload {
    /// Khoá chuỗi JSON trong từ điển WCSession ("j").
    static let key: String = LinkCodecKt.LINK_PAYLOAD_KEY

    /// Chuỗi JSON envelope → từ điển gửi qua WCSession.
    static func wrap(_ json: String) -> [String: Any] {
        return [key: json]
    }

    /// Từ điển nhận được → chuỗi JSON envelope; nil nếu không có khoá "j".
    static func unwrap(_ d: [String: Any]) -> String? {
        return d[key] as? String
    }
}
