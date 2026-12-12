// Chờ GPS (ARMING) và lớp phủ đếm ngược 3-2-1-CHẠY.
// Kiểu mới (như Android ui/Arming.kt): vòng tròn trạng thái lớn ở giữa (cam = đang dò, màu nhấn = sẵn sàng), dòng
// tín hiệu có cột sóng, thẻ tóm tắt ván chạy, hai nút lớn ở đáy. Đếm ngược: số / chữ lớn trong vòng tròn màu nhấn.
import SwiftUI
import UIKit
import ZombieCore

struct ArmingView: View {
    @Environment(AppModel.self) private var model
    @Environment(RunStarter.self) private var starter

    var body: some View {
        let v = model.view
        // Chỉ cho bắt đầu khi đã có GPS VÀ dữ liệu đường: tải đường lỗi thì báo lỗi + nút thử lại, không vào ván.
        let gpsOk = v?.fix != nil
        let roadReady = v?.roadReady ?? true
        let roadWait = gpsOk && !roadReady
        let roadFailed = roadWait && (v?.roadOffline ?? false)
        let ready = gpsOk && roadReady
        let acc: Double? = v?.fix?.accuracy ?? v?.rawAccuracy?.doubleValue
        let mock = v?.mock ?? false
        VStack(spacing: 14) {
            GeometryReader { geo in
                // Vòng tròn trạng thái co theo màn hình: không lấn chữ và hàng nút trên máy thấp.
                let hero = min(max(min(geo.size.width * 0.68, geo.size.height * 0.36), 96), 300)
                ScrollView {
                    center(ready: gpsOk, roadWait: roadWait, roadFailed: roadFailed, acc: acc, mock: mock, hero: hero)
                        .frame(maxWidth: .infinity)
                        .frame(minHeight: geo.size.height)
                }
                .scrollIndicators(.hidden)
            }
            buttons(ready: ready, roadFailed: roadFailed)
        }
        .padding(.horizontal, ZShape.side)
        .padding(.top, 12)
        .padding(.bottom, 12)
    }

    private func center(ready: Bool, roadWait: Bool, roadFailed: Bool, acc: Double?, mock: Bool, hero: CGFloat) -> some View {
        let c = model.colors
        let tone = ready ? c.accent : c.warning
        return VStack(spacing: 14) {
            if mock {
                Text(model.t(StrKey.modemock))
                    .font(ZFont.ui(16, .heavy))
                    .foregroundStyle(c.onAccent)
                    .lineLimit(1)
                    .padding(.horizontal, 18)
                    .padding(.vertical, 8)
                    .background(c.warning, in: Capsule())
            }
            ArmingHero(art: PresetArt.image(model.prefs.preset), ready: ready, tone: tone, size: hero)
            if roadFailed {
                WarnCard(text: model.text(AppStr.roadFailed))
                    .accessibilityIdentifier("arming.roadFailed")
            } else if roadWait {
                Text(model.text(AppStr.roadLoading))
                    .font(ZFont.ui(20, .heavy))
                    .foregroundStyle(c.text)
                    .multilineTextAlignment(.center)
                    .minimumScaleFactor(0.7)
                    .accessibilityIdentifier("arming.roadLoading")
            } else {
                Text(model.t(ready ? StrKey.armingstartnow : StrKey.armingtitle))
                    .font(ZFont.ui(ready ? 34 : 28, .heavy))
                    .foregroundStyle(ready ? c.accent : c.text)
                    .multilineTextAlignment(.center)
                    .minimumScaleFactor(0.7)
            }
            if let a = acc, a.isFinite {
                accuracyLine(ready: ready, acc: a, tone: tone)
            }
            if !mock {
                notes
            }
            ArmingRunSummary()
        }
    }

    private func accuracyLine(ready: Bool, acc: Double, tone: Color) -> some View {
        let c = model.colors
        let key = ready ? StrKey.armingaccuracy : StrKey.armingaccuracypoor
        return HStack(spacing: 12) {
            ArmingSignalBars(level: ArmingView.signalLevel(ready: ready, acc: acc), color: tone)
            Rectangle().fill(c.outline).frame(width: 1, height: 26).accessibilityHidden(true)
            Text(model.t(key, ["m": String(Int(acc.rounded()))]))
                .font(ZFont.ui(16, .bold))
                .foregroundStyle(ready ? c.text : c.warning)
        }
    }

