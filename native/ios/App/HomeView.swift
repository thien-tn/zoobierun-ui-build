// Trang chủ kiểu mới (cùng thiết kế với Android ui/Home.kt): thẻ chế độ lớn có tranh, vuốt ngang để chọn. Mọi tính
// năng của bản cũ vẫn còn: phiên chạy dở, thông báo tạm, cảnh báo Apple Watch đang chạy riêng, thống kê, ví EXP (chạm
// ô EXP để xem bảng giá), 4 chế độ + tuỳ chỉnh, 3 độ khó kèm mô tả, GPS thật / Giả lập, nút BẮT ĐẦU.
import SwiftUI
import ZombieCore

struct HomeView: View {
    @Environment(AppModel.self) private var model
    @Environment(RunStarter.self) private var starter
    @Environment(WatchBridge.self) private var watch
    let onHistory: () -> Void
    let onSettings: () -> Void
    /// Thẻ đang đứng giữa (chỉ số trong GameSetup.presetOrder) = chế độ được chọn, lưu vào prefs.
    @State private var page: Int? = nil
    @State private var walletOpen = false

    var body: some View {
        VStack(spacing: 0) {
            GeometryReader { geo in
                let viewport = geo.size.height
                let cardWidth = max(120, geo.size.width - ZShape.side * 2)
                ScrollView {
                    // Ba cụm (đầu trang, thẻ chế độ, độ khó) dàn đều theo chiều cao màn hình: máy cao thì tranh cao
                    // hơn và khoảng trống chia đều; máy thấp hoặc có thêm thẻ (phiên dở, tuỳ chỉnh) thì cuộn.
                    VStack(spacing: 0) {
                        topGroup
                        Spacer(minLength: 12)
                        presetGroup(cardWidth: cardWidth, artHeight: artHeight(viewport: viewport, cardWidth: cardWidth))
                        Spacer(minLength: 12)
                        difficultyGroup
                    }
                    .padding(.top, 12)
                    .padding(.bottom, 8)
                    .frame(minHeight: viewport)
                }
                .scrollIndicators(.hidden)
            }
            bottomBar
        }
        .sheet(isPresented: $walletOpen) {
            WalletSheet(onClose: { walletOpen = false })
                .environment(model)
                .presentationDetents([.height(360)])
                .presentationDragIndicator(.visible)
                .presentationBackground(model.colors.surface)
                .preferredColorScheme(.dark)
        }
        .onAppear {
            page = presetIndex(model.prefs.preset)
        }
        .onChange(of: page) { _, p in
            guard let p = p, p >= 0, p < GameSetup.presetOrder.count else { return }
            let id = GameSetup.presetOrder[p]
            if id != model.prefs.preset {
                model.updatePrefs { $0.preset = id }
            }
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

    private func presetIndex(_ id: PresetId) -> Int {
        return GameSetup.presetOrder.firstIndex(of: id) ?? 0
    }

    private func artHeight(viewport: CGFloat, cardWidth: CGFloat) -> CGFloat {
        var reserved: CGFloat = 400
        if model.saved != nil { reserved += 150 }
        if model.notice != nil { reserved += 70 }
        if watch.watchSoloActive { reserved += 80 }
        return min(max(viewport - reserved, cardWidth * 0.5), cardWidth * 0.82)
    }

    private func select(_ id: PresetId) {
        let i = presetIndex(id)
        if UIAccessibility.isReduceMotionEnabled {
            page = i
        } else {
            withAnimation(.easeInOut(duration: 0.25)) { page = i }
        }
        if id != model.prefs.preset {
            model.updatePrefs { $0.preset = id }
        }
    }

    // MARK: - Cụm trên: đầu trang, thống kê, phiên dở, thông báo

    private var topGroup: some View {
        let c = model.colors
        return VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 8) {
                Text(model.t(StrKey.appname))
                    .font(ZFont.ui(28, .heavy))
                    .foregroundStyle(c.accent)
                    .lineLimit(1)
                    .minimumScaleFactor(0.6)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .accessibilityAddTraits(.isHeader)
                walletPill
                CircleIconButton(symbol: "clock", label: model.t(StrKey.history), action: onHistory)
                    .accessibilityIdentifier("home.history")
                CircleIconButton(symbol: "gearshape.fill", label: model.t(StrKey.settings), action: onSettings)
                    .accessibilityIdentifier("home.settings")
            }
            statsBlock
            if watch.watchSoloActive {
                WarnCard(text: model.ios(.watchSoloWarning))
            }
            if let snap = model.saved {
                resumeCard(snap)
            }
            if let n = model.notice {
                WarnCard(text: n)
            }
        }
        .padding(.horizontal, ZShape.side)
    }

