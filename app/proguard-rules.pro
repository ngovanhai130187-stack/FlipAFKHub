# Giữ nguyên toàn bộ lớp của Pixdesk & DexB Personal 2.0 (bao gồm IPC app_process UID 2000, Room, DataStore, DTO Gemini REST, CoverTaskGuard, QuickPanel, Keystore)
-keep class com.flipafk.hub.** { *; }
-keep class com.flipafk.hub.dexb.** { *; }
-keep class vn.chrelay.dexbpersonal2.** { *; }
-keep class vn.chrelay.dexbpersonal2.core.ipc.** { *; }
-keep class * extends androidx.room.RoomDatabase { *; }
-dontwarn androidx.room.**
-keep class rikka.shizuku.** { *; }
-dontwarn rikka.**
-keep class moe.shizuku.** { *; }
-dontwarn moe.shizuku.**
-dontwarn org.lsposed.**
-dontwarn io.github.muntashirakon.**
-dontwarn android.app.ActivityThread
-dontwarn android.app.IActivityManager
-dontwarn android.app.IActivityTaskManager
-dontwarn android.content.IContentProvider
-dontwarn android.hardware.display.IDisplayManager
-dontwarn android.os.ServiceManager
-dontwarn android.view.IWindowManager
-dontwarn android.window.**
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}

# Giữ nguyên các mô hình phản hồi JSON / Kotlin Coroutines / Metadata / Jetpack WindowManager trong bản Release (chống crash R8)
-keepattributes Signature, InnerClasses, EnclosingMethod, RuntimeVisibleAnnotations, *Annotation*
-keep class kotlin.Metadata { *; }
-keep class androidx.window.** { *; }
-dontwarn androidx.window.**
-keep class org.json.** { *; }
-keep class kotlinx.coroutines.** { *; }
-dontwarn kotlinx.coroutines.**
-keepclassmembers class kotlinx.coroutines.android.AndroidDispatcherFactory { *; }
-keepclassmembers class kotlinx.coroutines.android.AndroidExceptionPreHandler { *; }

# Giữ nguyên thư viện Wireless ADB, TLS/Conscrypt & Android Keystore Crypto
-keep class io.github.muntashirakon.adb.** { *; }
-dontwarn io.github.muntashirakon.adb.**
-keep class io.github.muntashirakon.crypto.** { *; }
-dontwarn io.github.muntashirakon.crypto.**
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**
-keep class org.conscrypt.** { *; }
-dontwarn org.conscrypt.**
-keep class android.sun.security.** { *; }
-dontwarn android.sun.security.**
-keep class sun.security.** { *; }
-dontwarn sun.security.**
-keepclasseswithmembernames class * {
    native <methods>;
}
-dontwarn java.lang.management.**
-dontwarn javax.naming.**
