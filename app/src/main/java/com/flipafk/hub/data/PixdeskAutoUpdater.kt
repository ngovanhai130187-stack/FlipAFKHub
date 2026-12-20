package com.flipafk.hub.data

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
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
 * Trình tự động kiểm tra, tải và cài cập nhật đè Pixdesk trực tiếp từ GitHub Releases:
 * - So sánh tự động Build number từ tag GitHub Release (VD: v14.19 -> versionCode = 10 + 19 = 29)
 * - Tải thẳng file .apk ký bằng cùng chữ ký cố định (pixdesk-signing.p12) -> cập nhật đè 100% không cần gỡ bản cũ!
 */
object PixdeskAutoUpdater {

    private const val LATEST_RELEASE_API = "https://api.github.com/repos/ngovanhai130187-stack/FlipAFKHub/releases/latest"
    @Volatile private var checkedThisSession = false

    private val _state = MutableStateFlow(AppUpdateUiState())
    val state: StateFlow<AppUpdateUiState> = _state.asStateFlow()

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

                // Trích số Build từ tên file (VD: Pixdesk-V1.0.1-Build42-release.apk -> 42) và so sánh cả phiên bản ngữ nghĩa V1.0.x!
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
                    result != null -> "Đã có bản mới ${result.tagName} (tự cập nhật đè không mất dữ liệu)"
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

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    context,
                    "Bật 'Cài đặt ứng dụng không xác định' cho Pixdesk để tự cập nhật trực tiếp",
                    Toast.LENGTH_LONG
                ).show()
                val permIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            if (resolvedDisplayId != Display.DEFAULT_DISPLAY) Intent.FLAG_ACTIVITY_MULTIPLE_TASK else 0
                    )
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

        _state.update {
            it.copy(
                downloading = false,
                downloadProgress = 1f,
                statusMessage = "Đã tải xong — đang mở trình cài đặt trực tiếp..."
            )
        }

        return withContext(Dispatchers.Main) {
            runCatching {
                val apkUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", downloadedFile)
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                    addFlags(
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                            if (resolvedDisplayId != Display.DEFAULT_DISPLAY) Intent.FLAG_ACTIVITY_MULTIPLE_TASK else 0
                    )
                }
                val landedOnTarget = startIntentOnDisplay(context, installIntent, resolvedDisplayId)
                if (!landedOnTarget && resolvedDisplayId != Display.DEFAULT_DISPLAY) {
                    Toast.makeText(
                        context,
                        "One UI giới hạn mở trình cài đặt trực tiếp trên màn hình #$resolvedDisplayId — đã mở ở màn hình chính.",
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
     * Khởi chạy Intent (trình cài APK / màn cấp quyền cài nguồn lạ) trực tiếp lên đúng màn hình đang xem
     * (Flex Window màn ngoài hoặc màn hình rời DeX) bằng ActivityOptions.launchDisplayId.
     * Trả về true nếu đã mở đúng lên màn hình mục tiêu.
     */
    private fun startIntentOnDisplay(context: Context, intent: Intent, targetDisplayId: Int): Boolean {
        if (targetDisplayId != Display.DEFAULT_DISPLAY && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val allowed = CoverAppLauncher.canStartActivityOnDisplay(context, targetDisplayId, intent)
            if (allowed) {
                val opts = ActivityOptions.makeBasic().apply { launchDisplayId = targetDisplayId }
                val ok = runCatching {
                    context.startActivity(intent, opts.toBundle())
                    true
                }.getOrDefault(false)
                if (ok) return true
            }
            // Một số bản Samsung One UI vẫn chấp nhận launchDisplayId dù isActivityStartAllowedOnDisplay trả false
            val directAttempt = runCatching {
                val opts = ActivityOptions.makeBasic().apply { launchDisplayId = targetDisplayId }
                context.startActivity(intent, opts.toBundle())
                true
            }.getOrDefault(false)
            if (directAttempt) return true
        }
        return runCatching {
            context.startActivity(intent)
            targetDisplayId == Display.DEFAULT_DISPLAY
        }.getOrDefault(false)
    }

    /**
     * So sánh 2 chuỗi phiên bản dạng `V1.0.2` vs `V1.0.1` (trả về >0 nếu remote mới hơn local).
     */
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
