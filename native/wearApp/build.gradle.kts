// App Wear OS: chạy game độc lập trên đồng hồ, hoặc màn hình phụ khi điện thoại đang có phiên (radar, rung, nhịp tim). Xem native/docs/wear.md.
// AGP 9 có sẵn Kotlin (built-in Kotlin), nên không cần plugin org.jetbrains.kotlin.android.
plugins {
    id("com.android.application")
    alias(libs.plugins.kotlin.compose)
}

// --- Phát hành: cùng keystore và cùng nguồn phiên bản với androidApp (Data Layer yêu cầu cùng chữ ký) ---
// Mỗi giá trị đọc từ Gradle property (-PZR_... hoặc ~/.gradle/gradle.properties) trước, rồi biến môi trường.
fun releaseProp(name: String): String? =
    providers.gradleProperty(name).orElse(providers.environmentVariable(name)).orNull?.takeIf { it.isNotBlank() }

val releaseKeystore: File? = releaseProp("ZR_KEYSTORE_FILE")?.let { file(it) }?.takeIf { it.isFile }
val hasReleaseSigning: Boolean = releaseKeystore != null &&
    listOf("ZR_KEYSTORE_PASSWORD", "ZR_KEY_ALIAS", "ZR_KEY_PASSWORD").all { releaseProp(it) != null }

val wearTargetSdk = 36

// versionCode của điện thoại: ZR_VERSION_CODE nếu có, không thì GITHUB_RUN_NUMBER, máy local = 1 (giống androidApp).
val phoneVersionCode: Int = (releaseProp("ZR_VERSION_CODE") ?: releaseProp("GITHUB_RUN_NUMBER"))?.toIntOrNull() ?: 1

// Play yêu cầu versionCode của APK/AAB đồng hồ KHÁC mọi versionCode khác của cùng package (mọi form factor, mọi track).
// Theo gợi ý của Google (2 chữ số đầu = targetSdk): wear = targetSdk * 10_000_000 + mã điện thoại, ví dụ 360000123.
// Luôn lớn hơn mã điện thoại (miễn là mã điện thoại < 360 triệu) và tăng cùng nhịp với nó; nâng targetSdk lên 37 thì
// mã chỉ tăng thêm, không bao giờ lùi. Xem native/docs/wear.md.
val wearVersionCode: Int = wearTargetSdk * 10_000_000 + phoneVersionCode
val appVersionName: String = releaseProp("ZR_VERSION_NAME") ?: "0.1.0"

// Không để bản tải lên Play âm thầm ký bằng debug key: bundleRelease (AAB cho Play) luôn cần keystore phát hành;
// assembleRelease chỉ bị chặn trên CI khi đặt ZR_REQUIRE_RELEASE_SIGNING=true (máy dev vẫn build thử bằng debug key).
val requireSigningForAssemble: Boolean =
    providers.environmentVariable("CI").orNull != null && releaseProp("ZR_REQUIRE_RELEASE_SIGNING") == "true"
val bundleReleasePath: String = "${project.path}:bundleRelease"
val assembleReleasePath: String = "${project.path}:assembleRelease"
gradle.taskGraph.whenReady {
    if (!hasReleaseSigning) {
        val blocked = allTasks.firstOrNull {
            it.path == bundleReleasePath || (requireSigningForAssemble && it.path == assembleReleasePath)
        }
        if (blocked != null) {
            throw GradleException(
                "${blocked.path} needs the release keystore: set ZR_KEYSTORE_FILE, ZR_KEYSTORE_PASSWORD, ZR_KEY_ALIAS and " +
                    "ZR_KEY_PASSWORD (Gradle properties or environment). Refusing to sign this build with the debug key.",
            )
        }
    }
}

android {
    namespace = "com.thientn.zombierun"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.thientn.zombierun" // trùng app điện thoại: bắt buộc cho Data Layer
        minSdk = 30 // Health Services cần API 30 (Wear OS 3)
        targetSdk = wearTargetSdk
        versionCode = wearVersionCode
        versionName = appVersionName
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = releaseProp("ZR_KEYSTORE_PASSWORD")
                keyAlias = releaseProp("ZR_KEY_ALIAS")
                keyPassword = releaseProp("ZR_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            } else {
                // Debug key: đồng hồ chỉ nói chuyện được với bản điện thoại cũng ký bằng debug key của CÙNG máy build.
                logger.warn(
                    "w: ZoobieRun Wear release is signed with the DEBUG key (ZR_KEYSTORE_* not set). " +
                        "Do not upload this build to Google Play.",
                )
                signingConfig = signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }

    androidResources {
        // Giao diện chỉ vi/ja/en: bỏ bản dịch thừa của thư viện.
        localeFilters += setOf("vi", "ja", "en")
    }

    packaging {
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "DebugProbesKt.bin", "kotlin-tooling-metadata.json")
        }
    }

    testOptions {
        // Robolectric (WearSettings, RunSync, DemoStates...): cần tài nguyên + manifest đã gộp; stub android.jar trả
        // giá trị mặc định cho test JVM thuần (SystemClock, Log).
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }

    lint {
        abortOnError = providers.gradleProperty("zrLintReportOnly").orNull != "true"
        checkReleaseBuilds = true
    }
}

dependencies {
    implementation(libs.profileinstaller)
    implementation(project(":core"))
    // Chạy game độc lập trên đồng hồ: RunRepository + SessionManager, GPS Fused, Overpass, giọng đọc (dùng chung với điện thoại).
    implementation(project(":runtime"))
    // Wear Compose 1.5 tự kéo compose-ui/foundation; BOM của điện thoại chỉ để căn phiên bản các artifact Compose
    // dùng chung (Gradle chọn bản mới hơn, Compose giữ tương thích ngược nên Wear Compose 1.5 chạy được trên đó).
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.wear.compose.material3)
    implementation(libs.wear.compose.foundation)
    implementation(libs.activity.compose)
    // play-services-base kéo fragment 1.0 vào; Activity Result API cần ≥ 1.3 (lint InvalidFragmentVersionForActivityResult).
    implementation(libs.androidx.fragment)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.play.services.wearable)
    // wear-ongoing mang theo androidx.core (NotificationCompat, ServiceCompat, ContextCompat) qua api.
    implementation(libs.wear.ongoing)
    implementation(libs.health.services.client)
    // Chế độ Ghép: mở ZoobieRun trên điện thoại (RemoteActivityHelper). Ghi thẳng toạ độ (không qua version catalog,
    // gradle/libs.versions.toml do module khác quản lý). 1.2.0 = bản ổn định mới nhất (02/2026).
    implementation("androidx.wear:wear-remote-interactions:1.2.0")

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.robolectric)
}
