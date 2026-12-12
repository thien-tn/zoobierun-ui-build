package com.thientn.zombierun.i18n

import com.thientn.zombierun.core.GpsStatus
import com.thientn.zombierun.core.I18n
import com.thientn.zombierun.core.ItemKind
import com.thientn.zombierun.core.ItemResult
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.StrKey
import com.thientn.zombierun.core.ZombieKind

/**
 * Vài chuỗi riêng của app Android chưa có khoá trong core I18n (StrKey). Mọi chuỗi khác lấy từ core: i18n.t(StrKey...).
 * Thứ tự: vi, ja, en. Khi thêm khoá tương ứng vào src/i18n.ts (và sinh lại I18nStrings.kt) thì bỏ mục ở đây.
 */
enum class AppStr(val vi: String, val ja: String, val en: String) {
    RUNNING("Đang chạy", "ランニング中", "Running"),
    RESULTS("Kết quả", "結果", "Results"),
    COARSE_ONLY(
        "Chỉ có vị trí gần đúng: quãng đường sẽ kém chính xác.",
        "おおよその位置情報のみです。距離の精度が下がります。",
        "Only approximate location: distance will be less accurate.",
    ),
    COARSE_BLOCKED(
        "Chỉ có vị trí gần đúng nên không bắt đầu được phiên GPS thật. Hãy bật \"Vị trí chính xác\" trong Cài đặt hệ thống › Ứng dụng › Run or Rot › Quyền › Vị trí (chạm vào thẻ này để mở), hoặc bật Giả lập.",
        "おおよその位置情報のみのため、実際のGPSランを開始できません。システム設定 › アプリ › Run or Rot › 権限 › 位置情報 で「正確な位置情報」をオンにするか（このカードをタップで開きます）、シミュレーションをオンにしてください。",
        "Only approximate location is allowed, so a real GPS run cannot start. Turn on \"Use precise location\" in system Settings › Apps › Run or Rot › Permissions › Location (tap this card to open), or switch on simulation.",
    ),
    LOCATION_NEEDED(
        "Cần quyền vị trí để zombie đuổi theo bạn trên đường thật. Hãy cấp quyền trong Cài đặt hệ thống.",
        "ゾンビが実際の道であなたを追うには位置情報の許可が必要です。システム設定で許可してください。",
        "Location permission is needed so zombies can chase you on real roads. Allow it in system settings.",
    ),
    MOCK_SPEED("Tốc độ giả lập", "シミュレーション速度", "Simulated speed"),

    // Tên loại zombie: core (src/i18n.ts) để nguyên "Walker/Runner/Tank" ở bản vi; app Android dịch hẳn.
    KIND_WALKER("Zombie đi bộ", "ウォーカー", "Walker"),
    KIND_RUNNER("Zombie chạy", "ランナー", "Runner"),
    KIND_TANK("Zombie khổng lồ", "タンク", "Tank"),

    // Onboarding (bản Android của ob4Denied nhắc tới trình duyệt).
    OB_DENIED(
        "Bạn đã từ chối. Có thể bật lại trong Cài đặt hệ thống › Ứng dụng › Run or Rot › Quyền, hoặc chơi chế độ giả lập.",
        "許可されませんでした。システム設定 › アプリ › Run or Rot › 権限 から変更するか、シミュレーションモードで遊べます。",
        "Permission denied. Re-enable it in system Settings › Apps › Run or Rot › Permissions, or play in simulation mode.",
    ),
    OB_PERMS_NOTE(
        "Sau khi bấm nút, Android sẽ hỏi: vị trí (bắt buộc), thông báo (hiện phiên chạy khi tắt màn hình) và hoạt động thể chất. Hai quyền sau có thể từ chối.",
        "ボタンを押すと Android が確認します：位置情報（必須）、通知（画面オフ中のラン表示）、身体活動。後の2つは拒否しても遊べます。",
        "After you tap the button, Android will ask for location (required), notifications (shows the run while the screen is off) and physical activity. The last two are optional.",
    ),
    OB_SETTINGS(
        "Mở cài đặt hệ thống",
        "システム設定を開く",
        "Open system settings",
    ),

