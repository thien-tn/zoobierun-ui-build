// FeedbackPort: rung + bíp.
// iPhone: CoreHaptics (mẫu ms bật/tắt của FEEDBACK_CONFIG.vibrate dựng thành sự kiện liên tục), dự phòng
// UIImpactFeedbackGenerator khi máy không hỗ trợ CoreHaptics. Đồng hồ: WKInterfaceDevice.play(WKHapticType).
// Bíp: sóng sin tạo một lần thành WAV trong RAM, phát bằng AVAudioPlayer (trộn với nhạc, không làm nhỏ nhạc).
import AVFoundation
import Foundation
import ZombieCore
#if os(iOS)
import CoreHaptics
import UIKit
#elseif os(watchOS)
import WatchKit
#endif

final class Haptics: NSObject, FeedbackPort {
    #if os(iOS)
    private var engine: CHHapticEngine?
    private let supportsHaptics: Bool = CHHapticEngine.capabilitiesForHardware().supportsHaptics
    #endif
    private let tones = ToneBank()

    /// Mẫu rung theo tên (FEEDBACK_CONFIG.vibrate của core).
    private static let patterns: [String: [Int64]] = [
        "warning": [120],
        "approach": [200, 120, 200],
        "danger": [400, 120, 400, 120, 400],
        "caught": [1000],
        "survived": [150, 80, 150, 80, 400],
    ]

    // MARK: - FeedbackPort

    func vibrate(kind: String) {
        #if os(watchOS)
        WKInterfaceDevice.current().play(Haptics.watchHaptic(kind))
        #else
        let p = Haptics.patterns[kind] ?? [120]
        playPattern(p, intensity: kind == "danger" || kind == "caught" ? 1.0 : 0.8)
        #endif
    }

    // CONTRACT: List<Long> của Kotlin sang Swift là [KotlinLong] (phần tử boxed), không phải [Int64].
    func vibratePattern(pattern: [KotlinLong]) {
        let p: [Int64] = pattern.map { $0.int64Value }
        #if os(watchOS)
        // Đồng hồ: không có rung theo ms. Một nhịp ngắn (tick radar 15 ms, EXP 18 ms) = "click" nhẹ;
        // mẫu nhiều nhịp (vật phẩm) = "success".
        if p.count == 1 && p[0] <= 30 {
            WKInterfaceDevice.current().play(.click)
        } else if !p.isEmpty {
            WKInterfaceDevice.current().play(.success)
        }
        #else
        playPattern(p, intensity: 0.7)
        #endif
    }

    func beep(kind: String) {
        switch kind {
        case "go":
            tones.play(freq: 880, ms: 350)
        case "count":
            tones.play(freq: 660, ms: 150)
        default:
            tones.play(freq: 880, ms: 90)
        }
    }

    // MARK: - Đồng hồ

    #if os(watchOS)
    static func watchHaptic(_ kind: String) -> WKHapticType {
        switch kind {
        case "warning": return .notification
        case "approach": return .directionUp
        case "danger": return .failure
        case "caught": return .failure
        case "survived": return .success
        default: return .click
        }
    }
    #endif

    // MARK: - iPhone

    #if os(iOS)
    private func playPattern(_ pattern: [Int64], intensity: Float) {
        guard !pattern.isEmpty else { return }
        if !supportsHaptics {
            let style: UIImpactFeedbackGenerator.FeedbackStyle = intensity >= 0.9 ? .heavy : .medium
            let g = UIImpactFeedbackGenerator(style: style)
            g.impactOccurred()
            return
        }
        do {
            let eng = try ensureEngine()
            var events: [CHHapticEvent] = []
            var t: Double = 0
            for (i, ms) in pattern.enumerated() {
                let d = Double(max(0, ms)) / 1000.0
                if i % 2 == 0 && d > 0 {
                    let params = [
                        CHHapticEventParameter(parameterID: .hapticIntensity, value: intensity),
                        CHHapticEventParameter(parameterID: .hapticSharpness, value: 0.5),
                    ]
                    events.append(CHHapticEvent(eventType: .hapticContinuous, parameters: params,
                                                relativeTime: t, duration: d))
                }
                t += d
            }
            let pat = try CHHapticPattern(events: events, parameters: [])
            let player = try eng.makePlayer(with: pat)
            try player.start(atTime: CHHapticTimeImmediate)
        } catch {
            UIImpactFeedbackGenerator(style: .heavy).impactOccurred()
        }
    }

