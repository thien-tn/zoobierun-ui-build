// Chỉ bản DEBUG: tham số khởi động `-zr_demo <watch_*>` (+ `-zr_lang vi|ja|en`, `-zr_theme <id>`) để chụp màn hình
// trên simulator không có iPhone ghép đôi. Cảnh dựng bằng AppController.loadDemo (DemoScenarios, có sẵn tên watch_*);
// riêng watch_paired_run dùng WatchView giả như nhận từ điện thoại.
//   watch_home, watch_modes, watch_solo_run, watch_paired_run, watch_danger, watch_results, watch_suggest_paired
// Cảnh thêm chỉ có ở Swift (kiểu mới 12/2026, không cần cảnh riêng trong DemoScenarios):
//   watch_arming, watch_countdown (cảnh "arming" / "countdown" của điện thoại chạy trên controller đồng hồ),
//   watch_items, watch_controls, watch_end_confirm (trang 2 / 3 của phiên solo), watch_paused, watch_caught (phiên ghép
//   giả), watch_settings, watch_history, watch_wait_phone, watch_no_phone, watch_health_denied.
#if DEBUG
import Foundation
import ZombieCore

@MainActor
enum DemoLaunch {
    static func apply(_ session: WatchSession) {
        let d = UserDefaults.standard
        if let lang = d.string(forKey: "zr_lang") { session.setLanguage(lang) }
        if let theme = d.string(forKey: "zr_theme") { session.controller.setTheme(id: theme) }
        guard let name = d.string(forKey: "zr_demo"), name.hasPrefix("watch_") else { return }
        let lang = d.string(forKey: "zr_lang") ?? "vi"
        let c = session.controller
        switch name {
        case "watch_paired_run":
            // Phiên ghép: controller ở màn hình chờ, WatchView giả như nhận từ điện thoại.
            _ = c.loadDemo(name: "watch_home")
            session.demoPhone = base(lang)
        case "watch_modes":
            _ = c.loadDemo(name: name)
            session.demoScreen = "modes"
        case "watch_suggest_paired":
            _ = c.loadDemo(name: name)
            session.modes.set(WatchRunMode.solo)
            session.modes.suggestDismissed = false
            session.modes.reachOverride = ModeSelection.reachValue("NEARBY")
        case "watch_arming":
            _ = c.loadDemo(name: "arming")
        case "watch_countdown":
            _ = c.loadDemo(name: "countdown")
        case "watch_items", "watch_controls", "watch_end_confirm":
            _ = c.loadDemo(name: "watch_solo_run")
            session.demoScreen = String(name.dropFirst("watch_".count))
        case "watch_paused":
            _ = c.loadDemo(name: "watch_home")
            var v = base(lang)
            v.ph = "paused"
            v.us = []
            session.demoPhone = v
            session.demoScreen = "controls"
        case "watch_caught":
            _ = c.loadDemo(name: "watch_home")
            var v = base(lang)
            v.ph = "ended"
            v.th = "caught"
            v.nd = 0
            session.demoPhone = v
        case "watch_settings", "watch_history":
            _ = c.loadDemo(name: "watch_home")
            session.demoScreen = String(name.dropFirst("watch_".count))
        case "watch_wait_phone":
            _ = c.loadDemo(name: "watch_home")
            session.prompt = .waitPhone
        case "watch_no_phone":
            _ = c.loadDemo(name: "watch_home")
            session.prompt = .noPhone
        case "watch_health_denied":
            _ = c.loadDemo(name: "watch_home")
            session.workout.demoSetDenied()
        default:
            // watch_home, watch_solo_run, watch_danger, watch_results: cảnh tất định của DemoScenarios (Kotlin).
            _ = c.loadDemo(name: name)
        }
        session.model.refresh()
    }

    private static let blips: [WatchBlipView] = [
        WatchBlipView(b: 175, d: 38, k: "runner"),
        WatchBlipView(b: 220, d: 85, k: "walker"),
        WatchBlipView(b: 40, d: 140, k: "walker"),
        WatchBlipView(b: 300, d: 210, k: "tank"),
    ]

    /** Phiên điện thoại đang chạy: 12:34 đã chạy, 7:26 còn lại, 2,14 km, zombie gần nhất 62 m, 17 EXP. */
    private static func base(_ lang: String) -> WatchView {
        WatchView(
            ph: "running", el: 754, rem: 446, dist: 2140, pace: 352, th: "approach",
            nd: 62, nb: 175, hd: true,
            zs: blips.map { $0.d == 38 ? WatchBlipView(b: $0.b, d: 62, k: $0.k) : $0 },
            lang: lang, mock: false, exp: 17, rx: 6, us: ["freeze", "decoy", "smite"], fz: nil, cd: nil
        )
    }
}
#endif
