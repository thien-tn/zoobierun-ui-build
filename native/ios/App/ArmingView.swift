// Chờ GPS (ARMING) và lớp phủ đếm ngược 3-2-1-CHẠY.
import SwiftUI
import ZombieCore

struct ArmingView: View {
    @Environment(AppModel.self) private var model
    @Environment(RunStarter.self) private var starter

    var body: some View {
        let c = model.colors
        let v = model.view
        let ready = v?.fix != nil
        let acc: Double? = v?.fix?.accuracy ?? v?.rawAccuracy?.doubleValue
        let mock = v?.mock ?? false
        VStack(spacing: 16) {
            Spacer()
            if mock {
                Text(model.t(StrKey.modemock)).font(.headline).foregroundStyle(c.warning)
            }
            if !ready {
                ProgressView().tint(c.accent).scaleEffect(1.4)
            }
            Text(model.t(ready ? StrKey.armingstartnow : StrKey.armingtitle))
                .font(.system(size: 26, weight: .heavy))
                .foregroundStyle(ready ? c.accent : c.text)
                .multilineTextAlignment(.center)
            if let a = acc, a.isFinite {
                Text(model.t(ready ? StrKey.armingaccuracy : StrKey.armingaccuracypoor, ["m": String(Int(a.rounded()))]))
                    .foregroundStyle(c.muted)
            }
            if !mock {
                Text(model.t(StrKey.armingtip)).foregroundStyle(c.muted).multilineTextAlignment(.center)
                if starter.coarseOnly {
                    Text(model.text(AppStr.coarseOnly)).foregroundStyle(c.warning).multilineTextAlignment(.center)
                }
                if let gps = v?.gps, gps != GpsStatus.waiting, let err = model.controller.gpsMessage() {
                    Text(err).foregroundStyle(c.warning).multilineTextAlignment(.center)
                }
            }
            Spacer()
            HStack(spacing: 12) {
                OutlineButton(title: model.t(StrKey.armingcancel), height: 56) {
                    model.controller.cancelArming()
                    model.refresh()
                }
                .accessibilityIdentifier("arming.cancel")
                FilledButton(title: model.t(StrKey.armingstartnow), color: ready ? c.accent : c.outline) {
                    guard ready else { return }
                    model.controller.startCountdown()
                    model.refresh()
                }
                .disabled(!ready)
                .accessibilityIdentifier("arming.go")
            }
        }
        .padding(24)
    }
}

struct CountdownOverlay: View {
    @Environment(AppModel.self) private var model
    let n: Int

    var body: some View {
        ZStack {
            Color(argb: 0xCC08_0B0E).ignoresSafeArea()
            Text(n > 0 ? String(n) : model.t(StrKey.countdowngo))
                .font(.system(size: n > 0 ? 120 : 64, weight: .heavy))
                .foregroundStyle(n > 0 ? model.colors.text : model.colors.accent)
                .accessibilityAddTraits(.updatesFrequently)
        }
        // Chặn chạm xuyên xuống nút Huỷ / Bắt đầu ngay của màn hình chờ GPS.
        .contentShape(Rectangle())
        .onTapGesture {}
        .accessibilityIdentifier("countdown")
    }
}