    /// Mẹo ra chỗ thoáng, cảnh báo vị trí gần đúng, lỗi GPS (chỉ khi GPS thật).
    @ViewBuilder
    private var notes: some View {
        let c = model.colors
        Text(model.t(StrKey.armingtip))
            .font(ZFont.ui(15))
            .foregroundStyle(c.muted)
            .multilineTextAlignment(.center)
        if starter.coarseOnly {
            WarnCard(text: model.text(AppStr.coarseOnly))
        }
        if let gps = model.view?.gps, gps != GpsStatus.waiting, let err = model.controller.gpsMessage() {
            WarnCard(text: err)
        }
    }

    private func buttons(ready: Bool, roadFailed: Bool) -> some View {
        let c = model.colors
        return HStack(spacing: 12) {
            OutlineButton(title: model.t(StrKey.armingcancel), height: 64) {
                model.controller.cancelArming()
                model.refresh()
            }
            .frame(maxWidth: 140)
            .accessibilityIdentifier("arming.cancel")
            FilledButton(title: model.t(roadFailed ? StrKey.mapretry : StrKey.armingstartnow),
                         color: (ready || roadFailed) ? c.accent : c.outline, height: 64,
                         symbol: roadFailed ? "arrow.clockwise" : "play.fill") {
                if roadFailed {
                    model.controller.retryRoads()
                    model.refresh()
                    return
                }
                guard ready else { return }
                model.controller.startCountdown()
                model.refresh()
            }
            .disabled(!(ready || roadFailed))
            .accessibilityIdentifier("arming.go")
        }
    }

    /// Số cột sóng (0..4): chưa đạt chuẩn = 1 cột; đạt chuẩn thì theo sai số (m).
    static func signalLevel(ready: Bool, acc: Double) -> Int {
        if !ready { return 1 }
        if acc <= 10 { return 4 }
        if acc <= 20 { return 3 }
        return 2
    }
}

/// Vòng tròn trạng thái: ba vòng đồng tâm màu [tone], tranh chế độ ở giữa, ghim vị trí (có dấu tích khi sẵn sàng).
private struct ArmingHero: View {
    @Environment(AppModel.self) private var model
    let art: Image
    let ready: Bool
    let tone: Color
    let size: CGFloat

    var body: some View {
        let c = model.colors
        // Vòng tròn đứng yên (không hoạt ảnh lặp: tốn pin và làm XCUITest chờ mãi); đang dò thì huy hiệu là vòng xoay hệ thống.
        ZStack {
            Circle()
                .stroke(tone, lineWidth: size * 0.045)
                .padding(size * 0.0225)
            Circle()
                .stroke(tone.opacity(0.45), lineWidth: max(1, size * 0.01))
                .frame(width: size * 0.82, height: size * 0.82)
            Circle()
                .stroke(tone.opacity(0.3), lineWidth: max(1, size * 0.01))
                .frame(width: size * 0.68, height: size * 0.68)
            art
                .resizable()
                .scaledToFill()
                .frame(width: size * 0.6, height: size * 0.6)
                .clipShape(Circle())
            badge(c)
                .offset(y: size * 0.36)
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }

    /// Huy hiệu ở đáy vòng tròn: ghim vị trí xám khi đang dò, màu nhấn + dấu tích khi đã có vị trí.
    private func badge(_ c: ThemeColors) -> some View {
        let d = size * 0.24
        return ZStack {
            Circle().fill(ready ? c.accent : c.surface)
            if ready {
                Image(systemName: "checkmark")
                    .font(.system(size: d * 0.42, weight: .bold))
                    .foregroundStyle(c.onAccent)
            } else {
                ProgressView().tint(c.accent)
            }
        }
        .frame(width: d, height: d)
        .overlay(Circle().stroke(ready ? c.bg : c.outline, lineWidth: ready ? 3 : 1))
    }
}

/// Bốn cột sóng; [level] cột đầu tô [color], còn lại màu viền.
private struct ArmingSignalBars: View {
    @Environment(AppModel.self) private var model
    let level: Int
    let color: Color

