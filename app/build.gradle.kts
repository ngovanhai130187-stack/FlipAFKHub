import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val ciRunNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

// Khóa ký nằm NGOÀI mã nguồn. Thứ tự đọc: biến môi trường (GitHub Actions) -> keystore.properties (máy cá nhân, không commit).
class ReleaseSigning(val storeFile: File, val storePassword: String, val keyAlias: String, val keyPassword: String)

val releaseSigning: ReleaseSigning? = run {
    val props = Properties().apply {
        val f = rootProject.file("keystore.properties")
        if (f.isFile) f.inputStream().use { load(it) }
    }
    fun read(env: String, prop: String): String? =
        System.getenv(env)?.takeIf { it.isNotBlank() } ?: props.getProperty(prop)?.takeIf { it.isNotBlank() }

    val path = read("KEYSTORE_FILE", "storeFile") ?: return@run null
    val store = rootProject.file(path)
    if (!store.isFile) throw GradleException("Không tìm thấy tệp khóa ký: $path")
    val storePass = read("KEYSTORE_PASS", "storePassword")
        ?: throw GradleException("Thiếu mật khẩu khóa ký (KEYSTORE_PASS hoặc storePassword)")
    ReleaseSigning(
        storeFile = store,
        storePassword = storePass,
        keyAlias = read("KEY_ALIAS", "keyAlias") ?: "pixdesk",
        keyPassword = read("KEY_PASS", "keyPassword") ?: storePass
    )
}

android {
    namespace = "com.flipafk.hub"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.flipafk.hub"
        minSdk = 28
        targetSdk = 35
        // Tự động tăng versionCode mỗi lượt build GitHub Actions để Android luôn cho phép "Cập nhật" đè không cần gỡ app cũ!
        versionCode = 10 + ciRunNumber
        versionName = "V2.1.0"

        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        if (releaseSigning != null) {
            create("pixdesk") {
                storeFile = releaseSigning.storeFile
                storePassword = releaseSigning.storePassword
                keyAlias = releaseSigning.keyAlias
                keyPassword = releaseSigning.keyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // Không có khóa -> tạo APK chưa ký (không cài được), không bao giờ âm thầm dùng khóa khác.
            signingConfig = signingConfigs.findByName("pixdesk")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
            // Có khóa thì bản Debug dùng cùng chữ ký với Release; không có thì dùng khóa debug mặc định của máy.
            signingConfigs.findByName("pixdesk")?.let { signingConfig = it }
        }
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/DEPENDENCIES"
            excludes += "/META-INF/LICENSE*"
            excludes += "/META-INF/NOTICE*"
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.11.00")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.window:window:1.3.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.savedstate:savedstate-ktx:1.2.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // Room & DataStore cho kiến trúc DexB Personal 2.0 (8 module Clean Architecture + MVVM)
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    // Gỡ lỗi Wi-Fi ADB tích hợp trực tiếp ngay trong ứng dụng (thống nhất 1 khóa RSA-2048 duy nhất)
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    implementation("com.github.MuntashirAkon:sun-security-android:1.1")
    implementation("org.conscrypt:conscrypt-android:2.5.3")
    // Hỗ trợ Shizuku UserService song song với ADB không dây cục bộ
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("org.json:json:20240303")
}
