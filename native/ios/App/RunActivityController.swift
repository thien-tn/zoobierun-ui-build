// Live Activity của phiên chạy: thẻ trên màn hình khoá + Dynamic Island (thời gian còn lại, quãng đường, mức đe doạ,
// zombie gần nhất). Tương đương thông báo thường trực của RunService bên Android. Không có nút bấm: chạm = mở app.
// Tiết kiệm pin:
// - thời gian còn lại do hệ thống tự đếm (endsAt), app KHÔNG cập nhật mỗi giây;
// - cập nhật ngay khi đổi pha / mức đe doạ / dòng trạng thái; các thay đổi nhỏ khác (quãng đường, khoảng cách zombie)
//   gộp lại, tối đa một lần mỗi [minIntervalS] giây;
// - không dùng push (pushType nil), không cần máy chủ.
// Người dùng tắt Live Activities trong Cài đặt → không làm gì, app chạy như cũ.
import ActivityKit
import Foundation
import UIKit
import ZombieCore

@MainActor
final class RunActivityController {
    private weak var model: AppModel?
    private var activity: Activity<RunActivityAttributes>?
    private var lastState: RunActivityAttributes.ContentState?
    private var lastUpdate = Date.distantPast
    /// Xâu chuỗi các lệnh gọi async để hệ thống nhận đúng thứ tự.
    private var chain: Task<Void, Never>?
    private let minIntervalS: TimeInterval = 20

    init(model: AppModel) {
        self.model = model
        // Thẻ còn sót từ lần chạy app trước (app bị tắt giữa phiên): nhận lại để cập nhật / đóng.
        activity = Activity<RunActivityAttributes>.activities.first
        model.stateHooks.append { [weak self] in self?.sync() }
        // Thẻ chỉ tạo được khi app ở trước: phiên bắt đầu lúc app ở nền (lệnh từ đồng hồ) thì tạo khi app trở lại.
        NotificationCenter.default.addObserver(
            forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated { self?.sync() }
        }
        sync()
    }

    /// Đồng bộ thẻ với trạng thái phiên. Gọi trên main mỗi khi trạng thái đổi (cả khi app ở nền) và khi app trở lại trước.
    func sync() {
        // Demo cho ảnh chụp / test giao diện (bản debug) không tạo thẻ.
        guard let model = model, model.demoName == nil else { return }
        let v = model.controller.view
        let phase = v?.phase.id ?? "idle"
        let live = phase == "arming" || phase == "running" || phase == "paused"
        guard let v = v, live else {
            finish(v)
            return
        }
        let state = makeState(model, v, phase: phase)
        if activity == nil {
            start(model, state)
            return
        }
        guard let last = lastState else {
            push(state)
            return
        }
        if state == last { return }
        let urgent = state.phase != last.phase || state.threat != last.threat || state.headline != last.headline
        if urgent || Date().timeIntervalSince(lastUpdate) >= minIntervalS {
            push(state)
        }
    }

    // MARK: - Nội bộ

    private func start(_ model: AppModel, _ state: RunActivityAttributes.ContentState) {
        // Chỉ tạo được khi app đang ở trước; ở nền thì chờ tới khi app trở lại (didBecomeActive).
        guard UIApplication.shared.applicationState == .active,
              ActivityAuthorizationInfo().areActivitiesEnabled else { return }
        let attrs = RunActivityAttributes(appName: model.t(StrKey.appname))
        do {
            activity = try Activity.request(
                attributes: attrs,
                content: ActivityContent(state: state, staleDate: nil),
                pushType: nil
            )
            lastState = state
            lastUpdate = Date()
        } catch {
            NSLog("Live Activity: không tạo được (%@)", error.localizedDescription)
        }
    }

    private func push(_ state: RunActivityAttributes.ContentState) {
        guard let a = activity else { return }
        lastState = state
        lastUpdate = Date()
        let prev = chain
        chain = Task {
            await prev?.value
            await a.update(ActivityContent(state: state, staleDate: nil))
        }
    }

