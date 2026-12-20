package com.flipafk.hub.data

import android.app.ActivityOptions
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.view.Display
import android.widget.Toast

/**
 * Bộ điều phối trợ lý ảo Google Gemini & Dẫn đường Google Maps cho Pixdesk One UI 9 Pro:
 * - Khởi chạy trực tiếp Google Gemini (giọng nói / trò chuyện / gửi câu lệnh nhanh) trên Màn trong, Màn ngoài Flex và One UI 9 DeX.
 * - Mở dẫn đường Google Maps Turn-by-Turn (`google.navigation:q=...&mode=d`) tối ưu cho Chế độ Lái xe One UI 9.
 * - Tự phát hiện âm thanh Bluetooth xe hơi (Car Audio A2DP/SCO) mà không cần thêm quyền nguy hiểm.
 */
object GeminiAssistantController {

    const val PKG_GEMINI = "com.google.android.apps.bard"
    const val PKG_GOOGLE_APP = "com.google.android.googlequicksearchbox"
    const val PKG_ASSISTANT = "com.google.android.apps.googleassistant"
    const val PKG_GOOGLE_MAPS = "com.google.android.apps.maps"

    fun isPackageInstalled(context: Context, packageName: String): Boolean =
        runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(packageName, 0)
            true
        }.getOrDefault(false)

    fun isGeminiInstalled(context: Context): Boolean = isPackageInstalled(context, PKG_GEMINI)

    fun isGoogleMapsInstalled(context: Context): Boolean = isPackageInstalled(context, PKG_GOOGLE_MAPS)

    fun getAssistantStatusLabel(context: Context): String = when {
        isGeminiInstalled(context) -> "Gemini AI sẵn sàng"
        isPackageInstalled(context, PKG_GOOGLE_APP) -> "Google Gemini / Assistant sẵn sàng"
        else -> "Mở Gemini Web"
    }

    /**
     * Phát hiện nhanh loa/head-unit Bluetooth (xe hơi hoặc tai nghe rảnh tay) đang kết nối.
     */
    fun isBluetoothAudioConnected(context: Context): Boolean {
        return runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { dev ->
                dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
            }
        }.getOrDefault(false)
    }

    /**
     * Kích hoạt Trợ lý ảo Google Gemini bằng giọng nói (hoạt động trên cả Màn trong, Màn ngoài Flex & DeX).
     */
    fun launchGeminiVoice(context: Context, targetDisplayId: Int = Display.DEFAULT_DISPLAY): Boolean {
        // 1. Ưu tiên mở trực tiếp phiên giọng nói qua Intent hệ thống (khi Gemini là trợ lý mặc định sẽ bật ngay Gemini Live/Overlay!)
        val voiceIntents = listOf(
            Intent(Intent.ACTION_VOICE_COMMAND).apply {
                if (isGeminiInstalled(context)) setPackage(PKG_GEMINI)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            Intent(Intent.ACTION_VOICE_COMMAND).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            Intent(Intent.ACTION_ASSIST).apply {
                if (isGeminiInstalled(context)) setPackage(PKG_GEMINI)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            Intent(Intent.ACTION_ASSIST).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )

        for (intent in voiceIntents) {
            if (startIntentOnTargetDisplay(context, intent, targetDisplayId)) {
                return true
            }
        }

        // 2. Fallback mở thẳng ứng dụng Gemini
        if (launchGeminiApp(context, targetDisplayId)) return true

        // 3. Fallback trình duyệt Gemini Web
        val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://gemini.google.com/app")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val webOk = startIntentOnTargetDisplay(context, webIntent, targetDisplayId)
        if (!webOk) {
            Toast.makeText(context, "Chưa cài Google Gemini — hãy cài từ CH Play!", Toast.LENGTH_SHORT).show()
        }
        return webOk
    }

    /**
     * Mở thẳng giao diện ứng dụng Google Gemini (ưu tiên đúng màn hình đang dùng).
     */
    fun launchGeminiApp(context: Context, targetDisplayId: Int = Display.DEFAULT_DISPLAY): Boolean {
        val candidates = listOf(PKG_GEMINI, PKG_ASSISTANT, PKG_GOOGLE_APP)
        for (pkg in candidates) {
            if (!isPackageInstalled(context, pkg)) continue
            val res = CoverAppLauncher.launchAppDetailed(
                context = context,
                packageName = pkg,
                targetDisplayId = targetDisplayId,
                allowFallbackToPhone = true
            )
            if (res.launched) return true
        }
        val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://gemini.google.com/app")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return startIntentOnTargetDisplay(context, webIntent, targetDisplayId)
    }

    /**
     * Gửi thẳng câu lệnh / câu hỏi văn bản tới Google Gemini (kèm sao chép dự phòng vào Clipboard nếu bản Gemini máy không nhận ACTION_SEND).
     */
    fun launchGeminiWithPrompt(
        context: Context,
        prompt: String,
        targetDisplayId: Int = Display.DEFAULT_DISPLAY
    ): Boolean {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty()) return launchGeminiVoice(context, targetDisplayId)

        // Sao chép sẵn vào clipboard để người dùng có thể dán ngay nếu Gemini mở màn hình trò chuyện mới
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Gemini Prompt", cleanPrompt))
        }

        if (isGeminiInstalled(context)) {
            val shareToGemini = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, cleanPrompt)
                setPackage(PKG_GEMINI)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (startIntentOnTargetDisplay(context, shareToGemini, targetDisplayId)) {
                return true
            }
            if (launchGeminiApp(context, targetDisplayId)) {
                Toast.makeText(context, "Đã chép câu lệnh Gemini — chạm dán để gửi!", Toast.LENGTH_SHORT).show()
                return true
            }
        }

        val webUri = Uri.parse("https://gemini.google.com/app")
        val webIntent = Intent(Intent.ACTION_VIEW, webUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (startIntentOnTargetDisplay(context, webIntent, targetDisplayId)) {
            Toast.makeText(context, "Đã chép câu hỏi vào bộ nhớ tạm cho Gemini", Toast.LENGTH_SHORT).show()
            return true
        }
        return false
    }

    /**
     * Mở dẫn đường lái xe Google Maps Turn-by-Turn (`mode=d` = lái ô tô).
     */
    fun launchGoogleMapsNavigation(
        context: Context,
        destinationQuery: String,
        targetDisplayId: Int = Display.DEFAULT_DISPLAY
    ): Boolean {
        val clean = destinationQuery.trim()
        if (clean.isEmpty()) return launchGoogleMapsApp(context, targetDisplayId)

        val encoded = Uri.encode(clean)
        val navIntent = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$encoded&mode=d")).apply {
            if (isGoogleMapsInstalled(context)) setPackage(PKG_GOOGLE_MAPS)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (startIntentOnTargetDisplay(context, navIntent, targetDisplayId)) return true

        val geoIntent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$encoded")).apply {
            if (isGoogleMapsInstalled(context)) setPackage(PKG_GOOGLE_MAPS)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (startIntentOnTargetDisplay(context, geoIntent, targetDisplayId)) return true

        val webMaps = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$encoded&travelmode=driving")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return startIntentOnTargetDisplay(context, webMaps, targetDisplayId)
    }

    /**
     * Mở nhanh ứng dụng Google Maps (ở chế độ bản đồ lái xe) trên đúng màn hình đang dùng.
     */
    fun launchGoogleMapsApp(context: Context, targetDisplayId: Int = Display.DEFAULT_DISPLAY): Boolean {
        if (isGoogleMapsInstalled(context)) {
            val res = CoverAppLauncher.launchAppDetailed(
                context = context,
                packageName = PKG_GOOGLE_MAPS,
                targetDisplayId = targetDisplayId,
                allowFallbackToPhone = true
            )
            if (res.launched) return true
        }
        val webMaps = Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return startIntentOnTargetDisplay(context, webMaps, targetDisplayId)
    }

    /**
     * Mở nhanh bàn phím gọi điện rảnh tay khi đang ở Chế độ Lái xe.
     */
    fun openPhoneDialer(context: Context, targetDisplayId: Int = Display.DEFAULT_DISPLAY): Boolean {
        val dialIntent = Intent(Intent.ACTION_DIAL).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return startIntentOnTargetDisplay(context, dialIntent, targetDisplayId)
    }

    private fun startIntentOnTargetDisplay(
        context: Context,
        intent: Intent,
        targetDisplayId: Int
    ): Boolean {
        if (targetDisplayId != Display.DEFAULT_DISPLAY && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val opts = ActivityOptions.makeBasic().apply { launchDisplayId = targetDisplayId }
            if (runCatching { context.startActivity(intent, opts.toBundle()); true }.getOrDefault(false)) {
                return true
            }
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
