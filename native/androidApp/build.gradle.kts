// App Android. AGP 9 có sẵn Kotlin (built-in Kotlin), nên không cần plugin org.jetbrains.kotlin.android.
plugins {
    id("com.android.application")
    alias(libs.plugins.kotlin.compose)
    // Baseline Profile (phía dùng): gộp profile do :baselineprofile sinh (src/release/generated/baselineProfiles) với
    // src/main/baseline-prof.txt viết tay. Plugin cũng thêm build type benchmarkRelease / nonMinifiedRelease (từ release).
    alias(libs.plugins.androidx.baselineprofile)
}

// --- Phát hành: ký, phiên bản (xem native/docs/release.md) ---
// Mỗi giá trị đọc từ Gradle property (-PZR_... hoặc ~/.gradle/gradle.properties) trước, rồi biến môi trường.
// Không bao giờ commit keystore hay mật khẩu vào repo.
fun releaseProp(name: String): String? =
    providers.gradleProperty(name).orElse(providers.environmentVariable(name)).orNull?.takeIf { it.isNotBlank() }

val releaseKeystore: File? = releaseProp("ZR_KEYSTORE_FILE")?.let { file(it) }?.takeIf { it.isFile }
val hasReleaseSigning: Boolean = releaseKeystore != null &&
    listOf("ZR_KEYSTORE_PASSWORD", "ZR_KEY_ALIAS", "ZR_KEY_PASSWORD").all { releaseProp(it) != null }

// versionCode: ZR_VERSION_CODE nếu có, không thì số lần chạy của GitHub Actions (tăng dần), máy local = 1.
val appVersionCode: Int = (releaseProp("ZR_VERSION_CODE") ?: releaseProp("GITHUB_RUN_NUMBER"))?.toIntOrNull() ?: 1
// versionName: sửa giá trị mặc định ở đây khi phát hành bản mới, hoặc truyền -PZR_VERSION_NAME=1.2.3.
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
    compileSdk = 37 // thư viện Compose mới yêu cầu; targetSdk vẫn 36 theo yêu cầu Play

    defaultConfig {
        applicationId = "com.thientn.zombierun"
        minSdk = 26
        targetSdk = 36
        versionCode = appVersionCode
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
            // R8 chạy full mode (mặc định từ AGP 8); luật riêng của app ở proguard-rules.pro.
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            } else {
                // Không có keystore (máy dev, PR từ fork): vẫn build được để cài thử, nhưng KHÔNG tải bản này lên Play.
                logger.warn(
                    "w: ZoobieRun release is signed with the DEBUG key (ZR_KEYSTORE_FILE / ZR_KEYSTORE_PASSWORD / " +
                        "ZR_KEY_ALIAS / ZR_KEY_PASSWORD not set or keystore missing). Do not upload this build to Google Play.",
                )
                signingConfig = signingConfigs.getByName("debug")
            }
        }
    }

    androidResources {
        // App chỉ có giao diện vi/ja/en (core I18n): bỏ bản dịch thừa của thư viện (Compose, Play services, Media3…,
        // vài chục ngôn ngữ) khỏi APK/AAB. Chuỗi hệ thống của thư viện hiển thị tiếng Anh nếu máy đặt ngôn ngữ khác.
        localeFilters += setOf("vi", "ja", "en")
    }

    packaging {
        resources {
            // Tệp chỉ dùng cho debugger/công cụ build, không cần lúc chạy (DebugProbesKt.bin: coroutines debug agent).
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "DebugProbesKt.bin", "kotlin-tooling-metadata.json")
        }
    }

    lint {
        // lintVitalRelease (chạy cùng assembleRelease/bundleRelease) chặn bản release khi có lỗi "fatal": cần
        // abortOnError = true, vì abortOnError = false cũng tắt việc chặn đó. Lint đầy đủ trong CI chạy ở lệnh riêng với
        // -PzrLintReportOnly=true: chỉ báo cáo (HTML/SARIF), không làm đỏ build. Kiểm tra luôn :runtime (checkDependencies).
        abortOnError = providers.gradleProperty("zrLintReportOnly").orNull != "true"
        checkReleaseBuilds = true
        checkDependencies = true
        warningsAsErrors = false
        htmlReport = true
        sarifReport = true
        // Kiểm tra phiên bản mới cần mạng (Google Maven): nhiễu và không ổn định trên CI.
        disable += setOf("NewerVersionAvailable", "GradleDependency", "AndroidGradlePluginVersion")
    }

    bundle {
        // Ngôn ngữ giao diện chọn trong app (core I18n), không theo locale máy: giữ mọi tài nguyên ngôn ngữ trong
        // base APK để đổi ngôn ngữ không cần tải thêm split. ABI và mật độ màn hình vẫn tách như mặc định.
        language { enableSplit = false }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }

    testOptions {
        unitTests {
            // Robolectric (src/test): cần tài nguyên đã gộp; API Android không được shadow trả giá trị mặc định.
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }
}

