// ZoobieRun native: lõi game KMP (core) + app Android (androidApp). Wear OS (wearApp) và iOS thêm ở W1/I1.
pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "zoobierun-native"

include(":core")
// Lớp app dùng chung cho iOS/watchOS (KMP; test JVM chạy được cả với -PcoreOnly=true). XCFramework "ZombieCore".
include(":shared")
// -PcoreOnly=true: chỉ build/test lõi game, không cần Android SDK (dùng khi máy không có SDK).
if (providers.gradleProperty("coreOnly").orNull != "true") {
    include(":runtime")
    include(":androidApp")
    include(":wearApp")
    // Sinh Baseline Profile + Macrobenchmark khởi động cho :androidApp (chạy trên máy ảo, xem native/docs/release.md).
    include(":baselineprofile")
}
