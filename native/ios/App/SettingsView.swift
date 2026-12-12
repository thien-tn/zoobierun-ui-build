// Cài đặt: ngôn ngữ, lối chơi, âm thanh / rung / giọng AI, màu giao diện, bản đồ, Apple Watch, khác.
import SwiftUI
import ZombieCore

/// Nguồn bản đồ (prefs.mapSource), giống MapSourceOpt của app Android: chỉ style vector không cần key.
struct MapSourceOpt: Identifiable {
    let id: String
    let url: String
    let label: AppStr

    static let all: [MapSourceOpt] = [
        MapSourceOpt(id: "ofm_liberty", url: "https://tiles.openfreemap.org/styles/liberty", label: AppStr.mapOfmLiberty),
        MapSourceOpt(id: "ofm_dark", url: "https://tiles.openfreemap.org/styles/dark", label: AppStr.mapOfmDark),
        MapSourceOpt(id: "carto_dark", url: "https://basemaps.cartocdn.com/gl/dark-matter-gl-style/style.json", label: AppStr.mapCartoDark),
    ]

    /// "auto" / id lạ → OpenFreeMap sáng (Liberty), bản đồ chính của app.
    static func of(_ id: String) -> MapSourceOpt {
        return all.first(where: { $0.id == id }) ?? all[0]
    }
}

struct SettingsView: View {
    @Environment(AppModel.self) private var model
    @Environment(WatchBridge.self) private var watch
    let onClose: () -> Void
    /// Màn con "Chọn giọng" (mở từ hàng Chọn giọng); quay lại thì về Cài đặt.
    @State private var showVoices = false

    var body: some View {
        if showVoices {
            VoicesScreen(onBack: { showVoices = false })
        } else {
            mainScreen
        }
    }

