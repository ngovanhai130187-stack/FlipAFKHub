package com.flipafk.hub.ai

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.Keep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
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
 * Gọi thẳng Gemini REST API bằng khóa của người dùng:
 * - API Key chỉ gửi qua `x-goog-api-key` kèm gói và chữ ký ứng dụng; OAuth chỉ gửi `Authorization: Bearer`.
 * - Câu trả lời tới dần qua `streamGenerateContent` để hiện chữ và đọc ngay.
 * - Bỏ qua phần suy luận ẩn (`thought == true`).
 */
object GeminiRestClient {

    private const val BASE_V1BETA = "https://generativelanguage.googleapis.com/v1beta"
    /** Mô hình trả lời nhanh nhất, có hạn mức miễn phí. Thay cho `gemini-2.5-flash` đã bị Google ngừng từ 1/12/2026. */
    const val DEFAULT_GEMINI_MODEL = "gemini-3.5-flash-lite"
    const val QUALITY_GEMINI_MODEL = "gemini-3.8-flash"
    private val FALLBACK_MODELS = listOf(DEFAULT_GEMINI_MODEL, "gemini-3.1-flash-lite")
    private val RETRY_WITH_OTHER_MODEL = setOf(404, 429, 500, 503)

    @Volatile
    private var cachedCertSha1: String? = null

    /**
     * Chuẩn hóa Model ID về đúng chuỗi Google Gemini API chấp nhận và đổi các mô hình đã ngừng sang bản thay thế.
     */
    fun normalizeModelId(raw: String?): String {
        var cleaned = raw.orEmpty().trim().lowercase(Locale.ROOT)
        if (cleaned.isBlank()) return DEFAULT_GEMINI_MODEL
        while (cleaned.startsWith("models/")) {
            cleaned = cleaned.removePrefix("models/").trim()
        }
        cleaned = cleaned.replace(Regex("[\\s_]+"), "-")
        return when {
            cleaned.isBlank() -> DEFAULT_GEMINI_MODEL
            "pro" in cleaned && RETIRED_VERSIONS.any { it in cleaned } -> QUALITY_GEMINI_MODEL
            RETIRED_VERSIONS.any { it in cleaned } -> DEFAULT_GEMINI_MODEL
            cleaned == "gemini-3.7-flash" || cleaned == "gemini-3.5-flash" -> QUALITY_GEMINI_MODEL
            else -> cleaned
        }
    }

    private val RETIRED_VERSIONS = listOf("1.0", "1.5", "2.0", "2.5")
    private val NON_CHAT_MODELS = listOf("image", "tts", "live", "audio", "banana", "embedding")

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

    /**
     * Gemini 3 trở lên dùng `thinkingLevel` thay cho `thinkingBudget`, và không nhận cả hai cùng lúc.
     * `minimal` cho câu đầu tiên nhanh nhất nhưng chỉ dòng Flash-Lite hỗ trợ.
     */
    internal fun thinkingConfigFor(modelId: String, deepThinking: Boolean): JSONObject? = when {
        modelId.startsWith("gemini-3") || modelId.startsWith("gemini-4") -> JSONObject().put(
            "thinkingLevel",
            when {
                deepThinking -> "high"
                modelId.contains("flash-lite") -> "minimal"
                else -> "low"
            }
        )
        else -> null
    }

    /**
     * Gọi Gemini ở chế độ trả lời dần. [onText] nhận toàn bộ chữ đã có mỗi khi thêm một mẩu.
     * Khi mô hình đã chọn bị ngừng, hết lượt hoặc quá tải thì chuyển sang mô hình dự phòng, miễn là chưa hiện chữ nào.
     */
    internal fun streamContent(
        context: Context,
        apiKey: String,
        requestedModel: String?,
        systemPrompt: String,
        history: List<LilyChatMessage>,
        deepThinking: Boolean,
        cloudProjectId: String,
        oauthBearerToken: String,
        call: LilyCall,
        onText: (String) -> Unit
    ): GeminiReplyResult {
        val headers = buildAuthHeaders(context, apiKey, oauthBearerToken, cloudProjectId)
        var lastError: Throwable? = null
        for (modelId in (listOf(normalizeModelId(requestedModel)) + FALLBACK_MODELS).distinct()) {
            var thinking = thinkingConfigFor(modelId, deepThinking)
            while (true) {
                val body = buildStreamBody(systemPrompt, history, deepThinking, thinking)
                try {
                    return streamOnce(modelId, headers, body, call, onText)
                } catch (e: GeminiApiHttpException) {
                    call.throwIfCancelled()
                    lastError = e
                    if (e.httpCode == 400 && thinking != null && e.apiMessage.contains("thinking", ignoreCase = true)) {
                        thinking = null
                        continue
                    }
                    if (e.httpCode !in RETRY_WITH_OTHER_MODEL) throw e
                }
                break
            }
        }
        throw lastError ?: IllegalStateException("Không thể kết nối tới Google Gemini API")
    }

    internal fun buildStreamBody(
        systemPrompt: String,
        history: List<LilyChatMessage>,
        deepThinking: Boolean,
        thinking: JSONObject?
    ): String {
        val contents = JSONArray()
        history.filter { it.text.isNotBlank() }.takeLast(14).dropWhile { !it.isUser }.forEach { msg ->
            contents.put(
                JSONObject()
                    .put("role", if (msg.isUser) "user" else "model")
                    .put("parts", JSONArray().put(JSONObject().put("text", msg.text.trim())))
            )
        }
        val generationConfig = JSONObject().put("maxOutputTokens", if (deepThinking) 16_384 else 8_192)
        if (thinking != null) generationConfig.put("thinkingConfig", thinking)
        return JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
            .put("contents", contents)
            .put("generationConfig", generationConfig)
            .toString()
    }

