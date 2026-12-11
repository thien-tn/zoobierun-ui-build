// Cài đặt: ngôn ngữ, lối chơi, âm thanh / rung / giọng AI, màu giao diện, bản đồ, Apple Watch, khác.
import SwiftUI
import ZombieCore

/// Nguồn bản đồ (prefs.mapSource), giống MapSourceOpt của app Android: chỉ style vector không cần key.
struct MapSourceOpt: Identifiable {
    let id: String
    let url: String
    let label: AppStr

    static let all: [MapSourceOpt] = [
        MapSourceOpt(id: "ofm_dark", url: "https://tiles.openfreemap.org/styles/dark", label: AppStr.mapOfmDark),
        MapSourceOpt(id: "ofm_liberty", url: "https://tiles.openfreemap.org/styles/liberty", label: AppStr.mapOfmLiberty),
        MapSourceOpt(id: "carto_dark", url: "https://basemaps.cartocdn.com/gl/dark-matter-gl-style/style.json", label: AppStr.mapCartoDark),
    ]

    /// "auto" / id lạ → OpenFreeMap dark (mặc định, giống PWA).
    static func of(_ id: String) -> MapSourceOpt {
        return all.first(where: { $0.id == id }) ?? all[0]
    }
}

struct SettingsView: View {
    @Environment(AppModel.self) private var model
    @Environment(WatchBridge.self) private var watch
    let onClose: () -> Void

    var body: some View {
        let c = model.colors
        let p = model.prefs
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                ScreenHeader(title: model.t(StrKey.settingstitle), closeTitle: model.t(StrKey.close), onClose: onClose)

                SectionLabel(text: model.t(StrKey.language))
                HStack(spacing: 8) {
                    ForEach(0..<GameSetup.langs.count, id: \.self) { i in
                        let l: Lang = GameSetup.langs[i].0
                        ChoiceButton(label: GameSetup.langs[i].1, selected: l == p.lang) { model.setLanguage(l) }
                            .accessibilityIdentifier("settings.lang." + l.id)
                    }
                }

                SectionLabel(text: model.t(StrKey.secgame))
                ToggleRow(label: model.t(StrKey.autopause), desc: model.t(StrKey.autopausedesc), isOn: p.autoPause) { on in
                    model.updatePrefs { $0.autoPause = on }
                }
                Text(model.text(AppStr.unitsMetric)).font(.caption).foregroundStyle(c.muted)

                SectionLabel(text: model.t(StrKey.secaudio))
                ToggleRow(label: model.t(StrKey.voice), isOn: p.voice) { on in model.updatePrefs { $0.voice = on } }
                if p.voice {
                    VoicePackPicker()
                }
                ToggleRow(label: model.t(StrKey.beep), isOn: p.beep) { on in model.updatePrefs { $0.beep = on } }
                ToggleRow(label: model.t(StrKey.vibrate), isOn: p.vibrate) { on in model.updatePrefs { $0.vibrate = on } }

                SectionLabel(text: model.t(StrKey.secdisplay))
                ToggleRow(label: model.t(StrKey.largetext), isOn: p.largeText) { on in model.updatePrefs { $0.largeText = on } }
                ThemePicker()
                mapPicker

                SectionLabel(text: "Apple Watch")
                ToggleRow(label: model.ios(.watchCompanion), desc: model.ios(.watchCompanionDesc),
                          isOn: watch.companionEnabled) { on in
                    watch.setCompanionEnabled(on)
                }
                .accessibilityIdentifier("settings.watch")

                SectionLabel(text: model.t(StrKey.secother))
                OutlineButton(title: model.t(StrKey.replayonboarding)) {
                    model.updatePrefs { $0.onboarded = false }
                    onClose()
                }
                if model.debug {
                    debugBlock
                }
                Text(model.t(StrKey.about)).font(.caption).foregroundStyle(c.muted)
                OutlineButton(title: model.t(StrKey.back), action: onClose)
            }
            .padding(20)
        }
    }

    private var mapPicker: some View {
        let current = MapSourceOpt.of(model.prefs.mapSource)
        return CardView {
            Text(model.t(StrKey.mapstyle)).font(.headline).foregroundStyle(model.colors.text)
            ForEach(MapSourceOpt.all) { opt in
                ChoiceButton(label: model.text(opt.label), selected: opt.id == current.id) {
                    model.updatePrefs { $0.mapSource = opt.id }
                }
                .accessibilityIdentifier("settings.map." + opt.id)
            }
            Text(model.text(AppStr.mapNote)).font(.caption).foregroundStyle(model.colors.muted)
        }
    }

    /// Bản debug: cộng EXP để thử vật phẩm / chụp màn hình.
    private var debugBlock: some View {
        CardView {
            Text(model.ios(.debugTitle)).font(.headline).foregroundStyle(model.colors.warning)
            OutlineButton(title: "+20 EXP") {
                model.controller.debugGrantExp(n: 20)
                model.refresh()
            }
            .accessibilityIdentifier("settings.debug.exp")
        }
    }
}