    private var mainScreen: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                ScreenHeader(title: model.t(StrKey.settingstitle), closeTitle: model.t(StrKey.back), onClose: onClose)
                languageGroup
                gameGroup
                audioGroup
                displayGroup
                watchGroup
                otherGroup
            }
            .padding(.horizontal, ZShape.side)
            .padding(.vertical, 8)
        }
        .scrollIndicators(.hidden)
    }

    // MARK: - Ngôn ngữ: đổi cả giao diện, giọng đọc và nhãn bản đồ

    @ViewBuilder
    private var languageGroup: some View {
        let options: [SegmentOption<String>] = GameSetup.langs.map { pair in
            SegmentOption(value: pair.0.id, label: pair.1, prefix: nil, spoken: pair.1,
                          testId: "settings.lang." + pair.0.id)
        }
        GroupLabel(text: model.t(StrKey.language))
        Segmented(options: options, selected: model.prefs.lang.id) { id in
            if let l = GameSetup.lang(from: id) {
                model.setLanguage(l)
            }
        }
    }

    // MARK: - Trò chơi

    @ViewBuilder
    private var gameGroup: some View {
        let p = model.prefs
        GroupLabel(text: model.t(StrKey.secgame))
        PanelCard {
            ToggleRow(symbol: "pause.fill", label: model.t(StrKey.autopause), desc: model.t(StrKey.autopausedesc),
                      isOn: p.autoPause) { on in
                model.updatePrefs { $0.autoPause = on }
            }
        }
        Text(model.text(AppStr.unitsMetric))
            .font(ZFont.ui(13))
            .foregroundStyle(model.colors.muted)
            .padding(.leading, 4)
    }

    // MARK: - Âm thanh & rung

    @ViewBuilder
    private var audioGroup: some View {
        let p = model.prefs
        GroupLabel(text: model.t(StrKey.secaudio))
        PanelCard(spacing: 4) {
            ToggleRow(symbol: "speaker.wave.2.fill", label: model.t(StrKey.voice), isOn: p.voice) { on in
                model.updatePrefs { $0.voice = on }
            }
            if p.voice {
                RowDivider()
                NavRow(symbol: "mic.fill", label: model.t(StrKey.voicepick), value: VoiceChoice.currentName(model)) {
                    showVoices = true
                }
                .accessibilityIdentifier("settings.voices")
            }
            RowDivider()
            ToggleRow(symbol: "dot.radiowaves.left.and.right", label: model.t(StrKey.beep), isOn: p.beep) { on in
                model.updatePrefs { $0.beep = on }
            }
            RowDivider()
            ToggleRow(symbol: "iphone.radiowaves.left.and.right", label: model.t(StrKey.vibrate), isOn: p.vibrate) { on in
                model.updatePrefs { $0.vibrate = on }
            }
        }
    }

    // MARK: - Hiển thị

    @ViewBuilder
    private var displayGroup: some View {
        let p = model.prefs
        GroupLabel(text: model.t(StrKey.secdisplay))
        PanelCard {
            ToggleRow(symbol: "textformat.size", label: model.t(StrKey.largetext), isOn: p.largeText) { on in
                model.updatePrefs { $0.largeText = on }
            }
        }
        ThemePicker()
        mapPicker
    }

    private var mapPicker: some View {
        let c = model.colors
        let current = MapSourceOpt.of(model.prefs.mapSource)
        return PanelCard {
            Text(model.t(StrKey.mapstyle)).font(ZFont.ui(17, .bold)).foregroundStyle(c.text)
            HStack(alignment: .top, spacing: 8) {
                ForEach(MapSourceOpt.all) { opt in
                    MapSourceCell(opt: opt, selected: opt.id == current.id) {
                        model.updatePrefs { $0.mapSource = opt.id }
                    }
                }
            }
            Text(model.text(AppStr.mapNote)).font(ZFont.ui(12)).foregroundStyle(c.muted)
        }
    }

    // MARK: - Apple Watch

    @ViewBuilder
    private var watchGroup: some View {
        GroupLabel(text: "Apple Watch")
        PanelCard {
            ToggleRow(symbol: "applewatch", label: model.ios(.watchCompanion), desc: model.ios(.watchCompanionDesc),
                      isOn: watch.companionEnabled) { on in
                watch.setCompanionEnabled(on)
            }
            .accessibilityIdentifier("settings.watch")
        }
    }

    // MARK: - Khác

    @ViewBuilder
    private var otherGroup: some View {
        GroupLabel(text: model.t(StrKey.secother))
        PanelCard {
            NavRow(symbol: "book", label: model.t(StrKey.replayonboarding)) {
                model.updatePrefs { $0.onboarded = false }
                onClose()
            }
        }
        if model.debug {
            debugBlock
        }
        Text(model.t(StrKey.about))
            .font(ZFont.ui(12))
            .foregroundStyle(model.colors.muted)
            .padding(.horizontal, 4)
            .padding(.vertical, 6)
    }

    /// Bản debug: cộng EXP để thử vật phẩm / chụp màn hình.
    private var debugBlock: some View {
        PanelCard(border: model.colors.warning) {
            Text(model.ios(.debugTitle)).font(ZFont.ui(17, .bold)).foregroundStyle(model.colors.warning)
            OutlineButton(title: "+20 EXP", height: 48, symbol: "bolt.fill") {
                model.controller.debugGrantExp(n: 20)
                model.refresh()
            }
            .accessibilityIdentifier("settings.debug.exp")
        }
    }
}

/// Ô xem trước một nguồn bản đồ (màu minh hoạ nền / đường / nước / công viên, không phải ảnh bản đồ thật) + tên.
struct MapSourceCell: View {
    @Environment(AppModel.self) private var model
    let opt: MapSourceOpt
    let selected: Bool
    let action: () -> Void

    /// Màu minh hoạ: nền, đường, nước, công viên (giống mapPreviewColors của Android).
    private var palette: [Color] {
        if opt.id == "ofm_liberty" {
            return [Color(rgb: 0xF2EFE9), Color(rgb: 0xFFFFFF), Color(rgb: 0xA3CCEF), Color(rgb: 0xCFE8B5)]
        }
        if opt.id == "carto_dark" {
            return [Color(rgb: 0x0F0F0F), Color(rgb: 0x2C2C2C), Color(rgb: 0x1C1C1C), Color(rgb: 0x151515)]
        }
        return [Color(rgb: 0x1B2026), Color(rgb: 0x3C444E), Color(rgb: 0x2B4D6B), Color(rgb: 0x22382A)]
    }

