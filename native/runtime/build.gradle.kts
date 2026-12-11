// Phần chạy game dùng chung cho app điện thoại (androidApp) và đồng hồ (wearApp):
// RunRepository + SessionManager, GPS (Fused), tải đường Overpass, giọng đọc ExoPlayer, rung, i18n của app.
// Package Kotlin giữ nguyên com.thientn.zombierun.* như khi còn nằm trong androidApp.
plugins {
    id("com.android.library")
}

android {
    namespace = "com.thientn.zombierun.runtime"
    compileSdk = 37
    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests {
            // Robolectric (src/test): cần tài nguyên/assets đã gộp; API Android không được shadow trả giá trị mặc định.
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }
}

tasks.withType<Test>().configureEach {
    maxHeapSize = "1536m"
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

/**
 * Gói giọng mặc định của mỗi ngôn ngữ (phần tử đầu trong src/voice_packs.json) chép từ public/voice/<lang>/<pack>/
 * vào assets/voice/<lang>/<pack>/. Ghi thêm assets/voice/packs.json = {"vi": "ngoc-huyen", ...}.
 * Dùng chung cho điện thoại và đồng hồ. Điện thoại đóng thêm các gói còn lại ở androidApp (bundleExtraVoicePacks*).
 */
abstract class BundleVoicePacksTask : DefaultTask() {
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
        val defaults = linkedMapOf<String, String>()
        for ((lang, list) in packs) {
            val id = list.firstOrNull()?.get("id") as? String ?: continue
            val src = voiceRoot.get().asFile.resolve("$lang/$id")
            if (!src.resolve("index.json").isFile) throw GradleException("Thiếu gói giọng mặc định: $src/index.json")
            src.copyRecursively(File(voiceOut, "$lang/$id"), overwrite = true)
            defaults[lang] = id
        }
        val json = defaults.entries.joinToString(",\n", "{\n", "\n}\n") { (k, v) -> "  \"$k\": \"$v\"" }
        File(voiceOut, "packs.json").writeText(json)
    }
}

val repoRoot = rootProject.layout.projectDirectory.dir("..")

androidComponents {
    onVariants { variant ->
        // Mỗi biến thể một task: AGP tự đặt outputDir cho thư mục sinh ra.
        val bundle = tasks.register<BundleVoicePacksTask>("bundleVoicePacks${variant.name.replaceFirstChar { it.uppercase() }}") {
            packsJson.set(repoRoot.file("src/voice_packs.json"))
            voiceRoot.set(repoRoot.dir("public/voice"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(bundle, BundleVoicePacksTask::outputDir)
    }
}

dependencies {
    api(project(":core"))
    api(libs.kotlinx.coroutines.android)
    api(libs.play.services.location)
    api(libs.media3.exoplayer)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.mockwebserver)
}
