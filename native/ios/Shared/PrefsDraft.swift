// Bản sao sửa được của Prefs (data class Kotlin): Swift không có copy() với tham số mặc định, nên chép mọi trường
// sang struct, sửa, rồi dựng lại Prefs bằng constructor đầy đủ.
import Foundation
import ZombieCore

struct PrefsDraft {
    var version: Int32
    var lang: Lang
    var onboarded: Bool
    var preset: PresetId
    var custom: PresetValues
    var mock: Bool
    var voice: Bool
    var voiceURI: String?
    var voiceRate: Double
    var beep: Bool
    var vibrate: Bool
    var autoPause: Bool
    var largeText: Bool
    var difficulty: Difficulty
    var mapSource: String
    var mapCustomUrl: String
    var voicePacks: [Lang: String]

    init(_ p: Prefs) {
        version = p.version
        lang = p.lang
        onboarded = p.onboarded
        preset = p.preset
        custom = p.custom
        mock = p.mock
        voice = p.voice
        voiceURI = p.voiceURI
        voiceRate = p.voiceRate
        beep = p.beep
        vibrate = p.vibrate
        autoPause = p.autoPause
        largeText = p.largeText
        difficulty = p.difficulty
        mapSource = p.mapSource
        mapCustomUrl = p.mapCustomUrl
        voicePacks = p.voicePacks
    }

    func build() -> Prefs {
        return Prefs(
            version: version,
            lang: lang,
            onboarded: onboarded,
            preset: preset,
            custom: custom,
            mock: mock,
            voice: voice,
            voiceURI: voiceURI,
            voiceRate: voiceRate,
            beep: beep,
            vibrate: vibrate,
            autoPause: autoPause,
            largeText: largeText,
            difficulty: difficulty,
            mapSource: mapSource,
            mapCustomUrl: mapCustomUrl,
            voicePacks: voicePacks
        )
    }
}

/// Thông số ván theo prefs (game_settings của core): preset có sẵn hoặc phần custom.
enum GameSetup {
    static let presetOrder: [PresetId] = [PresetId.walk, PresetId.jog, PresetId.run, PresetId.custom]

    static func values(_ id: PresetId, prefs: Prefs) -> PresetValues {
        if id == PresetId.custom { return prefs.custom }
        if let v = PrefsConfig.shared.presets[id] { return v }
        return prefs.custom
    }

    static func current(_ prefs: Prefs) -> PresetValues {
        return values(prefs.preset, prefs: prefs)
    }

    static let langs: [(Lang, String)] = [(Lang.vi, "Tiếng Việt"), (Lang.ja, "日本語"), (Lang.en, "English")]

    static func lang(from id: String) -> Lang? {
        for (l, _) in langs where l.id == id {
            return l
        }
        return nil
    }

    static let difficulties: [Difficulty] = [Difficulty.easy, Difficulty.normal, Difficulty.hard]
    static let items: [ItemKind] = [ItemKind.freeze, ItemKind.decoy, ItemKind.smite, ItemKind.bomb]
    static let durationOptions: [Int32] = [5, 10, 20, 30]
    /// GpsMockConfig.speedOptionsMps của core.
    static let mockSpeeds: [Double] = [0.0, 1.5, 3.0, 4.5]
}
