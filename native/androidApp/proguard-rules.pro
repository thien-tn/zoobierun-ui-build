# Luật R8 riêng của ZoobieRun (release: isMinifyEnabled + isShrinkResources, R8 full mode mặc định của AGP).
# Thư viện đã mang sẵn consumer rules trong AAR/JAR (đã kiểm tra): kotlinx-coroutines, kotlinx-serialization
# (META-INF/com.android.tools/r8), Media3, Play services, AndroidX, MapLibre (proguard.txt trong AAR).
# File này chỉ bổ sung phần còn thiếu, có chú thích lý do cho từng nhóm.

# --- Thông tin debug: giữ số dòng để đọc stack trace (mapping.txt đi kèm AAB, Play tự giải mã) ---
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# --- kotlinx-serialization ---
# core dùng @Serializable (SessionSnapshot, RunRecord, TrackPoint, RunStats, EngineState, ZombieKind, AlertLevel...)
# và gọi trực tiếp Xxx.serializer() / serializer tuỳ biến (SmoothedFixSerializer, GameSettingsSerializer...).
# Lời gọi trực tiếp không cần reflection, nhưng giữ các luật chuẩn để an toàn khi ai đó dùng serializer<T>()
# hoặc Json.decodeFromString<T>() (tra serializer theo Companion/reflection).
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
-if @kotlinx.serialization.Serializable class ** {
    public static ** INSTANCE;
}
-keepclassmembers class <1> {
    public static <1> INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}
# Serializer sinh ra ($$serializer) cho mọi kiểu lưu bền của core: tên trường JSON phải giữ nguyên để
# đọc lại snapshot/lịch sử cũ sau khi cập nhật app (tên lấy từ descriptor, không từ tên field Java,
# nhưng giữ cả lớp cho chắc: gói core nhỏ).
-keep,includedescriptorclasses class com.thientn.zombierun.core.**$$serializer { *; }
-keepclassmembers @kotlinx.serialization.Serializable class com.thientn.zombierun.core.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
    <fields>;
}
-keepclassmembers enum com.thientn.zombierun.core.** {
    <fields>;
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-dontnote kotlinx.serialization.**
-dontwarn kotlinx.serialization.internal.ClassValueReferences

# --- MapLibre Native ---
# Phần C++ gọi ngược vào Java qua JNI (FindClass/GetMethodID/GetFieldID theo tên). Đã đối chiếu MapLibre 13.8.0
# (2026-12: tên lớp "org/maplibre/..." trong libmaplibre.so ↔ chú thích @Keep/hàm native trong classes.jar): 88 lớp mà libmaplibre.so tra theo tên đều được giữ bởi (a) @Keep trên
# lớp/thành viên (luật androidx.annotation + proguard-android-optimize.txt dùng -keepclasseswithmembers, nên giữ cả tên
# lớp), (b) hàm native (-keepclasseswithmembernames của AGP), hoặc (c) proguard.txt trong AAR (NativeMapOptions,
# RenderingStats*, TileOperation, org.maplibre.geojson.**). Vì vậy không còn giữ nguyên toàn bộ org.maplibre.android.**
# (-keep ... { *; } chặn cả việc bỏ mã thừa: offline, snapshotter, location component, annotation API... mà app không
# dùng). Lưới an toàn: -keepnames giữ TÊN mọi lớp/thành viên MapLibre còn được dùng (JNI tra theo tên không bao giờ hỏng
# vì đổi tên, lớp không bị gộp vào lớp khác), nhưng R8 vẫn bỏ được lớp/hàm không ai gọi.
# Nâng MapLibre lên bản mới: kiểm tra lại như trên. Nếu pre-launch report có NoSuchMethodError/NoSuchFieldError/ClassNotFoundException từ org.maplibre: thêm -keep cho
# đúng lớp đó (hoặc tạm khôi phục: -keep class org.maplibre.android.** { *; }).
# 2026-12: khôi phục luật an toàn. Bản release (minify) không được build / chạy thử trong CI, và -keepnames KHÔNG giữ
# thành viên chỉ được gọi từ mã native (R8 thấy không ai gọi thì bỏ) → JNI GetMethodID/GetFieldID hỏng lúc chạy.
# Chỉ thu hẹp lại sau khi đã chạy thử bản release thật (bản đồ, style, camera, annotation) trên máy.
-keep class org.maplibre.android.** { *; }
-keep interface org.maplibre.android.** { *; }
-dontwarn org.maplibre.**
# GeoJSON của MapLibre dùng Gson với TypeAdapter: Gson mang sẵn luật, chỉ giữ thêm kiểu chung (Signature ở trên).
-dontwarn com.google.gson.**
-dontwarn com.google.auto.value.**

# --- Coroutines ---
# kotlinx-coroutines-android mang sẵn luật cho ServiceLoader (MainDispatcherFactory, CoroutineExceptionHandler).
# Thêm dòng này để R8 không cảnh báo về các lớp chỉ có trên JVM desktop.
-dontwarn kotlinx.coroutines.debug.**

# --- Thành phần Android khai báo trong manifest (Activity, Service) đã được AGP tự giữ. ---
# --- Không có reflection nào khác trong app (đã kiểm tra: không Class.forName, không Gson/Moshi trên lớp của app). ---

# Credential Manager (đăng nhập Google): lớp provider của Play services được nạp bằng reflection.
-if class androidx.credentials.CredentialManager
-keep class androidx.credentials.playservices.** { *; }
