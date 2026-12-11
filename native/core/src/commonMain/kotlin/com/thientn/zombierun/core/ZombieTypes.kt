// Kiểu dữ liệu của động cơ zombie, port từ src/types.ts (Zombie, PendingSpawn, UserState, SimEvent, SimResult)
// và EngineState của src/zombie_engine.ts. EngineState tuần tự hoá JSON bằng kotlinx-serialization, cùng định dạng
// với bản TS (version 1) để snapshot lưu ở bản nào cũng đọc lại được.
package com.thientn.zombierun.core

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.descriptors.element
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.encoding.decodeStructure
import kotlinx.serialization.encoding.encodeStructure

@Serializable
enum class ZombieKind(val id: String) {
    @SerialName("walker") WALKER("walker"),
    @SerialName("runner") RUNNER("runner"),
    @SerialName("tank") TANK("tank");

    companion object {
        fun from_id(id: String?): ZombieKind? = entries.firstOrNull { it.id == id }
    }
}

/** Mức cảnh báo cuối của một zombie (bản TS: AlertLevel). */
@Serializable
enum class AlertLevel(val id: String) {
    @SerialName("none") NONE("none"),
    @SerialName("approach") APPROACH("approach"),
    @SerialName("danger") DANGER("danger");

    companion object {
        fun from_id(id: String?): AlertLevel? = entries.firstOrNull { it.id == id }
    }
}

/** LatLng dạng {"lat":..,"lng":..} (LatLng ở Types.kt không gắn @Serializable). */
object LatLngSerializer : KSerializer<LatLng> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("LatLng") {
        element<Double>("lat")
        element<Double>("lng")
    }

    override fun serialize(encoder: Encoder, value: LatLng) = encoder.encodeStructure(descriptor) {
        encodeDoubleElement(descriptor, 0, value.lat)
        encodeDoubleElement(descriptor, 1, value.lng)
    }

    override fun deserialize(decoder: Decoder): LatLng = decoder.decodeStructure(descriptor) {
        var lat = Double.NaN
        var lng = Double.NaN
        while (true) {
            when (val i = decodeElementIndex(descriptor)) {
                0 -> lat = decodeDoubleElement(descriptor, 0)
                1 -> lng = decodeDoubleElement(descriptor, 1)
                CompositeDecoder.DECODE_DONE -> break
                else -> error("LatLng: phần tử lạ $i")
            }
        }
        LatLng(lat, lng)
    }
}

/** Difficulty dạng chuỗi "easy" | "normal" | "hard" (enum ở PrefsTypes.kt không gắn @Serializable). */
object DifficultySerializer : KSerializer<Difficulty> {
    override val descriptor = PrimitiveSerialDescriptor("Difficulty", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: Difficulty) = encoder.encodeString(value.id)
    override fun deserialize(decoder: Decoder): Difficulty {
        val s = decoder.decodeString()
        return Difficulty.from_id(s) ?: error("Difficulty lạ: $s")
    }
}

/** Zombie (giá trị bất biến; động cơ giữ bản sao có thể sửa riêng). */
@Serializable
data class Zombie(
    val id: String,
    val kind: ZombieKind,
    @Serializable(with = LatLngSerializer::class) val pos: LatLng,
    /** Các điểm còn phải đi (không gồm pos hiện tại). */
    val path: List<@Serializable(with = LatLngSerializer::class) LatLng>,
    /** true = đang đi theo mạng lưới đường thật. */
    val snapped: Boolean,
    /** Giây mô phỏng (elapsedS) lúc xuất hiện. */
    val spawnedAt: Double,
)

/** Cảnh báo sắp có zombie tại một ngã đường (chưa xuất hiện). */
@Serializable
data class PendingSpawn(
    val id: String,
    val kind: ZombieKind,
    @Serializable(with = LatLngSerializer::class) val pos: LatLng,
    /** null = vị trí dự phòng, không bám đường. */
    val intersectionId: String?,
    /** elapsedS lúc sẽ xuất hiện. */
    val spawnAtS: Double,
)

