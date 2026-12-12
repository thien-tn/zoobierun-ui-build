package com.thientn.zombierun.platform

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log

/** Nhóm hãng có trình "tối ưu pin" riêng hay giết app nền (theo dontkillmyapp.com). */
enum class OemFamily { XIAOMI, SAMSUNG, OPPO, VIVO, HUAWEI, OTHER }

/**
 * Phát hiện hãng và mở đúng trang cài đặt pin. KHÔNG dùng ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS (cần quyền
 * REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Play chỉ cho một số loại app; app chạy bộ dùng foreground service là đủ).
 * Mọi Intent OEM đều thử trong try/catch (activity có thể không tồn tại / không export trên bản ROM khác), rồi lùi về
 * danh sách tối ưu pin của hệ thống, rồi trang thông tin app.
 */
object BatteryOptimization {
    private const val TAG = "BatteryOptimization"

    fun oem(): OemFamily {
        val m = (Build.MANUFACTURER.orEmpty() + " " + Build.BRAND.orEmpty()).lowercase()
        return when {
            listOf("xiaomi", "redmi", "poco").any { it in m } -> OemFamily.XIAOMI
            "samsung" in m -> OemFamily.SAMSUNG
            listOf("oppo", "realme", "oneplus").any { it in m } -> OemFamily.OPPO
            listOf("vivo", "iqoo").any { it in m } -> OemFamily.VIVO
            listOf("huawei", "honor").any { it in m } -> OemFamily.HUAWEI
            else -> OemFamily.OTHER
        }
    }

    /** App đã nằm ngoài Doze/App Standby (người dùng chọn "Không hạn chế" / "Không tối ưu hoá")? */
    fun isIgnoringBatteryOptimizations(context: Context): Boolean = try {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        pm.isIgnoringBatteryOptimizations(context.packageName)
    } catch (e: RuntimeException) {
        false
    }

    /** Các Intent ứng viên theo thứ tự ưu tiên cho hãng [family]. */
    fun candidateIntents(context: Context, family: OemFamily = oem()): List<Intent> {
        val pkg = context.packageName
        val oem = when (family) {
            OemFamily.XIAOMI -> listOf(
                // MIUI/HyperOS: Tiết kiệm pin của app → "Không hạn chế".
                component("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity")
                    .putExtra("package_name", pkg)
                    .putExtra("package_label", appLabel(context)),
                // Tự khởi động.
                component("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            )
            // One UI: "Pin" → "Không hạn chế" nằm ngay trong trang thông tin app.
            OemFamily.SAMSUNG -> listOf(appDetails(pkg))
            OemFamily.OPPO -> listOf(
                component("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                component("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
                component("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
                component("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"),
            )
            OemFamily.VIVO -> listOf(
                component("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                component("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
            )
            OemFamily.HUAWEI -> listOf(
                component("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                component("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                component("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
            )
            OemFamily.OTHER -> emptyList()
        }
        return oem + listOf(
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            appDetails(pkg),
        )
    }

    /** Mở trang cài đặt phù hợp nhất; false nếu không mở được trang nào. */
    fun openSettings(context: Context, family: OemFamily = oem()): Boolean {
        for (intent in candidateIntents(context, family)) {
            if (tryStart(context, intent)) return true
        }
        return false
    }

    /** Mở trang thông tin app (Pin → Không hạn chế trên Android 12+). */
    fun openAppDetails(context: Context): Boolean = tryStart(context, appDetails(context.packageName))

    private fun tryStart(context: Context, intent: Intent): Boolean = try {
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        // Activity OEM không export trên bản ROM này.
        false
    } catch (e: RuntimeException) {
        Log.w(TAG, "Không mở được $intent", e)
        false
    }

    private fun component(pkg: String, cls: String): Intent = Intent().setComponent(ComponentName(pkg, cls))

    private fun appDetails(pkg: String): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null))

    private fun appLabel(context: Context): String = try {
        context.applicationInfo.loadLabel(context.packageManager).toString()
    } catch (e: RuntimeException) {
        "Run or Rot"
    }
}
