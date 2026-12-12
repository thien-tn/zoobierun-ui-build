package com.thientn.zombierun.ui

import android.content.Context
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.thientn.zombierun.core.Lang
import com.thientn.zombierun.core.SyncConfig
import com.thientn.zombierun.sync.SyncError
import com.thientn.zombierun.sync.SyncManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Nối màn "Tài khoản & đồng bộ" (ui/Account.kt, chỉ là giao diện) với phần đồng bộ thật: SyncManager (runtime) và
// đăng nhập Google qua Credential Manager. Account.kt giữ nguyên như bản dựng giao diện; mọi thứ cần máy chủ nằm ở đây.

/** Câu báo của phần nối đồng bộ (không có trong SyncStr của Account.kt). */
internal enum class SyncMsg(val vi: String, val ja: String, val en: String) {
    SIGN_IN_FAILED("Không đăng nhập được. Thử lại sau.", "ログインできませんでした。後でもう一度お試しください。", "Could not sign in. Try again later."),
    EXPORT_DONE("Đã lưu tệp.", "保存しました。", "File saved."),
    EXPORT_FAILED("Không xuất được dữ liệu.", "書き出せませんでした。", "Could not export."),
    DELETE_FAILED("Không xoá được. Thử lại sau.", "削除できませんでした。後でもう一度お試しください。", "Could not delete. Try again later."),
    DELETE_RUN("Xoá lần chạy này", "このランを削除", "Delete this run"),
    DELETE_RUN_CONFIRM(
        "Xoá lần chạy này? Nếu đã đăng nhập, nó cũng bị xoá trên các thiết bị khác.",
        "このランを削除しますか？ログイン中は他の端末からも削除されます。",
        "Delete this run? If you are signed in, it is removed from your other devices too.",
    ),
    ;

    fun text(lang: Lang): String = when (lang) {
        Lang.VI -> vi
        Lang.JA -> ja
        Lang.EN -> en
    }
}

/** Lấy Google ID token qua Credential Manager (nút "Đăng nhập bằng Google"). null = người dùng huỷ. */
private suspend fun googleIdToken(activity: Context): String? {
    val option = GetSignInWithGoogleOption.Builder(SyncConfig.googleWebClientId).build()
    val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
    val cred = try {
        CredentialManager.create(activity).getCredential(activity, request).credential
    } catch (e: GetCredentialCancellationException) {
        return null
    }
    if (cred is CustomCredential && cred.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
        return GoogleIdTokenCredential.createFrom(cred.data).idToken
    }
    throw IllegalStateException("unexpected credential type ${cred.type}")
}

/** Màn Tài khoản với dữ liệu thật. Đăng nhập là tùy chọn; chưa đăng nhập thì app không gọi máy chủ. */
@Composable
internal fun AccountRoute(onBack: () -> Unit) {
    val lang = LocalI18n.current.get_lang()
    val sync by SyncManager.ui.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val activity = LocalActivity.current
    val context = LocalContext.current
    var message by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var exportJson by remember { mutableStateOf<String?>(null) }
    val saveExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val json = exportJson
        exportJson = null
        if (uri != null && json != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching { context.contentResolver.openOutputStream(uri)!!.use { it.write(json.toByteArray()) } }.isSuccess
                }
                message = (if (ok) SyncMsg.EXPORT_DONE else SyncMsg.EXPORT_FAILED).text(lang)
            }
        }
    }

    val actions = object : AccountActions {
        override fun signIn() {
            val act = activity ?: return
            if (working) return
            working = true
            message = null
            scope.launch {
                try {
                    val token = googleIdToken(act)
                    if (token != null && !SyncManager.signInWithGoogle(token)) message = SyncMsg.SIGN_IN_FAILED.text(lang)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    android.util.Log.w("Account", "Google sign-in failed", e)
                    message = SyncMsg.SIGN_IN_FAILED.text(lang)
                } finally {
                    working = false
                }
            }
        }

        override fun syncNow() {
            message = null
            SyncManager.syncNow()
        }

        override fun setSyncRoutes(on: Boolean) = SyncManager.setSyncRoutes(on)

        override fun exportData() {
            if (working) return
            working = true
            message = null
            scope.launch {
                val json = try {
                    SyncManager.export()
                } finally {
                    working = false
                }
                if (json == null) {
                    message = SyncMsg.EXPORT_FAILED.text(lang)
                } else {
                    exportJson = json
                    runCatching { saveExport.launch("run-or-rot-data.json") }.onFailure { message = SyncMsg.EXPORT_FAILED.text(lang) }
                }
            }
        }

        override fun signOut() {
            message = null
            SyncManager.signOut()
        }

        override fun deleteAccount() {
            if (working) return
            working = true
            message = null
            scope.launch {
                try {
                    if (!SyncManager.deleteAccount()) message = SyncMsg.DELETE_FAILED.text(lang)
                } finally {
                    working = false
                }
            }
        }
    }

    val account = sync.account
    AccountScreen(
        AccountUi(
            configured = SyncConfig.googleWebClientId.isNotEmpty(),
            who = account?.let { it.email ?: it.name ?: "Google" },
            lastSyncAt = sync.lastSyncAt,
            busy = sync.busy || working,
            syncRoutes = sync.syncRoutes,
            error = when (sync.error) {
                SyncError.NETWORK -> AccountError.NETWORK
                SyncError.SERVER -> AccountError.SERVER
                SyncError.SIGNED_OUT -> AccountError.SIGNED_OUT
                null -> null
            },
            message = message,
        ),
        actions,
        onBack = onBack,
    )
}
