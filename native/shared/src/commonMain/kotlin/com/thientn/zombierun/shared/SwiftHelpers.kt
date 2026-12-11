// Tiện ích nhỏ cho Swift (Swift: `SwiftHelpersKt.<tên>(...)`). Lý do: Swift không gọi được tham số mặc định / copy có
// tham số đặt tên của data class Kotlin, companion object / object hơi dài dòng, và Long ARGB cần tách kênh cho SwiftUI.
package com.thientn.zombierun.shared

import com.thientn.zombierun.core.Difficulty
import com.thientn.zombierun.core.GpsMockConfig
import com.thientn.zombierun.core.ItemKind
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.LatLng
import com.thientn.zombierun.core.Prefs
import com.thientn.zombierun.core.PresetId
import com.thientn.zombierun.core.PresetValues
import com.thientn.zombierun.core.RunRecord
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.StrKey
import com.thientn.zombierun.core.ThreatLevel
import com.thientn.zombierun.core.WatchCommand
import com.thientn.zombierun.core.ZombieKind
import com.thientn.zombierun.core.decode_run_record
import com.thientn.zombierun.core.default_prefs
import com.thientn.zombierun.core.encode_run_record
import com.thientn.zombierun.core.fmt_dist
import com.thientn.zombierun.core.fmt_kmh
import com.thientn.zombierun.core.fmt_pace
import com.thientn.zombierun.core.fmt_time

// ------------------------------------------------------------------ dựng giá trị

/** Toạ độ (Swift: `SwiftHelpersKt.latLng(lat: 21.0, lng: 105.8)`). */
fun latLng(lat: Double, lng: Double): LatLng = LatLng(lat, lng)

/** Mọi vật phẩm theo thứ tự hiển thị (FREEZE, DECOY, SMITE, BOMB). */
fun itemKinds(): List<ItemKind> = ItemKind.entries.toList()

/** Ngôn ngữ giao diện theo thứ tự VI, JA, EN. */
fun langs(): List<Lang> = listOf(Lang.VI, Lang.JA, Lang.EN)

/** Tên ngôn ngữ hiển thị trong Cài đặt ("Tiếng Việt", "日本語", "English"). */
fun langName(lang: Lang): String = LANG_NAMES.first { it.first == lang }.second

/** Ngôn ngữ từ id ("vi" | "ja" | "en"); null nếu lạ. */
fun langOf(id: String): Lang? = Lang.from_id(id)

/** Độ khó theo thứ tự EASY, NORMAL, HARD. */
fun difficulties(): List<Difficulty> = listOf(Difficulty.EASY, Difficulty.NORMAL, Difficulty.HARD)

/** Preset theo thứ tự WALK, JOG, RUN, CUSTOM. */
fun presets(): List<PresetId> = PresetId.entries.toList()

/** Tốc độ Mock GPS chọn được (m/s). */
fun mockSpeedOptions(): List<Double> = GpsMockConfig.speedOptionsMps

/** Hồ sơ pin của iPhone. */
fun phoneProfile(): RuntimeProfile = RuntimeProfile.PHONE

/** Hồ sơ pin của Apple Watch (giới hạn chờ ngắn hơn, PROBE, radar bằng rung). */
fun watchProfile(): RuntimeProfile = RuntimeProfile.WATCH

/**
 * Khoá chuỗi core theo tên entry (vd. "newRecordDistance"); null nếu lạ. Dùng cho entry có tên bắt đầu bằng
 * new/copy/init/alloc mà bản xuất ObjC có thể đổi tên (thêm tiền tố), để Swift không phụ thuộc cách đổi tên đó.
 */
fun strKeyOf(name: String): StrKey? = StrKey.entries.firstOrNull { it.name == name }

/** Pha từ id (WatchState.ph); null nếu lạ. */
fun phaseOf(id: String): SessionPhase? = SessionPhase.entries.firstOrNull { it.id == id }

/** Mức nguy hiểm từ id (WatchState.th); null nếu lạ. */
fun threatOf(id: String): ThreatLevel? = ThreatLevel.entries.firstOrNull { it.id == id }

/** Loại zombie từ id (WatchBlip.k); null nếu lạ. */
fun zombieKindOf(id: String): ZombieKind? = ZombieKind.from_id(id)

/** Vật phẩm từ id (WatchState.us); null nếu lạ. */
fun itemKindOf(id: String): ItemKind? = ItemKind.from_id(id)

/** Pha đang có phiên (ARMING / RUNNING / PAUSED)? */
fun isActivePhase(p: SessionPhase): Boolean = p == SessionPhase.ARMING || p == SessionPhase.RUNNING || p == SessionPhase.PAUSED

