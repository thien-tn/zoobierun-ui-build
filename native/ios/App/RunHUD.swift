// Các mảnh HUD của màn hình chạy: thanh trên, chip đe doạ, zombie gần nhất, chip Mock GPS.
import SwiftUI
import ZombieCore

/// Khung HUD nổi trên bản đồ: nền gần đục (đọc được dưới nắng), bo tròn, viền mảnh.
struct HudPanel: ViewModifier {
    @Environment(AppModel.self) private var model
    var radius: CGFloat = ZShape.card
    var ring: Color? = nil

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
        content
            .background(ThemeColors.panel, in: shape)
            .overlay(shape.stroke(ring ?? model.colors.outline, lineWidth: 1))
    }
}

extension View {
    func hudPanel(radius: CGFloat = ZShape.card, ring: Color? = nil) -> some View {
        return modifier(HudPanel(radius: radius, ring: ring))
    }
}

/// Thanh trên (cả hai chế độ): nhãn "Còn lại" + thời gian còn lại (số rất lớn), vạch dọc, quãng đường (màu nhấn),
/// tốc độ · pace · nhịp tim, thanh tiến độ, chip đe doạ nhỏ (HUD thu gọn) + GPS.
struct TopBar: View {
    @Environment(AppModel.self) private var model
    let view: SessionView
    let showThreat: Bool

    var body: some View {
        let v = view
        VStack(alignment: .leading, spacing: 6) {
            HStack(alignment: .center, spacing: 14) {
                remainingBlock
                Rectangle()
                    .fill(model.colors.outline)
                    .frame(width: 1, height: 50)
                    .accessibilityHidden(true)
                distanceBlock
                Spacer(minLength: 0)
            }
            ProgressBar(fraction: v.durationS > 0 ? v.elapsedS / v.durationS : 0)
            HStack(spacing: 8) {
                if showThreat {
                    ThreatChip(threat: v.threat, pendingCount: v.pending.count, small: true)
                }
                gpsLabel
                Spacer(minLength: 0)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .hudPanel()
    }

    private var remainingBlock: some View {
        let c = model.colors
        let remaining = Formatters.duration(view.remainingS)
        return VStack(alignment: .leading, spacing: -4) {
            Text(model.t(StrKey.remaining))
                .font(ZFont.ui(13, .semibold))
                .foregroundStyle(c.muted)
                .accessibilityHidden(true)
            Text(remaining)
                .font(ZFont.digits(42, .heavy))
                .foregroundStyle(c.text)
                .lineLimit(1)
                .minimumScaleFactor(0.6)
                .accessibilityLabel("\(model.t(StrKey.remaining)): \(remaining)")
        }
        .fixedSize(horizontal: true, vertical: false)
    }

    private var distanceBlock: some View {
        let dist = Formatters.distance(view.distanceM)
        return VStack(alignment: .leading, spacing: 0) {
            Text(dist)
                .font(ZFont.digits(26, .heavy))
                .foregroundStyle(model.colors.accent)
                .lineLimit(1)
                .minimumScaleFactor(0.6)
                .accessibilityLabel("\(model.t(StrKey.distance)): \(dist)")
            paceLine
        }
    }

    /// Tốc độ · pace · nhịp tim (đồng hồ, có hạn 15 s do :shared quản).
    private var paceLine: some View {
        var text = "\(Formatters.speed(view.speedMps)) · \(Formatters.pace(view.avgSpeedMps))"
        if let hr = model.heartRate {
            text += " · ♥ \(hr)"
        }
        return Text(text)
            .font(ZFont.digits(15, .medium))
            .foregroundStyle(model.colors.text)
            .lineLimit(1)
            .minimumScaleFactor(0.6)
            .accessibilityLabel("\(model.t(StrKey.pace)): \(text)")
    }

    /// GPS: lỗi (mất tín hiệu, bị thu hồi quyền...) nổi bật; bình thường chỉ hiện độ chính xác.
    private var gpsLabel: some View {
        let c = model.colors
        let v = view
        let err: String? = v.mock ? nil : model.controller.gpsMessage()
        let text: String
        if v.mock {
            text = model.t(StrKey.modemock)
        } else if let e = err {
            text = e
        } else {
            text = "GPS ±\(Int((v.fix?.accuracy ?? 0).rounded())) m"
        }
        return Text(text)
            .font(err != nil ? ZFont.ui(14, .bold) : ZFont.ui(13))
            .foregroundStyle(v.mock || err != nil ? c.warning : c.muted)
            .lineLimit(2)
    }
}

struct ProgressBar: View {
    @Environment(AppModel.self) private var model
    let fraction: Double

    var body: some View {
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                Capsule().fill(model.colors.surfaceRaised)
                Capsule().fill(model.colors.accent)
                    .frame(width: geo.size.width * CGFloat(max(0, min(1, fraction))))
            }
        }
        .frame(height: 6)
        .padding(.vertical, 2)
        .accessibilityHidden(true)
    }
}

