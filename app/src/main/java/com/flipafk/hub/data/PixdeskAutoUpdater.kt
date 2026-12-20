package com.flipafk.hub.data

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.view.Display
import android.widget.Toast
import androidx.core.content.FileProvider
import com.flipafk.hub.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class AppUpdateInfo(
    val tagName: String,
    val remoteVersionCode: Int,
    val downloadUrl: String,
    val assetName: String,
    val sizeBytes: Long,
    val releaseNotes: String
)

data class AppUpdateUiState(
    val checking: Boolean = false,
    val availableUpdate: AppUpdateInfo? = null,
    val downloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val statusMessage: String? = null
)

/**
 * Trình tự động kiểm tra, tải và cài cập nhật đè Pixdesk trực tiếp từ GitHub Releases —
 * HOẠT ĐỘNG TRỰC TIẾP NGAY TRÊN MÀN HÌNH NGOÀI FLEX WINDOW KHÔNG CẦN MỞ MÀN HÌNH TRONG:
 * - Tầng 1 (Ưu tiên cao nhất — Wireless ADB): Cài ngầm trực tiếp `pm install -r -d` và tự mở lại Pixdesk
 *   trên đúng màn hình ngoài đang dùng, 0% bị One UI yêu cầu mở màn trong!
 * - Tầng 2 (Android 12+ `PackageInstaller.Session` + `USER_ACTION_NOT_REQUIRED`): Tự cập nhật không cần hộp thoại
 *   xác nhận (không bị chặn bởi PackageInstaller trên màn ngoài), hoặc mở hộp thoại xác nhận đúng trên `targetDisplayId`.
 * - Tầng 3 (Dự phòng): `FileProvider` + `ActivityOptions.setLaunchDisplayId` + `MODE_BACKGROUND_ACTIVITY_START_ALLOWED`.
 */
object PixdeskAutoUpdater {

    private const val LATEST_RELEASE_API = "https://api.github.com/repos/ngovanhai130187-stack/FlipAFKHub/releases/latest"
    @Volatile private var checkedThisSession = false

    private val _state = MutableStateFlow(AppUpdateUiState())
    val state: StateFlow<AppUpdateUiState> = _state.asStateFlow()

    fun onInstallStatus(message: String) {
        _state.update { it.copy(downloading = false, statusMessage = message) }
    }