/** Lệnh đồng hồ dùng vật phẩm [kind]. */
fun watchCommandUse(kind: ItemKind): WatchCommand = WatchCommand.use(kind)

/** Lệnh đồng hồ từ id; null nếu lạ. */
fun watchCommandOf(id: String): WatchCommand? = WatchCommand.from_id(id)

// ------------------------------------------------------------------ định dạng (core I18n)

/** "m:ss" / "h:mm:ss". */
fun fmtTime(s: Double): String = fmt_time(s)

/** "850 m" / "3.24 km". */
fun fmtDist(m: Double): String = fmt_dist(m)

/** "10.8 km/h". */
fun fmtKmh(mps: Double): String = fmt_kmh(mps)

/** Nhịp chạy "m:ss /km" (hoặc "–" khi quá chậm). */
fun fmtPace(mps: Double): String = fmt_pace(mps)

// ------------------------------------------------------------------ màu (ARGB Long → SwiftUI Color)

/** Mọi bảng màu theo thứ tự hiển thị. */
fun themePalettes(): List<ThemePalette> = ThemePalettes.ALL

/** Bảng màu theo id (lạ → neon). */
fun themeOf(id: String): ThemePalette = ThemePalettes.of(id)

/** Kênh alpha 0..1 của màu ARGB (vd. palette.accent). */
fun argbAlpha(argb: Long): Double = ((argb ushr 24) and 0xFF).toDouble() / 255.0

/** Kênh đỏ 0..1. */
fun argbRed(argb: Long): Double = ((argb ushr 16) and 0xFF).toDouble() / 255.0

/** Kênh xanh lá 0..1. */
fun argbGreen(argb: Long): Double = ((argb ushr 8) and 0xFF).toDouble() / 255.0

/** Kênh xanh dương 0..1. */
fun argbBlue(argb: Long): Double = (argb and 0xFF).toDouble() / 255.0

// ------------------------------------------------------------------ prefs (thay cho Prefs.copy có tham số đặt tên)

/** Prefs mặc định theo ngôn ngữ thiết bị (Locale.preferredLanguages.first). */
fun defaultPrefs(navLanguage: String): Prefs = default_prefs(lang = null, navLanguage = navLanguage)

fun prefsWithLang(p: Prefs, lang: Lang): Prefs = p.copy(lang = lang)

fun prefsWithOnboarded(p: Prefs, onboarded: Boolean): Prefs = p.copy(onboarded = onboarded)

fun prefsWithVoice(p: Prefs, voice: Boolean): Prefs = p.copy(voice = voice)

/** Chọn gói giọng [packId] cho [lang] (null = về gói mặc định). */
fun prefsWithVoicePack(p: Prefs, lang: Lang, packId: String?): Prefs {
    val m = LinkedHashMap(p.voicePacks)
    if (packId == null) m.remove(lang) else m[lang] = packId
    return p.copy(voicePacks = m)
}

fun prefsWithBeep(p: Prefs, beep: Boolean): Prefs = p.copy(beep = beep)

fun prefsWithVibrate(p: Prefs, vibrate: Boolean): Prefs = p.copy(vibrate = vibrate)

fun prefsWithAutoPause(p: Prefs, autoPause: Boolean): Prefs = p.copy(autoPause = autoPause)

fun prefsWithLargeText(p: Prefs, largeText: Boolean): Prefs = p.copy(largeText = largeText)

fun prefsWithMock(p: Prefs, mock: Boolean): Prefs = p.copy(mock = mock)

fun prefsWithDifficulty(p: Prefs, difficulty: Difficulty): Prefs = p.copy(difficulty = difficulty)

fun prefsWithPreset(p: Prefs, preset: PresetId): Prefs = p.copy(preset = preset)

/** Thông số preset CUSTOM (giới hạn xem PrefsConfig.limits*). */
fun prefsWithCustom(p: Prefs, hordeSize: Int, zombieSpeedKmh: Double, durationMin: Int): Prefs =
    p.copy(custom = PresetValues(hordeSize, zombieSpeedKmh, durationMin))

/** Nguồn bản đồ ('auto' | id kiểu bản đồ | 'custom') và URL tuỳ chỉnh. */
fun prefsWithMapSource(p: Prefs, mapSource: String, mapCustomUrl: String): Prefs =
    p.copy(mapSource = mapSource, mapCustomUrl = mapCustomUrl)

// ------------------------------------------------------------------ RunRecord JSON (outbox đồng hồ, chia sẻ)

/** RunRecord → JSON (định dạng Store của core). */
fun runRecordToJson(r: RunRecord): String = encode_run_record(r).decodeToString()

/** JSON → RunRecord; null nếu không hợp lệ. */
fun runRecordFromJson(json: String): RunRecord? = decode_run_record(json.encodeToByteArray())
