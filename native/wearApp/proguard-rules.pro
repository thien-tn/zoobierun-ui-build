# Luật R8 riêng của app Wear OS (release: isMinifyEnabled + isShrinkResources, R8 full mode).
# Thư viện mang sẵn consumer rules: kotlinx-coroutines, kotlinx-serialization, Play services (wearable),
# AndroidX (wear-ongoing, health-services-client, Compose). File này chỉ thêm phần còn thiếu.

# Giữ số dòng để đọc stack trace (mapping.txt).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# --- kotlinx-serialization: WatchState / WatchEvent / WatchBlip của core (WearProtocol.kt), và từ khi đồng hồ chạy game
# độc lập (:runtime) cả kiểu lưu bền của core (SessionSnapshot, RunRecord, prefs...) ---
# Tên trường JSON là hợp đồng với app điện thoại / dữ liệu đã lưu: giữ serializer sinh ra và Companion như androidApp.
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault,InnerClasses,Signature
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}
-if @kotlinx.serialization.Serializable class ** {
    static **$* *;
}
-keepclassmembers class <2>$<3> {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.thientn.zombierun.core.**$$serializer { *; }
-keepclassmembers @kotlinx.serialization.Serializable class com.thientn.zombierun.core.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
    <fields>;
}
-if @kotlinx.serialization.Serializable class ** {
    public static ** INSTANCE;
}
-keepclassmembers class <1> {
    public static <1> INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers enum com.thientn.zombierun.core.** {
    <fields>;
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-dontnote kotlinx.serialization.**
-dontwarn kotlinx.serialization.internal.ClassValueReferences

# --- Coroutines: lớp chỉ có trên JVM desktop ---
-dontwarn kotlinx.coroutines.debug.**

# WatchListenerService, WatchRunService, SoloRunService, MainActivity khai báo trong manifest: AGP tự giữ.
# Không có reflection nào khác trong app.