    suspend fun checkForUpdates(force: Boolean = false) {
        if (!force && checkedThisSession) return
        checkedThisSession = true
        _state.update { it.copy(checking = true, statusMessage = if (force) "Đang kiểm tra bản cập nhật mới..." else null) }

        val result = withContext(Dispatchers.IO) {
            runCatching {
                val conn = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 9000
                    readTimeout = 9000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "Pixdesk-Android/${BuildConfig.VERSION_NAME}")
                }
                if (conn.responseCode != 200) {
                    conn.disconnect()
                    return@runCatching null
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()

                val json = JSONObject(body)
                val tag = json.optString("tag_name", "")
                val notes = json.optString("body", "")
                val assets = json.optJSONArray("assets") ?: return@runCatching null

                var releaseUrl: String? = null
                var releaseName = "Pixdesk-release.apk"
                var releaseSize = 0L

                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    val name = a.optString("name", "")
                    if (name.endsWith("-release.apk", ignoreCase = true) || name.endsWith(".apk", ignoreCase = true)) {
                        releaseUrl = a.optString("browser_download_url", "")
                        releaseName = name
                        releaseSize = a.optLong("size", 0L)
                        if (name.contains("release", ignoreCase = true)) break
                    }
                }
                if (releaseUrl.isNullOrBlank()) return@runCatching null

                val buildFromName = Regex("Build(\\d+)", RegexOption.IGNORE_CASE).find(releaseName)?.groupValues?.getOrNull(1)?.toIntOrNull()
                val buildFromTag = if (!tag.startsWith("V1.", ignoreCase = true)) tag.substringAfterLast('.', "").toIntOrNull() else null
                val remoteRunNum = buildFromName ?: buildFromTag ?: 0
                val remoteVersionCode = if (remoteRunNum > 0) 10 + remoteRunNum else 0

                val isSemverNewer = compareSemverTags(tag, BuildConfig.VERSION_NAME) > 0
                val isNewer = (remoteVersionCode > BuildConfig.VERSION_CODE) || isSemverNewer

                if (isNewer) {
                    AppUpdateInfo(
                        tagName = tag.ifBlank { "Build #$remoteRunNum" },
                        remoteVersionCode = maxOf(remoteVersionCode, BuildConfig.VERSION_CODE + 1),
                        downloadUrl = releaseUrl,
                        assetName = releaseName,
                        sizeBytes = releaseSize,
                        releaseNotes = notes
                    )
                } else {
                    null
                }
            }.getOrNull()
        }

        _state.update {
            it.copy(
                checking = false,
                availableUpdate = result,
                statusMessage = when {
                    result != null -> "Đã có bản mới ${result.tagName} (cài đè trực tiếp không cần mở màn trong)"
                    force -> "Bạn đang dùng phiên bản mới nhất (${BuildConfig.VERSION_NAME}) ✅"
                    else -> null
                }
            )
        }
    }

    suspend fun downloadAndInstallUpdate(
        context: Context,
        info: AppUpdateInfo,
        targetDisplayId: Int? = null
    ): Boolean {
        val resolvedDisplayId = targetDisplayId ?: runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) context.display?.displayId else null
        }.getOrNull() ?: Display.DEFAULT_DISPLAY

        val adbAvailable = WirelessAdbEngine.isConnected() || WirelessAdbEngine.isPaired(context)

        // Nếu CHƯA có Wireless ADB và CHƯA cấp quyền cài nguồn lạ -> mới cần mở mục cấp quyền trên đúng màn hiện tại
        if (!adbAvailable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    context,
                    "Bật 'Cài đặt ứng dụng không xác định' cho Pixdesk (hoặc bật Gỡ lỗi Wi-Fi để cập nhật thẳng không cần mở màn trong)",
                    Toast.LENGTH_LONG
                ).show()
                val permIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startIntentOnDisplay(context, permIntent, resolvedDisplayId)
            }
            return false
        }

        _state.update {
            it.copy(
                downloading = true,
                downloadProgress = 0.02f,
                statusMessage = "Đang tải ${info.assetName}..."
            )
        }

        val downloadedFile = withContext(Dispatchers.IO) {
            runCatching {
                val outFile = File(context.cacheDir, "pixdesk_auto_update.apk")
                if (outFile.exists()) outFile.delete()

                var currentUrl = info.downloadUrl
                var redirects = 0
                var conn: HttpURLConnection
                while (true) {
                    conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 15000
                        readTimeout = 25000
                        instanceFollowRedirects = false
                        setRequestProperty("User-Agent", "Pixdesk-Android/${BuildConfig.VERSION_NAME}")
                    }
                    val code = conn.responseCode
                    if (code in 301..308 && redirects < 5) {
                        val loc = conn.getHeaderField("Location") ?: break
                        conn.disconnect()
                        currentUrl = loc
                        redirects++
                    } else {
                        break
                    }
                }

                val total = conn.contentLengthLong.takeIf { it > 0 } ?: info.sizeBytes.coerceAtLeast(1L)
                var copied = 0L
                var lastPct = -1
                val buf = ByteArray(16 * 1024)
                conn.inputStream.use { input ->
                    outFile.outputStream().use { output ->
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            copied += read
                            val prog = (copied.toFloat() / total.toFloat()).coerceIn(0.02f, 0.99f)
                            val pct = (prog * 100f).toInt()
                            if (pct != lastPct) {
                                lastPct = pct
                                _state.update { it.copy(downloadProgress = prog) }
                            }
                        }
                    }
                }
                conn.disconnect()
                outFile
            }.getOrNull()
        }

        if (downloadedFile == null || !downloadedFile.exists() || downloadedFile.length() < 100_000L) {
            _state.update { it.copy(downloading = false, downloadProgress = 0f, statusMessage = "Tải bản cập nhật thất bại — kiểm tra kết nối mạng") }
            return false
        }

        // TẦNG 1: Cài ngầm trực tiếp bằng Wireless ADB (`pm install -r -d`) — 100% NGAY TRÊN MÀN HÌNH NGOÀI, KHÔNG CẦN MỞ MÀN TRONG!
        if (adbAvailable) {
            _state.update {
                it.copy(
                    downloading = true,
                    downloadProgress = 1f,
                    statusMessage = "Đang cài đè trực tiếp ngay trên màn hình hiện tại (không cần mở màn trong)..."
                )
            }
            val silentInstalled = withContext(Dispatchers.IO) {
                val candidatePaths = prepareAdbReadableCopies(context, downloadedFile)
                val relaunchComp = if (resolvedDisplayId != Display.DEFAULT_DISPLAY) {
                    "com.flipafk.hub/.cover.CoverActivity"
                } else {
                    "com.flipafk.hub/.MainActivity"
                }
                WirelessAdbEngine.installApkSilentlyOverAdb(
                    candidatePaths = candidatePaths,
                    relaunchDisplayId = resolvedDisplayId,
                    relaunchComponent = relaunchComp
                )
            }
            if (silentInstalled) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        context,
                        "Đang cài đặt bản mới ${info.tagName} trực tiếp — ứng dụng sẽ tự mở lại sau vài giây!",
                        Toast.LENGTH_LONG
                    ).show()
                }
                _state.update {
                    it.copy(
                        downloading = false,
                        downloadProgress = 1f,
                        statusMessage = "Đang hoàn tất cài đặt ${info.tagName}... Pixdesk sẽ tự mở lại sau 3–5 giây!"
                    )
                }
                return true
            }
        }

        // TẦNG 2: Official Android 12+ PackageInstaller Session (USER_ACTION_NOT_REQUIRED -> tự cài đè trực tiếp không yêu cầu mở màn trong!)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            context.packageManager.canRequestPackageInstalls()
        ) {
            _state.update {
                it.copy(
                    downloading = false,
                    downloadProgress = 1f,
                    statusMessage = "Đang cài đặt cập nhật trực tiếp trên màn hình hiện tại..."
                )
            }
            val sessionCommitted = withContext(Dispatchers.IO) {
                commitPackageInstallerSession(context, downloadedFile, resolvedDisplayId)
            }
            if (sessionCommitted) {
                return true
            }
        }

        // TẦNG 3: Dự phòng chuẩn FileProvider + ActivityOptions.setLaunchDisplayId + MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        _state.update {
            it.copy(
                downloading = false,
                downloadProgress = 1f,
                statusMessage = "Đã tải xong — đang mở bộ cài trực tiếp..."
            )
        }

        return withContext(Dispatchers.Main) {
            runCatching {
                val apkUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", downloadedFile)
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                    addFlags(
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_ACTIVITY_NEW_TASK
                    )
                }
                val landedOnTarget = startIntentOnDisplay(context, installIntent, resolvedDisplayId)
                if (!landedOnTarget && resolvedDisplayId != Display.DEFAULT_DISPLAY) {
                    Toast.makeText(
                        context,
                        "Bật Gỡ lỗi Wi-Fi để cập nhật tự động 100% trên màn ngoài không cần mở màn trong.",
                        Toast.LENGTH_LONG
                    ).show()
                }
                landedOnTarget
            }.getOrElse {
                Toast.makeText(context, "Không thể mở bộ cài APK cập nhật", Toast.LENGTH_SHORT).show()
                false
            }
        }
    }

    /**
     * Tạo bản sao APK ở thư mục chia sẻ mà shell ADB (`uid 2000`) đọc được 100% trên Android 10–16
     * (ưu tiên `MediaStore.Downloads` -> `/sdcard/Download/Pixdesk-Update.apk`, không cần xin quyền bộ nhớ!).
     */
    private fun prepareAdbReadableCopies(context: Context, sourceApk: File): List<String> {
        val paths = mutableListOf<String>()

        // 1. Ghi vào /sdcard/Download/Pixdesk-Update.apk qua MediaStore.Downloads (API 29+, không cần quyền Storage)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val resolver = context.contentResolver
                val fileName = "Pixdesk-Update.apk"
                // Xóa bản cũ cùng tên nếu có
                resolver.delete(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
                    arrayOf(fileName)
                )
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/vnd.android.package-archive")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { out ->
                        sourceApk.inputStream().use { inp -> inp.copyTo(out) }
                    }
                    paths.add("/sdcard/Download/$fileName")
                    paths.add("/storage/emulated/0/Download/$fileName")
                }
            }
        }

        // 2. Bản sao dự phòng trong ExternalFilesDir/Download của ứng dụng
        runCatching {
            val extDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            if (extDir != null) {
                val extApk = File(extDir, "pixdesk_auto_update.apk")
                sourceApk.copyTo(extApk, overwrite = true)
                paths.add(extApk.absolutePath)
            }
        }

        return paths.distinct()
    }

    /**
     * Cài đặt bằng `PackageInstaller.Session` chuẩn Android 12+ (`USER_ACTION_NOT_REQUIRED`):
     * Cho phép cập nhật đè ngay trên màn hình ngoài mà không bị hộp thoại hệ thống chặn.
     */
    private fun commitPackageInstallerSession(
        context: Context,
        apkFile: File,
        targetDisplayId: Int
    ): Boolean = runCatching {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apkFile.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                setPackageSource(PackageInstaller.PACKAGE_SOURCE_STORE)
            }
        }
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite("pixdesk_update.apk", 0L, apkFile.length()).use { out ->
                apkFile.inputStream().use { inp -> inp.copyTo(out) }
                session.fsync(out)
            }
            val callbackIntent = Intent(context, PixdeskUpdateResultReceiver::class.java).apply {
                action = PixdeskUpdateResultReceiver.ACTION_INSTALL_RESULT
                putExtra(PixdeskUpdateResultReceiver.EXTRA_TARGET_DISPLAY_ID, targetDisplayId)
            }
            val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pending = PendingIntent.getBroadcast(context, sessionId, callbackIntent, piFlags)
            session.commit(pending.intentSender)
        }
        true
    }.getOrDefault(false)

    private fun startIntentOnDisplay(context: Context, intent: Intent, targetDisplayId: Int): Boolean {
        if (targetDisplayId != Display.DEFAULT_DISPLAY && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val opts = ActivityOptions.makeBasic().apply {
                launchDisplayId = targetDisplayId
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    runCatching {
                        setPendingIntentBackgroundActivityStartMode(
                            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                        )
                    }
                }
            }
            val ok = runCatching {
                context.startActivity(intent, opts.toBundle())
                true
            }.getOrDefault(false)
            if (ok) return true
        }
        return runCatching {
            context.startActivity(intent)
            targetDisplayId == Display.DEFAULT_DISPLAY
        }.getOrDefault(false)
    }

    private fun compareSemverTags(remoteRaw: String, localRaw: String): Int {
        val rMatch = Regex("^v?(\\d+)\\.(\\d+)\\.(\\d+)", RegexOption.IGNORE_CASE).find(remoteRaw.trim()) ?: return 0
        val lMatch = Regex("^v?(\\d+)\\.(\\d+)\\.(\\d+)", RegexOption.IGNORE_CASE).find(localRaw.trim()) ?: return 0
        val rNums = listOf(1, 2, 3).map { rMatch.groupValues[it].toIntOrNull() ?: 0 }
        val lNums = listOf(1, 2, 3).map { lMatch.groupValues[it].toIntOrNull() ?: 0 }
        for (i in 0..2) {
            if (rNums[i] != lNums[i]) return rNums[i].compareTo(lNums[i])
        }
        return 0
    }
}
