// Màn hình chính: ví EXP, số liệu lần chạy, phiên dở dang, chọn preset / độ khó / GPS thật hay giả lập, nút BẮT ĐẦU.
import SwiftUI
import ZombieCore

struct HomeView: View {
    @Environment(AppModel.self) private var model
    @Environment(RunStarter.self) private var starter
    @Environment(WatchBridge.self) private var watch
    let onHistory: () -> Void
    let onSettings: () -> Void

    var body: some View {
        let c = model.colors
        let prefs = model.prefs
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                header
                Text(model.t(StrKey.tagline)).foregroundStyle(c.muted)
                if watch.watchSoloActive {
                    Text("⌚ " + model.ios(.watchSoloWarning))
                        .font(.callout)
                        .foregroundStyle(c.warning)
                }
                if let snap = model.saved {
                    resumeCard(snap)
                }
                if let n = model.notice {
                    Text(n).foregroundStyle(c.warning)
                }
                Text(statsLine).font(.subheadline).foregroundStyle(c.muted)
                walletCard
                presetGrid
                if prefs.preset == PresetId.custom {
                    CustomEditor()
                }
                SectionLabel(text: model.t(StrKey.difficulty))
                HStack(spacing: 8) {
                    ForEach(GameSetup.difficulties, id: \.self) { d in
                        ChoiceButton(label: model.t(Labels.difficulty(d)), selected: d == prefs.difficulty) {
                            model.updatePrefs { $0.difficulty = d }
                        }
                    }
                }
                Text(model.t(Labels.difficultyDesc(prefs.difficulty))).font(.footnote).foregroundStyle(c.muted)
                ToggleRow(label: model.t(StrKey.modemock), desc: model.ios(.mockDesc), isOn: prefs.mock) { on in
                    model.updatePrefs { $0.mock = on }
                }
                .accessibilityIdentifier("home.mock")
                startButton
            }
            .padding(20)
        }
        .task(id: model.notice) {
            // Thông báo (ví dụ "đã lưu phiên dở vào lịch sử") tự ẩn sau 6 s.
            guard model.notice != nil else { return }
            try? await Task.sleep(nanoseconds: 6_000_000_000)
            if !Task.isCancelled {
                model.controller.clearNotice()
                model.refresh()
            }
        }
    }

    private var header: some View {
        let c = model.colors
        return HStack {
            Text(model.t(StrKey.appname))
                .font(.system(size: 32, weight: .heavy))
                .foregroundStyle(c.accent)
                .lineLimit(1)
                .minimumScaleFactor(0.6)
                .accessibilityAddTraits(.isHeader)
            Spacer()
            Button(model.t(StrKey.history), action: onHistory)
                .foregroundStyle(c.accent)
                .frame(minHeight: 44)
                .accessibilityIdentifier("home.history")
            Button(action: onSettings) {
                Image(systemName: "gearshape.fill").font(.title3)
            }
            .foregroundStyle(c.accent)
            .frame(minWidth: 44, minHeight: 44)
            .accessibilityLabel(model.t(StrKey.settings))
            .accessibilityIdentifier("home.settings")
        }
    }

    private var statsLine: String {
        let runs = model.runs
        if runs.isEmpty { return model.t(StrKey.homenoruns) }
        var total = 0.0
        var survived = 0
        for r in runs {
            total += r.distanceM
            if r.result == RunResult.survived { survived += 1 }
        }
        return model.t(StrKey.homestats, [
            "runs": String(runs.count),
            "dist": Formatters.distance(total),
            "survived": String(survived),
        ])
    }

    private func resumeCard(_ snap: SessionSnapshot) -> some View {
        let c = model.colors
        return CardView {
            Text(model.t(StrKey.resumetitle)).font(.headline).foregroundStyle(c.text)
            Text(model.t(StrKey.resumebody, [
                "time": Formatters.duration(snap.elapsedS),
                "dist": Formatters.distance(snap.distanceM),
            ]))
            .foregroundStyle(c.muted)
            HStack(spacing: 8) {
                OutlineButton(title: model.t(StrKey.resumeno)) {
                    model.controller.discardSaved()
                    model.refresh()
                }
                .accessibilityIdentifier("home.resume.discard")
                FilledButton(title: model.t(StrKey.resumeyes), height: 52) { starter.resume(model) }
                    .accessibilityIdentifier("home.resume")
            }
        }
    }

    private var walletCard: some View {
        let c = model.colors
        return CardView {
            HStack {
                Text(model.text(AppStr.expWallet)).font(.headline).foregroundStyle(c.text)
                Spacer()
                Text("🧟 EXP \(model.wallet)")
                    .font(.system(size: 22, weight: .heavy))
                    .foregroundStyle(c.accent)
            }
            .accessibilityElement(children: .combine)
            Text(model.text(AppStr.expHomeHint)).font(.footnote).foregroundStyle(c.muted)
        }
    }

    private var presetGrid: some View {
        let prefs = model.prefs
        let cols = [GridItem(.flexible(), spacing: 8), GridItem(.flexible(), spacing: 8)]
        return LazyVGrid(columns: cols, spacing: 8) {
            ForEach(GameSetup.presetOrder, id: \.self) { id in
                PresetCard(
                    title: model.t(Labels.preset(id)),
                    desc: model.t(Labels.presetDesc(id)),
                    summary: model.summary(GameSetup.values(id, prefs: prefs)),
                    selected: prefs.preset == id
                ) {
                    model.updatePrefs { $0.preset = id }
                }
            }
        }
    }

    private var startButton: some View {
        let prefs = model.prefs
        let sub = model.summary(GameSetup.current(prefs)) + " · " + model.t(Labels.difficulty(prefs.difficulty))
        return FilledButton(title: model.t(StrKey.start), subtitle: sub, height: 72) {
            starter.start(model)
        }
        .accessibilityIdentifier("home.start")
        .padding(.top, 6)
    }
}

