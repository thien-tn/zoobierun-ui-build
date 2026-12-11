package com.thientn.zombierun.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** Quyền cần trước khi bắt đầu phiên. Chỉ vị trí là bắt buộc; còn lại thiếu thì app vẫn chạy (giảm tính năng). */
object RunPermissions {
    val location = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    /** Tất cả quyền xin trong một lần khi bấm Bắt đầu. */
    fun all(): Array<String> = buildList {
        addAll(location)
        // Thông báo phiên chạy (Android 13+). Bị từ chối: dịch vụ vẫn chạy, thông báo chỉ không hiện.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        // Điều kiện của foregroundServiceType="health" (Android 14+). Thiếu: dịch vụ chỉ dùng loại location.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(Manifest.permission.ACTIVITY_RECOGNITION)
    }.toTypedArray()

    fun granted(context: Context, permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun hasLocation(context: Context): Boolean = location.any { granted(context, it) }

    fun hasFineLocation(context: Context): Boolean = granted(context, Manifest.permission.ACCESS_FINE_LOCATION)

    fun missing(context: Context): Array<String> = all().filterNot { granted(context, it) }.toTypedArray()
}
