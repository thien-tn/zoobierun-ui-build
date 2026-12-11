package com.thientn.zombierun.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Sinh Baseline Profile cho :androidApp: `./gradlew :androidApp:generateReleaseBaselineProfile` với máy ảo / máy thật
 * API 33+ đang kết nối. Kết quả: native/androidApp/src/release/generated/baselineProfiles/ (gộp với
 * src/main/baseline-prof.txt viết tay lúc build release).
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    /** Khởi động lạnh tới Home (cả Startup Profile để sắp xếp dex). */
    @Test
    fun startup() = rule.collect(packageName = PACKAGE, includeInStartupProfile = true) {
        grantPermissions()
        pressHome()
        startActivityAndWait()
        skipOnboardingIfShown()
    }

    /** Cài đặt, Lịch sử và một ván Mock GPS qua đếm ngược tới màn hình chạy rồi kết thúc. */
    @Test
    fun journeys() = rule.collect(packageName = PACKAGE, maxIterations = 5, stableIterations = 2) {
        grantPermissions()
        pressHome()
        startActivityAndWait()
        skipOnboardingIfShown()
        browseSettingsAndHistory()
        mockRun()
    }
}
