plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Muốn phát hành bản mới thì tăng số này rồi đẩy lên nhánh main.
val appVersion = "1.0.0"

// Kho GitHub mà app vào xem bản mới. GitHub Actions tự điền đúng kho đang build.
val updateRepo = System.getenv("GITHUB_REPOSITORY") ?: "ngovanhai130187-stack/AuraCam-S24"

android {
    namespace = "vn.auracam.s24"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "vn.auracam.s24"
        minSdk = 31
        targetSdk = 37
        // 1.2.3 thành 10203, nên số phiên bản lớn hơn luôn cài đè được bản cũ.
        versionCode = appVersion.split(".").map(String::toInt).let { (a, b, c) -> a * 10000 + b * 100 + c }
        versionName = appVersion
        buildConfigField("String", "UPDATE_REPO", "\"$updateRepo\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        // Khóa cố định để bản build ở máy nào cũng cài đè lên nhau được.
        // Khóa này nằm công khai trong repo; muốn đưa lên cửa hàng thì phải tạo khóa riêng.
        create("fixed") {
            storeFile = file("signing.p12")
            storeType = "PKCS12"
            storePassword = "auracam2026"
            keyAlias = "auracam"
            keyPassword = "auracam2026"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("fixed")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Galaxy S24 Ultra chỉ cần arm64; bỏ các kiến trúc khác cho APK nhỏ đi.
            // -PemulatorAbi thêm x86_64 để thử bản release trên máy ảo.
            ndk { abiFilters += "arm64-v8a"; if (providers.gradleProperty("emulatorAbi").isPresent) abiFilters += "x86_64" }
        }
        // Bản debug có thêm x86_64 để chạy trên máy ảo trong CI.
        debug { signingConfig = signingConfigs.getByName("fixed"); ndk { abiFilters += listOf("arm64-v8a", "x86_64") } }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Mô hình phải nằm nguyên trong APK để nạp thẳng bằng mmap.
    androidResources { noCompress += listOf("tflite", "task") }
    packaging { resources { excludes += listOf("META-INF/NOTICE", "META-INF/LICENSE") } }
    testOptions { unitTests.all { it.workingDir = rootDir } }
}

dependencies {
    val camerax = "1.7.0"
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-extensions:$camerax")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    // litertlm là bộ chạy mô hình ngôn ngữ, app này không dùng tới.
    implementation("com.google.mediapipe:tasks-vision:1.5.0") {
        exclude(group = "com.google.ai.edge.litertlm")
        // Phần tải mô hình qua Google Play: mô hình đã nằm trong APK. Nó kéo theo WorkManager
        // và bản phát hành sập ngay khi mở vì R8 cắt mất WorkDatabase_Impl.
        exclude(group = "com.google.android.play")
    }
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
