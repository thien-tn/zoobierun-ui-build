// Chờ GPS (phiên solo ARMING: độ chính xác / lỗi GPS, nút Huỷ; có mẫu hợp lệ thì WatchSession tự đếm ngược) và màn hình
// kết quả (Sống sót / Bị bắt / Đã kết thúc, quãng đường, thời gian, pace, OK).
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
                .opacity(0.5)
            VStack(spacing: 4) {
                if v?.mock == true {
                    Text(text.mock).font(.system(size: 12)).foregroundColor(palette.warning)
                }
                Text(text.arming)
                    .font(.system(size: 16, weight: .bold))
                    .foregroundColor(palette.text)
                    .multilineTextAlignment(.center)
                if let a = acc, a.isFinite {
                    Text(text.format(text.gpsAccuracy, Int(a.rounded())))
                        .font(.system(size: 13))
                        .foregroundColor(palette.muted)
                }
                // Kotlin: AppController.gpsMessage(): String?  (lỗi GPS đã dịch, null = không lỗi)
                if v?.mock != true, let err = session.controller.gpsMessage() {
                    Text(err)
                        .font(.system(size: 12))
                        .foregroundColor(palette.warning)
                        .multilineTextAlignment(.center)
                        .lineLimit(3)
                }
                Button(text.cancel) { session.command(WatchCommand.end) }
                    .padding(.top, 6)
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
                Text(o.0)
                    .font(.system(size: 20, weight: .bold))
                    .foregroundColor(o.1)
                    .multilineTextAlignment(.center)
                stat(text.distance, Fmt.distance(state.dist))
                stat(text.time, Fmt.clock(state.el))
                stat(text.pace, Fmt.pace(state.pace))
                if let rx = state.rx, rx > 0 {
                    stat("EXP", "+\(rx)")
                }
                Button(text.ok, action: onDone)
                    .buttonStyle(.borderedProminent)
                    .padding(.top, 6)
                    .accessibilityIdentifier("results.done")
            }
        }
    }

    /** Tiêu đề + màu: solo theo RunResult; ghép: th == caught → Bị bắt, rem == 0 → Sống sót, còn lại Đã kết thúc. */
    private var outcome: (String, Color) {
        if let r = result { return WatchRunRow.outcome(r, text, palette) }
        if state.th == "caught" { return (text.caught, palette.danger) }
        if state.rem <= 0 { return (text.survived, palette.accent) }
        return (text.ended, palette.text)
    }

    private func stat(_ label: String, _ value: String) -> some View {
        Text("\(label): \(value)")
            .font(.system(size: 14))
            .foregroundColor(palette.text)
            .lineLimit(1)
    }
}