    var body: some View {
        HStack(alignment: .bottom, spacing: 3) {
            ForEach(0..<4, id: \.self) { i in
                RoundedRectangle(cornerRadius: 2)
                    .fill(i < level ? color : model.colors.outline)
                    .frame(width: 6, height: 24 * (0.34 + 0.22 * CGFloat(i)))
            }
        }
        .frame(height: 24, alignment: .bottom)
        .accessibilityHidden(true)
    }
}

/// Thẻ tóm tắt ván sắp chạy: chế độ, số zombie, thời lượng, độ khó (cùng chữ / ký hiệu với Trang chủ).
private struct ArmingRunSummary: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let c = model.colors
        let prefs = model.prefs
        let vals = GameSetup.current(prefs)
        let shape = RoundedRectangle(cornerRadius: ZShape.card, style: .continuous)
        VStack(spacing: 8) {
            // Tên chế độ nằm riêng một dòng để không bị cắt chữ trên máy hẹp.
            Text(model.t(Labels.preset(prefs.preset)))
                .font(ZFont.ui(18, .heavy))
                .foregroundStyle(c.text)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
            HStack(spacing: 10) {
                Text("🧟").font(.system(size: 17)).accessibilityHidden(true)
                value(String(vals.hordeSize))
                divider
                Image(systemName: "clock")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(c.accent)
                    .accessibilityHidden(true)
                value(model.t(StrKey.minutes, ["n": String(vals.durationMin)]))
                divider
                Text(Skulls.text(prefs.difficulty)).font(.system(size: 14)).lineLimit(1).accessibilityHidden(true)
                value(model.t(Labels.difficulty(prefs.difficulty)))
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity)
        .background(c.surface, in: shape)
        .overlay(shape.stroke(c.outline, lineWidth: 1))
        .accessibilityElement(children: .combine)
    }

    private func value(_ text: String) -> some View {
        Text(text)
            .font(ZFont.ui(16, .bold))
            .foregroundStyle(model.colors.text)
            .lineLimit(1)
            .minimumScaleFactor(0.7)
    }

    private var divider: some View {
        Rectangle().fill(model.colors.outline).frame(width: 1, height: 22).accessibilityHidden(true)
    }
}

struct CountdownOverlay: View {
    @Environment(AppModel.self) private var model
    let n: Int

    var body: some View {
        let c = model.colors
        ZStack {
            Color(argb: 0xE608_0B0E).ignoresSafeArea()
            ZStack {
                if n > 0 {
                    Circle().stroke(c.accent.opacity(0.25), lineWidth: 17)
                    // .id(n): mỗi số là một vòng cung mới, chạy hết trong một giây.
                    CountdownArc(color: c.accent).id(n)
                } else {
                    Circle().stroke(c.accent, lineWidth: 24)
                }
                Text(n > 0 ? String(n) : model.t(StrKey.countdowngo))
                    .font(ZFont.digits(n > 0 ? 130 : 56, .heavy))
                    .foregroundStyle(n > 0 ? c.text : c.accent)
                    .multilineTextAlignment(.center)
                    .lineLimit(n > 0 ? 1 : 2)
                    .minimumScaleFactor(0.4)
                    .padding(.horizontal, 30)
                    .accessibilityAddTraits(.updatesFrequently)
            }
            .frame(width: 280, height: 280)
        }
        // Chặn chạm xuyên xuống nút Huỷ / Bắt đầu ngay của màn hình chờ GPS.
        .contentShape(Rectangle())
        .onTapGesture {}
        .accessibilityIdentifier("countdown")
    }
}

/// Vòng cung đếm ngược: đầy → hết trong một giây; hệ thống bật Giảm chuyển động thì đứng yên (vòng đầy).
private struct CountdownArc: View {
    let color: Color
    @State private var sweep: CGFloat = 1

    var body: some View {
        Circle()
            .trim(from: 0, to: sweep)
            .stroke(color, style: StrokeStyle(lineWidth: 17, lineCap: .round))
            .rotationEffect(.degrees(-90))
            .accessibilityHidden(true)
            .onAppear {
                guard !UIAccessibility.isReduceMotionEnabled else { return }
                withAnimation(.linear(duration: 1.0)) {
                    sweep = 0
                }
            }
    }
}
