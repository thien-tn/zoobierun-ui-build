// Màn hình chạy: bản đồ MapLibre + HUD. Hai chế độ HUD để thấy bản đồ:
// - Thu gọn (mặc định): thanh trên mảnh (còn lại, quãng đường, tốc độ · pace, chip đe doạ nhỏ), radar nhỏ ở góc,
//   hàng dưới gồm viên EXP + 🎒, Tạm dừng, Kết thúc.
// - Mở rộng (tự động khi zombie ≤ 100 m, zombie sắp xuất hiện ≤ 3 s, vật phẩm đang hiệu lực / hồi chiêu; hoặc người
//   chạy bấm 🎒): chip đe doạ lớn + zombie gần nhất + radar lớn + thanh vật phẩm.
// Chỉ đổi chế độ khi lý do đổi; giữ mở thêm 5 s sau khi hết lý do (tránh bật/tắt quanh ngưỡng). Không có hoạt ảnh lặp.
import SwiftUI
import UIKit
import ZombieCore

struct RunScreen: View {
    @Environment(AppModel.self) private var model
    @State private var confirmEnd = false
    @State private var userExpanded = false
    @State private var userCollapsed = false
    @State private var autoHold = false
    @State private var lastToast: String? = nil
    @State private var roadNote = false
    @State private var mapFailed = false

    /// Zombie sắp xuất hiện trong chừng này giây thì mở rộng HUD.
    private let pendingExpandS: Double = 3
    private let expandHoldNs: UInt64 = 5_000_000_000

    var body: some View {
        if let v = model.view {
            content(v)
        } else {
            model.colors.bg
        }
    }

    private func autoNeed(_ v: SessionView) -> Bool {
        let th = v.threat
        let threatNear = th == ThreatLevel.approach || th == ThreatLevel.danger || th == ThreatLevel.caught
        var spawnSoon = false
        for p in v.pending where p.spawnAtS - v.elapsedS <= pendingExpandS {
            spawnSoon = true
            break
        }
        let r = v.rewards
        let itemActive = r.freezeLeftS > 0 || !r.decoyIds.isEmpty || r.cooldownLeftS > 0
        return threatNear || spawnSoon || itemActive
    }

