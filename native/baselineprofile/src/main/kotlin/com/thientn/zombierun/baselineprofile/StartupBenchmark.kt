package com.thientn.zombierun.baselineprofile

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Khởi động lạnh tới Home: không biên dịch trước (CompilationMode.None) so với có Baseline Profile
 * (Partial(Require): thiếu profile trong APK thì báo lỗi). Chạy trên bản benchmarkRelease:
 * `./gradlew :baselineprofile:connectedBenchmarkReleaseAndroidTest
 *  -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.enabledRules=Macrobenchmark`
 * (máy ảo: thêm ...androidx.benchmark.suppressErrors=EMULATOR; số đo trên máy ảo chỉ để so sánh tương đối).
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun startupNoCompilation() = startup(CompilationMode.None())

    @Test
    fun startupBaselineProfile() = startup(CompilationMode.Partial(BaselineProfileMode.Require))

    private fun startup(mode: CompilationMode) {
        var prepared = false
        rule.measureRepeated(
            packageName = PACKAGE,
            metrics = listOf(StartupTimingMetric()),
            compilationMode = mode,
            startupMode = StartupMode.COLD,
            iterations = 10,
            setupBlock = {
                // Đo màn hình Home, không phải onboarding: qua onboarding một lần (lưu bền trong prefs của app).
                if (!prepared) {
                    grantPermissions()
                    startActivityAndWait()
                    skipOnboardingIfShown()
                    prepared = true
                }
                pressHome()
            },
        ) {
            startActivityAndWait()
        }
    }
}