    private fun streamOnce(
        modelId: String,
        headers: Map<String, String>,
        body: String,
        call: LilyCall,
        onText: (String) -> Unit
    ): GeminiReplyResult {
        val conn = openConnection("POST", "$BASE_V1BETA/models/$modelId:streamGenerateContent?alt=sse", headers, hasBody = true)
        call.attach(conn)
        val acc = GeminiStreamAccumulator()
        try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) throw httpException(code, conn.errorStream?.readAllText().orEmpty())
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                readServerSentEvents(reader) { data ->
                    call.throwIfCancelled()
                    if (acc.accept(data)) onText(acc.fullText)
                }
            }
        } catch (t: Throwable) {
            conn.disconnect()
            call.throwIfCancelled()
            // Rớt mạng giữa chừng: giữ phần đã nhận thay vì bỏ hết.
            if (acc.fullText.isBlank()) throw t
            return GeminiReplyResult(acc.fullText.trim(), modelId, LilyAiBoxEngine.FINISH_INTERRUPTED)
        }
        // Không ngắt kết nối khi thành công để câu hỏi sau dùng lại, đỡ mất thời gian bắt tay TLS.
        if (acc.blockReason.isNotBlank()) {
            throw IllegalStateException("Google Gemini từ chối câu hỏi này theo chính sách an toàn (${acc.blockReason}).")
        }
        if (acc.fullText.isBlank()) throw IllegalStateException(emptyReplyReasonVi(acc.finishReason.ifBlank { "STOP" }, modelId))
        return GeminiReplyResult(acc.fullText.trim(), modelId, acc.finishReason.ifBlank { "STOP" })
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
                // QUAN TRỌNG: Bỏ qua các phần tử suy luận ẩn của Gemini!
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

        throw IllegalStateException(emptyReplyReasonVi(finishReason, modelId))
    }

    private fun emptyReplyReasonVi(finishReason: String, modelId: String): String =
        when (finishReason.uppercase(Locale.ROOT)) {
            "SAFETY" -> "Câu trả lời bị chặn bởi bộ lọc an toàn (SAFETY) của Google Gemini."
            "RECITATION" -> "Câu trả lời bị dừng do trùng lặp bản quyền trích dẫn (RECITATION)."
            "MAX_TOKENS" -> "Đã chạm giới hạn token đầu ra (MAX_TOKENS) — hãy tắt 'Suy luận sâu' hoặc rút gọn câu hỏi."
            "PROHIBITED_CONTENT", "BLOCKLIST" -> "Nội dung nằm trong danh sách hạn chế của Google Gemini ($finishReason)."
            else -> "Gemini ($modelId) trả về phản hồi rỗng (finishReason=$finishReason)."
        }

    /**
     * Công cụ kiểm tra kết nối Gemini một chạm:
     * 1. Gọi GET `/v1beta/models` để lấy danh sách model THỰC TẾ mà Key này truy cập được.
     * 2. Gửi 1 yêu cầu ping tối giản tới mô hình đang chọn.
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

        val preferredSorted = availableModels
            .filter { id -> id.contains("flash") && RETIRED_VERSIONS.none { it in id } && NON_CHAT_MODELS.none { it in id } }
            .sortedByDescending { if (it == DEFAULT_GEMINI_MODEL) 2 else if (it == QUALITY_GEMINI_MODEL) 1 else 0 }
            .take(6)

        // Bước 2: Gửi 1 ping thật tới model được chọn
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
                    put("maxOutputTokens", 512)
                    thinkingConfigFor(targetModel, deepThinking = false)?.let { put("thinkingConfig", it) }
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
                404 -> "Lỗi 404 (Không tìm thấy model '$modelId'): Hãy chọn '$DEFAULT_GEMINI_MODEL' hoặc bấm Kiểm tra kết nối để chọn model khả dụng."
                429 -> "Lỗi 429 (Vượt hạn mức miễn phí / Quota): Key đã hết lượt gọi phút/ngày — chờ 1 phút hoặc đổi API Key khác."
                else -> "Lỗi HTTP ${ex.httpCode}: ${ex.apiMessage.take(140)}"
            }
            is SocketTimeoutException -> "Quá thời gian chờ phản hồi (Timeout) từ máy chủ AI — hãy kiểm tra mạng Wi-Fi/4G."
            is UnknownHostException -> "Không có kết nối Internet hoặc máy chủ AI bị chặn."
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

    private fun openConnection(
        method: String,
        urlStr: String,
        headers: Map<String, String>,
        hasBody: Boolean
    ): HttpURLConnection = (URL(urlStr).openConnection() as HttpURLConnection).apply {
        requestMethod = method
        connectTimeout = 12_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "Pixdesk-LilyAI")
        if (hasBody) {
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }
        headers.forEach { (k, v) -> setRequestProperty(k, v) }
    }

    private fun httpException(code: Int, bodyText: String): GeminiApiHttpException {
        val apiMsg = runCatching { JSONObject(bodyText).optJSONObject("error")?.optString("message") }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: bodyText.take(180).ifBlank { "HTTP $code" }
        return GeminiApiHttpException(code, apiMsg)
    }

    private fun executeHttp(
        method: String,
        urlStr: String,
        headers: Map<String, String>,
        jsonBody: String?
    ): String {
        val conn = openConnection(method, urlStr, headers, hasBody = jsonBody != null)
        if (jsonBody != null) conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val bodyText = (if (code in 200..299) conn.inputStream else conn.errorStream)?.readAllText().orEmpty()
        if (code !in 200..299) throw httpException(code, bodyText)
        return bodyText
    }
}
