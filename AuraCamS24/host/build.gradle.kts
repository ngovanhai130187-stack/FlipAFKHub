// Chạy đúng phần lõi của app (gl, scene, vision, pipeline) trên máy tính Linux bằng Mesa,
// để xem và kiểm thử ảnh ghép mà không cần điện thoại. Không nằm trong APK.
plugins { id("org.jetbrains.kotlin.jvm") }

val shared = "../app/src/main/java/vn/auracam/s24"
kotlin { jvmToolchain(21) }
sourceSets { main { kotlin.srcDirs("src/main/kotlin", "$shared/gl", "$shared/scene", "$shared/vision", "$shared/pipeline") } }
kotlin.sourceSets.main { kotlin.exclude("**/android/**") }

dependencies {
    implementation(platform("org.lwjgl:lwjgl-bom:3.3.6"))
    implementation("org.lwjgl:lwjgl"); implementation("org.lwjgl:lwjgl-egl"); implementation("org.lwjgl:lwjgl-opengles")
    runtimeOnly("org.lwjgl:lwjgl::natives-linux"); runtimeOnly("org.lwjgl:lwjgl-opengles::natives-linux")
    implementation("org.json:json:20250517")
}

tasks.register<JavaExec>("render") {
    environment("EGL_PLATFORM", "surfaceless")
    classpath = sourceSets.main.get().runtimeClasspath; mainClass = "HostKt"; workingDir = rootDir
    args = (project.findProperty("a") as String? ?: "").split(" ").filter(String::isNotBlank)
}