    // Cài đặt
    COMING_SOON("sắp có", "近日公開", "coming soon"),
    VOICE_PACK_NOTE(
        "Gói đánh dấu \"sắp có\" chưa được đóng trong ứng dụng. Câu không có giọng thu sẵn sẽ được đọc bằng giọng của máy.",
        "「近日公開」のパックはまだアプリに含まれていません。録音がない文は端末の音声で読み上げます。",
        "Packs marked \"coming soon\" are not bundled yet. Phrases without a recorded clip are read by the device voice.",
    ),
    THEME_TITLE("Màu giao diện", "テーマカラー", "Color theme"),
    THEME_NOTE(
        "Màu cảnh báo và màu zombie giữ nguyên ở mọi bảng màu để dễ nhận ra khi chạy.",
        "警告色とゾンビの色はどのテーマでも同じなので、走りながらでも見分けられます。",
        "Warning and zombie colors stay the same in every theme so they are easy to spot while running.",
    ),
    MAP_OFM_DARK("OpenFreeMap tối", "OpenFreeMap ダーク", "OpenFreeMap Dark"),
    MAP_OFM_LIBERTY("OpenFreeMap sáng (Liberty)", "OpenFreeMap ライト (Liberty)", "OpenFreeMap Light (Liberty)"),
    MAP_CARTO_DARK("CARTO Dark Matter", "CARTO Dark Matter", "CARTO Dark Matter"),
    MAP_NOTE(
        "Áp dụng từ lần chạy tới. Tên đường hiển thị theo ngôn ngữ đã chọn nếu bản đồ có dữ liệu.",
        "次のランから適用されます。地図にデータがあれば、道路名は選択した言語で表示されます。",
        "Applies from the next run. Street names follow the selected language when the map has them.",
    ),
    MAP_FAILED(
        "Không tải được bản đồ (mất mạng?). Trò chơi vẫn chạy: theo dõi zombie trên radar.",
        "地図を読み込めません（オフライン？）。ゲームは続行中です。レーダーでゾンビを確認してください。",
        "Couldn't load the map (offline?). The game keeps running: watch zombies on the radar.",
    ),

