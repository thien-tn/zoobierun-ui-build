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

    var body: some View {
        TabView {
            WatchRadarPage(state: state, heartRate: session.heartRateBpm, text: text, palette: palette)
            WatchItemsPage(state: state, text: text, palette: palette, onUse: { session.command($0) })
            WatchControlsPage(state: state, text: text, palette: palette, onCommand: { session.command($0) })
        }
        .tabViewStyle(.verticalPage)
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
                    Text("+\(gained) EXP")
                        .font(.system(size: 14, weight: .bold))
                        .foregroundColor(palette.accent)
                        .transition(.opacity)
                }
                if let label = phaseLabel(s) {
                    Text(label).font(.system(size: 12)).foregroundColor(palette.warning)
                        .lineLimit(1).minimumScaleFactor(0.7)
                }
                Text(Fmt.clock(s.rem))
                    .font(.system(size: 30, weight: .bold, design: .rounded))
                    .foregroundColor(palette.text)
                    .monospacedDigit()
                Spacer().frame(height: 26)
                VStack(spacing: 0) {
                    Text("\(Fmt.distance(s.dist)) · \(Fmt.pace(s.pace))")
                        .font(.system(size: 13))
                        .foregroundColor(palette.text)
                        .lineLimit(1)
                    if let line = infoLine(s) {
                        Text(line)
                            .font(.system(size: 12))
                            .foregroundColor(s.nd != nil ? palette.threat(s.th) : palette.muted)
                            .lineLimit(1)
                    }
                }
                .padding(.horizontal, 8)
                .padding(.vertical, 2)
                .background(Capsule().fill(palette.bg.opacity(0.7)))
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
            HStack(alignment: .lastTextBaseline, spacing: 4) {
                Text("EXP").font(.system(size: 12)).foregroundColor(palette.muted)
                Text("\(s.exp ?? 0)").font(.system(size: 20, weight: .bold)).foregroundColor(palette.accent)
                if let rx = s.rx, rx > 0 {
                    Text(s.mock ? "+\(rx) \(text.mockExp)" : "+\(rx)")
                        .font(.system(size: 12))
                        .foregroundColor(s.mock ? palette.warning : palette.muted)
                        .lineLimit(1)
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
                .font(.system(size: 12))
                .foregroundColor(statusText(s).1)
                .lineLimit(1)
        }
    }

    private func itemButton(_ item: WatchItem, enabled: Bool) -> some View {
        Button(action: { onUse(item.command) }) {
            VStack(spacing: 0) {
                Text(item.icon).font(.system(size: 18))
                Text("\(item.cost)")
                    .font(.system(size: 11, weight: .bold))
                    .foregroundColor(enabled ? palette.accent : palette.muted)
            }
            .frame(width: 50, height: 50)
            .background(Circle().fill(enabled ? palette.surfaceRaised : palette.surface))
            .overlay(Circle().stroke(enabled ? palette.accent : palette.outline.opacity(0.5), lineWidth: 2))
            .opacity(enabled ? 1 : 0.4)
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

/** Tạm dừng / Tiếp tục và Kết thúc (hỏi xác nhận ngay trên trang). */
struct WatchControlsPage: View {
    let state: WatchView
    let text: WatchText
    let palette: WatchPalette
    let onCommand: (WatchCommand) -> Void
    @State private var confirmEnd = false

    var body: some View {
        VStack(spacing: 8) {
            if confirmEnd {
                Text(text.confirmEnd).font(.system(size: 15)).foregroundColor(palette.text)
                    .multilineTextAlignment(.center)
                Button(action: {
                    confirmEnd = false
                    onCommand(WatchCommand.end)
                }) {
                    Text(text.end).frame(maxWidth: .infinity).foregroundColor(palette.onAccent)
                }
                .buttonStyle(.borderedProminent)
                .tint(palette.danger)
                .accessibilityIdentifier("end.confirm")
                Button(text.cancel) { confirmEnd = false }
            } else {
                if state.ph == "running" {
                    Button(text.pause) { onCommand(WatchCommand.pause) }
                        .buttonStyle(.borderedProminent)
                        .accessibilityIdentifier("run.pause")
                } else if state.ph == "paused" {
                    Button(text.resume) { onCommand(WatchCommand.resume) }
                        .buttonStyle(.borderedProminent)
                        .accessibilityIdentifier("run.resume")
                }
                Button(text.end) { confirmEnd = true }
                    .accessibilityIdentifier("run.end")
            }
        }
        .padding(.horizontal, 6)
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
                .font(.system(size: 34, weight: .semibold, design: .rounded))
                .foregroundColor(palette.text.opacity(0.8))
            Text(Fmt.distance(state.dist)).font(.system(size: 14)).foregroundColor(palette.muted)
            if let nd = state.nd {
                Text("\(text.zombie) \(nd) m").font(.system(size: 14)).foregroundColor(palette.threat(state.th))
            } else if state.ph == "paused" {
                Text(text.pausedLabel).font(.system(size: 13)).foregroundColor(palette.warning)
            }
        }
    }
}
