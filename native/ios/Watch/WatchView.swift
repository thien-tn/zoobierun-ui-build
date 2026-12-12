// Bản sao Swift thuần của WatchState (core WearProtocol.kt) cho giao diện đồng hồ.
// Một nguồn hiển thị cho cả hai chế độ: phiên solo (AppController.watchState()) và phiên ghép (WatchState từ điện thoại).
// Dùng struct Swift để UI / dữ liệu demo không phải dựng đối tượng Kotlin (constructor Kotlin không có tham số mặc định
// trong Swift) và để so sánh Equatable rẻ.
import Foundation
import ZombieCore

/** Một zombie trên radar: b = hướng (độ), d = mét, k = ZombieKind.id. */
struct WatchBlipView: Hashable {
    var b: Int
    var d: Int
    var k: String
}

struct WatchView: Equatable {
    var ph: String
    var el: Int
    var rem: Int
    var dist: Int
    var pace: Int?
    var th: String
    var nd: Int?
    var nb: Int?
    var hd: Bool
    var zs: [WatchBlipView]
    var lang: String
    var mock: Bool
    var exp: Int?
    var rx: Int?
    var us: [String]
    var fz: Int?
    var cd: Int?
    /** Đang chạy mà không có dữ liệu đường (zombie đuổi thẳng). Mặc định false: các chỗ dựng WatchView cũ không đổi. */
    var ro: Bool = false

    /** ARMING / RUNNING / PAUSED: phiên đang diễn ra. */
    var isActive: Bool { ph == "arming" || ph == "running" || ph == "paused" }
    var isEnded: Bool { ph == "ended" }

    /** Nút vật phẩm bấm được: core đã đưa id vào `us` (đúng pha, đủ EXP, hết hồi chiêu, bom chưa dùng). */
    func itemEnabled(_ id: String) -> Bool { us.contains(id) }

    /** Trạng thái rỗng (pha idle) — dùng cho màn hình chờ GPS trước khi có view. */
    static func empty(_ ph: String, lang: String) -> WatchView {
        WatchView(ph: ph, el: 0, rem: 0, dist: 0, pace: nil, th: "none", nd: nil, nb: nil, hd: false, zs: [],
                  lang: lang, mock: false, exp: nil, rx: nil, us: [], fz: nil, cd: nil)
    }
}

extension WatchView {
    // Kotlin: WatchState (core WearProtocol.kt) — Int → Int32, Int? → KotlinInt?, List<WatchBlip> → [WatchBlip].
    init(_ s: WatchState) {
        self.init(
            ph: s.ph,
            el: Int(s.el),
            rem: Int(s.rem),
            dist: Int(s.dist),
            pace: s.pace?.intValue,
            th: s.th,
            nd: s.nd?.intValue,
            nb: s.nb?.intValue,
            hd: s.hd,
            zs: s.zs.map { WatchBlipView(b: Int($0.b), d: Int($0.d), k: $0.k) },
            lang: s.lang,
            mock: s.mock,
            exp: s.exp?.intValue,
            rx: s.rx?.intValue,
            us: s.us,
            fz: s.fz?.intValue,
            cd: s.cd?.intValue,
            ro: s.ro?.boolValue ?? false
        )
    }
}

/** Vật phẩm theo thứ tự hiển thị (giá tăng dần) kèm biểu tượng. */
struct WatchItem: Identifiable {
    let id: String
    let icon: String
    let cost: Int
    let kind: ItemKind
    let command: WatchCommand

    // Kotlin: ItemKind.freeze/.decoy/.smite/.bomb (id, cost: Int32); WatchCommand.useFreeze… (core WearProtocol.kt).
    static let all: [WatchItem] = [
        WatchItem(id: ItemKind.freeze.id, icon: "❄️", cost: Int(ItemKind.freeze.cost), kind: ItemKind.freeze,
                  command: WatchCommand.useFreeze),
        WatchItem(id: ItemKind.decoy.id, icon: "🎯", cost: Int(ItemKind.decoy.cost), kind: ItemKind.decoy,
                  command: WatchCommand.useDecoy),
        WatchItem(id: ItemKind.smite.id, icon: "⚡", cost: Int(ItemKind.smite.cost), kind: ItemKind.smite,
                  command: WatchCommand.useSmite),
        WatchItem(id: ItemKind.bomb.id, icon: "💣", cost: Int(ItemKind.bomb.cost), kind: ItemKind.bomb,
                  command: WatchCommand.useBomb),
    ]
}
