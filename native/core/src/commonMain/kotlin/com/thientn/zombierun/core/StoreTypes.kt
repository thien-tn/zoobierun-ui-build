// Kiểu dữ liệu lưu bền (phiên đang chạy, lịch sử chạy), port từ src/types.ts.
// Tên trường JSON giống hệt bản TS: JSON do Kotlin ghi đọc được bằng TS và ngược lại.
package com.thientn.zombierun.core

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

/** Các khối CONFIG.store (src/config.ts). */
object StoreConfig {
    const val schemaVersion: Int = 1
    const val sessionKey: String = "zr.session.v1"
    const val runsKey: String = "zr.runs.v1"
    const val persistIntervalS: Double = 5.0
    const val resumeMaxAgeMin: Double = 60.0
    const val maxRuns: Int = 50
    const val maxTrackPoints: Int = 5_000
    const val routeMaxPoints: Int = 300
    const val prefsKey: String = "zr.prefs.v1"
    const val trackMinStepM: Double = 3.0
}

@Serializable
enum class SessionStatus {
    @SerialName("running") RUNNING,
    @SerialName("paused") PAUSED,
}

@Serializable
enum class RunResult {
    @SerialName("survived") SURVIVED,
    @SerialName("caught") CAUGHT,
    @SerialName("aborted") ABORTED,
}

/** Điểm track: t = timestamp của mẫu GPS (ms epoch). */
@Serializable
data class TrackPoint(val lat: Double, val lng: Double, val t: Long)

/** Số liệu phụ của một phiên (cho màn hình kết quả). */
@Serializable
data class RunStats(val closeCalls: Int, val zombiesSeen: Int, val maxSpeedMps: Double)

/** Ảnh chụp phiên đang chạy, đủ để resume sau khi app bị kill/crash. */
@Serializable
data class SessionSnapshot(
    val schemaVersion: Int,
    val id: String,
    val status: SessionStatus,
    val startedAt: Long, // ms epoch
    val savedAt: Long, // ms epoch
    val elapsedS: Double,
    val distanceM: Double,
    @Serializable(with = SmoothedFixSerializer::class) val lastFix: SmoothedFix?,
    val track: List<TrackPoint>,
    /** Dữ liệu mờ từ zombie_engine.get_engine_state(); bản port zombie engine sẽ giải mã thành kiểu riêng. */
    val engine: JsonElement = JsonNull,
    val mock: Boolean,
    @Serializable(with = GameSettingsSerializer::class) val game: GameSettings? = null, // thiếu ở snapshot cũ → mặc định
    val stats: RunStats? = null,
    /** Phần thưởng của ván (bản native); thiếu ở snapshot cũ / bản web. */
    val rewards: RewardsState? = null,
)

@Serializable
data class RunRecord(
    val id: String,
    val startedAt: Long,
    val endedAt: Long,
    val distanceM: Double,
    val durationS: Double,
    val avgSpeedMps: Double,
    val result: RunResult,
    val mock: Boolean,
    @Serializable(with = GameSettingsSerializer::class) val game: GameSettings? = null,
    val stats: RunStats? = null,
    /** Lộ trình rút gọn [lat, lng] (≤ StoreConfig.routeMaxPoints điểm). */
    val route: List<List<Double>>? = null,
    // Phần thưởng (bản native); null = không có (bản web / bản cũ), không ghi ra JSON.
    /** EXP kiếm được trong ván (ván mock: EXP giả lập). */
    val exp: Int? = null,
    val itemsUsed: Int? = null,
    /** Zombie bị tiêu diệt bằng vật phẩm. */
    val defeated: Int? = null,
)

// --- Serializer cho các kiểu đã có sẵn (Types.kt / PrefsTypes.kt không gắn @Serializable) ---

@Serializable
private data class SmoothedFixSurrogate(
    val lat: Double,
    val lng: Double,
    val accuracy: Double,
    val timestamp: Long,
    val speedMps: Double,
    @OptIn(ExperimentalSerializationApi::class) @EncodeDefault val headingDeg: Double? = null, // luôn ghi, kể cả null
)

object SmoothedFixSerializer : KSerializer<SmoothedFix> {
    override val descriptor: SerialDescriptor = SmoothedFixSurrogate.serializer().descriptor
    override fun serialize(encoder: Encoder, value: SmoothedFix) = encoder.encodeSerializableValue(
        SmoothedFixSurrogate.serializer(),
        SmoothedFixSurrogate(value.lat, value.lng, value.accuracy, value.timestamp, value.speedMps, value.headingDeg),
    )
    override fun deserialize(decoder: Decoder): SmoothedFix {
        val s = decoder.decodeSerializableValue(SmoothedFixSurrogate.serializer())
        return SmoothedFix(s.lat, s.lng, s.accuracy, s.timestamp, s.speedMps, s.headingDeg)
    }
}

@Serializable
private data class GameSettingsSurrogate(
    val preset: String,
    val difficulty: String? = null,
    val hordeSize: Int,
    val zombieSpeedKmh: Double,
    val durationMin: Int,
    val autoPause: Boolean,
)

object GameSettingsSerializer : KSerializer<GameSettings> {
    override val descriptor: SerialDescriptor = GameSettingsSurrogate.serializer().descriptor
    override fun serialize(encoder: Encoder, value: GameSettings) = encoder.encodeSerializableValue(
        GameSettingsSurrogate.serializer(),
        GameSettingsSurrogate(
            value.preset.id, value.difficulty?.id, value.hordeSize, value.zombieSpeedKmh, value.durationMin, value.autoPause,
        ),
    )
    override fun deserialize(decoder: Decoder): GameSettings {
        val s = decoder.decodeSerializableValue(GameSettingsSurrogate.serializer())
        return GameSettings(
            preset = PresetId.from_id(s.preset) ?: throw IllegalArgumentException("preset: ${s.preset}"),
            difficulty = s.difficulty?.let { Difficulty.from_id(it) ?: throw IllegalArgumentException("difficulty: $it") },
            hordeSize = s.hordeSize,
            zombieSpeedKmh = s.zombieSpeedKmh,
            durationMin = s.durationMin,
            autoPause = s.autoPause,
        )
    }
}