baselineProfile {
    // Lưu profile sinh ra vào src/release/generated/baselineProfiles/ (commit vào repo bởi workflow
    // baseline-profile.yml). Không tự sinh khi build release: cần máy ảo, CI thường không có.
    saveInSrc = true
    automaticGenerationDuringBuild = false
    // AGP mới hơn bản plugin đã thử: chỉ là cảnh báo, không chặn build.
    warnings { maxAgpVersion = false }
}

tasks.withType<Test>().configureEach {
    maxHeapSize = "1536m"
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

/**
 * Điện thoại đóng đủ mọi gói giọng AI (src/voice_packs.json, 10 gói ~31 MB): chép các gói KHÔNG phải mặc định từ
 * public/voice/<lang>/<pack>/ vào assets/voice/<lang>/<pack>/. Gói mặc định và packs.json đã do :runtime đóng
 * (bundleVoicePacks*, dùng chung với đồng hồ, nơi chỉ giữ gói mặc định cho nhẹ). VoicePack.bundledIds liệt kê
 * assets/voice/<lang>/ nên màn chọn giọng tự bật đủ các gói.
 */
abstract class BundleExtraVoicePacksTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val packsJson: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val voiceRoot: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun bundle() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        val voiceOut = File(out, "voice").apply { mkdirs() }
        @Suppress("UNCHECKED_CAST")
        val packs = groovy.json.JsonSlurper().parse(packsJson.get().asFile) as Map<String, List<Map<String, Any?>>>
        for ((lang, list) in packs) {
            for (pack in list.drop(1)) {
                val id = pack["id"] as? String ?: continue
                val src = voiceRoot.get().asFile.resolve("$lang/$id")
                if (!src.resolve("index.json").isFile) throw GradleException("Thiếu gói giọng: $src/index.json")
                src.copyRecursively(File(voiceOut, "$lang/$id"), overwrite = true)
            }
        }
    }
}

val voiceRepoRoot = rootProject.layout.projectDirectory.dir("..")

androidComponents {
    onVariants { variant ->
        val bundle = tasks.register<BundleExtraVoicePacksTask>(
            "bundleExtraVoicePacks${variant.name.replaceFirstChar { it.uppercase() }}",
        ) {
            packsJson.set(voiceRepoRoot.file("src/voice_packs.json"))
            voiceRoot.set(voiceRepoRoot.dir("public/voice"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(bundle, BundleExtraVoicePacksTask::outputDir)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":runtime"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.play.services.location)
    implementation(libs.play.services.wearable)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.media3.exoplayer)
    implementation(libs.maplibre.android)
    // Đăng nhập Google (tùy chọn) qua Credential Manager, cho đồng bộ cloud.
    implementation(libs.credentials)
    implementation(libs.credentials.play.services.auth)
    implementation(libs.googleid)
    // Cài Baseline Profile (src/main/baseline-prof.txt + profile của Compose/AndroidX) khi cài ngoài Play (APK từ CI).
    implementation(libs.profileinstaller)

    // Profile sinh bởi :baselineprofile (chỉ dùng khi chạy generateBaselineProfile).
    baselineProfile(project(":baselineprofile"))

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    // Test giao diện Compose chạy trên Robolectric (src/test): createComposeRule cần ComponentActivity trong manifest
    // của bản debug (ui-test-manifest), phiên bản theo Compose BOM.
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(platform(libs.compose.bom))
    debugImplementation(libs.compose.ui.test.manifest)
}
