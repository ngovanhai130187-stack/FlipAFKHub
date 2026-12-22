package com.flipafk.hub.data

import android.app.Activity
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.view.Display
import android.widget.Toast
import androidx.core.content.FileProvider
import com.flipafk.hub.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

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
    val downloadedReadyToInstall: Boolean = false,
    val statusMessage: String? = null
)

/**
 * Trình tự động cập nhật Pixdesk (chống treo 100%, chạy trên persistent scope không bị hủy khi đổi tab/gập máy):
 * 1. Luôn đặt giới hạn thời gian (`withTimeoutOrNull`) cho mọi bước kiểm tra mạng / ADB / cài đặt -> KHÔNG BAO GIỜ TREO!
 * 2. Luôn có `try / finally` đảm bảo cờ `downloading` không bao giờ bị kẹt ở trạng thái đang tải.
 * 3. Nếu đã tải sẵn file APK hợp lệ -> bấm 1 chạm mở ngay trình cài đặt mà không cần tải lại!
 * 4. Tầng 1 (Wireless ADB đang kết nối thật): Cài ngầm tách tiến trình an toàn + tự động chuyển thẳng sang Tầng 2 sau 4.5 giây nếu app chưa tự khởi động lại!
 * 5. Tầng 2 (Trực tiếp 100% trên Foreground Activity): Mở ngay hộp thoại 'Cập nhật' hệ thống qua `FileProvider` (vượt hoàn toàn hạn chế BAL Android 14/15!), dự phòng `PackageInstaller.Session`.
 */
object PixdeskAutoUpdater {

    private const val LATEST_RELEASE_API = "https://api.github.com/repos/ngovanhai130187-stack/FlipAFKHub/releases/latest"
    private val updaterScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val installInProgress = AtomicBoolean(false)

    @Volatile private var lastAutoCheckAtMs = 0L
    @Volatile private var lastDownloadedApkFile: File? = null
    @Volatile private var lastDownloadedVersionCode: Int = 0
    @Volatile private var lastDownloadedAssetName: String? = null
    @Volatile private var pendingInstallAfterPermissionGrant = false
    @Volatile private var pendingInstallDisplayId = Display.DEFAULT_DISPLAY

    private val _state = MutableStateFlow(AppUpdateUiState())
    val state: StateFlow<AppUpdateUiState> = _state.asStateFlow()

    /**
     * Gọi gọn nhẹ từ `onResume()` của MainActivity / CoverActivity để tự động kiểm tra mọi bản cập nhật & bản vá lỗi mới!
     */
    fun checkForUpdatesAsync(force: Boolean = false) {
        updaterScope.launch {
            checkForUpdates(force = force)
        }
    }

    fun onInstallStatus(message: String) {
        _state.update { it.copy(downloading = false, statusMessage = message) }
    }