    // EXP + vật phẩm (gameplay phần thưởng). Chỗ giữ chỗ {x} thay bằng I18n.app(s, args).
    EXP_WALLET("Ví EXP", "EXPウォレット", "EXP wallet"),
    EXP_HOME_HINT(
        "Mỗi 100 m chạy (GPS thật) = 1 EXP. Khi chạy, đổi EXP lấy vật phẩm: ❄️ Đóng băng 5 · 🎯 Mồi nhử 10 · ⚡ Tiêu diệt 15 · 💣 Bom 20.",
        "実際のGPSで100 m走るごとに1 EXP。ラン中にEXPでアイテムと交換：❄️ 凍結 5 · 🎯 おとり 10 · ⚡ 撃破 15 · 💣 爆弾 20。",
        "Every 100 m on real GPS = 1 EXP. While running, trade EXP for items: ❄️ Freeze 5 · 🎯 Decoy 10 · ⚡ Smite 15 · 💣 Bomb 20.",
    ),
    EXP_TO_NEXT("+1 sau {m} m", "あと {m} m で +1", "+1 in {m} m"),
    EXP_MOCK("giả lập, không cộng vào ví", "シミュレーション・ウォレットに加算されません", "simulated, not added to wallet"),
    EXP_MOCK_SHORT("giả lập", "シミュレーション", "simulated"),
    EXP_GAINED("+1 EXP", "+1 EXP", "+1 EXP"),
    ITEM_FREEZE("Đóng băng", "凍結", "Freeze"),
    ITEM_DECOY("Mồi nhử", "おとり", "Decoy"),
    ITEM_SMITE("Tiêu diệt", "撃破", "Smite"),
    ITEM_BOMB("Bom", "爆弾", "Bomb"),
    ITEM_DESC("{name}, giá {cost} EXP", "{name}、{cost} EXP", "{name}, costs {cost} EXP"),
    ITEM_ERR_NOT_RUNNING("Chỉ dùng vật phẩm khi đang chạy.", "アイテムはラン中のみ使えます。", "Items work only while running."),
    ITEM_ERR_EXP("Chưa đủ EXP: cần {cost}, đang có {have}.", "EXPが足りません（必要 {cost}・所持 {have}）。", "Not enough EXP: need {cost}, have {have}."),
    ITEM_ERR_COOLDOWN("Đang hồi chiêu, chờ {s} giây.", "クールダウン中（あと {s} 秒）。", "Cooling down: {s} s left."),
    ITEM_ERR_NO_TARGET("Không có zombie nào trong tầm.", "範囲内にゾンビがいません。", "No zombie in range."),
    ITEM_ERR_LIMIT("Mỗi lần chạy chỉ được 1 quả bom.", "爆弾は1ランに1回までです。", "Only one bomb per run."),
    ITEM_OK_FREEZE("Zombie bị đóng băng 60 giây!", "ゾンビを60秒間凍結！", "Zombies frozen for 60 s!"),
    ITEM_OK_DECOY("Mồi nhử: {n} zombie bị dụ đi!", "おとり：{n}体のゾンビを誘導！", "Decoy: {n} zombies lured away!"),
    ITEM_OK_SMITE("Đã tiêu diệt 1 zombie!", "ゾンビを1体撃破！", "1 zombie destroyed!"),
    ITEM_OK_BOMB("BÙM! {n} zombie bị tiêu diệt!", "ドカン！{n}体のゾンビを撃破！", "BOOM! {n} zombies destroyed!"),
    FROZEN_LEFT("❄️ Đóng băng {s} s", "❄️ 凍結 {s} 秒", "❄️ Frozen {s} s"),
    RES_EXP("EXP kiếm được", "獲得EXP", "EXP earned"),
    RES_DEFEATED("Zombie bị tiêu diệt", "撃破したゾンビ", "Zombies defeated"),
    RES_ITEMS("Vật phẩm đã dùng", "使用アイテム", "Items used"),

    UNITS_METRIC("Đơn vị: hệ mét (km, m, km/h).", "単位：メートル法（km、m、km/h）", "Units: metric (km, m, km/h)."),

    // Mất quyền vị trí giữa lúc chạy (SessionEvent.LocationLost): phiên đã tự tạm dừng.
    LOCATION_LOST(
        "Mất quyền vị trí: đã tạm dừng. Cấp lại quyền vị trí rồi bấm Tiếp tục.",
        "位置情報の許可がなくなったため一時停止しました。許可し直してから再開してください。",
        "Location permission lost: run paused. Grant location again, then tap Resume.",
    ),
    LOCATION_GRANT("Cấp quyền", "許可する", "Grant"),
    ITEMS_OPEN("Vật phẩm", "アイテム", "Items"),
    ITEMS_CLOSE("Thu gọn", "閉じる", "Collapse"),
    ;

    fun text(lang: Lang): String = when (lang) {
        Lang.VI -> vi
        Lang.JA -> ja
        Lang.EN -> en
    }
}

fun I18n.app(s: AppStr): String = s.text(get_lang())

/** Như [app] nhưng thay {khoá} bằng giá trị trong [args]. */
fun I18n.app(s: AppStr, args: Map<String, Any>): String {
    var out = s.text(get_lang())
    for ((k, v) in args) out = out.replace("{$k}", v.toString())
    return out
}

