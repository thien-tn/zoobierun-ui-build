package com.thientn.zombierun.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.StrKey
import kotlinx.coroutines.flow.MutableStateFlow
import java.text.DateFormat
import java.util.Date
import java.util.Locale

// Màn "Tài khoản & đồng bộ" (thiết kế E03) theo kiểu mới. File này CHỈ là giao diện: không có địa chỉ máy chủ, mã OAuth
// hay lời gọi mạng. Phần đăng nhập Google + đồng bộ thật (SyncManager, nhánh cloud sync của repo chính) nối vào qua
// [AccountBridge]: gán AccountBridge.ui / AccountBridge.actions lúc khởi động. Chưa nối thì màn hiện "chưa được cấu hình".

/** Chuỗi của phần Tài khoản & đồng bộ (vi, ja, en). */
internal enum class SyncStr(val vi: String, val ja: String, val en: String) {
    TITLE("Tài khoản & đồng bộ", "アカウントと同期", "Account & sync"),
    INTRO(
        "Không bắt buộc. Đăng nhập để sao lưu lịch sử chạy, EXP và cài đặt, và dùng tiếp trên thiết bị khác.",
        "任意です。ログインするとラン履歴・EXP・設定をバックアップし、他の端末でも続けられます。",
        "Optional. Sign in to back up your runs, EXP and settings, and continue on another device.",
    ),
    SIGNED_OUT("Chưa đăng nhập", "未ログイン", "Not signed in"),
    SIGN_IN("Đăng nhập bằng Google", "Google でログイン", "Sign in with Google"),
    NOT_CONFIGURED(
        "Đăng nhập Google chưa được cấu hình trong bản dựng này.",
        "このビルドでは Google ログインが未設定です。",
        "Google sign-in is not configured in this build.",
    ),
    SIGNED_IN("Đã đăng nhập", "ログイン中", "Signed in"),
    LAST_SYNC("Đồng bộ lần cuối: {when}", "最終同期：{when}", "Last synced: {when}"),
    NEVER("chưa có", "まだ", "not yet"),
    SYNCING("Đang đồng bộ…", "同期中…", "Syncing…"),
    SYNC_NOW("Đồng bộ ngay", "今すぐ同期", "Sync now"),
    ERR_NETWORK("Không kết nối được máy chủ. Sẽ thử lại sau.", "サーバーに接続できません。後で再試行します。", "Can't reach the server. Will retry later."),
    ERR_SERVER("Máy chủ gặp lỗi. Sẽ thử lại sau.", "サーバーエラー。後で再試行します。", "Server error. Will retry later."),
    ERR_SIGNED_OUT("Phiên đăng nhập đã hết. Hãy đăng nhập lại.", "ログインの有効期限が切れました。もう一度ログインしてください。", "Your session ended. Please sign in again."),
    ROUTES("Đồng bộ lộ trình GPS", "GPS ルートを同期", "Sync GPS routes"),
    ROUTES_DESC(
        "Tắt: chỉ gửi quãng đường, thời gian, kết quả. Lộ trình ở lại trên máy này.",
        "オフ：距離・時間・結果のみ送信。ルートはこの端末に残ります。",
        "Off: only distance, time and result are sent. Routes stay on this device.",
    ),
    EXPORT("Xuất dữ liệu (JSON)", "データを書き出す（JSON）", "Export data (JSON)"),
    SIGN_OUT("Đăng xuất", "ログアウト", "Sign out"),
    SIGN_OUT_NOTE(
        "Dữ liệu trên máy này vẫn giữ nguyên, chỉ ngừng đồng bộ.",
        "この端末のデータは残り、同期だけ止まります。",
        "Data on this device stays; syncing just stops.",
    ),
    DELETE("Xoá tài khoản và dữ liệu cloud", "アカウントとクラウドのデータを削除", "Delete account and cloud data"),
    DELETE_CONFIRM(
        "Xoá vĩnh viễn tài khoản và toàn bộ dữ liệu trên máy chủ? Dữ liệu trên máy này vẫn giữ nguyên.",
        "アカウントとサーバー上のすべてのデータを完全に削除しますか？この端末のデータは残ります。",
        "Permanently delete your account and all data on the server? Data on this device stays.",
    ),
    ;

    fun text(lang: Lang): String = when (lang) {
        Lang.VI -> vi
        Lang.JA -> ja
        Lang.EN -> en
    }
}

enum class AccountError { NETWORK, SERVER, SIGNED_OUT }

/** Trạng thái hiển thị của màn Tài khoản. [who] null = chưa đăng nhập. */
data class AccountUi(
    /** false: bản dựng không có đăng nhập Google (chưa nối phần đồng bộ). */
    val configured: Boolean = false,
    val who: String? = null,
    /** ms epoch; 0 = chưa đồng bộ lần nào. */
    val lastSyncAt: Long = 0L,
    val busy: Boolean = false,
    val syncRoutes: Boolean = false,
    val error: AccountError? = null,
    /** Câu báo một lần (xuất tệp xong, không đăng nhập được...). */
    val message: String? = null,
)

interface AccountActions {
    fun signIn() {}
    fun syncNow() {}
    fun setSyncRoutes(on: Boolean) {}
    fun exportData() {}
    fun signOut() {}
    fun deleteAccount() {}
}