    /// Ô EXP ở đầu trang: tia sét + số EXP trong ví; chạm để mở bảng "Ví EXP".
    private var walletPill: some View {
        let c = model.colors
        return Button {
            walletOpen = true
        } label: {
            HStack(spacing: 4) {
                Image(systemName: "bolt.fill").font(.system(size: 15, weight: .bold)).foregroundStyle(c.accent)
                Text("\(model.wallet)")
                    .font(ZFont.digits(18, .heavy))
                    .foregroundStyle(c.text)
                    .lineLimit(1)
            }
            .padding(.horizontal, 12)
            .frame(minHeight: 48)
            .background(c.surface, in: Capsule())
            .overlay(Capsule().stroke(c.outline, lineWidth: 1))
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(model.text(AppStr.expWallet)): \(model.wallet)")
        .accessibilityIdentifier("home.wallet")
    }

    private var statsBlock: some View {
        let c = model.colors
        let runs = model.runs
        return VStack(alignment: .leading, spacing: 2) {
            if runs.isEmpty {
                Text(model.t(StrKey.tagline)).font(ZFont.ui(16, .bold)).foregroundStyle(c.text)
                Text(model.t(StrKey.homenoruns)).font(ZFont.ui(14)).foregroundStyle(c.muted)
            } else {
                Text(statsLine).font(ZFont.ui(15)).foregroundStyle(c.muted)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var statsLine: String {
        let runs = model.runs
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
        return PanelCard(border: c.warning) {
            HStack(spacing: 10) {
                Image(systemName: "flag.fill")
                    .font(.system(size: 20, weight: .bold))
                    .foregroundStyle(c.warning)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    Text(model.t(StrKey.resumetitle)).font(ZFont.ui(17, .bold)).foregroundStyle(c.text)
                    Text(model.t(StrKey.resumebody, [
                        "time": Formatters.duration(snap.elapsedS),
                        "dist": Formatters.distance(snap.distanceM),
                    ]))
                    .font(ZFont.ui(14))
                    .foregroundStyle(c.muted)
                }
            }
            HStack(spacing: 8) {
                OutlineButton(title: model.t(StrKey.resumeno), height: 48) {
                    model.controller.discardSaved()
                    model.refresh()
                }
                .accessibilityIdentifier("home.resume.discard")
                FilledButton(title: model.t(StrKey.resumeyes), height: 48) { starter.resume(model) }
                    .accessibilityIdentifier("home.resume")
            }
        }
    }

    // MARK: - Cụm giữa: thẻ chế độ vuốt ngang

    private func presetGroup(cardWidth: CGFloat, artHeight: CGFloat) -> some View {
        let c = model.colors
        let prefs = model.prefs
        return VStack(spacing: 10) {
            // Thẻ lớn vuốt ngang, thẻ kế bên ló ra hai mép; thẻ dừng ở giữa là chế độ được chọn.
            ScrollView(.horizontal) {
                HStack(spacing: 12) {
                    ForEach(0..<GameSetup.presetOrder.count, id: \.self) { i in
                        let id = GameSetup.presetOrder[i]
                        let vals = GameSetup.values(id, prefs: prefs)
                        PresetCard(
                            art: PresetArt.image(id),
                            title: model.t(Labels.preset(id)),
                            desc: model.t(Labels.presetDesc(id)),
                            horde: String(vals.hordeSize),
                            speed: Formatters.jsNumber(vals.zombieSpeedKmh) + " km/h",
                            minutes: model.t(StrKey.minutes, ["n": String(vals.durationMin)]),
                            spoken: model.summary(vals),
                            selected: prefs.preset == id,
                            artHeight: artHeight
                        ) {
                            select(id)
                        }
                        .frame(width: cardWidth)
                        .id(i)
                    }
                }
                .scrollTargetLayout()
            }
            .contentMargins(.horizontal, ZShape.side, for: .scrollContent)
            .scrollTargetBehavior(.viewAligned)
            .scrollPosition(id: $page)
            .scrollIndicators(.hidden)

            HStack(spacing: 0) {
                ForEach(0..<GameSetup.presetOrder.count, id: \.self) { i in
                    let id = GameSetup.presetOrder[i]
                    let on = prefs.preset == id
                    Button {
                        select(id)
                    } label: {
                        Circle()
                            .fill(on ? c.accent : c.outline)
                            .frame(width: on ? 12 : 9, height: on ? 12 : 9)
                            .frame(width: 32, height: 28)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(model.t(Labels.preset(id)))
                    .accessibilityAddTraits(on ? AccessibilityTraits.isSelected : AccessibilityTraits())
                }
            }
            if prefs.preset == PresetId.custom {
                CustomEditor().padding(.horizontal, ZShape.side)
            }
        }
    }

    // MARK: - Cụm dưới: độ khó

    private var difficultyGroup: some View {
        let c = model.colors
        let prefs = model.prefs
        // Nút độ khó chỉ có đầu lâu (1 / 2 / 3); tên mức + mô tả hướng zombie xuất hiện nằm ở dòng dưới.
        let options: [SegmentOption<Difficulty>] = GameSetup.difficulties.map { d in
            SegmentOption(value: d, label: nil, prefix: Skulls.text(d), spoken: model.t(Labels.difficulty(d)),
                          testId: "home.diff." + String(GameSetup.difficulties.firstIndex(of: d) ?? 0))
        }
        return VStack(spacing: 10) {
            Segmented(options: options, selected: prefs.difficulty) { d in
                model.updatePrefs { $0.difficulty = d }
            }
            (Text(model.t(Labels.difficulty(prefs.difficulty)) + " · ").font(ZFont.ui(14, .bold)).foregroundColor(c.text)
                + Text(model.t(Labels.difficultyDesc(prefs.difficulty))).font(ZFont.ui(14)).foregroundColor(c.muted))
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity)
                .padding(.horizontal, 4)
        }
        .padding(.horizontal, ZShape.side)
    }

    // MARK: - Hàng nút cố định ở đáy: BẮT ĐẦU + nút Giả lập (tắt = GPS thật, mặc định)

    private var bottomBar: some View {
        let prefs = model.prefs
        let sub = model.summary(GameSetup.current(prefs)) + " · " + model.t(Labels.difficulty(prefs.difficulty))
        return HStack(spacing: 10) {
            Button {
                starter.start(model)
            } label: {
                HStack(spacing: 8) {
                    Image(systemName: "figure.run").font(.system(size: 22, weight: .bold)).accessibilityHidden(true)
                    Text(model.t(StrKey.start)).font(ZFont.ui(22, .heavy)).lineLimit(1).minimumScaleFactor(0.7)
                }
                .frame(maxWidth: .infinity, minHeight: 64)
                .foregroundStyle(model.colors.onAccent)
                .background(model.colors.accent, in: RoundedRectangle(cornerRadius: ZShape.button, style: .continuous))
                .contentShape(RoundedRectangle(cornerRadius: ZShape.button, style: .continuous))
            }
            .buttonStyle(.plain)
            .accessibilityLabel(model.t(StrKey.start))
            .accessibilityHint(sub)
            .accessibilityIdentifier("home.start")
            MockToggle(on: prefs.mock, label: model.t(StrKey.modemock), hint: model.ios(.mockDesc)) { on in
                model.updatePrefs { $0.mock = on }
            }
        }
        .padding(.horizontal, ZShape.side)
        .padding(.vertical, 10)
    }
}

/// Thẻ chế độ lớn: tranh ở trên, tên + mô tả + 3 số (zombie, tốc độ zombie, thời lượng); viền accent khi đang chọn.
struct PresetCard: View {
    @Environment(AppModel.self) private var model
    let art: Image
    let title: String
    let desc: String
    let horde: String
    let speed: String
    let minutes: String
    let spoken: String
    let selected: Bool
    let artHeight: CGFloat
    let action: () -> Void

    var body: some View {
        let c = model.colors
        let shape = RoundedRectangle(cornerRadius: ZShape.card, style: .continuous)
        Button(action: action) {
            VStack(alignment: .leading, spacing: 0) {
                Color.clear
                    .frame(maxWidth: .infinity)
                    .frame(height: artHeight)
                    .overlay {
                        art.resizable().scaledToFill()
                    }
                    .clipped()
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 6) {
                    Text(title).font(ZFont.ui(28, .heavy)).foregroundStyle(c.text).lineLimit(1).minimumScaleFactor(0.6)
                    Text(desc).font(ZFont.ui(14)).foregroundStyle(c.muted).lineLimit(2)
                    HStack(spacing: 16) {
                        stat(emoji: "🧟", symbol: nil, value: horde)
                        stat(emoji: "💨", symbol: nil, value: speed)
                        stat(emoji: nil, symbol: "clock", value: minutes)
                    }
                }
                .padding(.horizontal, 18)
                .padding(.vertical, 14)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .background(c.surface)
            .clipShape(shape)
            .overlay(shape.stroke(selected ? c.accent : c.outline, lineWidth: 2))
            .contentShape(shape)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(title). \(desc). \(spoken)")
        .accessibilityAddTraits(selected ? [.isButton, .isSelected] : [.isButton])
    }

    private func stat(emoji: String?, symbol: String?, value: String) -> some View {
        HStack(spacing: 5) {
            if let e = emoji {
                Text(e).font(.system(size: 17))
            }
            if let s = symbol {
                Image(systemName: s).font(.system(size: 15, weight: .semibold)).foregroundStyle(model.colors.muted)
            }
            Text(value)
                .font(ZFont.ui(17, .bold))
                .foregroundStyle(model.colors.text)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
        }
    }
}

/// Nút Giả lập cạnh nút BẮT ĐẦU, chỉ có biểu tượng tay cầm: bật = nền cam (thử trong nhà, chạm bản đồ để "chạy");
/// tắt = GPS thật. VoiceOver đọc tên + mô tả; giá trị "1" / "0" cho UI test.
struct MockToggle: View {
    @Environment(AppModel.self) private var model
    let on: Bool
    let label: String
    let hint: String
    let onChange: (Bool) -> Void

    var body: some View {
        let c = model.colors
        let shape = RoundedRectangle(cornerRadius: ZShape.button, style: .continuous)
        Button {
            onChange(!on)
        } label: {
            Image(systemName: "gamecontroller.fill")
                .font(.system(size: 24, weight: .bold))
                .foregroundStyle(on ? c.onAccent : c.warning)
                .frame(width: 64, height: 64)
                .background(on ? c.warning : c.surface, in: shape)
                .overlay(shape.stroke(c.warning, lineWidth: 2))
                .contentShape(shape)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
        .accessibilityHint(hint)
        .accessibilityValue(on ? "1" : "0")
        .accessibilityAddTraits(on ? AccessibilityTraits.isSelected : AccessibilityTraits())
        .accessibilityIdentifier("home.mock")
    }
}

/// Bảng "Ví EXP" kéo từ đáy (sheet hệ thống): số EXP, cách kiếm và giá 4 vật phẩm.
struct WalletSheet: View {
    @Environment(AppModel.self) private var model
    let onClose: () -> Void

    var body: some View {
        let c = model.colors
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                Text(model.text(AppStr.expWallet))
                    .font(ZFont.ui(22, .heavy))
                    .foregroundStyle(c.text)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .accessibilityAddTraits(.isHeader)
                CircleIconButton(symbol: "xmark", label: model.t(StrKey.close), action: onClose)
                    .accessibilityIdentifier("wallet.close")
            }
            HStack(spacing: 8) {
                Image(systemName: "bolt.fill").font(.system(size: 28, weight: .bold)).accessibilityHidden(true)
                Text("EXP \(model.wallet)").font(ZFont.digits(34, .heavy))
            }
            .foregroundStyle(c.accent)
            Text(model.text(AppStr.expHomeHint)).font(ZFont.ui(14)).foregroundStyle(c.muted)
            HStack(spacing: 8) {
                ForEach(GameSetup.items, id: \.self) { k in
                    let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
                    VStack(spacing: 2) {
                        Text(ItemUI.emoji(k)).font(.system(size: 24)).accessibilityHidden(true)
                        Text(model.controller.itemName(k: k))
                            .font(ZFont.ui(12))
                            .foregroundStyle(c.text)
                            .lineLimit(1)
                            .minimumScaleFactor(0.7)
                        HStack(spacing: 2) {
                            Image(systemName: "bolt.fill").font(.system(size: 11, weight: .bold))
                            Text("\(k.cost)").font(ZFont.ui(15, .bold))
                        }
                        .foregroundStyle(c.accent)
                    }
                    .padding(.vertical, 10)
                    .padding(.horizontal, 4)
                    .frame(maxWidth: .infinity)
                    .background(c.surfaceRaised, in: shape)
                    .overlay(shape.stroke(c.outline, lineWidth: 1))
                    .accessibilityElement(children: .combine)
                }
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 20)
        .padding(.top, 24)
        .padding(.bottom, 12)
    }
}

/// Sửa preset "custom": số zombie, tốc độ zombie, thời lượng.
struct CustomEditor: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let c = model.colors
        let v = model.prefs.custom
        PanelCard {
            Text("\(model.t(StrKey.hordesize)): \(v.hordeSize)").font(ZFont.ui(15, .bold)).foregroundStyle(c.text)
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
            Text("\(model.t(StrKey.zombiespeed)): \(Formatters.jsNumber(v.zombieSpeedKmh)) km/h")
                .font(ZFont.ui(15, .bold))
                .foregroundStyle(c.text)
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
            Text(model.t(StrKey.duration)).font(ZFont.ui(15, .bold)).foregroundStyle(c.text)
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
