package com.thientn.zombierun.voice

import android.content.Context
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.thientn.zombierun.core.ClipIndex
import com.thientn.zombierun.core.Lang

/**
 * Phát một chuỗi clip giọng liền nhau (giống clip_speech.ts trên PWA) bằng Media3 ExoPlayer.
 * Xin audio focus GAIN_TRANSIENT_MAY_DUCK (nhạc của người dùng chỉ nhỏ đi) trước mỗi chuỗi và trả lại khi phát xong,
 * trễ [FOCUS_RELEASE_DELAY_MS]: các câu nối tiếp trong hàng đợi giữ focus liền, nhạc không bị to lên rồi nhỏ lại giữa
 * hai câu. Mất focus (cuộc gọi, app khác giành focus) thì dừng ngay và coi như đã trả.
 * ExoPlayer không tự quản focus (handleAudioFocus = false) vì ta tự xin/trả theo từng chuỗi.
 * Chạy trên main thread (RunService gọi từ callback vị trí trên main looper).
 *
 * Là [ClipSink] cho [ClipSpeechBackend] (SpeechBackend của core AudioCoach): mỗi chuỗi có một callback onDone
 * được gọi đúng một lần (hết chuỗi / lỗi / bị dừng / bị chuỗi mới thay).
 *
 * Không dùng giọng máy (TextToSpeech): câu không có clip thì bỏ qua (quyết định của chủ dự án, 2026-12-10).
 */
class VoicePlayer(context: Context, lang: String = "vi", packId: String? = null) : ClipSink {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var lang: String = lang
    private var pack: VoicePack? = VoicePack.load(appContext, lang, packId)
    private var focusHeld = false
    private var pendingDone: ((Boolean) -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())

    private var released = false

    private val focusAttributes = android.media.AudioAttributes.Builder()
        .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(focusAttributes)
        .setOnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                stop()
                abandonFocusNow() // focus đã mất: lần phát sau phải xin lại thật
            }
        }
        .build()

    private val releaseFocus = Runnable { abandonFocusNow() }

    /**
     * Rảnh [IDLE_STOP_MS] sau câu cuối: player.stop() (về IDLE) để ExoPlayer nhả bộ giải mã và AudioTrack thay vì giữ
     * chúng suốt phiên ở trạng thái ENDED (câu cảnh báo thường cách nhau hàng chục giây). Câu kế tiếp prepare lại (vài
     * chục ms, clip trong assets).
     */
    private val idleStop = Runnable {
        if (!released && pendingDone == null && player.mediaItemCount == 0) player.stop()
    }

    private val player: ExoPlayer = ExoPlayer.Builder(appContext).build().apply {
        setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                .build(),
            /* handleAudioFocus = */ false,
        )
        addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    clearMediaItems()
                    abandonFocus()
                    scheduleIdleStop()
                    complete(true)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "Lỗi phát clip", error)
                clearMediaItems()
                abandonFocus()
                scheduleIdleStop()
                complete(false)
            }
        })
    }

    /** Đổi ngôn ngữ (gói mặc định của ngôn ngữ đó). */
    fun setLanguage(lang: String) = setVoice(lang, null)

    /** Đổi ngôn ngữ và gói giọng ([packId] null hoặc chưa có trong APK → gói mặc định). */
    fun setVoice(lang: String, packId: String?) {
        stop()
        // Gói đang dùng đã đúng (kể cả packId null = gói mặc định): không đọc lại index.json.
        val target = packId?.takeIf { it in VoicePack.bundledIds(appContext, lang) } ?: VoicePack.defaultId(appContext, lang)
        if (this.lang == lang && pack != null && pack?.id == target) return
        this.lang = lang
        pack = VoicePack.load(appContext, lang, packId)
    }

    override fun currentIndex(): Pair<Lang, ClipIndex>? {
        val p = pack ?: return null
        val lang = Lang.from_id(p.lang) ?: return null
        return lang to p.clips
    }

    /** Phát các clip theo id, liền nhau. Chuỗi mới thay chuỗi đang phát (cảnh báo mới quan trọng hơn). */
    fun play(clipIds: List<String>) {
        play(clipIds, onDone = { _ -> })
    }

    override fun play(clipIds: List<String>, onDone: (Boolean) -> Unit) {
        complete(false) // chuỗi cũ (nếu còn) bị thay
        val p = pack
        if (p == null || clipIds.isEmpty() || !requestFocus()) {
            onDone(false)
            return
        }
        pendingDone = onDone
        main.removeCallbacks(idleStop)
        player.setMediaItems(clipIds.map { MediaItem.fromUri(p.assetUri(it)) })
        player.prepare()
        player.play()
    }

    /** Gọi callback của chuỗi hiện tại (nếu có) đúng một lần. */
    private fun complete(ok: Boolean) {
        val cb = pendingDone ?: return
        pendingDone = null
        cb(ok)
    }

    /** Tiện ích tạm thời: tra câu nguyên văn trong index của gói. Câu không có clip bị bỏ qua. */
    fun playPhrases(phrases: List<String>) {
        val p = pack ?: return
        play(phrases.mapNotNull { p.clipFor(it) })
    }

    override fun stop() {
        player.stop()
        player.clearMediaItems()
        abandonFocus()
        complete(false)
    }

    fun release() {
        released = true
        pendingDone = null
        main.removeCallbacks(idleStop)
        abandonFocusNow()
        player.release()
    }

    private fun scheduleIdleStop() {
        main.removeCallbacks(idleStop)
        main.postDelayed(idleStop, IDLE_STOP_MS)
    }

    private fun requestFocus(): Boolean {
        main.removeCallbacks(releaseFocus)
        if (focusHeld) return true
        val r = audioManager.requestAudioFocus(focusRequest)
        focusHeld = r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return focusHeld
    }

    /** Trả focus sau [FOCUS_RELEASE_DELAY_MS] (câu kế tiếp xin lại trong khoảng đó thì giữ liền). */
    private fun abandonFocus() {
        if (!focusHeld) return
        main.removeCallbacks(releaseFocus)
        main.postDelayed(releaseFocus, FOCUS_RELEASE_DELAY_MS)
    }

    private fun abandonFocusNow() {
        main.removeCallbacks(releaseFocus)
        if (!focusHeld) return
        audioManager.abandonAudioFocusRequest(focusRequest)
        focusHeld = false
    }

    private companion object {
        const val TAG = "VoicePlayer"

        /** Giữ focus thêm chừng này sau mỗi câu: đủ cho câu kế tiếp trong hàng đợi của AudioCoach. */
        const val FOCUS_RELEASE_DELAY_MS = 600L

        /** Rảnh chừng này thì ExoPlayer nhả bộ giải mã / AudioTrack (xem idleStop). */
        const val IDLE_STOP_MS = 10_000L
    }
}