/** Điểm nối giữa giao diện và phần đồng bộ thật. Mặc định: chưa cấu hình, mọi thao tác không làm gì. */
object AccountBridge {
    val ui = MutableStateFlow(AccountUi())
    var actions: AccountActions = object : AccountActions {}
}

@Composable
internal fun AccountScreen(ui: AccountUi, actions: AccountActions, onBack: () -> Unit, confirmDeleteInitially: Boolean = false) {
    BackHandler(onBack = onBack)
    val i18n = LocalI18n.current
    val lang = i18n.get_lang()
    var confirmDelete by rememberSaveable { mutableStateOf(confirmDeleteInitially) }
    val pill = RoundedCornerShape(28.dp)
    Column(
        Modifier.fillMaxSize().screenSafeArea().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ScreenHeader(SyncStr.TITLE.text(lang), i18n.t(StrKey.back), onBack)

        // Thẻ trạng thái: ảnh đại diện tròn + đã / chưa đăng nhập + lần đồng bộ cuối.
        val signedIn = ui.who != null
        PanelCard(borderColor = if (signedIn) Accent else Outline) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(
                    Modifier
                        .size(56.dp)
                        .background(if (signedIn) Accent else SurfaceRaised, CircleShape)
                        .border(1.dp, Outline, CircleShape)
                        .clearAndSetSemantics { },
                    contentAlignment = Alignment.Center,
                ) {
                    if (signedIn) {
                        Text(ui.who!!.take(1).uppercase(), color = OnSignal, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                    } else {
                        GlyphIcon(Glyph.USER, Muted, 28.dp)
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        (if (signedIn) SyncStr.SIGNED_IN else SyncStr.SIGNED_OUT).text(lang),
                        color = if (signedIn) Accent else TextMain,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    if (signedIn) {
                        Text(ui.who!!, color = TextMain, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val whenText = if (ui.lastSyncAt > 0) {
                            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.forLanguageTag(i18n.lang_tag()))
                                .format(Date(ui.lastSyncAt))
                        } else {
                            SyncStr.NEVER.text(lang)
                        }
                        Text(
                            if (ui.busy) SyncStr.SYNCING.text(lang) else SyncStr.LAST_SYNC.text(lang).replace("{when}", whenText),
                            color = Muted,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
            if (!signedIn) Text(SyncStr.INTRO.text(lang), color = Muted, fontSize = 14.sp)
        }
        ui.error?.let { WarnCard(errorText(it, lang)) }
        ui.message?.let { Text(it, color = Muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 4.dp)) }

        if (!signedIn) {
            if (ui.configured) {
                Button(onClick = actions::signIn, enabled = !ui.busy, shape = pill, modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp)) {
                    GlyphIcon(Glyph.USER, OnSignal, 22.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(SyncStr.SIGN_IN.text(lang), fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                }
            } else {
                WarnCard(SyncStr.NOT_CONFIGURED.text(lang))
            }
        } else {
            PanelCard(spacing = 4.dp) {
                ToggleRow(Glyph.FLAG, SyncStr.ROUTES.text(lang), SyncStr.ROUTES_DESC.text(lang), ui.syncRoutes, actions::setSyncRoutes)
            }
            Button(onClick = actions::syncNow, enabled = !ui.busy, shape = pill, modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp)) {
                Text(
                    (if (ui.busy) SyncStr.SYNCING else SyncStr.SYNC_NOW).text(lang),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                )
            }
            OutlinedButton(
                onClick = actions::exportData,
                enabled = !ui.busy,
                shape = pill,
                border = BorderStroke(1.dp, Outline),
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) { Text(SyncStr.EXPORT.text(lang), color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
            OutlinedButton(
                onClick = actions::signOut,
                shape = pill,
                border = BorderStroke(1.dp, Outline),
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) { Text(SyncStr.SIGN_OUT.text(lang), color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
            Text(
                SyncStr.SIGN_OUT_NOTE.text(lang),
                color = Muted,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(
                onClick = { confirmDelete = true },
                enabled = !ui.busy,
                shape = pill,
                border = BorderStroke(1.dp, Danger),
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) { Text(SyncStr.DELETE.text(lang), color = Danger, fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            icon = {
                Box(
                    Modifier.size(56.dp).background(Danger, CircleShape).clearAndSetSemantics { },
                    contentAlignment = Alignment.Center,
                ) { GlyphIcon(Glyph.CLOSE, OnSignal, 28.dp) }
            },
            text = {
                Text(
                    SyncStr.DELETE_CONFIRM.text(lang),
                    color = TextMain,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    actions.deleteAccount()
                }) { Text(i18n.t(StrKey.confirm), color = Danger, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text(i18n.t(StrKey.cancel), color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            },
            shape = CardShape,
            containerColor = SurfaceBg,
        )
    }
}

private fun errorText(e: AccountError, lang: Lang): String = when (e) {
    AccountError.NETWORK -> SyncStr.ERR_NETWORK
    AccountError.SERVER -> SyncStr.ERR_SERVER
    AccountError.SIGNED_OUT -> SyncStr.ERR_SIGNED_OUT
}.text(lang)
