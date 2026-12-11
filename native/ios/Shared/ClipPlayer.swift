// ClipPlayerPort: phát chuỗi clip giọng AI thu sẵn (bundle voice/<lang>/<pack>/<id>.mp3) liền nhau bằng AVAudioPlayer,
// không có giọng máy (câu không có clip thì bỏ qua). Chuỗi mới thay chuỗi đang phát (cảnh báo mới quan trọng hơn):
// chuỗi cũ kết thúc với done(false). Mọi callback trên main thread.
import AVFoundation
import Foundation
import ZombieCore

final class ClipPlayer: NSObject, ClipPlayerPort, AVAudioPlayerDelegate {
    private let resources: BundleResources
    private var queue: [URL] = []
    private var player: AVAudioPlayer?
    private var pendingDone: DoneCallback?
    private var holdsSession = false

    init(resources: BundleResources) {
        self.resources = resources
        super.init()
        // Bị gián đoạn: AVAudioPlayer không gọi didFinish, nên tự dừng và báo done(false) để hàng đợi giọng không kẹt.
        AudioSessionManager.shared.onInterrupted.append { [weak self] in
            self?.stop()
        }
    }

    // MARK: - ClipPlayerPort

    func play(lang: String, pack: String, clipIds: [String], done: DoneCallback) {
        cancelCurrent()
        var urls: [URL] = []
        for id in clipIds {
            if let u = resources.fileURL("voice/\(lang)/\(pack)/\(id).mp3") {
                urls.append(u)
            }
        }
        if urls.isEmpty || !acquireSession() {
            done.done(ok: false)
            return
        }
        pendingDone = done
        queue = urls
        playNext()
    }

    func stop() {
        cancelCurrent()
    }

    // MARK: - Nội bộ

    private func acquireSession() -> Bool {
        if holdsSession { return true }
        holdsSession = AudioSessionManager.shared.begin(voice: true)
        if !holdsSession {
            AudioSessionManager.shared.end(voice: true)
        }
        return holdsSession
    }

    private func releaseSession() {
        if holdsSession {
            holdsSession = false
            AudioSessionManager.shared.end(voice: true)
        }
    }

    /// Dừng chuỗi đang phát (nếu có) và báo done(false) cho nó. Không nhả phiên âm thanh nếu sắp phát tiếp.
    private func cancelCurrent() {
        queue.removeAll()
        if let p = player {
            p.delegate = nil
            p.stop()
            player = nil
        }
        complete(false)
    }

    private func playNext() {
        guard !queue.isEmpty else {
            player = nil
            complete(true)
            return
        }
        let url = queue.removeFirst()
        do {
            let p = try AVAudioPlayer(contentsOf: url)
            p.delegate = self
            player = p
            if !p.play() {
                playNext()
            }
        } catch {
            // Clip hỏng: bỏ qua, phát clip kế.
            playNext()
        }
    }

    private func complete(_ ok: Bool) {
        let d = pendingDone
        pendingDone = nil
        if d != nil || player == nil {
            releaseSession()
        }
        d?.done(ok: ok)
    }

    // MARK: - AVAudioPlayerDelegate

    func audioPlayerDidFinishPlaying(_ player: AVAudioPlayer, successfully flag: Bool) {
        DispatchQueue.main.async { [weak self] in
            guard let self = self, self.player === player else { return }
            self.playNext()
        }
    }

    func audioPlayerDecodeErrorDidOccur(_ player: AVAudioPlayer, error: Error?) {
        DispatchQueue.main.async { [weak self] in
            guard let self = self, self.player === player else { return }
            self.playNext()
        }
    }
}