    private func content(_ v: SessionView) -> some View {
        let c = model.colors
        let need = autoNeed(v)
        let expanded = ((need || autoHold) && !userCollapsed) || userExpanded
        let paused = v.phase == SessionPhase.paused
        let src = MapSourceOpt.of(model.prefs.mapSource)
        return ZStack {
            RunMapView(
                view: v,
                styleURL: src.url,
                lang: model.langId,
                accentARGB: c.accentARGB,
                failed: mapFailed,
                onFailed: { mapFailed = true },
                onTap: { lat, lng in
                    if v.mock {
                        model.controller.mockMoveTo(p: LatLng(lat: lat, lng: lng))
                    }
                }
            )
            .ignoresSafeArea()

            RunEffectsLayer()

            VStack(spacing: 8) {
                TopBar(view: v, showThreat: !expanded)
                if expanded {
                    VStack(alignment: .leading, spacing: 8) {
                        ThreatChip(threat: v.threat, pendingCount: v.pending.count, small: false)
                        NearestLine(nearest: v.nearest)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .transition(.opacity)
                }
                if mapFailed {
                    Text(model.text(AppStr.mapFailed))
                        .font(ZFont.ui(13))
                        .foregroundStyle(c.warning)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .hudPanel(radius: 14, ring: c.warning)
                }
                middle(v, expanded: expanded, paused: paused)
                if expanded {
                    ItemBar(rewards: v.rewards, onCollapse: { toggleHud(expanded: true) })
                        .transition(.opacity)
                }
                bottomRow(v, expanded: expanded, paused: paused)
            }
            .padding(12)

            if confirmEnd {
                OverlayDialog(
                    message: model.t(StrKey.endconfirm),
                    detail: "\(Formatters.duration(v.elapsedS)) · \(Formatters.distance(v.distanceM))",
                    symbol: "flag.fill"
                ) {
                    OutlineButton(title: model.t(StrKey.endno)) { confirmEnd = false }
                        .accessibilityIdentifier("end.cancel")
                    FilledButton(title: model.t(StrKey.endyes), color: c.danger, height: 56) {
                        confirmEnd = false
                        model.controller.finish()
                        model.refresh()
                    }
                    .accessibilityIdentifier("end.confirm")
                }
            }
        }
        .animation(hudAnimation, value: expanded)
        .task(id: need) {
            if need {
                autoHold = true
                userCollapsed = false
            } else {
                try? await Task.sleep(nanoseconds: expandHoldNs)
                if !Task.isCancelled { autoHold = false }
            }
        }
        .onChange(of: model.fx) { _, f in
            // Như Android (ItemUsed → userExpanded = false): dùng vật phẩm xong, HUD tự thu gọn khi hết hiệu lực.
            guard let k = f?.kind else { return }
            if k == .freeze || k == .decoy || k == .smite || k == .bomb {
                userExpanded = false
            }
        }
        .task(id: v.lastMessage) {
            // Câu báo (giọng nói đã đọc): hiện 4 s rồi ẩn.
            guard let m = v.lastMessage else { return }
            lastToast = m
            try? await Task.sleep(nanoseconds: 4_000_000_000)
            if !Task.isCancelled && lastToast == m { lastToast = nil }
        }
        .task(id: v.roadOffline) {
            roadNote = v.roadOffline
            if roadNote {
                try? await Task.sleep(nanoseconds: 6_000_000_000)
                if !Task.isCancelled { roadNote = false }
            }
        }
        .onAppear { applyDemo() }
    }

    /// Phần giữa: câu báo (trên trái), khung tạm dừng (giữa), radar (dưới trái), chip Mock GPS (dưới phải).
    private func middle(_ v: SessionView, expanded: Bool, paused: Bool) -> some View {
        let c = model.colors
        return ZStack {
            VStack(alignment: .leading, spacing: 6) {
                if let t = model.toast ?? lastToast {
                    ToastText(text: t)
                }
                if roadNote {
                    Text(model.t(StrKey.roadoffline))
                        .font(ZFont.ui(13))
                        .foregroundStyle(c.warning)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .hudPanel(radius: 14, ring: c.warning)
                }
                Spacer()
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            .allowsHitTesting(false)

            if paused {
                pauseCard(v)
            }

            VStack {
                Spacer()
                HStack(alignment: .bottom) {
                    RadarView(view: v, size: expanded ? 156 : 92)
                        .accessibilityHidden(true)
                    Spacer()
                    if v.mock {
                        MockChip()
                    }
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    /// Khung tạm dừng giữa màn hình: biểu tượng tạm dừng, tiêu đề, thời gian · quãng đường. Mất quyền vị trí giữa
    /// phiên (PauseReason.PERMISSION): thêm lý do + nút mở Cài đặt, như thông báo "Cấp quyền" của RunService Android.
    private func pauseCard(_ v: SessionView) -> some View {
        let c = model.colors
        let lostLocation = v.pauseReason?.id == "permission"
        return VStack(spacing: 8) {
            Image(systemName: lostLocation ? "location.slash.fill" : "pause.fill")
                .font(.system(size: 22, weight: .heavy))
                .foregroundStyle(c.onAccent)
                .frame(width: 52, height: 52)
                .background(c.warning, in: Circle())
                .accessibilityHidden(true)
            Text(model.t(v.pauseReason?.id == "auto" ? StrKey.autopaused : StrKey.paused))
                .font(ZFont.ui(24, .heavy))
                .foregroundStyle(c.warning)
                .multilineTextAlignment(.center)
            Text("\(Formatters.duration(v.elapsedS)) · \(Formatters.distance(v.distanceM))")
                .font(ZFont.digits(20, .bold))
                .foregroundStyle(c.text)
            if lostLocation {
                Text(model.text(AppStr.locationLost))
                    .font(ZFont.ui(15))
                    .foregroundStyle(c.text)
                    .multilineTextAlignment(.center)
                OutlineButton(title: model.text(AppStr.locationGrant), symbol: "location.fill") {
                    RunStarter.openSettings()
                }
                .accessibilityIdentifier("run.grantLocation")
            }
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 22)
        .frame(maxWidth: .infinity)
        .hudPanel(radius: 24)
        .padding(.horizontal, 16)
        .allowsHitTesting(lostLocation)
    }

    private func bottomRow(_ v: SessionView, expanded: Bool, paused: Bool) -> some View {
        let c = model.colors
        let h: CGFloat = 60
        return HStack(spacing: 10) {
            if !expanded {
                // Rộng cố định: trước đây layoutPriority(1) làm nút Tiếp tục bị ép còn rộng 0 khi tạm dừng.
                ExpPill(rewards: v.rewards, onOpen: { toggleHud(expanded: false) })
                    .frame(width: 124, height: h)
            }
            if paused {
                FilledButton(title: model.t(StrKey.resume), height: h, symbol: expanded ? "play.fill" : nil) {
                    model.controller.resume()
                    model.refresh()
                }
                .frame(maxWidth: .infinity)
                .accessibilityIdentifier("run.resume")
            } else {
                pauseButton(height: h, withSymbol: expanded)
            }
            FilledButton(title: model.t(StrKey.end), color: c.danger, height: h) { confirmEnd = true }
                .accessibilityIdentifier("run.end")
        }
    }

    /// Nút Tạm dừng: nền khung HUD, viền mảnh (biểu tượng chỉ hiện khi hàng nút đủ rộng, tức HUD mở rộng).
    private func pauseButton(height: CGFloat, withSymbol: Bool) -> some View {
        let c = model.colors
        let shape = RoundedRectangle(cornerRadius: ZShape.button, style: .continuous)
        return Button {
            model.controller.pause()
            model.refresh()
        } label: {
            HStack(spacing: 8) {
                if withSymbol {
                    Image(systemName: "pause.fill").font(.system(size: 16, weight: .bold)).accessibilityHidden(true)
                }
                Text(model.t(StrKey.pause))
                    .font(ZFont.ui(18, .bold))
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
            }
            .padding(.horizontal, 8)
            .frame(maxWidth: .infinity, minHeight: height)
            .foregroundStyle(c.text)
            .background(ThemeColors.panel, in: shape)
            .overlay(shape.stroke(c.outline, lineWidth: 1))
            .contentShape(shape)
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("run.pause")
    }

    /// Tắt hoạt ảnh khi hệ thống bật Giảm chuyển động.
    private var hudAnimation: Animation? {
        if UIAccessibility.isReduceMotionEnabled { return nil }
        return Animation.easeInOut(duration: 0.25)
    }

    private func toggleHud(expanded: Bool) {
        if expanded {
            userExpanded = false
            userCollapsed = true
        } else {
            userExpanded = true
            userCollapsed = false
        }
    }

    /// Bản debug (-zr_demo): đặt trạng thái UI cho ảnh chụp.
    private func applyDemo() {
        guard let d = model.demoName else { return }
        switch d {
        case "run_expanded", "run_items":
            userExpanded = true
        case "run_compact":
            userCollapsed = true
        case "end_confirm":
            confirmEnd = true
        default:
            break
        }
    }
}