/// Bảng màu giao diện (7 bảng); đổi ngay, lưu trên máy.
struct ThemePicker: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let cols = [GridItem(.flexible(), spacing: 8), GridItem(.flexible(), spacing: 8)]
        let lang = model.prefs.lang
        let current = model.palette.id
        CardView {
            Text(model.text(AppStr.themeTitle)).font(.headline).foregroundStyle(model.colors.text)
            LazyVGrid(columns: cols, spacing: 8) {
                ForEach(SwiftHelpersKt.themePalettes(), id: \.id) { p in
                    themeCell(p, selected: p.id == current, lang: lang)
                }
            }
            Text(model.text(AppStr.themeNote)).font(.caption).foregroundStyle(model.colors.muted)
        }
    }

    private func themeCell(_ p: ThemePalette, selected: Bool, lang: Lang) -> some View {
        let accent = Color(argb: p.accent)
        return Button {
            model.setTheme(p.id)
        } label: {
            HStack(spacing: 8) {
                Circle().fill(accent).frame(width: 22, height: 22)
                Text(p.name(lang: lang))
                    .font(.subheadline.weight(selected ? .bold : .regular))
                    .foregroundStyle(selected ? accent : Color(argb: p.text))
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                Spacer(minLength: 0)
                if selected {
                    Image(systemName: "checkmark").foregroundStyle(accent)
                }
            }
            .padding(.horizontal, 10)
            .frame(minHeight: 48)
            .background(Color(argb: p.bg), in: RoundedRectangle(cornerRadius: 12))
            .overlay(RoundedRectangle(cornerRadius: 12).stroke(selected ? accent : Color(argb: p.outline), lineWidth: selected ? 2 : 1))
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("settings.theme." + p.id)
        .accessibilityAddTraits(selected ? AccessibilityTraits.isSelected : AccessibilityTraits())
    }
}

/// Gói giọng AI của ngôn ngữ đang chọn (core VOICE_PACKS). Chỉ gói có trong bundle (scripts/bundle_voice.sh: gói mặc
/// định mỗi ngôn ngữ) mới chọn được; gói chưa có hiện mờ như bản Android.
struct VoicePackPicker: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        let lang = model.prefs.lang
        let packs: [VoicePack] = VoicePhrasesKt.VOICE_PACKS[lang] ?? []
        let bundled = Set(packs.filter { model.controller.voicePackBundled(lang: lang, id: $0.id) }.map { $0.id })
        let saved = model.prefs.voicePacks[lang].flatMap { bundled.contains($0) ? $0 : nil }
        let selected = saved ?? packs.first(where: { bundled.contains($0.id) })?.id ?? packs.first?.id
        CardView {
            Text(model.t(StrKey.voicepick)).font(.headline).foregroundStyle(model.colors.text)
            Text(model.t(StrKey.voiceai)).font(.caption).foregroundStyle(model.colors.muted)
            ForEach(packs, id: \.id) { pk in
                let isSel = pk.id == selected
                let available = bundled.contains(pk.id)
                Button {
                    model.updatePrefs { d in d.voicePacks[lang] = pk.id }
                } label: {
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(pk.name)
                                .font(.body.weight(isSel ? .bold : .regular))
                                .foregroundStyle(isSel ? model.colors.accent : model.colors.text)
                            Text(model.t(pk.gender == "m" ? StrKey.voicemale : StrKey.voicefemale))
                                .font(.caption)
                                .foregroundStyle(model.colors.muted)
                        }
                        Spacer()
                        if isSel {
                            Image(systemName: "checkmark").foregroundStyle(model.colors.accent)
                        }
                    }
                    .padding(.horizontal, 10)
                    .frame(minHeight: 48)
                    .background(isSel ? model.colors.surfaceRaised : Color.clear, in: RoundedRectangle(cornerRadius: 10))
                }
                .buttonStyle(.plain)
                .disabled(!available)
                .opacity(available ? 1 : 0.45)
                .accessibilityAddTraits(isSel ? AccessibilityTraits.isSelected : AccessibilityTraits())
                .overlay(alignment: .trailing) {
                    // Nghe thử gói này (như nút ▶ của Android); chỉ gói có trong bundle.
                    if available {
                        Button {
                            model.controller.testVoice(packId: pk.id)
                        } label: {
                            Image(systemName: "play.circle")
                                .font(.title2)
                                .foregroundStyle(model.colors.accent)
                                .frame(width: 44, height: 44)
                        }
                        .buttonStyle(.plain)
                        .padding(.trailing, isSel ? 34 : 4)
                        .accessibilityLabel(model.t(StrKey.ob5test))
                    }
                }
            }
        }
    }
}
