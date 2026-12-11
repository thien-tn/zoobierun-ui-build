// Chế độ chạy của đồng hồ: Tự động / Độc lập / Ghép điện thoại (WatchRunMode của core), lưu trong UserDefaults của
// đồng hồ (không đồng bộ). Điện thoại "ở gần" lấy từ WCSession (isReachable + isCompanionAppInstalled).
// Logic thuần ở core (có test): plan_watch_start quyết định nút Bắt đầu, should_suggest_paired quyết định thẻ
// "Điện thoại ở gần: dùng Ghép để tiết kiệm pin" (bỏ qua được, nhớ trong bộ nhớ tới khi app bị dọn).
import Foundation
import Observation
import ZombieCore

@MainActor
@Observable
final class ModeSelection {
    static let key = "zr.watch.mode"

    /** Chế độ đã chọn (mặc định AUTO). */
    private(set) var mode: WatchRunMode
    /** Người dùng đã bấm "Để sau" trên thẻ khuyên dùng Ghép (chỉ trong bộ nhớ). */
    var suggestDismissed = false
    /** Bản debug: giả điện thoại ở gần / không có (demo watch_suggest_paired). */
    var reachOverride: PhoneReach? = nil
    init() {
        // Kotlin: WatchRunMode.companion.from_id(id: String?) (core WearProtocol.kt)
        mode = WatchRunMode.companion.from_id(id: UserDefaults.standard.string(forKey: ModeSelection.key))
    }

    func set(_ m: WatchRunMode) {
        mode = m
        UserDefaults.standard.set(m.id, forKey: ModeSelection.key)
    }

    /** Chạm chip: Tự động → Độc lập → Ghép → Tự động. */
    func cycle() { set(mode.next()) }

    static let all: [WatchRunMode] = [WatchRunMode.auto_, WatchRunMode.solo, WatchRunMode.paired]

    /**
     * PhoneReach từ WCSession: chưa kích hoạt → UNKNOWN; không cài app iPhone → NONE; isReachable → NEARBY
     * (Bluetooth / Wi-Fi, app iPhone đánh thức được); có cài nhưng không với tới → NONE (điện thoại ở xa / tắt).
     * Không có trạng thái "chỉ qua cloud" như Wear OS nên không trả REMOTE.
     */
    func reach(_ c: PhoneConnector) -> PhoneReach {
        if let o = reachOverride { return o }
        if !c.activated { return ModeSelection.reachValue("UNKNOWN") }
        if !c.companionInstalled { return ModeSelection.reachValue("NONE") }
        return ModeSelection.reachValue(c.reachable ? "NEARBY" : "NONE")
    }

    // Kotlin: WearProtocolKt.plan_watch_start(mode:reach:) / should_suggest_paired(mode:reach:dismissed:)
    func plan(_ c: PhoneConnector) -> WatchStartPlan {
        WearProtocolKt.plan_watch_start(mode: mode, reach: reach(c))
    }

    func shouldSuggestPaired(_ c: PhoneConnector) -> Bool {
        WearProtocolKt.should_suggest_paired(mode: mode, reach: reach(c), dismissed: suggestDismissed)
    }

    /**
     * Tra entry PhoneReach theo tên Kotlin. Tránh viết `PhoneReach.none` (trùng Optional.none khi suy kiểu, và tên
     * Swift của entry NONE có thể bị đổi): đi qua values() + name là cách ổn định của Kotlin/Native.
     */
    static func reachValue(_ name: String) -> PhoneReach {
        let all = PhoneReach.values()
        var i: Int32 = 0
        while i < all.size {
            if let r = all.get(index: i), r.name == name { return r }
            i += 1
        }
        return PhoneReach.unknown
    }

    /** Tương tự cho WatchStartPlan (so sánh theo tên để không phụ thuộc cách đổi tên entry ASK_SOLO). */
    static func isPlan(_ p: WatchStartPlan, _ name: String) -> Bool { p.name == name }
}
