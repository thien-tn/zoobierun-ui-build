// Sinh Baseline Profile (BaselineProfileGenerator) và đo khởi động lạnh (StartupBenchmark) cho :androidApp, trên máy ảo
// hoặc máy thật API 33+ (không cần root). Chạy bằng workflow .github/workflows/baseline-profile.yml, xem
// native/docs/release.md. AGP 9 có sẵn Kotlin (built-in Kotlin), như :androidApp.
plugins {
    id("com.android.test")
    alias(libs.plugins.androidx.baselineprofile)
}

android {
    namespace = "com.thientn.zombierun.baselineprofile"
    compileSdk = 37

    defaultConfig {
        minSdk = 28
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // App được sinh profile / đo (build type nonMinifiedRelease / benchmarkRelease do plugin tạo từ release).
    targetProjectPath = ":androidApp"

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

baselineProfile {
    // Dùng máy đang kết nối (máy ảo của android-emulator-runner trong CI), không dùng Gradle Managed Device.
    useConnectedDevices = true
}

dependencies {
    implementation(libs.androidx.test.junit)
    implementation(libs.uiautomator)
    implementation(libs.benchmark.macro.junit4)
}
