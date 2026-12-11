// Phần đọc trạng thái phụ + cài đặt của WatchSession (tách file để mỗi file < 400 dòng).
// Chỉ dùng AppModel (để SwiftUI theo dõi, hành động có refresh) + AppController (giá trị Kotlin), không có trạng thái riêng.
import SwiftUI
import ZombieCore

extension WatchSession {
    var palette: WatchPalette {
        _ = model.palette
        return WatchPalette(controller.palette)
    }

    /** Đếm ngược 3-2-1-0 của phiên solo (null = không đếm). */
    var countdown: Int? {
        _ = model.countdown
        return controller.countdown?.intValue
    }

    var wallet: Int {
        _ = model.wallet
        return Int(controller.wallet)
    }

    var runs: [RunRecord] {
        _ = model.runs
        return controller.runs
    }

    var hasSaved: Bool {
        _ = model.saved
        return controller.saved != nil
    }

    // ------------------------------------------------------------------ cài đặt

    /** Chạm chấm màu: sang bảng màu kế tiếp trong 7 bảng (SwiftHelpers themePalettes()). */
    func cycleTheme() {
        let all = SwiftHelpersKt.themePalettes()
        guard !all.isEmpty else { return }
        let cur = controller.palette.id
        let i = all.firstIndex(where: { $0.id == cur }) ?? -1
        model.setTheme(all[(i + 1) % all.count].id)
    }

    func setLanguage(_ id: String) {
        if let l = SwiftHelpersKt.langOf(id: id) { model.setLanguage(l) }
    }

    var voiceOn: Bool {
        _ = model.prefs
        return controller.prefs.voice
    }

    func setVoice(_ on: Bool) {
        // Swift không gọi được Prefs.copy(voice:) có tham số đặt tên: dùng SwiftHelpers.prefsWithVoice.
        controller.updatePrefs(p: SwiftHelpersKt.prefsWithVoice(p: controller.prefs, voice: on))
        model.refresh()
    }
}
