// AGP phải nằm cùng classloader với Kotlin Gradle plugin (AGP 9 dùng built-in Kotlin),
// nên được đưa lên classpath gốc ở đây. -PcoreOnly=true bỏ AGP để build lõi khi không có Google Maven/Android SDK.
buildscript {
    if (providers.gradleProperty("coreOnly").orNull != "true") {
        repositories {
            google()
            mavenCentral()
        }
        dependencies {
            classpath("com.android.tools.build:gradle:${libs.versions.agp.get()}")
        }
    }
}

plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlin.compose) apply false
    // Đo độ phủ test của lõi (koverHtmlReport / koverXmlReport), chỉ áp dụng cho :core
    id("org.jetbrains.kotlinx.kover") version "0.9.11" apply false
}