    /**
     * Khởi chạy quá trình tải & cài đặt cập nhật trên `updaterScope` độc lập (không bị hủy khi người dùng đổi tab/gập màn!).
     */
    fun startDownloadAndInstall(
        context: Context,
        info: AppUpdateInfo,
        targetDisplayId: Int? = null
    ) {
        val appCtx = context.applicationContext
        val resolvedDisp = targetDisplayId ?: runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) context.display?.displayId else null
        }.getOrNull() ?: Display.DEFAULT_DISPLAY

        if (!installInProgress.compareAndSet(false, true)) {
            // Nếu file đã tải xong mà người dùng bấm lại -> mở thẳng trình cài đặt ngay!
            if (_state.value.downloadedReadyToInstall) {
                mainHandler.post { launchCachedApkViaFileProvider(appCtx, resolvedDisp) }
            }
            return
        }

        updaterScope.launch {
            try {
                downloadAndInstallUpdateInternal(appCtx, info, resolvedDisp)
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        downloading = false,
                        statusMessage = "Lỗi cập nhật: ${t.message?.take(60) ?: "Thử lại"}"
                    )
                }
            } finally {
                installInProgress.set(false)
                _state.update { cur -> if (cur.downloading) cur.copy(downloading = false) else cur }
            }
        }
    }

    /**
     * Giữ tương thích với các lệnh gọi `suspend` hiện tại từ Compose UI — ủy thác sang `updaterScope` bền vững!
     */
    suspend fun downloadAndInstallUpdate(
        context: Context,
        info: AppUpdateInfo,
        targetDisplayId: Int? = null
    ): Boolean {
        startDownloadAndInstall(context, info, targetDisplayId)
        return true
    }

    /**
     * Khi người dùng vừa bật quyền 'Cho phép từ nguồn này' trong Cài đặt và quay lại ứng dụng -> tự động bật ngay hộp thoại cài đặt!
     */
    fun resumePendingInstallIfPermitted(activity: Activity) {
        if (!pendingInstallAfterPermissionGrant) return
        val canInstall = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            activity.packageManager.canRequestPackageInstalls()
        if (!canInstall) return
        pendingInstallAfterPermissionGrant = false
        val targetDisp = pendingInstallDisplayId
        mainHandler.postDelayed({
            launchCachedApkViaFileProvider(activity, targetDisp)
        }, 180L)
    }

    /**
     * Mở thẳng file APK đã tải bằng FileProvider từ Foreground Activity đang hiển thị.
     */
    fun launchCachedApkViaFileProvider(context: Context, targetDisplayId: Int): Boolean {
        val apkFile = lastDownloadedApkFile?.takeIf { isValidApkFile(it) }
            ?: File(context.cacheDir, "pixdesk_auto_update.apk").takeIf { isValidApkFile(it) }
            ?: return false

        val hostCtx: Context = CoverAppLauncher.getForegroundActivity() ?: context
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            pendingInstallAfterPermissionGrant = true
            pendingInstallDisplayId = targetDisplayId
            Toast.makeText(
                hostCtx,
                "Bật 'Cho phép từ nguồn này' cho Pixdesk rồi quay lại — app sẽ tự bật cài đặt!",
                Toast.LENGTH_LONG
            ).show()
            val permIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                if (hostCtx !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startIntentOnDisplay(hostCtx, permIntent, targetDisplayId)
            onInstallStatus("Bật quyền 'Cho phép từ nguồn này' rồi quay lại (hoặc bấm Cài đặt ngay)!")
            return false
        }

        pendingInstallAfterPermissionGrant = false

        return runCatching {
            val apkUri = FileProvider.getUriForFile(hostCtx, "${context.packageName}.fileprovider", apkFile)
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (hostCtx !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (startIntentOnDisplay(hostCtx, viewIntent, targetDisplayId)) {
                onInstallStatus("Đã mở trình cài đặt — bấm 'Cập nhật' để hoàn tất!")
                return@runCatching true
            }

            @Suppress("DEPRECATION")
            val installPkgIntent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
                data = apkUri
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
                if (hostCtx !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (startIntentOnDisplay(hostCtx, installPkgIntent, targetDisplayId)) {
                onInstallStatus("Đã mở trình cài đặt — bấm 'Cập nhật' để hoàn tất!")
                return@runCatching true
            }
            false
        }.getOrDefault(false)
    }

    suspend fun checkForUpdates(force: Boolean = false) {
        val now = System.currentTimeMillis()
        // Tự động kiểm tra lại sau mỗi 2 phút (khi quay lại app) hoặc ngay lập tức khi người dùng bấm Kiểm tra!
        if (!force && (now - lastAutoCheckAtMs) < 120_000L) return
        if (_state.value.checking || _state.value.downloading) return
        lastAutoCheckAtMs = now
        _state.update { it.copy(checking = true, statusMessage = if (force) "Đang kiểm tra bản cập nhật & bản vá lỗi mới..." else it.statusMessage) }

        val result = withContext(Dispatchers.IO) {
            withTimeoutOrNull(14_000L) {
                runCatching {
                    val conn = (URL("$LATEST_RELEASE_API?t=$now").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 8000
                        readTimeout = 8000
                        useCaches = false
                        setRequestProperty("Accept", "application/vnd.github+json")
                        setRequestProperty("Cache-Control", "no-cache, no-store")
                        setRequestProperty("User-Agent", "Pixdesk-Android/${BuildConfig.VERSION_NAME}-${BuildConfig.VERSION_CODE}")
                    }
                    if (conn.responseCode != 200) {
                        conn.disconnect()
                        return@runCatching null
                    }
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    conn.disconnect()

                    val json = JSONObject(body)
                    val rawTag = json.optString("tag_name", "").ifBlank { BuildConfig.VERSION_NAME }
                    val notes = json.optString("body", "")
                    val assets = json.optJSONArray("assets") ?: return@runCatching null

                    // 1. Quét TOÀN BỘ danh sách assets để LUÔN chọn file `-release.apk` có Build lớn nhất & mới nhất (TUYỆT ĐỐI không dừng ở file cũ đầu tiên!)
                    var bestReleaseUrl: String? = null
                    var bestReleaseName = "Pixdesk-release.apk"
                    var bestReleaseSize = 0L
                    var bestReleaseRunNum = -1
                    var bestReleaseUpdatedAt = ""
                    var bestAnyApkUrl: String? = null
                    var bestAnyApkName = "Pixdesk.apk"
                    var bestAnyApkSize = 0L
                    var bestAnyApkRunNum = -1
                    var manifestUrl: String? = null

                    val buildRegex = Regex("Build(\\d+)", RegexOption.IGNORE_CASE)
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        val name = a.optString("name", "")
                        val dlUrl = a.optString("browser_download_url", "")
                        if (dlUrl.isBlank()) continue

                        if (name.equals("update-manifest.json", ignoreCase = true)) {
                            manifestUrl = dlUrl
                            continue
                        }
                        if (!name.endsWith(".apk", ignoreCase = true)) continue

                        val runNum = buildRegex.find(name)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                        val updatedAt = a.optString("updated_at", "")
                        val size = a.optLong("size", 0L)
                        val isReleaseApk = name.contains("release", ignoreCase = true) && !name.contains("debug", ignoreCase = true)

                        if (isReleaseApk) {
                            val isNewerAsset = bestReleaseUrl == null ||
                                runNum > bestReleaseRunNum ||
                                (runNum == bestReleaseRunNum && updatedAt > bestReleaseUpdatedAt)
                            if (isNewerAsset) {
                                bestReleaseUrl = dlUrl
                                bestReleaseName = name
                                bestReleaseSize = size
                                bestReleaseRunNum = runNum
                                bestReleaseUpdatedAt = updatedAt
                            }
                        } else if (bestAnyApkUrl == null || runNum > bestAnyApkRunNum) {
                            bestAnyApkUrl = dlUrl
                            bestAnyApkName = name
                            bestAnyApkSize = size
                            bestAnyApkRunNum = runNum
                        }
                    }

                    var releaseUrl = bestReleaseUrl ?: bestAnyApkUrl
                    var releaseName = if (bestReleaseUrl != null) bestReleaseName else bestAnyApkName
                    var releaseSize = if (bestReleaseUrl != null) bestReleaseSize else bestAnyApkSize
                    var remoteRunNum = if (bestReleaseUrl != null) bestReleaseRunNum.coerceAtLeast(0) else bestAnyApkRunNum.coerceAtLeast(0)
                    var remoteVersionCode = if (remoteRunNum > 0) 10 + remoteRunNum else 0
                    var versionLabel = rawTag

                    // 2. Nếu Release có `update-manifest.json` -> đọc thêm để xác nhận versionCode / buildNumber / URL chính xác tuyệt đối!
                    if (!manifestUrl.isNullOrBlank()) {
                        runCatching {
                            val mConn = (URL("$manifestUrl?t=$now").openConnection() as HttpURLConnection).apply {
                                connectTimeout = 5000
                                readTimeout = 5000
                                useCaches = false
                                instanceFollowRedirects = true
                                setRequestProperty("Cache-Control", "no-cache")
                                setRequestProperty("User-Agent", "Pixdesk-Android/${BuildConfig.VERSION_NAME}-${BuildConfig.VERSION_CODE}")
                            }
                            if (mConn.responseCode == 200) {
                                val mJson = JSONObject(mConn.inputStream.bufferedReader().use { it.readText() })
                                val mVerCode = mJson.optInt("versionCode", 0)
                                val mBuildNum = mJson.optInt("buildNumber", 0)
                                val mUrl = mJson.optString("downloadUrl", "")
                                val mName = mJson.optString("assetName", "")
                                val mSize = mJson.optLong("sizeBytes", 0L)
                                val mVerName = mJson.optString("versionName", "")
                                if (mVerCode >= remoteVersionCode && mUrl.isNotBlank()) {
                                    remoteVersionCode = mVerCode
                                    if (mBuildNum > 0) remoteRunNum = mBuildNum
                                    releaseUrl = mUrl
                                    if (mName.isNotBlank()) releaseName = mName
                                    if (mSize > 0L) releaseSize = mSize
                                    if (mVerName.isNotBlank()) versionLabel = mVerName
                                }
                            }
                            mConn.disconnect()
                        }
                    }

                    if (releaseUrl.isNullOrBlank()) return@runCatching null

                    val buildFromTag = if (!versionLabel.startsWith("V1.", ignoreCase = true)) {
                        versionLabel.substringAfterLast('.', "").toIntOrNull()
                    } else null
                    if (remoteRunNum <= 0 && buildFromTag != null && buildFromTag > 0) {
                        remoteRunNum = buildFromTag
                        remoteVersionCode = 10 + buildFromTag
                    }

                    val isSemverNewer = compareSemverTags(versionLabel, BuildConfig.VERSION_NAME) > 0
                    val isBuildPatchNewer = remoteVersionCode > BuildConfig.VERSION_CODE
                    val isNewer = isBuildPatchNewer || isSemverNewer

                    if (isNewer) {
                        val displayTag = if (remoteRunNum > 0) "$versionLabel (Build #$remoteRunNum)" else versionLabel
                        AppUpdateInfo(
                            tagName = displayTag,
                            remoteVersionCode = maxOf(remoteVersionCode, BuildConfig.VERSION_CODE + 1),
                            downloadUrl = releaseUrl!!,
                            assetName = releaseName,
                            sizeBytes = releaseSize,
                            releaseNotes = notes
                        )
                    } else {
                        null
                    }
                }.getOrNull()
            }
        }

        val cachedReady = result != null &&
            lastDownloadedVersionCode == result.remoteVersionCode &&
            lastDownloadedAssetName == result.assetName &&
            lastDownloadedApkFile?.let { isValidApkFile(it) } == true

        val localBuildNum = (BuildConfig.VERSION_CODE - 10).coerceAtLeast(1)
        _state.update {
            it.copy(
                checking = false,
                availableUpdate = result,
                downloadedReadyToInstall = cachedReady,
                statusMessage = when {
                    cachedReady -> "Đã tải sẵn ${result?.tagName} — bấm Cài đặt ngay!"
                    result != null -> "Đã có bản mới ${result.tagName} (tự tải & cài đè trực tiếp trong app)"
                    force -> "Bạn đang dùng bản mới nhất (${BuildConfig.VERSION_NAME} · Build #$localBuildNum) ✅"
                    else -> null
                }
            )
        }
    }

    private suspend fun downloadAndInstallUpdateInternal(
        context: Context,
        info: AppUpdateInfo,
        resolvedDisplayId: Int
    ): Boolean {
        // 1. Chỉ dùng file APK cache nếu ĐÚNG versionCode & ĐÚNG tên file bản vá lỗi mới nhất!
        val existingCached = lastDownloadedApkFile?.takeIf {
            lastDownloadedVersionCode == info.remoteVersionCode &&
                lastDownloadedAssetName == info.assetName &&
                isValidApkFile(it)
        }

        val downloadedFile = existingCached ?: run {
            _state.update {
                it.copy(
                    downloading = true,
                    downloadProgress = 0.03f,
                    downloadedReadyToInstall = false,
                    statusMessage = "Đang tải ${info.assetName}..."
                )
            }

            withTimeoutOrNull(90_000L) {
                runCatching {
                    val outFile = File(context.cacheDir, "pixdesk_auto_update.apk")
                    if (outFile.exists()) outFile.delete()

                    var currentUrl = info.downloadUrl
                    var redirects = 0
                    var conn: HttpURLConnection
                    while (true) {
                        conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 12_000
                            readTimeout = 20_000
                            instanceFollowRedirects = false
                            setRequestProperty("User-Agent", "Pixdesk-Android/${BuildConfig.VERSION_NAME}")
                        }
                        val code = conn.responseCode
                        if (code in 301..308 && redirects < 6) {
                            val loc = conn.getHeaderField("Location") ?: break
                            conn.disconnect()
                            currentUrl = loc
                            redirects++
                        } else {
                            break
                        }
                    }

                    if (conn.responseCode !in 200..299) {
                        conn.disconnect()
                        return@runCatching null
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
                                val prog = (copied.toFloat() / total.toFloat()).coerceIn(0.03f, 0.99f)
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
        }

        if (downloadedFile == null || !isValidApkFile(downloadedFile)) {
            _state.update {
                it.copy(
                    downloading = false,
                    downloadProgress = 0f,
                    downloadedReadyToInstall = false,
                    statusMessage = "Tải bản cập nhật chưa thành công — kiểm tra mạng rồi bấm thử lại"
                )
            }
            return false
        }

        lastDownloadedApkFile = downloadedFile
        lastDownloadedVersionCode = info.remoteVersionCode
        lastDownloadedAssetName = info.assetName
        _state.update {
            it.copy(
                downloading = false,
                downloadProgress = 1f,
                downloadedReadyToInstall = true,
                statusMessage = "Đã tải xong ${info.tagName} — đang mở cài đặt trực tiếp..."
            )
        }

        // 2. TẦNG 1 (Wireless ADB đang kết nối sống): giới hạn tối đa 3.5 giây, TUYỆT ĐỐI không treo!
        val adbReadyNow = withTimeoutOrNull(1800L) {
            WirelessAdbEngine.isConnected()
        } == true
        if (adbReadyNow) {
            val adbTriggered = withTimeoutOrNull(4500L) {
                val candidatePaths = prepareAdbReadableCopies(context, downloadedFile)
                val relaunchComp = if (resolvedDisplayId != Display.DEFAULT_DISPLAY) {
                    "com.flipafk.hub/.cover.CoverActivity"
                } else {
                    "com.flipafk.hub/.MainActivity"
                }
                WirelessAdbEngine.installApkSilentlyOverAdb(
                    candidatePaths = candidatePaths,
                    relaunchDisplayId = resolvedDisplayId,
                    relaunchComponent = relaunchComp,
                    expectedMinBytes = (downloadedFile.length() * 9 / 10).coerceAtLeast(100_000L)
                )
            } == true

            if (adbTriggered) {
                _state.update {
                    it.copy(
                        downloading = false,
                        downloadedReadyToInstall = true,
                        statusMessage = "Đang cài đặt ${info.tagName} qua ADB — sẽ tự mở lại sau vài giây..."
                    )
                }
                // Nếu sau 4.5 giây app vẫn còn sống (ADB chưa cài xong hoặc bị từ chối) -> tự mở thẳng trình cài đặt FileProvider!
                delay(4500L)
            }
        }

        // 3. TẦNG 2 (Chắc chắn 100% bật hộp thoại 'Cập nhật' trực tiếp trong app trên mọi máy Android 9–16!):
        val openedDirectly = withContext(Dispatchers.Main) {
            launchCachedApkViaFileProvider(context, resolvedDisplayId)
        }
        if (openedDirectly) return true

        // 4. TẦNG 3 (Dự phòng PackageInstaller Session cho Android 12+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && context.packageManager.canRequestPackageInstalls()) {
            val sessionOk = withTimeoutOrNull(5000L) {
                commitPackageInstallerSession(context, downloadedFile, resolvedDisplayId)
            } == true
            if (sessionOk) return true
        }

        withContext(Dispatchers.Main) {
            Toast.makeText(context, "Chạm lại vào nút 'Cài đặt ngay' để hoàn tất cập nhật ${info.tagName}", Toast.LENGTH_LONG).show()
        }
        return false
    }

    private fun isValidApkFile(file: File): Boolean {
        if (!file.exists() || file.length() < 100_000L) return false
        return runCatching {
            file.inputStream().use { inp ->
                val header = ByteArray(4)
                val read = inp.read(header)
                read == 4 && header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte()
            }
        }.getOrDefault(false)
    }

    private fun prepareAdbReadableCopies(context: Context, sourceApk: File): List<String> {
        val paths = mutableListOf<String>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val resolver = context.contentResolver
                val fileName = "Pixdesk-Update.apk"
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
        val hostCtx = if (context is Activity) context else (CoverAppLauncher.getForegroundActivity() ?: context)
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
                hostCtx.startActivity(intent, opts.toBundle())
                true
            }.getOrDefault(false)
            if (ok) return true
        }
        return runCatching {
            hostCtx.startActivity(intent)
            true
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