    /// Phiên đã xong / không còn phiên: đóng thẻ. Có kết quả thì giữ thẻ kết quả trên màn hình khoá thêm vài phút.
    private func finish(_ v: SessionView?) {
        guard let a = activity else { return }
        activity = nil
        var last = lastState
        lastState = nil
        var keepS: TimeInterval = 0
        if let model = model, let v = v, let record = v.result, var s = last {
            s.phase = "ended"
            s.endsAt = nil
            s.timeText = Formatters.duration(v.elapsedS)
            s.distanceText = Formatters.distance(v.distanceM)
            s.threat = record.result == RunResult.caught ? 3 : 0
            if record.result == RunResult.survived {
                s.headline = model.t(StrKey.resultsurvived)
            } else if record.result == RunResult.caught {
                s.headline = model.t(StrKey.resultcaught)
            } else {
                s.headline = model.t(StrKey.resultaborted)
            }
            s.detail = ""
            last = s
            keepS = 300
        }
        let prev = chain
        chain = Task {
            await prev?.value
            let policy: ActivityUIDismissalPolicy = keepS > 0 ? .after(Date().addingTimeInterval(keepS)) : .immediate
            if let f = last {
                await a.end(ActivityContent(state: f, staleDate: nil), dismissalPolicy: policy)
            } else {
                await a.end(nil, dismissalPolicy: .immediate)
            }
        }
    }

    private func makeState(_ model: AppModel, _ v: SessionView, phase: String) -> RunActivityAttributes.ContentState {
        let threat: Int
        var headline: String
        switch v.threat.id {
        case "warning":
            threat = 1
            headline = model.t(StrKey.threatwarning, ["n": String(v.pending.count)])
        case "approach":
            threat = 2
            headline = model.t(StrKey.threatapproach)
        case "danger":
            threat = 3
            headline = model.t(StrKey.threatdanger)
        case "caught":
            threat = 3
            headline = model.t(StrKey.threatcaught)
        default:
            threat = 0
            headline = model.t(StrKey.threatnone)
        }
        var detail = ""
        if let n = v.nearest {
            // Làm tròn 10 m: khoảng cách đổi từng mét không làm thẻ cập nhật liên tục.
            let m = max(10, Int((n.distanceM / 10).rounded()) * 10)
            detail = model.t(StrKey.nearest, [
                "kind": model.controller.kindName(k: n.kind),
                "m": String(m),
                "dir": model.dirText(n.dir),
            ])
        }
        var endsAt: Date? = nil
        if phase == "arming" {
            headline = model.t(StrKey.armingtitle)
            detail = ""
        } else if phase == "paused" {
            headline = model.t(v.pauseReason?.id == "auto" ? StrKey.autopaused : StrKey.paused)
            if v.pauseReason?.id == "permission" { detail = model.text(AppStr.locationLost) }
        } else {
            // Làm tròn tới 5 giây để hai lần tính liền nhau cho cùng một mốc (không coi là thay đổi).
            let end = Date().addingTimeInterval(max(0, v.remainingS)).timeIntervalSinceReferenceDate
            endsAt = Date(timeIntervalSinceReferenceDate: (end / 5).rounded() * 5)
        }
        // Quãng đường làm tròn 10 m khi dưới 1 km (trên 1 km đã là 0.01 km).
        let dist = v.distanceM < 1000 ? (v.distanceM / 10).rounded() * 10 : v.distanceM
        return RunActivityAttributes.ContentState(
            phase: phase,
            endsAt: endsAt,
            // Đang chạy: đồng hồ do hệ thống đếm; chuỗi này chỉ hiện khi đã quá endsAt.
            timeText: phase == "running" ? "00:00" : Formatters.duration(phase == "arming" ? v.durationS : v.remainingS),
            distanceText: Formatters.distance(dist),
            threat: phase == "running" ? threat : 0,
            headline: headline,
            detail: detail
        )
    }
}
