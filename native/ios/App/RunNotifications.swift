// Thông báo cục bộ khi phiên cần người dùng mà app đang ở nền. Android báo qua thông báo thường trực của RunService
// (dòng "Mất quyền vị trí" + nút "Cấp quyền"); iOS không có thông báo thường trực nên chỉ gửi một thông báo khi mất
// quyền vị trí lúc app không ở trước. Chạm thông báo = mở app (màn hình chạy có nút mở Cài đặt).
import Foundation
import UserNotifications
import ZombieCore

enum RunNotifications {
    private static let lostId = "zr.locationLost"

    /// Xin quyền thông báo (hệ thống chỉ hỏi một lần). Gọi sau khi xin quyền vị trí ở hướng dẫn lần đầu.
    static func requestPermission() {
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in }
    }

    /// Phiên vừa tự tạm dừng vì mất quyền vị trí. Chưa được cấp quyền thông báo thì hệ thống bỏ qua.
    static func postLocationLost(title: String, body: String) {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = UNNotificationSound.default
        let req = UNNotificationRequest(identifier: lostId, content: content, trigger: nil)
        UNUserNotificationCenter.current().add(req, withCompletionHandler: nil)
    }

    /// App trở lại trước: gỡ thông báo cũ.
    static func clear() {
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [lostId])
    }
}