/// Thẻ preset (walk / jog / run / custom); viền accent khi đang chọn (dễ thấy dưới nắng).
struct PresetCard: View {
    @Environment(AppModel.self) private var model
    let title: String
    let desc: String
    let summary: String
    let selected: Bool
    let action: () -> Void

    var body: some View {
        let c = model.colors
        Button(action: action) {
            VStack(alignment: .leading, spacing: 4) {
                Text(title).font(.headline).foregroundStyle(selected ? c.accent : c.text)
                Text(desc).font(.caption).foregroundStyle(c.muted).lineLimit(3)
                Text(summary).font(.caption).foregroundStyle(c.text).lineLimit(2)
            }
            .frame(maxWidth: .infinity, minHeight: 96, alignment: .topLeading)
            .padding(12)
            .background(selected ? c.surfaceRaised : c.surface, in: RoundedRectangle(cornerRadius: 14))
            .overlay(RoundedRectangle(cornerRadius: 14).stroke(selected ? c.accent : Color.clear, lineWidth: 2))
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? AccessibilityTraits.isSelected : AccessibilityTraits())
    }
}

/// Sửa preset "custom": số zombie, tốc độ zombie, thời lượng.
struct CustomEditor: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let c = model.colors
        let v = model.prefs.custom
        CardView {
            Text("\(model.t(StrKey.hordesize)): \(v.hordeSize)").foregroundStyle(c.text)
            Slider(value: Binding(
                get: { Double(v.hordeSize) },
                set: { x in
                    let n = Int32(max(1, min(40, Int(x.rounded()))))
                    model.updatePrefs { d in
                        d.custom = PresetValues(hordeSize: n, zombieSpeedKmh: d.custom.zombieSpeedKmh, durationMin: d.custom.durationMin)
                    }
                }
            ), in: 1...40, step: 1)
            .tint(c.accent)
            Text("\(model.t(StrKey.zombiespeed)): \(Formatters.jsNumber(v.zombieSpeedKmh)) km/h").foregroundStyle(c.text)
            Slider(value: Binding(
                get: { v.zombieSpeedKmh },
                set: { x in
                    let s = max(2.0, min(12.0, (x * 2).rounded() / 2))
                    model.updatePrefs { d in
                        d.custom = PresetValues(hordeSize: d.custom.hordeSize, zombieSpeedKmh: s, durationMin: d.custom.durationMin)
                    }
                }
            ), in: 2...12, step: 0.5)
            .tint(c.accent)
            Text(model.t(StrKey.duration)).foregroundStyle(c.text)
            HStack(spacing: 6) {
                ForEach(GameSetup.durationOptions, id: \.self) { m in
                    ChoiceButton(label: model.t(StrKey.minutes, ["n": String(m)]), selected: v.durationMin == m) {
                        model.updatePrefs { d in
                            d.custom = PresetValues(hordeSize: d.custom.hordeSize, zombieSpeedKmh: d.custom.zombieSpeedKmh, durationMin: m)
                        }
                    }
                }
            }
        }
    }
}

/// Khoá chuỗi theo giá trị enum của core.
enum Labels {
    static func difficulty(_ d: Difficulty?) -> StrKey {
        if d == Difficulty.easy { return StrKey.diffeasy }
        if d == Difficulty.normal { return StrKey.diffnormal }
        return StrKey.diffhard
    }

    static func difficultyDesc(_ d: Difficulty) -> StrKey {
        if d == Difficulty.easy { return StrKey.diffeasydesc }
        if d == Difficulty.normal { return StrKey.diffnormaldesc }
        return StrKey.diffharddesc
    }

    static func preset(_ p: PresetId) -> StrKey {
        if p == PresetId.walk { return StrKey.presetwalk }
        if p == PresetId.jog { return StrKey.presetjog }
        if p == PresetId.run { return StrKey.presetrun }
        return StrKey.presetcustom
    }

    static func presetDesc(_ p: PresetId) -> StrKey {
        if p == PresetId.walk { return StrKey.presetwalkdesc }
        if p == PresetId.jog { return StrKey.presetjogdesc }
        if p == PresetId.run { return StrKey.presetrundesc }
        return StrKey.presetcustomdesc
    }

    static func result(_ r: RunResult) -> StrKey {
        if r == RunResult.survived { return StrKey.resultsurvived }
        if r == RunResult.caught { return StrKey.resultcaught }
        return StrKey.resultaborted
    }
}
