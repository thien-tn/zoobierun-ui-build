// Phát hiện đứng yên bằng CMMotionActivityManager (bộ đồng xử lý chuyển động: gần như không tốn pin), có cả trên
// iPhone và Apple Watch. Báo cho AppController.setDeviceStill để LocationPolicy hạ GPS xuống STILL_LOW khi tự tạm dừng.
// Chỉ bật trong lúc có phiên (ARMING/RUNNING/PAUSED). Không có quyền Motion → không làm gì (GPS vẫn chạy bình thường).
import CoreMotion
import Foundation

final class MotionStillDetector {
    private let manager = CMMotionActivityManager()
    private var running = false
    private var lastStill: Bool?
    private let onChange: (Bool) -> Void

    /// [onChange] được gọi trên main thread, chỉ khi trạng thái đứng yên đổi.
    init(onChange: @escaping (Bool) -> Void) {
        self.onChange = onChange
    }

    static var isAvailable: Bool {
        return CMMotionActivityManager.isActivityAvailable()
    }

    func setActive(_ active: Bool) {
        if active {
            start()
        } else {
            stop()
        }
    }

    private func start() {
        if running || !MotionStillDetector.isAvailable { return }
        let status = CMMotionActivityManager.authorizationStatus()
        if status == .denied || status == .restricted { return }
        running = true
        lastStill = nil
        manager.startActivityUpdates(to: OperationQueue.main) { [weak self] activity in
            guard let self = self, let a = activity else { return }
            // Bỏ qua mẫu độ tin cậy thấp: tránh hạ GPS nhầm lúc đang đi chậm.
            if a.confidence == .low { return }
            let still = a.stationary && !a.walking && !a.running && !a.cycling && !a.automotive
            if still != self.lastStill {
                self.lastStill = still
                self.onChange(still)
            }
        }
    }

    private func stop() {
        if !running { return }
        running = false
        manager.stopActivityUpdates()
        if lastStill == true {
            onChange(false)
        }
        lastStill = nil
    }
}
