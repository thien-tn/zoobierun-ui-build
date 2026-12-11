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
                        .font(.caption)
                        .foregroundStyle(c.warning)
                        .padding(8)
                        .background(ThemeColors.panel, in: RoundedRectangle(cornerRadius: 10))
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
                OverlayDialog(message: model.t(StrKey.endconfirm)) {
                    OutlineButton(title: model.t(StrKey.endno)) { confirmEnd = false }
                        .accessibilityIdentifier("end.cancel")
                    FilledButton(title: model.t(StrKey.endyes), color: c.danger, height: 52) {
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
                        .font(.caption)
                        .foregroundStyle(c.warning)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 6)
                        .background(ThemeColors.panel, in: RoundedRectangle(cornerRadius: 10))
                }
                Spacer()
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            .allowsHitTesting(false)

            if paused {
                // Mất quyền vị trí giữa phiên (PauseReason.PERMISSION): báo lý do + nút mở Cài đặt, như thông báo
                // "Cấp quyền" của RunService Android.
                let lostLocation = v.pauseReason?.id == "permission"
                VStack(spacing: 6) {
                    Text(model.t(v.pauseReason?.id == "auto" ? StrKey.autopaused : StrKey.paused))
                        .font(.system(size: 22, weight: .heavy))
                        .foregroundStyle(c.warning)
                        .multilineTextAlignment(.center)
                    Text("\(Formatters.duration(v.elapsedS)) · \(Formatters.distance(v.distanceM))")
                        .foregroundStyle(c.text)
                    if lostLocation {
                        Text(model.text(AppStr.locationLost))
                            .font(.callout)
                            .foregroundStyle(c.text)
                            .multilineTextAlignment(.center)
                        OutlineButton(title: model.text(AppStr.locationGrant)) { RunStarter.openSettings() }
                            .accessibilityIdentifier("run.grantLocation")
                    }
                }
                .padding(20)
                .background(ThemeColors.panel, in: RoundedRectangle(cornerRadius: 16))
                .padding(.horizontal, 24)
                .allowsHitTesting(lostLocation)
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

    private func bottomRow(_ v: SessionView, expanded: Bool, paused: Bool) -> some View {
        let c = model.colors
        let h: CGFloat = expanded ? 60 : 56
        return HStack(spacing: 10) {
            if !expanded {
                // Rộng cố định: trước đây layoutPriority(1) làm nút Tiếp tục bị ép còn rộng 0 khi tạm dừng.
                ExpPill(rewards: v.rewards, onOpen: { toggleHud(expanded: false) })
                    .frame(width: 112, height: h)
            }
            if paused {
                FilledButton(title: model.t(StrKey.resume), height: h) {
                    model.controller.resume()
                    model.refresh()
                }
                .frame(maxWidth: .infinity)
                .accessibilityIdentifier("run.resume")
            } else {
                Button {
                    model.controller.pause()
                    model.refresh()
                } label: {
                    Text(model.t(StrKey.pause))
                        .font(.title3.weight(.bold))
                        .lineLimit(1)
                        .frame(maxWidth: .infinity, minHeight: h)
                        .foregroundStyle(c.text)
                        .background(ThemeColors.panel, in: RoundedRectangle(cornerRadius: 28))
                        .overlay(RoundedRectangle(cornerRadius: 28).stroke(c.outline, lineWidth: 1))
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("run.pause")
            }
            FilledButton(title: model.t(StrKey.end), color: c.danger, height: h) { confirmEnd = true }
                .accessibilityIdentifier("run.end")
        }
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
