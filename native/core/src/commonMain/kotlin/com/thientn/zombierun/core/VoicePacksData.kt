// FILE SINH TỰ ĐỘNG bởi scripts/golden/i18n.ts từ src/voice_packs.json. ĐỪNG SỬA TAY: sửa JSON rồi chạy `npx tsx scripts/export-golden.ts`.
package com.thientn.zombierun.core

internal object VoicePacksData {
    val packs: Map<Lang, List<VoicePack>> = linkedMapOf(
        Lang.VI to listOf(
            VoicePack(id = "ngoc-huyen", engine = "vieneu", voice = "Ngọc Huyền", name = "Ngọc Huyền", gender = "f", code = null),
            VoicePack(id = "mai-anh", engine = "vieneu", voice = "Mai Anh", name = "Mai Anh", gender = "f", code = null),
            VoicePack(id = "hai-dang", engine = "vieneu", voice = "Hải Đăng", name = "Hải Đăng", gender = "m", code = null),
            VoicePack(id = "quang-son", engine = "vieneu", voice = "Quang Sơn", name = "Quang Sơn", gender = "m", code = null),
        ),
        Lang.JA to listOf(
            VoicePack(id = "jf-alpha", engine = "kokoro", voice = "jf_alpha", name = "Alpha", gender = "f", code = "j"),
            VoicePack(id = "jf-tebukuro", engine = "kokoro", voice = "jf_tebukuro", name = "Tebukuro", gender = "f", code = "j"),
            VoicePack(id = "jf-gongitsune", engine = "kokoro", voice = "jf_gongitsune", name = "Gongitsune", gender = "f", code = "j"),
            VoicePack(id = "jm-kumo", engine = "kokoro", voice = "jm_kumo", name = "Kumo", gender = "m", code = "j"),
        ),
        Lang.EN to listOf(
            VoicePack(id = "af-heart", engine = "kokoro", voice = "af_heart", name = "Heart", gender = "f", code = "a"),
            VoicePack(id = "am-michael", engine = "kokoro", voice = "am_michael", name = "Michael", gender = "m", code = "a"),
        ),
    )
}
