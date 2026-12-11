import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

// Lớp app dùng chung cho iPhone + Apple Watch (port RunRepository / LocationPolicy / Overpass cache / giọng nói / giao
// thức đồng hồ của :runtime, không phụ thuộc Android). Swift dùng qua XCFramework tĩnh "ZombieCore" (export :core và
// :shared): ./gradlew -PcoreOnly=true -Papple=true :shared:assembleZombieCoreXCFramework (cần máy Mac).
// Target JVM chỉ để chạy unit test trên Linux CI: ./gradlew -PcoreOnly=true :shared:jvmTest
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

val appleTargets = providers.gradleProperty("apple").orNull == "true"

kotlin {
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    if (appleTargets) {
        val xcf = XCFramework("ZombieCore")
        listOf(
            iosArm64(),
            iosSimulatorArm64(),
            watchosArm64(),
            watchosDeviceArm64(),
            watchosSimulatorArm64(),
        ).forEach { target ->
            target.binaries.framework {
                baseName = "ZombieCore"
                isStatic = true
                // Swift thấy trực tiếp các kiểu của core (SessionView, Prefs, WatchState...) không cần tiền tố.
                export(project(":core"))
                binaryOption("bundleId", "com.thientn.zombierun.core")
                xcf.add(this)
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":core"))
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.coroutines.core)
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
