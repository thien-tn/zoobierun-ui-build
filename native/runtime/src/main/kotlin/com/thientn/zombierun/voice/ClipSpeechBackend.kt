package com.thientn.zombierun.voice

import com.thientn.zombierun.core.ClipIndex
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.SpeechBackend
import com.thientn.zombierun.core.SpeechUtteranceLike
import com.thientn.zombierun.core.parse_speech

/** Phần phát clip mà adapter cần (VoicePlayer cài đặt). Tách ra để adapter không phụ thuộc Android. */
interface ClipSink {
    /** Gói đang dùng: ngôn ngữ và index (văn bản đã chuẩn hoá → id clip); null nếu không có gói. */
    fun currentIndex(): Pair<Lang, ClipIndex>?

    /**
     * Phát chuỗi clip. [onDone] được gọi đúng một lần: true khi phát hết, false khi lỗi / bị dừng / bị chuỗi mới thay
     * / không phát được (không có focus...). Có thể gọi ngay trong play().
     */
    fun play(clipIds: List<String>, onDone: (Boolean) -> Unit)

    fun stop()
}

/**
 * SpeechBackend của core (audio_coach) phát bằng clip AI thu sẵn, như src/clip_speech.ts:
 * speak(u) → parse_speech(u.text, index, lang) → id clip → ClipSink.play(ids).
 * Gọi đúng một trong onend/onerror cho mỗi utterance. Không có gói giọng, hoặc câu không tách được thành clip
 * (parse_speech trả null) → báo lỗi (onerror) và bỏ qua câu đó. Không dùng giọng máy.
 * Chạy trên main thread (cùng luồng với AudioCoach).
 */
class ClipSpeechBackend(private val sink: ClipSink) : SpeechBackend {
    override fun makeUtterance(text: String): SpeechUtteranceLike = SpeechUtteranceLike(text)

    override fun speak(u: SpeechUtteranceLike) {
        var fired = false
        val finish = { ok: Boolean ->
            if (!fired) {
                fired = true
                if (ok) u.onend?.invoke() else u.onerror?.invoke()
            }
        }
        val current = sink.currentIndex()
        val ids = current?.let { (lang, index) -> parse_speech(u.text, index, lang) }
        if (ids.isNullOrEmpty()) {
            finish(false)
            return
        }
        sink.play(ids, finish)
    }

    override fun cancel() {
        sink.stop()
    }
}
