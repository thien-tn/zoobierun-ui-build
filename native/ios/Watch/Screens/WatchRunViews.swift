// Đang chạy (solo hoặc ghép, cùng WatchView): ba trang dọc — radar → vật phẩm EXP → điều khiển. Trang dọc (không
// ngang) để giống Wear OS và hợp Digital Crown. Bản always-on (isLuminanceReduced) là WatchLowPowerRunView: chỉ chữ, không
// radar, hệ thống tự giới hạn ~1 lần / phút–giây. Chờ GPS (solo) và kết quả cũng ở đây.
import SwiftUI
import ZombieCore

struct WatchRunPagerView: View {
    let session: WatchSession
    let state: WatchView
    let text: WatchText
    let palette: WatchPalette
    @State private var page = 0

    var body: some View {
        TabView(selection: $page) {
            WatchRadarPage(state: state, heartRate: session.heartRateBpm, text: text, palette: palette)
                .tag(0)
            WatchItemsPage(state: state, text: text, palette: palette, onUse: { session.command($0) })
                .tag(1)
            WatchControlsPage(state: state, text: text, palette: palette, onCommand: { session.command($0) },
                              startConfirming: demoConfirm)
                .tag(2)
        }
        .tabViewStyle(.verticalPage)
        .onAppear {
            #if DEBUG
            // Chụp màn hình: mở sẵn trang vật phẩm / điều khiển.
            switch session.demoScreen {
            case "items": page = 1
            case "controls", "end_confirm": page = 2
            default: break
            }
            #endif
        }
    }

    private var demoConfirm: Bool {
        #if DEBUG
        return session.demoScreen == "end_confirm"
        #else
        return false
        #endif
    }
}

struct WatchRadarPage: View {
    let state: WatchView
    let heartRate: Int?
    let text: WatchText
    let palette: WatchPalette
    @State private var seenRx: Int? = nil
    @State private var gained = 0

    var body: some View {
        let s = state
        ZStack {
            WatchRadarView(threat: s.th, blips: s.zs, headingUp: s.hd, frozen: (s.fz ?? 0) > 0, palette: palette)
                .ignoresSafeArea()
            VStack(spacing: 2) {
                if gained > 0 {
                    HStack(spacing: 2) {
                        Image(systemName: "bolt.fill").font(.system(size: 11, weight: .bold))
                        Text("+\(gained) EXP").font(WatchFont.bold(13))
                    }
                    .foregroundColor(palette.accent)
                    .transition(.opacity)
                }
                if let label = phaseLabel(s.ph) {
                    WatchTag(text: label, color: palette.warning)
                }
                Text(Fmt.clock(s.rem))
                    .font(WatchFont.extrabold(30))
                    .foregroundColor(palette.text)
                    .monospacedDigit()
                Spacer().frame(height: 24)
                VStack(spacing: 0) {
                    Text("\(Fmt.distance(s.dist)) · \(Fmt.pace(s.pace))")
                        .font(WatchFont.semibold(12))
                        .foregroundColor(palette.text)
                        .lineLimit(1)
                        .monospacedDigit()
                    if let line = infoLine(s) {
                        Text(line)
                            .font(WatchFont.bold(11))
                            .foregroundColor(s.nd != nil ? palette.threat(s.th) : palette.muted)
                            .lineLimit(1)
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 4)
                .background(WatchCardBackground(palette: palette, radius: 14).opacity(0.92))
            }
        }
        .onAppear { seenRx = s.rx ?? 0 }
        .onChange(of: s.rx ?? 0) { _, rx in pulse(rx) }
    }

    private func phaseLabel(_ s: WatchView) -> String? {
        switch s.ph {
        case "arming": return text.arming
        case "paused": return text.pausedLabel
        default: return s.ro ? text.noRoads : nil // không có dữ liệu đường: zombie đuổi thẳng
        }
    }

    private func infoLine(_ s: WatchView) -> String? {
        var parts: [String] = []
        if let bpm = heartRate { parts.append("♥ \(bpm)") }
        if let nd = s.nd { parts.append("\(text.zombie) \(nd) m") }
        return parts.isEmpty ? nil : parts.joined(separator: "  ")
    }

    /** "+N EXP" hiện ~1,4 s mỗi lần EXP của phiên tăng (một lần, không lặp). */
    private func pulse(_ rx: Int) {
        let d = rx - (seenRx ?? rx)
        seenRx = rx
        guard d > 0 else { return }
        withAnimation(.easeOut(duration: 0.2)) { gained = d }
        Task { @MainActor in
            try? await Task.sleep(nanoseconds: 1_400_000_000)
            withAnimation(.easeIn(duration: 0.3)) { gained = 0 }
        }
    }
}

/** Ví EXP + 4 nút tròn (❄️5 🎯10 ⚡15 💣20) bật theo `us`, dòng đóng băng / hồi chiêu. */
struct WatchItemsPage: View {
    let state: WatchView
    let text: WatchText
    let palette: WatchPalette
    let onUse: (WatchCommand) -> Void

