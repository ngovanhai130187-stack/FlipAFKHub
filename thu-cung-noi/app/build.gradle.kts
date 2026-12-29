plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "vn.thucungnoi.app"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "vn.thucungnoi.app"
        minSdk = 31
        targetSdk = 37 // Android 17
        versionCode = 1
        versionName = "1.0.0"
    }

    signingConfigs {
        // Dùng chung khóa cố định với Pixdesk để bản build ở máy nào cũng cài đè lên nhau được.
        // Khóa này nằm công khai trong repo; muốn đưa lên cửa hàng thì phải tạo khóa riêng.
        create("fixed") {
            storeFile = rootProject.file("../app/pixdesk-signing.p12")
            storeType = "PKCS12"
            storePassword = "pixdesk2026"
            keyAlias = "1"
            keyPassword = "pixdesk2026"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("fixed")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    testImplementation("junit:junit:4.13.2")
}