/** Tên vật phẩm. */
fun I18n.itemName(k: ItemKind): String = app(
    when (k) {
        ItemKind.FREEZE -> AppStr.ITEM_FREEZE
        ItemKind.DECOY -> AppStr.ITEM_DECOY
        ItemKind.SMITE -> AppStr.ITEM_SMITE
        ItemKind.BOMB -> AppStr.ITEM_BOMB
    },
)

/** Câu báo khi use_item bị từ chối; null với OK. [have] = EXP trong ví, [cooldownS] = giây hồi chiêu còn lại. */
fun I18n.itemError(r: ItemResult, k: ItemKind, have: Int, cooldownS: Double): String? = when (r) {
    ItemResult.OK -> null
    ItemResult.NOT_RUNNING -> app(AppStr.ITEM_ERR_NOT_RUNNING)
    ItemResult.NOT_ENOUGH_EXP -> app(AppStr.ITEM_ERR_EXP, mapOf("cost" to k.cost, "have" to have))
    ItemResult.COOLDOWN -> app(AppStr.ITEM_ERR_COOLDOWN, mapOf("s" to kotlin.math.ceil(cooldownS).toInt().coerceAtLeast(1)))
    ItemResult.NO_TARGET -> app(AppStr.ITEM_ERR_NO_TARGET)
    ItemResult.LIMIT -> app(AppStr.ITEM_ERR_LIMIT)
}

/** Câu báo khi dùng vật phẩm thành công; [affected] = số zombie bị ảnh hưởng (ItemUsed.affected.size). */
fun I18n.itemDone(k: ItemKind, affected: Int): String = when (k) {
    ItemKind.FREEZE -> app(AppStr.ITEM_OK_FREEZE)
    ItemKind.DECOY -> app(AppStr.ITEM_OK_DECOY, mapOf("n" to affected))
    ItemKind.SMITE -> app(AppStr.ITEM_OK_SMITE)
    ItemKind.BOMB -> app(AppStr.ITEM_OK_BOMB, mapOf("n" to affected))
}

/** Tên ngôn ngữ hiển thị trong Cài đặt, thứ tự VI, JA, EN (như I18nStrings.langs của core, vốn là internal). */
val LANG_NAMES: List<Pair<Lang, String>> = listOf(Lang.VI to "Tiếng Việt", Lang.JA to "日本語", Lang.EN to "English")

/** Thông báo trạng thái GPS cho màn hình chạy; null khi không cần hiện gì. */
fun I18n.gpsMessage(status: GpsStatus): String? = when (status) {
    GpsStatus.IDLE, GpsStatus.WAITING -> t(StrKey.gpsWaiting)
    GpsStatus.OK, GpsStatus.MOCK -> null
    GpsStatus.WEAK -> t(StrKey.gpsWeak)
    GpsStatus.DENIED -> app(AppStr.LOCATION_NEEDED)
    GpsStatus.UNAVAILABLE, GpsStatus.UNSUPPORTED -> t(StrKey.gpsUnavailable)
    GpsStatus.TIMEOUT -> t(StrKey.gpsTimeout)
}

/**
 * Tên loại zombie (KIND_NAME của map_ui.ts). Tiếng Việt dùng bản dịch của app (core để tiếng Anh);
 * ja/en dùng chuỗi core (StrKey.kindWalker...).
 */
fun I18n.kindName(k: ZombieKind): String = if (get_lang() == Lang.VI) {
    app(
        when (k) {
            ZombieKind.WALKER -> AppStr.KIND_WALKER
            ZombieKind.RUNNER -> AppStr.KIND_RUNNER
            ZombieKind.TANK -> AppStr.KIND_TANK
        },
    )
} else {
    t(
        when (k) {
            ZombieKind.WALKER -> StrKey.kindWalker
            ZombieKind.RUNNER -> StrKey.kindRunner
            ZombieKind.TANK -> StrKey.kindTank
        },
    )
}
