package com.flipafk.hub.ai

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.Keep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.Locale

@Keep
data class GeminiReplyResult(
    val text: String,
    val modelUsed: String,
    val finishReason: String,
    val hadFunctionCall: Boolean = false
)

@Keep
data class GeminiDiagnosticResult(
    val ok: Boolean,
    val httpCode: Int,
    val summaryVi: String,
    val resolvedModel: String,
    val availableModels: List<String> = emptyList(),
    val appCertSha1: String = ""
)

@Keep
class GeminiApiHttpException(
    val httpCode: Int,
    val apiMessage: String
) : IllegalStateException("HTTP $httpCode: $apiMessage")

/**
 * Gemini REST Client trực tiếp (V1.1.3 — Fix triệt để lỗi Alily AI không chạy trên `gemini-2.5-flash`!):
 * 1. Không dùng SDK `generativeai` cũ dễ crash khi parse trường `thought` / `thoughtsTokenCount` của Gemini 2.5.
 * 2. Chuẩn hóa tuyệt đối Model ID (`gemini-2.5-flash`, loại bỏ `models/`, khoảng trắng, tên sai `gemini-flash-2.5`...).
 * 3. Tách bạch rõ xác thực:
 *    - API Key / Auth Key: chỉ gửi `x-goog-api-key` + tự động gắn `X-Android-Package` & `X-Android-Cert` (SHA-1)
 *      (KHÔNG gửi nhầm `Authorization: Bearer`).
 *    - OAuth 2.0: chỉ gửi `Authorization: Bearer` + optional `x-goog-user-project`.
 * 4. Xử lý chuẩn cơ chế Thinking của Gemini 2.5 Flash:
 *    - `maxOutputTokens = 2048` (hoặc `4096` khi bật Suy luận sâu).
 *    - `thinkingConfig = { "thinkingBudget": 0 }` mặc định (trả lời cực nhanh, không bị nuốt hết token vào suy luận ẩn!).
 *    - Parse response lọc bỏ phần tử `thought == true`, kiểm tra `finishReason` & `promptFeedback`.
 */
object GeminiRestClient {

    private const val BASE_V1BETA = "https://generativelanguage.googleapis.com/v1beta"
    const val DEFAULT_GEMINI_MODEL = "gemini-2.5-flash"

    @Volatile
    private var cachedCertSha1: String? = null

    /**
     * Chuẩn hóa Model ID về đúng chuỗi Google Gemini API chấp nhận (VD: `gemini-2.5-flash`).
     */
    fun normalizeModelId(raw: String?): String {
        var cleaned = raw.orEmpty().trim().lowercase(Locale.ROOT)
        if (cleaned.isBlank()) return DEFAULT_GEMINI_MODEL
        while (cleaned.startsWith("models/")) {
            cleaned = cleaned.removePrefix("models/").trim()
        }
        cleaned = cleaned.replace(Regex("[\\s_]+"), "-")
        return when (cleaned) {
            "gemini-flash-2.5",
            "gemini-2.5-flash-latest",
            "gemini-2.5",
            "2.5-flash",
            "flash-2.5" -> DEFAULT_GEMINI_MODEL
            "gemini-pro-2.5",
            "2.5-pro" -> "gemini-2.5-pro"
            else -> cleaned.ifBlank { DEFAULT_GEMINI_MODEL }
        }
    }

