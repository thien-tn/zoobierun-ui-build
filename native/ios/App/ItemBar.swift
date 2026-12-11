// Ví EXP + vật phẩm trên màn hình chạy: thanh vật phẩm (HUD mở rộng) và viên EXP (HUD thu gọn).
import SwiftUI
import ZombieCore

enum ItemUI {
    static func emoji(_ k: ItemKind) -> String {
        if k == ItemKind.freeze { return "❄️" }
        if k == ItemKind.decoy { return "🎯" }
        if k == ItemKind.smite { return "⚡" }
        return "💣"
    }

    /// RewardsConfig.cooldownS / expStepM của core.
    static let cooldownS: Double = 20
    static let expStepM: Double = 100
}

/// Ví EXP + tiến độ tới EXP kế + 4 nút vật phẩm (cao ≥ 64 pt, bấm được khi đang chạy). Nút không dùng được vẫn bấm
/// được để báo lý do (thiếu EXP / hồi chiêu / không có mục tiêu); bấm hai lần liền (< 0,8 s) bị bỏ qua.
struct ItemBar: View {
    @Environment(AppModel.self) private var model
    let rewards: RewardsView
    let onCollapse: () -> Void
    @State private var lastTap = Date.distantPast

    var body: some View {
        let c = model.colors
        let r = rewards
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 10) {
                ExpLabel(wallet: Int(r.wallet), size: 24)
                ExpProgress(rewards: r).frame(height: 8)
                Text(model.text(AppStr.expToNext, ["m": String(max(0, Int(ceil(r.toNextExpM))))]))
                    .font(ZFont.ui(13))
                    .foregroundStyle(c.muted)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                // Nút thu gọn luôn có khi bảng vật phẩm đang mở (kể cả khi HUD tự mở vì zombie tới gần).
                CircleIconButton(symbol: "chevron.down", label: model.text(AppStr.itemsClose), action: onCollapse)
                    .accessibilityIdentifier("run.hud.toggle")
            }
            if r.mockExp || r.freezeLeftS > 0 {
                HStack(spacing: 10) {
                    if r.freezeLeftS > 0 {
                        Text(model.text(AppStr.frozenLeft, ["s": String(Int(ceil(r.freezeLeftS)))]))
                            .font(ZFont.ui(15, .bold))
                            .foregroundStyle(ThemeColors.ice)
                    }
                    if r.mockExp {
                        Text("+\(r.runExp) EXP (\(model.text(AppStr.expMockShort)))")
                            .font(ZFont.ui(14))
                            .foregroundStyle(c.warning)
                    }
                }
            }
            HStack(spacing: 8) {
                ForEach(GameSetup.items, id: \.self) { k in
                    ItemButton(
                        kind: k,
                        usable: r.usable.contains(k),
                        cooldownFrac: max(0, min(1, r.cooldownLeftS / ItemUI.cooldownS))
                    ) {
                        tap(k)
                    }
                }
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .hudPanel()
    }

    private func tap(_ k: ItemKind) {
        let now = Date()
        if now.timeIntervalSince(lastTap) < 0.8 { return }
        lastTap = now
        if let err = model.useItem(k) {
            model.flash(err)
        }
    }
}

/// "EXP n" (chữ accent). Bản debug: nhấn giữ = +20 EXP (chụp màn hình CI).
struct ExpLabel: View {
    @Environment(AppModel.self) private var model
    let wallet: Int
    let size: CGFloat

    var body: some View {
        Text("EXP \(wallet)")
            .font(ZFont.digits(size, .heavy))
            .foregroundStyle(model.colors.accent)
            .lineLimit(1)
            .minimumScaleFactor(0.6)
            .layoutPriority(1)
            .accessibilityLabel("\(model.text(AppStr.expWallet)): \(wallet)")
            .onLongPressGesture {
                if model.debug {
                    model.controller.debugGrantExp(n: 20)
                    model.refresh()
                }
            }
    }
}

/// Thanh tiến độ tới EXP kế tiếp.
struct ExpProgress: View {
    @Environment(AppModel.self) private var model
    let rewards: RewardsView

    var body: some View {
        let frac = max(0, min(1, 1 - rewards.toNextExpM / ItemUI.expStepM))
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                Capsule().fill(model.colors.surfaceRaised)
                Capsule().fill(model.colors.accent).frame(width: geo.size.width * CGFloat(frac))
            }
        }
        .accessibilityHidden(true)
    }
}

/// HUD thu gọn: viên "EXP n" + tiến độ + nút ba lô mở bảng vật phẩm (viền accent khi có vật phẩm dùng được ngay).
struct ExpPill: View {
    @Environment(AppModel.self) private var model
    let rewards: RewardsView
    let onOpen: () -> Void

    var body: some View {
        let c = model.colors
        let ready = !rewards.usable.isEmpty
        HStack(spacing: 6) {
            VStack(alignment: .leading, spacing: 3) {
                ExpLabel(wallet: Int(rewards.wallet), size: 17)
                ExpProgress(rewards: rewards).frame(height: 4)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            CircleIconButton(
                symbol: "backpack.fill",
                label: model.text(AppStr.itemsOpen),
                ring: ready ? c.accent : c.outline,
                tint: ready ? c.accent : c.text,
                action: onOpen
            )
            .accessibilityIdentifier("run.hud.toggle")
        }
        .padding(.leading, 14)
        .padding(.trailing, 4)
        .frame(maxHeight: .infinity)
        .background(ThemeColors.panel, in: Capsule())
        .overlay(Capsule().stroke(c.outline, lineWidth: 1))
    }
}

struct ItemButton: View {
    @Environment(AppModel.self) private var model
    let kind: ItemKind
    let usable: Bool
    let cooldownFrac: Double
    let action: () -> Void

    var body: some View {
        let c = model.colors
        let name = model.controller.itemName(k: kind)
        let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
        Button(action: action) {
            VStack(spacing: 1) {
                Text(ItemUI.emoji(kind)).font(.system(size: 22))
                Text(name)
                    .font(ZFont.ui(12, .semibold))
                    .foregroundStyle(c.text)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                HStack(spacing: 2) {
                    Image(systemName: "bolt.fill").font(.system(size: 11, weight: .bold))
                    Text("\(kind.cost)").font(ZFont.digits(15, .bold))
                }
                .foregroundStyle(usable ? c.accent : c.muted)
            }
            .padding(.horizontal, 2)
            .opacity(usable ? 1 : 0.5)
            .frame(maxWidth: .infinity, minHeight: 68)
            .background(usable ? c.surfaceRaised : c.surface, in: shape)
            // Hồi chiêu: lớp tối phủ từ dưới lên theo thời gian còn lại (~1 Hz theo SessionView, không vòng lặp).
            .overlay(alignment: .bottom) {
                GeometryReader { geo in
                    VStack(spacing: 0) {
                        Spacer(minLength: 0)
                        Rectangle()
                            .fill(Color.black.opacity(0.6))
                            .frame(height: geo.size.height * CGFloat(cooldownFrac))
                    }
                }
                .clipShape(shape)
                .allowsHitTesting(false)
            }
            .overlay(shape.stroke(usable ? c.accent : c.outline, lineWidth: usable ? 2 : 1))
            .contentShape(shape)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(model.text(AppStr.itemDesc, ["name": name, "cost": String(kind.cost)]))
        .accessibilityIdentifier("run.item." + kind.id)
    }
}