    private func ensureEngine() throws -> CHHapticEngine {
        if let e = engine {
            try e.start()
            return e
        }
        let e = try CHHapticEngine()
        e.playsHapticsOnly = true
        // Hệ thống tự dừng engine khi app vào nền / rảnh: lần sau start lại.
        e.isAutoShutdownEnabled = true
        e.resetHandler = { [weak self] in
            self?.engine = nil
        }
        try e.start()
        engine = e
        return e
    }
    #endif
}

/// Bíp sin ngắn: tạo WAV PCM 16-bit trong RAM một lần cho mỗi (tần số, độ dài), phát bằng AVAudioPlayer.
final class ToneBank: NSObject, AVAudioPlayerDelegate {
    private var cache: [String: Data] = [:]
    private var players: [AVAudioPlayer] = []
    private let sampleRate: Int = 22_050
    private let gain: Double = 0.25

    override init() {
        super.init()
        // Bị gián đoạn (cuộc gọi, Siri): AVAudioPlayer không gọi didFinish; bỏ các player đang dở, AudioSessionManager
        // tự đặt lại bộ đếm người dùng sau khi gọi các handler này.
        AudioSessionManager.shared.onInterrupted.append { [weak self] in
            guard let self = self else { return }
            for p in self.players {
                p.delegate = nil
                p.stop()
            }
            self.players.removeAll()
        }
    }

    func play(freq: Int, ms: Int) {
        let key = "\(freq)-\(ms)"
        let data: Data
        if let d = cache[key] {
            data = d
        } else {
            data = makeWav(freq: Double(freq), ms: ms)
            cache[key] = data
        }
        guard AudioSessionManager.shared.begin(voice: false) else {
            AudioSessionManager.shared.end(voice: false)
            return
        }
        do {
            let p = try AVAudioPlayer(data: data)
            p.delegate = self
            players.append(p)
            if !p.play() {
                finish(p)
            }
        } catch {
            AudioSessionManager.shared.end(voice: false)
        }
    }

    func audioPlayerDidFinishPlaying(_ player: AVAudioPlayer, successfully flag: Bool) {
        DispatchQueue.main.async { [weak self] in
            self?.finish(player)
        }
    }

    private func finish(_ p: AVAudioPlayer) {
        if let i = players.firstIndex(where: { $0 === p }) {
            players.remove(at: i)
            AudioSessionManager.shared.end(voice: false)
        }
    }

    private func makeWav(freq: Double, ms: Int) -> Data {
        let n = max(1, sampleRate * ms / 1000)
        let fade = min(n / 4, sampleRate / 200) // ~5 ms vào/ra để không "tách"
        var pcm = Data(capacity: n * 2)
        for i in 0..<n {
            var env = 1.0
            if fade > 0 {
                if i < fade { env = Double(i) / Double(fade) }
                if i > n - fade { env = Double(n - i) / Double(fade) }
            }
            let v = sin(2.0 * Double.pi * freq * Double(i) / Double(sampleRate)) * gain * env
            var s = Int16(max(-1.0, min(1.0, v)) * 32_767.0).littleEndian
            withUnsafeBytes(of: &s) { pcm.append(contentsOf: $0) }
        }
        var out = Data()
        func u32(_ x: UInt32) { var v = x.littleEndian; withUnsafeBytes(of: &v) { out.append(contentsOf: $0) } }
        func u16(_ x: UInt16) { var v = x.littleEndian; withUnsafeBytes(of: &v) { out.append(contentsOf: $0) } }
        out.append(contentsOf: Array("RIFF".utf8))
        u32(UInt32(36 + pcm.count))
        out.append(contentsOf: Array("WAVE".utf8))
        out.append(contentsOf: Array("fmt ".utf8))
        u32(16)
        u16(1) // PCM
        u16(1) // mono
        u32(UInt32(sampleRate))
        u32(UInt32(sampleRate * 2))
        u16(2)
        u16(16)
        out.append(contentsOf: Array("data".utf8))
        u32(UInt32(pcm.count))
        out.append(pcm)
        return out
    }
}