    var body: some View {
        let c = model.colors
        let name = model.text(opt.label)
        let shape = RoundedRectangle(cornerRadius: 14, style: .continuous)
        Button(action: action) {
            VStack(spacing: 6) {
                MapPreview(colors: palette)
                    .aspectRatio(1, contentMode: .fit)
                    .clipShape(shape)
                    .overlay(shape.stroke(selected ? c.accent : c.outline, lineWidth: selected ? 3 : 1))
                    .overlay(alignment: .topTrailing) {
                        if selected {
                            Image(systemName: "checkmark")
                                .font(.system(size: 12, weight: .heavy))
                                .foregroundStyle(c.onAccent)
                                .frame(width: 24, height: 24)
                                .background(c.accent, in: Circle())
                                .padding(6)
                        }
                    }
                Text(name)
                    .font(ZFont.ui(13, .bold))
                    .foregroundStyle(selected ? c.accent : c.text)
                    .multilineTextAlignment(.center)
                    .lineLimit(2)
                    .minimumScaleFactor(0.8)
            }
            .frame(maxWidth: .infinity)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(name)
        .accessibilityAddTraits(selected ? AccessibilityTraits.isSelected : AccessibilityTraits())
        .accessibilityIdentifier("settings.map." + opt.id)
    }
}

/// Hình minh hoạ bản đồ: nền, một công viên tròn, một con sông gấp khúc, vài con đường.
struct MapPreview: View {
    let colors: [Color]

    var body: some View {
        Canvas { ctx, size in
            let w = size.width
            let h = size.height
            ctx.fill(Path(CGRect(x: 0, y: 0, width: w, height: h)), with: .color(colors[0]))
            let park = CGRect(x: w * 0.58, y: h * 0.14, width: w * 0.32, height: w * 0.32)
            ctx.fill(Path(ellipseIn: park), with: .color(colors[3]))
            var river = Path()
            river.move(to: CGPoint(x: w * 0.05, y: h * 0.95))
            river.addLine(to: CGPoint(x: w * 0.55, y: h * 0.45))
            river.addLine(to: CGPoint(x: w * 0.95, y: h * 0.7))
            ctx.stroke(river, with: .color(colors[2]),
                       style: StrokeStyle(lineWidth: w * 0.1, lineCap: .round, lineJoin: .round))
            let fs: [CGFloat] = [0.25, 0.6, 0.85]
            for f in fs {
                var road = Path()
                road.move(to: CGPoint(x: 0, y: h * f))
                road.addLine(to: CGPoint(x: w, y: h * (f - 0.12)))
                road.move(to: CGPoint(x: w * f, y: 0))
                road.addLine(to: CGPoint(x: w * (f - 0.1), y: h))
                ctx.stroke(road, with: .color(colors[1]), lineWidth: w * 0.03)
            }
        }
        .accessibilityHidden(true)
    }
}

/// Bảng màu giao diện (7 bảng): một hàng chấm màu; đổi ngay, lưu trên máy.
struct ThemePicker: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let c = model.colors
        let lang = model.prefs.lang
        let current = model.palette
        PanelCard {
            Text(model.text(AppStr.themeTitle)).font(ZFont.ui(17, .bold)).foregroundStyle(c.text)
            HStack(spacing: 6) {
                ForEach(SwiftHelpersKt.themePalettes(), id: \.id) { p in
                    themeCell(p, selected: p.id == current.id, lang: lang)
                }
            }
            Text(current.name(lang: lang))
                .font(ZFont.ui(15, .bold))
                .foregroundStyle(c.text)
                .accessibilityHidden(true)
            Text(model.text(AppStr.themeNote)).font(ZFont.ui(12)).foregroundStyle(c.muted)
        }
    }

    private func themeCell(_ p: ThemePalette, selected: Bool, lang: Lang) -> some View {
        let c = model.colors
        let accent = Color(argb: p.accent)
        return Button {
            model.setTheme(p.id)
        } label: {
            Circle()
                .fill(accent)
                .overlay(Circle().stroke(selected ? c.text : c.outline, lineWidth: selected ? 3 : 1))
                .overlay {
                    if selected {
                        Image(systemName: "checkmark")
                            .font(.system(size: 15, weight: .heavy))
                            .foregroundStyle(Color(argb: p.onAccent))
                    }
                }
                .frame(maxWidth: 44)
                .aspectRatio(1, contentMode: .fit)
                .frame(maxWidth: .infinity, minHeight: 48)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(p.name(lang: lang))
        .accessibilityAddTraits(selected ? AccessibilityTraits.isSelected : AccessibilityTraits())
        .accessibilityIdentifier("settings.theme." + p.id)
    }
}

/// Gói giọng AI của ngôn ngữ đang chọn (core VOICE_PACKS): gói nào có trong bundle, gói nào đang dùng.
struct VoiceChoice {
    let lang: Lang
    let packs: [VoicePack]
    let bundled: Set<String>
    /// Gói đang dùng: gói đã chọn nếu có trong bundle, không thì gói đầu tiên có trong bundle.
    let selected: String?