/** elapsedS = tổng thời gian chạy (không tính lúc tạm dừng); NaN/vô hạn → động cơ tự cộng dồn dt. */
data class UserState(val fix: SmoothedFix, val paused: Boolean, val elapsedS: Double)

/** Sự kiện mô phỏng. [type] giống trường type ở bản TS. */
sealed class SimEvent {
    abstract val type: String

    data class IntersectionWarning(val spawn: PendingSpawn, val etaS: Double, val distanceM: Double, val dir: RelDir) : SimEvent() {
        override val type get() = "intersection_warning"
    }

    data class ZombieSpawned(val zombie: Zombie, val distanceM: Double, val dir: RelDir) : SimEvent() {
        override val type get() = "zombie_spawned"
    }

    /** level chỉ là APPROACH hoặc DANGER. */
    data class ZombieNear(val zombieId: String, val distanceM: Double, val dir: RelDir, val level: AlertLevel) : SimEvent() {
        override val type get() = "zombie_near"
    }

    data class SpeedUp(val nearestM: Double, val requiredMps: Double) : SimEvent() {
        override val type get() = "speed_up"
    }

    data class Caught(val zombieId: String) : SimEvent() {
        override val type get() = "caught"
    }
}

data class SimResult(val zombies: List<Zombie>, val pending: List<PendingSpawn>, val events: List<SimEvent>)

/** Log chẩn đoán của động cơ (bản TS: onLog({ type, ... })). */
sealed class EngineLog {
    abstract val type: String

    data class ZombieUnsnapped(val id: String) : EngineLog() {
        override val type get() = "zombie_unsnapped"
    }

    data class Caught(val id: String, val elapsedS: Double) : EngineLog() {
        override val type get() = "caught"
    }

    data class SpawnRepicked(val id: String) : EngineLog() {
        override val type get() = "spawn_repicked"
    }

    data object SpawnDeferred : EngineLog() {
        override val type get() = "spawn_deferred"
    }
}

/**
 * Trạng thái động cơ, tuần tự hoá được (JSON version 1, giống bản TS). [difficulty] null = snapshot cũ → 'hard'
 * (không ghi ra JSON khi null, như `undefined` ở bản TS). Các trường null khác được ghi rõ `null` vì bản TS bắt buộc.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class EngineState(
    val version: Int = ENGINE_VERSION,
    val hordeSize: Int,
    val baseSpeedKmh: Double,
    /** elapsedS của tick gần nhất. */
    val clockS: Double,
    val nextSpawnAtS: Double,
    /** Số zombie đã xuất hiện (tích lũy). */
    val spawnedCount: Int,
    val idCounter: Int,
    val zombies: List<Zombie>,
    val pending: List<PendingSpawn>,
    /** Mức cảnh báo cuối theo zombie id (thứ tự chèn). */
    val levels: Map<String, AlertLevel>,
    /** Lần lập lại đường kế tiếp theo zombie id. */
    val repathAtS: Map<String, Double>,
    val lastSpeedUpAtS: Double?,
    val lastHeading: Double?,
    val caught: Boolean,
    val caughtBy: String?,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    @Serializable(with = DifficultySerializer::class)
    val difficulty: Difficulty? = null,
    // --- Phần thưởng (chỉ bản native). null = chưa dùng vật phẩm: không ghi ra JSON, định dạng giống hệt bản TS.
    /** Số zombie đã bị tiêu diệt bằng vật phẩm (giải phóng chỗ trong giới hạn bầy). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val removedCount: Int? = null,
    /** FREEZE: zombie đứng yên khi clockS < freezeUntilS. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val freezeUntilS: Double? = null,
    /** DECOY: zombie đang bị dụ theo id (đường đi tới điểm dụ nằm trong zombies[].path). */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val decoys: Map<String, DecoyState>? = null,
) {
    companion object {
        const val ENGINE_VERSION = 1
    }
}

/** Zombie đang bị dụ (vật phẩm DECOY): đi tới [target] rồi đuổi tiếp; hết hạn ở elapsedS [untilS] dù chưa tới. */
@Serializable
data class DecoyState(@Serializable(with = LatLngSerializer::class) val target: LatLng, val untilS: Double)
