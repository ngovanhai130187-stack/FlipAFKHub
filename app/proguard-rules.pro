-keep class com.flipafk.hub.** { *; }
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