/// Mức đe doạ: chữ trên nền màu (liếc là biết). So theo id chuỗi (tên NONE trùng Optional.none của Swift).
struct ThreatChip: View {
    @Environment(AppModel.self) private var model
    let threat: ThreatLevel
    let pendingCount: Int
    let small: Bool

    var body: some View {
        let c = model.colors
        let pair = label(c)
        Text(pair.0)
            .font(ZFont.ui(small ? 14 : 22, .heavy))
            .foregroundStyle(c.onAccent)
            .lineLimit(1)
            .minimumScaleFactor(0.7)
            .padding(.horizontal, small ? 12 : 18)
            .padding(.vertical, small ? 4 : 9)
            .background(pair.1, in: RoundedRectangle(cornerRadius: small ? 12 : 18, style: .continuous))
            .accessibilityAddTraits(.updatesFrequently)
    }

    private func label(_ c: ThemeColors) -> (String, Color) {
        switch threat.id {
        case "warning":
            return (model.t(StrKey.threatwarning, ["n": String(pendingCount)]), c.warning)
        case "approach":
            return (model.t(StrKey.threatapproach), c.warning)
        case "danger":
            return (model.t(StrKey.threatdanger), c.danger)
        case "caught":
            return (model.t(StrKey.threatcaught), c.danger)
        default:
            return (model.t(StrKey.threatnone), c.accent)
        }
    }
}

/// Zombie gần nhất: mũi tên hướng tương đối (lên = hướng đang chạy) + loại · khoảng cách · hướng.
struct NearestLine: View {
    @Environment(AppModel.self) private var model
    let nearest: NearestZombie?

    var body: some View {
        let c = model.colors
        HStack(spacing: 8) {
            if let n = nearest {
                Image(systemName: "arrow.up")
                    .font(.system(size: 18, weight: .heavy))
                    .foregroundStyle(ThemeColors.kindColor(n.kind))
                    .rotationEffect(.degrees(n.relDeg))
                    .accessibilityHidden(true)
                Text(model.t(StrKey.nearest, [
                    "kind": model.controller.kindName(k: n.kind),
                    "m": String(Int(n.distanceM.rounded())),
                    "dir": model.dirText(n.dir),
                ]))
                .font(ZFont.ui(18, .medium))
                .foregroundStyle(c.text)
                .lineLimit(2)
                .minimumScaleFactor(0.8)
            } else {
                Text(model.t(StrKey.nearestnone)).font(ZFont.ui(16)).foregroundStyle(c.muted)
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 8)
        .background(ThemeColors.panel, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .accessibilityElement(children: .combine)
    }
}

/// Mock GPS: chip tốc độ giả lập; bấm để mở hàng chọn tốc độ + gợi ý "chạm bản đồ để chạy tới đó".
struct MockChip: View {
    @Environment(AppModel.self) private var model
    @State private var open = false

    var body: some View {
        let c = model.colors
        let speed = model.controller.mockSpeed
        VStack(alignment: .trailing, spacing: 6) {
            if open {
                VStack(alignment: .leading, spacing: 8) {
                    Text("\(model.t(StrKey.mockhint)) · \(model.text(AppStr.mockSpeed))")
                        .font(ZFont.ui(13))
                        .foregroundStyle(c.warning)
                    HStack(spacing: 6) {
                        ForEach(GameSetup.mockSpeeds, id: \.self) { s in
                            ChoiceButton(label: Formatters.speed(s), selected: abs(s - speed) < 0.01) {
                                model.controller.setMockSpeed(mps: s)
                                open = false
                                model.refresh()
                            }
                        }
                    }
                }
                .padding(10)
                .frame(maxWidth: 320)
                .hudPanel(radius: 16, ring: c.warning)
            }
            Button {
                open.toggle()
            } label: {
                HStack(spacing: 6) {
                    Image(systemName: "figure.run").font(.system(size: 15, weight: .bold))
                    Text(Formatters.speed(speed)).font(ZFont.digits(16, .heavy)).lineLimit(1)
                    Image(systemName: open ? "chevron.down" : "chevron.up").font(.system(size: 11, weight: .heavy))
                }
                .foregroundStyle(c.warning)
                .padding(.horizontal, 16)
                .frame(minHeight: 48)
                .background(ThemeColors.panel, in: Capsule())
                .overlay(Capsule().stroke(c.warning, lineWidth: 1))
                .contentShape(Capsule())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("\(model.text(AppStr.mockSpeed)): \(Formatters.speed(speed))")
            .accessibilityIdentifier("run.mock.speed")
        }
    }
}
