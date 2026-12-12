// Dựng Platform (các port của :shared) cho iPhone hoặc Apple Watch.
import Foundation
import ZombieCore

/// Platform cùng các adapter Swift mà AppModel cần giữ tham chiếu (flush KV khi vào nền, tốc độ đọc...).
struct PlatformParts {
    let platform: Platform
    let kv: HybridKV
    let clips: ClipPlayer
    let location: CoreLocationEngine
    let logger: OSLogger
}

enum PlatformFactory {
    /// Platform đầy đủ. [profile]: RuntimeProfile.companion.PHONE (iPhone) hoặc WATCH (đồng hồ).
    static func make(profile: RuntimeProfile, debug: Bool) -> Platform {
        return makeParts(profile: profile, debug: debug).platform
    }

    static func makeParts(profile: RuntimeProfile, debug: Bool) -> PlatformParts {
        let kv = HybridKV(small: UserDefaultsKV(suiteName: nil), large: FileKV(folder: "kv"))
        let logger = OSLogger(subsystem: Bundle.main.bundleIdentifier ?? "com.thientn.zombierun")
        let resources = BundleResources(bundle: Bundle.main)
        let clips = ClipPlayer(resources: resources)
        let location = CoreLocationEngine()
        var http: HttpPort = URLSessionHttp()
        #if DEBUG
        if UserDefaults.standard.string(forKey: "zr_roads") == "stub" { http = StubRoadsHttp() }
        #endif
        let platform = Platform(
            kv: kv,
            clocks: AppClocks(),
            logger: logger,
            files: CachesFileStore(folder: "overpass"),
            http: http,
            location: location,
            feedback: Haptics(),
            clips: clips,
            resources: resources,
            navLanguage: navLanguage(),
            profile: profile,
            debug: debug
        )
        return PlatformParts(platform: platform, kv: kv, clips: clips, location: location, logger: logger)
    }

    /// Ngôn ngữ ưu tiên của máy ("vi", "ja", "en"...), dùng cho prefs mặc định lần đầu.
    static func navLanguage() -> String {
        let first = Locale.preferredLanguages.first ?? "vi"
        return first.lowercased()
    }
}