    var body: some View {
        let s = state
        VStack(spacing: 6) {
            HStack(spacing: 6) {
                WatchExpPill(value: "\(s.exp ?? 0)", palette: palette, height: 28)
                if let rx = s.rx, rx > 0 {
                    Text(s.mock ? "+\(rx) \(text.mockExp)" : "+\(rx)")
                        .font(WatchFont.semibold(12))
                        .foregroundColor(s.mock ? palette.warning : palette.accent)
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                }
            }
            ForEach(0..<2, id: \.self) { row in
                HStack(spacing: 12) {
                    ForEach(WatchItem.all[(row * 2)..<(row * 2 + 2)]) { item in
                        itemButton(item, enabled: s.itemEnabled(item.id))
                    }
                }
            }
            Text(statusText(s).0)
                .font(WatchFont.semibold(11))
                .foregroundColor(statusText(s).1)
                .lineLimit(1)
        }
    }

    private func itemButton(_ item: WatchItem, enabled: Bool) -> some View {
        Button(action: { onUse(item.command) }) {
            VStack(spacing: 0) {
                Text(item.icon).font(.system(size: 18))
                HStack(spacing: 1) {
                    Image(systemName: "bolt.fill").font(.system(size: 8, weight: .bold))
                    Text("\(item.cost)").font(WatchFont.bold(11))
                }
                .foregroundColor(enabled ? palette.accent : palette.muted)
            }
            .frame(width: 52, height: 52)
            .background(Circle().fill(palette.surface))
            .overlay(Circle().strokeBorder(enabled ? palette.accent : palette.outline, lineWidth: enabled ? 1.5 : 1))
            .opacity(enabled ? 1 : 0.45)
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .accessibilityIdentifier("run.item.\(item.id)")
    }

    private func statusText(_ s: WatchView) -> (String, Color) {
        if let fz = s.fz, fz > 0 { return (text.format(text.frozen, fz), WatchPalette.icy) }
        if let cd = s.cd, cd > 0 { return (text.format(text.cooldown, cd), palette.muted) }
        return (text.items, palette.muted)
    }
}

/** Tạm dừng / Tiếp tục (nút chính màu nhấn) và Kết thúc (viền đỏ; hỏi xác nhận ngay trên trang). */
struct WatchControlsPage: View {
    let state: WatchView
    let text: WatchText
    let palette: WatchPalette
    let onCommand: (WatchCommand) -> Void
    @State private var confirmEnd: Bool

    init(state: WatchView, text: WatchText, palette: WatchPalette, onCommand: @escaping (WatchCommand) -> Void,
         startConfirming: Bool = false) {
        self.state = state
        self.text = text
        self.palette = palette
        self.onCommand = onCommand
        _confirmEnd = State(initialValue: startConfirming)
    }

    var body: some View {
        VStack(spacing: 8) {
            if confirmEnd {
                Text(text.confirmEnd)
                    .font(WatchFont.bold(15))
                    .foregroundColor(palette.text)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                Text("\(Fmt.clock(state.el)) · \(Fmt.distance(state.dist))")
                    .font(WatchFont.semibold(12))
                    .foregroundColor(palette.muted)
                    .monospacedDigit()
                WatchPrimaryButton(title: text.end, icon: "flag.fill", palette: palette, fill: palette.danger,
                                   foreground: .white, height: 42) {
                    confirmEnd = false
                    onCommand(WatchCommand.end)
                }
                .accessibilityIdentifier("end.confirm")
                WatchOutlineButton(title: text.cancel, palette: palette) { confirmEnd = false }
            } else {
                if state.ph == "running" {
                    WatchPrimaryButton(title: text.pause, icon: "pause.fill", palette: palette, height: 48) {
                        onCommand(WatchCommand.pause)
                    }
                    .accessibilityIdentifier("run.pause")
                } else if state.ph == "paused" {
                    WatchPrimaryButton(title: text.resume, icon: "play.fill", palette: palette, height: 48) {
                        onCommand(WatchCommand.resume)
                    }
                    .accessibilityIdentifier("run.resume")
                }
                WatchOutlineButton(title: text.end, icon: "flag.fill", palette: palette, color: palette.danger,
                                   height: 42) { confirmEnd = true }
                    .accessibilityIdentifier("run.end")
            }
        }
        .padding(.horizontal, 8)
    }
}

/** Always-on (cổ tay hạ): chỉ chữ, màu mức nguy hiểm, không radar / Canvas. */
struct WatchLowPowerRunView: View {
    let state: WatchView
    let heartRate: Int?
    let text: WatchText
    let palette: WatchPalette

    var body: some View {
        VStack(spacing: 4) {
            Text(Fmt.clock(state.rem))
                .font(WatchFont.bold(34))
                .monospacedDigit()
                .foregroundColor(palette.text.opacity(0.8))
            Text(Fmt.distance(state.dist)).font(WatchFont.semibold(14)).foregroundColor(palette.muted)
            if let nd = state.nd {
                Text("\(text.zombie) \(nd) m").font(WatchFont.semibold(14)).foregroundColor(palette.threat(state.th))
            } else if state.ph == "paused" {
                Text(text.pausedLabel).font(WatchFont.semibold(13)).foregroundColor(palette.warning)
            }
        }
    }
}