    /** Tính SHA-1 chữ ký APK (uppercase hex không dấu `:`) cho header `X-Android-Cert` */
    @Suppress("DEPRECATION")
    fun getSigningCertSha1Hex(context: Context): String {
        cachedCertSha1?.let { return it }
        val computed = runCatching {
            val pm = context.packageManager
            val pkg = context.packageName
            val sigBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
                val si = pi.signingInfo
                val sigs = if (si?.hasMultipleSigners() == true) si.apkContentsSigners else si?.signingCertificateHistory
                sigs?.firstOrNull()?.toByteArray()
            } else {
                val pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
                pi.signatures?.firstOrNull()?.toByteArray()
            }
            if (sigBytes == null) "" else {
                val digest = MessageDigest.getInstance("SHA-1").digest(sigBytes)
                digest.joinToString("") { "%02X".format(it) }
            }
        }.getOrDefault("")
        if (computed.isNotBlank()) cachedCertSha1 = computed
        return computed
    }

    private fun buildAuthHeaders(
        context: Context,
        apiKey: String,
        oauthBearerToken: String = "",
        cloudProjectId: String = ""
    ): Map<String, String> = buildMap {
        val cleanOAuth = oauthBearerToken.trim()
        val cleanKey = apiKey.trim()
        if (cleanOAuth.isNotBlank()) {
            // Luồng OAuth 2.0 cá nhân: CHỈ dùng Authorization: Bearer
            put("Authorization", "Bearer $cleanOAuth")
        } else if (cleanKey.isNotBlank()) {
            // Luồng BYOK AI Studio API Key: CHỈ dùng x-goog-api-key + Android package/cert restriction headers
            put("x-goog-api-key", cleanKey)
            put("X-Android-Package", context.packageName)
            val sha1 = getSigningCertSha1Hex(context)
            if (sha1.isNotBlank()) {
                put("X-Android-Cert", sha1)
            }
        }
        if (cloudProjectId.isNotBlank()) {
            put("x-goog-user-project", cloudProjectId.trim())
        }
    }

    private fun supportsThinkingConfig(modelId: String): Boolean {
        return modelId.startsWith("gemini-2.5") ||
            modelId.startsWith("gemini-3") ||
            modelId.startsWith("gemini-4")
    }

    fun generateContent(
        context: Context,
        apiKey: String,
        requestedModel: String?,
        systemPrompt: String,
        history: List<LilyChatMessage>,
        deepThinking: Boolean = false,
        cloudProjectId: String = "",
        oauthBearerToken: String = ""
    ): GeminiReplyResult {
        val primaryModel = normalizeModelId(requestedModel)
        val modelsToTry = listOf(primaryModel, DEFAULT_GEMINI_MODEL).distinct()
        val headers = buildAuthHeaders(context, apiKey, oauthBearerToken, cloudProjectId)

        val contents = JSONArray()
        history.takeLast(14).forEach { msg ->
            val cleanText = msg.text.trim()
            if (cleanText.isNotEmpty()) {
                contents.put(
                    JSONObject().apply {
                        put("role", if (msg.isUser) "user" else "model")
                        put("parts", JSONArray().put(JSONObject().put("text", cleanText)))
                    }
                )
            }
        }
        if (contents.length() == 0) {
            contents.put(
                JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().put(JSONObject().put("text", "Xin chào")))
                }
            )
        }

        fun buildBody(modelId: String, includeThinking: Boolean): String {
            val genCfg = JSONObject().apply {
                put("temperature", 0.7)
                put("maxOutputTokens", if (deepThinking) 4096 else 2048)
                if (includeThinking && supportsThinkingConfig(modelId)) {
                    put(
                        "thinkingConfig",
                        JSONObject().put("thinkingBudget", if (deepThinking) 1024 else 0)
                    )
                }
            }
            return JSONObject().apply {
                if (systemPrompt.isNotBlank()) {
                    put(
                        "systemInstruction",
                        JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
                    )
                }
                put("contents", contents)
                put("generationConfig", genCfg)
            }.toString()
        }

        var lastError: Throwable? = null
        for (modelId in modelsToTry) {
            val url = "$BASE_V1BETA/models/$modelId:generateContent"
            val wantThinking = supportsThinkingConfig(modelId)
            var attempt = runCatching { executeHttp("POST", url, headers, buildBody(modelId, wantThinking)) }

            // Nếu model không chấp nhận thinkingConfig (HTTP 400 có chữ thinking) -> thử lại 1 lần không gắn thinkingConfig
            if (attempt.isFailure && wantThinking) {
                val ex = attempt.exceptionOrNull()
                if (ex is GeminiApiHttpException && ex.httpCode == 400 &&
                    ex.apiMessage.contains("thinking", ignoreCase = true)
                ) {
                    attempt = runCatching { executeHttp("POST", url, headers, buildBody(modelId, includeThinking = false)) }
                }
            }

            if (attempt.isSuccess) {
                return parseGenerateContentResponse(attempt.getOrThrow(), modelId)
            }

            lastError = attempt.exceptionOrNull()
            // Chỉ thử fallback sang `gemini-2.5-flash` khi model trước đó trả 404 (model preview chưa mở cho key)
            val isNotFound = lastError is GeminiApiHttpException && lastError.httpCode == 404
            if (!isNotFound) break
        }
        throw lastError ?: IllegalStateException("Không thể kết nối tới Google Gemini API")
    }

    /**
     * Parse response chuẩn Gemini 2.5+:
     * - Bỏ qua mọi phần tử suy luận ẩn (`thought == true`) và bỏ qua các trường lạ như `thoughtsTokenCount`.
     * - Kiểm tra `promptFeedback.blockReason` và `candidates[0].finishReason` để báo lỗi tiếng Việt minh bạch.
     */
    fun parseGenerateContentResponse(rawJson: String, modelId: String): GeminiReplyResult {
        val root = JSONObject(rawJson)

        val blockReason = root.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
        if (blockReason.isNotBlank()) {
            throw IllegalStateException("Nội dung bị Google Gemini từ chối theo chính sách an toàn ($blockReason).")
        }

        val candidates = root.optJSONArray("candidates")
        if (candidates == null || candidates.length() == 0) {
            throw IllegalStateException("Gemini ($modelId) trả về danh sách rỗng (không có candidate).")
        }

        val cand = candidates.optJSONObject(0)
        val finishReason = cand?.optString("finishReason").orEmpty().ifBlank { "STOP" }
        val parts = cand?.optJSONObject("content")?.optJSONArray("parts")

        val visibleBuilder = StringBuilder()
        var hasFnCall = false
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val p = parts.optJSONObject(i) ?: continue
                // QUAN TRỌNG: Bỏ qua các phần tử suy luận ẩn của Gemini 2.5 Flash!
                if (p.optBoolean("thought", false)) continue
                if (p.has("functionCall")) {
                    hasFnCall = true
                }
                val chunk = p.optString("text", "")
                if (chunk.isNotEmpty()) {
                    visibleBuilder.append(chunk)
                }
            }
        }

        val visibleText = visibleBuilder.toString().trim()
        if (visibleText.isNotBlank()) {
            return GeminiReplyResult(
                text = visibleText,
                modelUsed = modelId,
                finishReason = finishReason,
                hadFunctionCall = hasFnCall
            )
        }

        val reasonVi = when (finishReason.uppercase(Locale.ROOT)) {
            "SAFETY" -> "Câu trả lời bị chặn bởi bộ lọc an toàn (SAFETY) của Google Gemini."
            "RECITATION" -> "Câu trả lời bị dừng do trùng lặp bản quyền trích dẫn (RECITATION)."
            "MAX_TOKENS" -> "Đã chạm giới hạn token đầu ra (MAX_TOKENS) — hãy tắt 'Suy luận sâu' hoặc rút gọn câu hỏi."
            "PROHIBITED_CONTENT", "BLOCKLIST" -> "Nội dung nằm trong danh sách hạn chế của Google Gemini ($finishReason)."
            else -> "Gemini ($modelId) trả về phản hồi rỗng (finishReason=$finishReason)."
        }
        throw IllegalStateException(reasonVi)
    }

    /**
     * Công cụ "Kiểm tra kết nối Gemini 2.5 Flash" 1 chạm:
     * 1. Gọi GET `/v1beta/models` để lấy danh sách model THỰC TẾ mà Key này truy cập được.
     * 2. Gửi 1 yêu cầu ping tối giản tới `gemini-2.5-flash` (với `thinkingBudget = 0`).
     * 3. Trả về chẩn đoán tiếng Việt chi tiết theo đúng mã HTTP (`400/401/403/404/429`).
     */
    suspend fun testApiConnection(
        context: Context,
        rawApiKey: String,
        requestedModel: String?,
        cloudProjectId: String = ""
    ): GeminiDiagnosticResult = withContext(Dispatchers.IO) {
        val key = rawApiKey.trim()
        val targetModel = normalizeModelId(requestedModel)
        val sha1 = getSigningCertSha1Hex(context)
        if (key.length < 18) {
            return@withContext GeminiDiagnosticResult(
                ok = false,
                httpCode = 0,
                summaryVi = "API Key quá ngắn hoặc chưa đúng định dạng (dán khóa từ Google AI Studio).",
                resolvedModel = targetModel,
                appCertSha1 = sha1
            )
        }

        val headers = buildAuthHeaders(context, key, cloudProjectId = cloudProjectId)

        // Bước 1: Lấy danh sách model thực tế mà key được phép gọi
        val modelsAttempt = runCatching { executeHttp("GET", "$BASE_V1BETA/models?pageSize=60", headers, null) }
        val availableModels = mutableListOf<String>()
        if (modelsAttempt.isSuccess) {
            runCatching {
                val arr = JSONObject(modelsAttempt.getOrThrow()).optJSONArray("models")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val m = arr.optJSONObject(i) ?: continue
                        val methods = m.optJSONArray("supportedGenerationMethods")?.toString().orEmpty()
                        if (!methods.contains("generateContent")) continue
                        val shortId = m.optString("name").removePrefix("models/").trim()
                        if (shortId.startsWith("gemini-")) availableModels.add(shortId)
                    }
                }
            }
        } else {
            val ex = modelsAttempt.exceptionOrNull()
            return@withContext buildErrorDiagnostic(ex, targetModel, emptyList(), sha1)
        }

        val preferredSorted = availableModels.sortedByDescending {
            when {
                it == DEFAULT_GEMINI_MODEL -> 100
                it.startsWith("gemini-2.5-flash") -> 90
                it.startsWith("gemini-2.5") -> 80
                it.startsWith("gemini-2.0-flash") -> 70
                else -> 10
            }
        }.take(6)

        // Bước 2: Gửi 1 ping thật tới model được chọn (với thinkingBudget = 0!)
        val pingPayload = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().put(JSONObject().put("text", "Trả lời ngắn: OK")))
                    }
                )
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("maxOutputTokens", 64)
                    if (supportsThinkingConfig(targetModel)) {
                        put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
                    }
                }
            )
        }.toString()

        val pingAttempt = runCatching {
            val raw = executeHttp("POST", "$BASE_V1BETA/models/$targetModel:generateContent", headers, pingPayload)
            parseGenerateContentResponse(raw, targetModel)
        }

        if (pingAttempt.isSuccess) {
            val reply = pingAttempt.getOrThrow()
            GeminiDiagnosticResult(
                ok = true,
                httpCode = 200,
                summaryVi = "Kết nối $targetModel thành công! Phản hồi: \"${reply.text.take(40)}\" · Tìm thấy ${availableModels.size} model Gemini.",
                resolvedModel = targetModel,
                availableModels = preferredSorted,
                appCertSha1 = sha1
            )
        } else {
            buildErrorDiagnostic(pingAttempt.exceptionOrNull(), targetModel, preferredSorted, sha1)
        }
    }

    fun formatFriendlyErrorVi(ex: Throwable?, modelId: String, sha1: String = ""): String {
        return when (ex) {
            is GeminiApiHttpException -> when (ex.httpCode) {
                400 -> "Lỗi 400 (Sai yêu cầu/API Key): ${ex.apiMessage.take(140)}"
                401 -> "Lỗi 401 (Key không hợp lệ): API Key sai hoặc đã bị thu hồi trên Google AI Studio."
                403 -> "Lỗi 403 (Bị từ chối quyền): Hãy bật Generative Language API hoặc kiểm tra giới hạn Android app cho key (gói: com.flipafk.hub${if (sha1.isNotBlank()) ", SHA-1: ${sha1.take(12)}..." else ""}). Chi tiết: ${ex.apiMessage.take(100)}"
                404 -> "Lỗi 404 (Không tìm thấy model '$modelId'): Hãy chuyển về 'gemini-2.5-flash' hoặc bấm Kiểm tra kết nối để chọn model khả dụng."
                429 -> "Lỗi 429 (Vượt hạn mức miễn phí / Quota): Key đã hết lượt gọi phút/ngày — chờ 1 phút hoặc đổi API Key khác."
                else -> "Lỗi HTTP ${ex.httpCode}: ${ex.apiMessage.take(140)}"
            }
            is SocketTimeoutException -> "Quá thời gian chờ phản hồi (Timeout) từ máy chủ Google — hãy kiểm tra mạng Wi-Fi/4G."
            is UnknownHostException -> "Không có kết nối Internet hoặc DNS chặn generativelanguage.googleapis.com."
            else -> ex?.message?.take(160) ?: "Lỗi kết nối không xác định (${ex?.javaClass?.simpleName})."
        }
    }

    private fun buildErrorDiagnostic(
        ex: Throwable?,
        modelId: String,
        availableModels: List<String>,
        sha1: String
    ): GeminiDiagnosticResult {
        val code = (ex as? GeminiApiHttpException)?.httpCode ?: 0
        return GeminiDiagnosticResult(
            ok = false,
            httpCode = code,
            summaryVi = formatFriendlyErrorVi(ex, modelId, sha1),
            resolvedModel = modelId,
            availableModels = availableModels,
            appCertSha1 = sha1
        )
    }

    private fun executeHttp(
        method: String,
        urlStr: String,
        headers: Map<String, String>,
        jsonBody: String?
    ): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 12_000
            readTimeout = 24_000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Pixdesk-AlilyAI/1.1.3")
            if (jsonBody != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            if (jsonBody != null) {
                conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val bodyText = stream?.let {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { br -> br.readText() }
            }.orEmpty()
            if (code !in 200..299) {
                val apiMsg = runCatching {
                    JSONObject(bodyText).optJSONObject("error")?.optString("message")
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: bodyText.take(180).ifBlank { "HTTP $code" }
                throw GeminiApiHttpException(code, apiMsg)
            }
            return bodyText
        } finally {
            conn.disconnect()
        }
    }
}