    @MainActor
    init(_ model: AppModel) {
        let l = model.prefs.lang
        let list: [VoicePack] = VoicePhrasesKt.VOICE_PACKS[l] ?? []
        let have = Set(list.filter { model.controller.voicePackBundled(lang: l, id: $0.id) }.map { $0.id })
        let saved = model.prefs.voicePacks[l].flatMap { have.contains($0) ? $0 : nil }
        lang = l
        packs = list
        bundled = have
        selected = saved ?? list.first(where: { have.contains($0.id) })?.id ?? list.first?.id
    }

    /// Tên gói đang dùng (hiện ở hàng "Chọn giọng").
    @MainActor
    static func currentName(_ model: AppModel) -> String? {
        let v = VoiceChoice(model)
        return v.packs.first(where: { $0.id == v.selected })?.name
    }
}

/// Màn "Chọn giọng" (mở từ Cài đặt): mỗi gói là một thẻ có chữ cái đầu, tên, giới tính, nút nghe thử và dấu chọn.
/// Chỉ gói có trong bundle mới chọn / nghe thử được; gói chưa có hiện mờ như bản Android.
struct VoicesScreen: View {
    @Environment(AppModel.self) private var model
    let onBack: () -> Void

    var body: some View {
        let c = model.colors
        let v = VoiceChoice(model)
        let langName = GameSetup.langs.first(where: { $0.0 == v.lang })?.1 ?? ""
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                ScreenHeader(title: model.t(StrKey.voicepick), closeTitle: model.t(StrKey.back), onClose: onBack)
                Text(langName + " · " + model.t(StrKey.voiceai))
                    .font(ZFont.ui(14))
                    .foregroundStyle(c.muted)
                    .padding(.horizontal, 4)
                ForEach(v.packs, id: \.id) { pk in
                    VoicePackRow(pack: pk, lang: v.lang, selected: pk.id == v.selected,
                                 available: v.bundled.contains(pk.id))
                }
            }
            .padding(.horizontal, ZShape.side)
            .padding(.vertical, 8)
        }
        .scrollIndicators(.hidden)
        .accessibilityIdentifier("voices.list")
    }
}

/// Một thẻ gói giọng: chạm thẻ để chọn, nút tròn ▶ để nghe thử.
struct VoicePackRow: View {
    @Environment(AppModel.self) private var model
    let pack: VoicePack
    let lang: Lang
    let selected: Bool
    let available: Bool

    var body: some View {
        let c = model.colors
        let shape = RoundedRectangle(cornerRadius: ZShape.card, style: .continuous)
        HStack(spacing: 12) {
            Button {
                model.updatePrefs { d in d.voicePacks[lang] = pack.id }
            } label: {
                selectLabel
            }
            .buttonStyle(.plain)
            .disabled(!available)
            .accessibilityAddTraits(selected ? AccessibilityTraits.isSelected : AccessibilityTraits())
            .accessibilityIdentifier("voices.pack." + pack.id)
            if available {
                CircleIconButton(symbol: "play.fill", label: model.t(StrKey.ob5test) + ": " + pack.name) {
                    model.controller.testVoice(packId: pack.id)
                }
            }
            if selected {
                Image(systemName: "checkmark")
                    .font(.system(size: 18, weight: .heavy))
                    .foregroundStyle(c.accent)
                    .accessibilityHidden(true)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .background(selected ? c.surfaceRaised : c.surface, in: shape)
        .overlay(shape.stroke(selected ? c.accent : c.outline, lineWidth: selected ? 2 : 1))
        .opacity(available ? 1 : 0.45)
    }

    /// Vòng tròn chữ cái đầu (chưa có ảnh đại diện cho từng giọng) + tên + giới tính.
    private var selectLabel: some View {
        let c = model.colors
        let gender = model.t(pack.gender == "m" ? StrKey.voicemale : StrKey.voicefemale)
        return HStack(spacing: 12) {
            Text(String(pack.name.prefix(1)))
                .font(ZFont.ui(20, .heavy))
                .foregroundStyle(selected ? c.onAccent : c.text)
                .frame(width: 46, height: 46)
                .background(selected ? c.accent : c.surfaceRaised, in: Circle())
                .overlay(Circle().stroke(c.outline, lineWidth: 1))
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(pack.name)
                    .font(ZFont.ui(18, .bold))
                    .foregroundStyle(selected ? c.accent : c.text)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                Text(gender).font(ZFont.ui(13)).foregroundStyle(c.muted)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .frame(minHeight: 48)
        .contentShape(Rectangle())
    }
}
