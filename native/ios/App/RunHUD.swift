// Các mảnh HUD của màn hình chạy: thanh trên, chip đe doạ, zombie gần nhất, chip Mock GPS.
import SwiftUI
import ZombieCore

/// Thanh trên (cả hai chế độ): thời gian còn lại (số lớn), quãng đường, tốc độ · pace · nhịp tim, tiến độ, GPS.
struct TopBar: View {
    @Environment(AppModel.self) private var model
    let view: SessionView
    let showThreat: Bool

    var body: some View {
        let c = model.colors
        let v = view
        let remaining = Formatters.duration(v.remainingS)
        let dist = Formatters.distance(v.distanceM)
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .bottom) {
                Text(remaining)
                    .font(.system(size: 34, weight: .heavy).monospacedDigit())
                    .foregroundStyle(c.text)
                    .lineLimit(1)
                    .accessibilityLabel("\(model.t(StrKey.remaining)): \(remaining)")
                Spacer()
                VStack(alignment: .trailing, spacing: 0) {
                    Text(dist)
                        .font(.system(size: 22, weight: .bold).monospacedDigit())
                        .foregroundStyle(c.text)
                        .lineLimit(1)
                        .accessibilityLabel("\(model.t(StrKey.distance)): \(dist)")
                    paceLine
                }
            }
            ProgressBar(fraction: v.durationS > 0 ? v.elapsedS / v.durationS : 0)
            HStack(spacing: 8) {
                if showThreat {
                    ThreatChip(threat: v.threat, pendingCount: v.pending.count, small: true)
                }
                gpsLabel
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(ThemeColors.panel, in: RoundedRectangle(cornerRadius: 16))
    }

    /// Tốc độ · pace · nhịp tim (đồng hồ, có hạn 15 s do :shared quản).
    private var paceLine: some View {
        var text = "\(Formatters.speed(view.speedMps)) · \(Formatters.pace(view.avgSpeedMps))"
        if let hr = model.heartRate {
            text += " · ♥ \(hr)"
        }
        return Text(text)
            .font(.subheadline.weight(.medium).monospacedDigit())
            .foregroundStyle(model.colors.text)
            .lineLimit(1)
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
            .font(err != nil ? Font.subheadline.weight(.bold) : Font.caption)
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
        .frame(height: 3)
        .padding(.vertical, 4)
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
            .font(.system(size: small ? 14 : 20, weight: .heavy))
            .foregroundStyle(c.onAccent)
            .lineLimit(1)
            .minimumScaleFactor(0.7)
            .padding(.horizontal, small ? 10 : 16)
            .padding(.vertical, small ? 3 : 8)
            .background(pair.1, in: RoundedRectangle(cornerRadius: small ? 8 : 12))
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
                    .font(.title2.weight(.bold))
                    .foregroundStyle(ThemeColors.kindColor(n.kind))
                    .rotationEffect(.degrees(n.relDeg))
                    .accessibilityHidden(true)
                Text(model.t(StrKey.nearest, [
                    "kind": model.controller.kindName(k: n.kind),
                    "m": String(Int(n.distanceM.rounded())),
                    "dir": model.dirText(n.dir),
                ]))
                .font(.title3.weight(.medium))
                .foregroundStyle(c.text)
            } else {
                Text(model.t(StrKey.nearestnone)).foregroundStyle(c.muted)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 6)
        .background(ThemeColors.panel, in: RoundedRectangle(cornerRadius: 12))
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
                VStack(alignment: .leading, spacing: 6) {
                    Text("\(model.t(StrKey.mockhint)) · \(model.text(AppStr.mockSpeed))")
                        .font(.caption)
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
                .padding(8)
                .frame(maxWidth: 300)
                .background(ThemeColors.panel, in: RoundedRectangle(cornerRadius: 12))
            }
            Button {
                open.toggle()
            } label: {
                Text("🏃 \(Formatters.speed(speed)) \(open ? "▾" : "▴")")
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(c.warning)
                    .padding(.horizontal, 14)
                    .frame(minHeight: 48)
                    .background(ThemeColors.panel, in: Capsule())
                    .overlay(Capsule().stroke(c.warning, lineWidth: 1))
            }
            .buttonStyle(.plain)
            .accessibilityLabel("\(model.text(AppStr.mockSpeed)): \(Formatters.speed(speed))")
            .accessibilityIdentifier("run.mock.speed")
        }
    }
}
