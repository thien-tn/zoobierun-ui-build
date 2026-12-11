// Hiệu ứng một lần trên màn hình chạy (theo AppModel.fx): +1 EXP bay lên, băng phủ viền (FREEZE), gợn sóng (DECOY),
// chớp sáng (SMITE), chớp + rung màn hình (BOMB). Mỗi hiệu ứng ≤ 1,5 s rồi tự xoá; không có vòng lặp liên tục.
// Hệ thống bật Giảm chuyển động: chỉ hiện câu báo, không hoạt ảnh.
import SwiftUI
import UIKit
import ZombieCore

struct RunEffectsLayer: View {
    @Environment(AppModel.self) private var model
    @State private var active: FxEvent? = nil
    @State private var progress: Double = 0

    var body: some View {
        ZStack {
            if let fx = active {
                effect(fx)
            }
        }
        .allowsHitTesting(false)
        .onChange(of: model.fx) { _, fx in
            guard let fx = fx else { return }
            start(fx)
        }
    }

    private func start(_ fx: FxEvent) {
        let reduce = UIAccessibility.isReduceMotionEnabled
        active = fx
        progress = 0
        if !reduce {
            withAnimation(.easeOut(duration: 1.2)) { progress = 1 }
        } else {
            progress = 1
        }
        if let label = fx.label {
            model.flash(label, seconds: 2.5)
        }
        let seq = fx.seq
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.4) {
            if active?.seq == seq { active = nil }
        }
    }

    @ViewBuilder
    private func effect(_ fx: FxEvent) -> some View {
        let c = model.colors
        switch fx.kind {
        case .exp:
            Text(model.text(AppStr.expGained))
                .font(.system(size: 28, weight: .heavy))
                .foregroundStyle(c.accent)
                .offset(y: -60 - 80 * progress)
                .opacity(1 - progress)
        case .freeze:
            // Viền băng mờ dần.
            Rectangle()
                .strokeBorder(ThemeColors.ice.opacity(0.8 * (1 - progress)), lineWidth: 36)
                .blur(radius: 16)
                .ignoresSafeArea()
        case .decoy:
            Circle()
                .stroke(c.warning.opacity(1 - progress), lineWidth: 4)
                .frame(width: 60 + 300 * progress, height: 60 + 300 * progress)
        case .smite:
            Circle()
                .fill(Color.white.opacity(0.7 * (1 - progress)))
                .frame(width: 40 + 160 * progress, height: 40 + 160 * progress)
        case .bomb:
            ZStack {
                Color(rgb: 0xFFC45B).opacity(0.55 * (1 - progress)).ignoresSafeArea()
                Circle()
                    .stroke(Color.white.opacity(1 - progress), lineWidth: 6)
                    .frame(width: 80 + 600 * progress, height: 80 + 600 * progress)
            }
            .offset(x: CGFloat(14 * sin(progress * 30) * (1 - progress)))
        case .caught:
            c.danger.opacity(0.5 * (1 - progress)).ignoresSafeArea()
        case .survived:
            EmptyView()
        }
    }
}

/// Chớp màu toàn màn hình một lần (bị bắt).
struct FlashView: View {
    let color: Color
    @State private var on = true

    var body: some View {
        color.opacity(on ? 0.5 : 0)
            .ignoresSafeArea()
            .onAppear {
                withAnimation(.easeOut(duration: 0.7)) { on = false }
            }
    }
}

/// Pháo giấy một lần (sống sót): ~60 mảnh rơi trong 2 s, vẽ bằng Canvas theo TimelineView rồi dừng hẳn.
struct ConfettiView: View {
    private struct Piece {
        let x0: Double
        let vx: Double
        let vy: Double
        let spin: Double
        let color: Color
        let w: Double
    }

    @State private var start = Date()
    @State private var done = false
    private let pieces: [Piece] = ConfettiView.makePieces()
    private let duration: Double = 2.2

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30.0, paused: done)) { tl in
            Canvas { ctx, size in
                let t = tl.date.timeIntervalSince(start)
                if t > duration { return }
                for p in pieces {
                    let x = (p.x0 + p.vx * t) * Double(size.width)
                    let y = (-0.05 + p.vy * t + 0.5 * t * t * 0.35) * Double(size.height)
                    var g = ctx
                    g.translateBy(x: CGFloat(x), y: CGFloat(y))
                    g.rotate(by: .radians(p.spin * t))
                    let rect = CGRect(x: -p.w / 2, y: -p.w / 4, width: p.w, height: p.w / 2)
                    g.fill(Path(rect), with: .color(p.color.opacity(max(0, 1 - t / duration))))
                }
            }
        }
        .ignoresSafeArea()
        .onAppear {
            start = Date()
            DispatchQueue.main.asyncAfter(deadline: .now() + duration + 0.1) { done = true }
        }
    }

    private static func makePieces() -> [Piece] {
        let colors: [Color] = [Color(rgb: 0xBCFF36), Color(rgb: 0xFFC45B), Color(rgb: 0x4FC3FF),
                               Color(rgb: 0xFF6068), Color(rgb: 0xC084FC)]
        var out: [Piece] = []
        for i in 0..<60 {
            out.append(Piece(
                x0: Double.random(in: 0...1),
                vx: Double.random(in: -0.08...0.08),
                vy: Double.random(in: 0.15...0.45),
                spin: Double.random(in: -8...8),
                color: colors[i % colors.count],
                w: Double.random(in: 6...12)
            ))
        }
        return out
    }
}
