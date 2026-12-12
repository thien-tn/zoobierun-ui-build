// Quản lý AVAudioSession dùng chung cho giọng nói (ClipPlayer) và tiếng bíp (Haptics.beep).
// Giọng nói: .playback + .duckOthers + .interruptSpokenAudioAndMixWithOthers (nhạc của người chạy nhỏ lại, podcast tạm
// dừng) giống AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK của VoicePlayer Android. Bíp: chỉ .mixWithOthers (không làm nhỏ nhạc
// mỗi lần bíp radar). Rảnh [idleDeactivateS] thì setActive(false, .notifyOthersOnDeactivation) để nhạc to lại.
import AVFoundation
import Foundation

final class AudioSessionManager {
    static let shared = AudioSessionManager()

    private var voiceUsers = 0
    private var beepUsers = 0
    private var active = false
    private var currentVoiceMode: Bool?
    private var idleWork: DispatchWorkItem?
    private let idleDeactivateS: Double = 1.2

    /// Gọi (trên main) khi hệ thống lấy mất phiên âm thanh (cuộc gọi, Siri...): người phát đang chạy phải dừng và báo xong.
    var onInterrupted: [() -> Void] = []

    private init() {
        NotificationCenter.default.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { [weak self] n in
            let raw = n.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt
            if raw == AVAudioSession.InterruptionType.began.rawValue {
                self?.sessionLost()
            }
        }
    }

    /// Như VoicePlayer Android khi mất audio focus: dừng phát, coi phiên là đã tắt để lần begin() sau kích hoạt lại
    /// (trước đây cờ `active` vẫn true nên sau cuộc gọi không bao giờ setActive(true) nữa).
    private func sessionLost() {
        idleWork?.cancel()
        idleWork = nil
        active = false
        currentVoiceMode = nil
        for h in onInterrupted { h() }
        // Player bị gián đoạn không gọi didFinish (bíp của ToneBank): không ai end() nữa. Đặt lại bộ đếm để lần
        // begin()/end() sau còn hẹn tắt phiên (nhạc của người chạy to lại); end() đã chặn không cho âm.
        voiceUsers = 0
        beepUsers = 0
    }

    /// Bắt đầu dùng âm thanh. [voice] = giọng nói (ducking). Trả false nếu không kích hoạt được (đang có cuộc gọi...).
    @discardableResult
    func begin(voice: Bool) -> Bool {
        idleWork?.cancel()
        idleWork = nil
        if voice {
            voiceUsers += 1
        } else {
            beepUsers += 1
        }
        let wantVoice = voiceUsers > 0
        let session = AVAudioSession.sharedInstance()
        do {
            if currentVoiceMode != wantVoice {
                if wantVoice {
                    try session.setCategory(.playback, mode: .default,
                                            options: [.duckOthers, .interruptSpokenAudioAndMixWithOthers])
                } else {
                    try session.setCategory(.playback, mode: .default, options: [.mixWithOthers])
                }
                currentVoiceMode = wantVoice
            }
            if !active {
                try session.setActive(true, options: [])
                active = true
            }
            return true
        } catch {
            NSLog("AudioSession: không kích hoạt được: %@", String(describing: error))
            return false
        }
    }

    /// Kết thúc một lần dùng (cân với begin). Khi không còn ai dùng: hẹn tắt phiên âm thanh sau một quãng rảnh.
    func end(voice: Bool) {
        if voice {
            voiceUsers = max(0, voiceUsers - 1)
        } else {
            beepUsers = max(0, beepUsers - 1)
        }
        if voiceUsers + beepUsers > 0 { return }
        idleWork?.cancel()
        let work = DispatchWorkItem { [weak self] in
            self?.deactivateNow()
        }
        idleWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + idleDeactivateS, execute: work)
    }

    private func deactivateNow() {
        idleWork = nil
        if voiceUsers + beepUsers > 0 || !active { return }
        do {
            try AVAudioSession.sharedInstance().setActive(false, options: [.notifyOthersOnDeactivation])
        } catch {
            // Có thể lỗi nếu còn player đang chạy: lần sau thử lại.
        }
        active = false
        currentVoiceMode = nil
    }
}
