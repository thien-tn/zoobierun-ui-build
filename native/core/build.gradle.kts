import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Lõi game dùng chung: không phụ thuộc Android, chạy được trên Android, Wear OS và (sau này) iOS/watchOS.
// Hiện chỉ bật target JVM: app Android và Wear OS dùng thẳng artifact JVM.
// Target Apple (iOS/watchOS) chỉ bật khi có -Papple=true (CI macOS build XCFramework qua :shared), để build Android /
// Linux không phải tải toolchain Kotlin/Native.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    // Độ phủ test: ./gradlew -PcoreOnly=true :core:koverHtmlReport (build/reports/kover/html) / :core:koverXmlReport
    id("org.jetbrains.kotlinx.kover")
}

// -Papple=true: thêm target iOS + watchOS (cần máy Mac để biên dịch). Mặc định chỉ JVM như trước.
val appleTargets = providers.gradleProperty("apple").orNull == "true"

kotlin {
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    if (appleTargets) {
        iosArm64()
        iosSimulatorArm64()
        watchosArm64()
        watchosDeviceArm64()
        watchosSimulatorArm64()
    }

    sourceSets {
        commonMain.dependencies {
            // road_network: parse JSON Overpass; load_area là hàm suspend (fetch do app tiêm vào)
            // api: JsonElement (build_graph) và CoroutineScope/suspend (RoadNetwork) nằm trong API công khai
            api(libs.kotlinx.serialization.json)
            api(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        jvmTest.dependencies {
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}

tasks.withType<Test>().configureEach {
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
