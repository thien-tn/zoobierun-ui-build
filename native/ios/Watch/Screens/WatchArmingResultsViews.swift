// Chờ GPS (phiên solo ARMING: độ chính xác / lỗi GPS, nút Huỷ; có mẫu hợp lệ thì WatchSession tự đếm ngược) và màn hình
// kết quả (Sống sót / Bị bắt / Đã kết thúc, quãng đường, thời gian, pace, EXP, OK). Kiểu mới 12/2026: huy hiệu tròn +
// tiêu đề in hoa theo màu kết quả + ô số liệu 2 cột + nút chính màu nhấn.
import SwiftUI
import ZombieCore

struct WatchArmingView: View {
    let session: WatchSession
    let text: WatchText
    let palette: WatchPalette

    var body: some View {
        // Đọc model.view để vẽ lại khi có mẫu GPS mới.
        let v = session.model.view != nil ? session.controller.view : nil
        let acc = v?.fix?.accuracy ?? v?.rawAccuracy?.doubleValue
        ZStack {
            WatchRadarView(threat: "none", blips: [], headingUp: false, frozen: false, palette: palette)
                .ignoresSafeArea()
                .opacity(0.35)
            VStack(spacing: 4) {
                if v?.mock == true {
                    WatchTag(text: text.mock, color: palette.warning)
                }
                WatchBadgeIcon(systemName: "location.fill", color: palette.accent, diameter: 36)
                // Đã có GPS nhưng chưa có dữ liệu đường: không vào ván; tải lỗi thì báo + nút thử lại.
                let roadWait = v?.fix != nil && !(v?.roadReady ?? true)
                let roadFailed = roadWait && (v?.roadOffline ?? false)
                Text(roadFailed ? text.roadFailed : (roadWait ? text.roadLoading : text.arming))
                    .font(WatchFont.bold(roadWait ? 13 : 15))
                    .foregroundColor(roadFailed ? palette.warning : palette.text)
                    .multilineTextAlignment(.center)
                    .lineLimit(3)
                if roadFailed {
                    WatchOutlineButton(title: text.retry, icon: "arrow.clockwise", palette: palette, height: 32) {
                        session.controller.retryRoads()
                        session.model.refresh()
                    }
                    .frame(maxWidth: 130)
                    .accessibilityIdentifier("arming.retry")
                } else if let a = acc, a.isFinite {
                    Text(text.format(text.gpsAccuracy, Int(a.rounded())))
                        .font(WatchFont.semibold(12))
                        .foregroundColor(palette.muted)
                        .monospacedDigit()
                }
                // Kotlin: AppController.gpsMessage(): String?  (lỗi GPS đã dịch, null = không lỗi)
                if v?.mock != true, let err = session.controller.gpsMessage() {
                    Text(err)
                        .font(WatchFont.regular(11))
                        .foregroundColor(palette.warning)
                        .multilineTextAlignment(.center)
                        .lineLimit(3)
                }
                WatchOutlineButton(title: text.cancel, icon: "xmark", palette: palette, height: 36) {
                    session.command(WatchCommand.end)
                }
                .frame(maxWidth: 130)
                .padding(.top, 4)
                .accessibilityIdentifier("arming.cancel")
            }
            .padding(.horizontal, 10)
        }
    }
}

struct WatchResultsView: View {
    let state: WatchView
    /** Kết quả của phiên solo (null với phiên ghép: suy ra từ th / rem). */
    let result: RunResult?
    let text: WatchText
    let palette: WatchPalette
    let onDone: () -> Void

    var body: some View {
        let o = outcome
        ScrollView {
            VStack(spacing: 4) {
                WatchBadgeIcon(systemName: o.2, color: o.1, diameter: 30)
                Text(o.0.uppercased())
                    .font(WatchFont.extrabold(17))
                    .foregroundColor(o.1)
                    .multilineTextAlignment(.center)
                    .lineLimit(2)
                    .minimumScaleFactor(0.7)
                HStack(spacing: 4) {
                    WatchStatTile(value: Fmt.distance(state.dist), label: text.distance, palette: palette)
                    WatchStatTile(value: Fmt.clock(state.el), label: text.time, palette: palette)
                }
                HStack(spacing: 4) {
                    WatchStatTile(value: Fmt.pace(state.pace), label: text.pace, palette: palette)
                    if let rx = state.rx, rx > 0 {
                        WatchStatTile(value: "+\(rx)", label: "EXP", palette: palette, valueColor: palette.accent)
                    }
                }
                WatchPrimaryButton(title: text.ok, palette: palette, height: 36, size: 15, action: onDone)
                    .padding(.top, 2)
                    .accessibilityIdentifier("results.done")
            }
            .padding(.horizontal, 2)
        }
    }

    /**
     * Tiêu đề + màu + biểu tượng: solo theo RunResult; ghép: th == caught → Bị bắt, rem == 0 → Sống sót, còn lại
     * Đã kết thúc.
     */
    private var outcome: (String, Color, String) {
        if let r = result {
            let o = WatchRunRow.outcome(r, text, palette)
            let icon = r == RunResult.survived ? "checkmark" : (r == RunResult.caught ? "xmark" : "flag.fill")
            // Đã kết thúc: màu hổ phách như màn "Đã dừng phiên" của điện thoại (dòng lịch sử vẫn dùng màu mờ).
            return (o.0, r == RunResult.survived || r == RunResult.caught ? o.1 : palette.warning, icon)
        }
        if state.th == "caught" { return (text.caught, palette.danger, "xmark") }
        if state.rem <= 0 { return (text.survived, palette.accent, "checkmark") }
        return (text.ended, palette.warning, "flag.fill")
    }
}
