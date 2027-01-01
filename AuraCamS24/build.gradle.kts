buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        // AGP 9 tự kèm Kotlin; dòng này chọn đúng bản khớp với trình biên dịch Compose bên dưới.
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21")
    }
}
plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}
