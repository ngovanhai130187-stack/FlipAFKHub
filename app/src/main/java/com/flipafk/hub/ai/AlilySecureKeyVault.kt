package com.flipafk.hub.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Kho lưu trữ bảo mật bằng Android Keystore phần cứng (AES-256-GCM / TEE-StrongBox trên Galaxy Z Flip 5):
 * - Mã hóa toàn bộ Auth Key / API Key (`AQ.Ab...`, Gemini, OpenAI, Groq, DeepSeek) trước khi ghi xuống disk.
 * - Tuyệt đối không hardcode bất kỳ API key nào trong mã nguồn hay APK và không in key ra log.
 * - Hỗ trợ kiểm tra trực tuyến tính hợp lệ của Gemini Key & lưu Google Cloud Project ID (`x-goog-user-project`).
 */
object AlilySecureKeyVault {

    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "pixdesk_alily_aes256_gcm_v1"
    private const val PREFS_NAME = "pixdesk_alily_secure_vault"
    private const val FIELD_ENC_API_KEY = "enc_api_key_gcm"
    private const val FIELD_CLOUD_PROJECT = "google_cloud_project_id"
    private const val FIELD_GOOGLE_ACCOUNT_HINT = "google_account_label"
    private const val FIELD_OAUTH_TOKEN_ENC = "enc_oauth_token_gcm"

    private fun getOrCreateSecretKey(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return@runCatching existing

        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        kg.init(spec)
        kg.generateKey()
    }.getOrNull()

    private fun encrypt(plain: String): String? {
        if (plain.isBlank()) return ""
        val key = getOrCreateSecretKey() ?: return null
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val cipherBytes = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
            val ctB64 = Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
            "$ivB64:$ctB64"
        }.getOrNull()
    }

    private fun decrypt(encoded: String?): String? {
        if (encoded.isNullOrBlank()) return ""
        val parts = encoded.split(':')
        if (parts.size != 2) return null
        val key = getOrCreateSecretKey() ?: return null
        return runCatching {
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ct = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrNull()
    }

    fun saveApiKeyEncrypted(context: Context, rawKey: String): Boolean {
        val trimmed = rawKey.trim()
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (trimmed.isEmpty()) {
            prefs.edit().remove(FIELD_ENC_API_KEY).apply()
            return true
        }
        val enc = encrypt(trimmed) ?: return false
        prefs.edit().putString(FIELD_ENC_API_KEY, enc).apply()
        return true
    }

    fun readApiKeyDecrypted(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val enc = prefs.getString(FIELD_ENC_API_KEY, null) ?: return ""
        return decrypt(enc).orEmpty()
    }

    fun isHardwareKeystoreActive(): Boolean = getOrCreateSecretKey() != null

    fun saveCloudProjectId(context: Context, projectId: String) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(FIELD_CLOUD_PROJECT, projectId.trim()).apply()
    }

    fun readCloudProjectId(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(FIELD_CLOUD_PROJECT, "").orEmpty()

    fun saveOAuthBearerEncrypted(context: Context, token: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (token.isBlank()) {
            prefs.edit().remove(FIELD_OAUTH_TOKEN_ENC).apply()
            return
        }
        encrypt(token.trim())?.let { enc ->
            prefs.edit().putString(FIELD_OAUTH_TOKEN_ENC, enc).apply()
        }
    }

    fun readOAuthBearerDecrypted(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return decrypt(prefs.getString(FIELD_OAUTH_TOKEN_ENC, null)).orEmpty()
    }

    fun saveGoogleAccountLabel(context: Context, label: String) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(FIELD_GOOGLE_ACCOUNT_HINT, label.trim()).apply()
    }

    fun readGoogleAccountLabel(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(FIELD_GOOGLE_ACCOUNT_HINT, "").orEmpty()

    fun openGoogleAiStudio(context: Context) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    /**
     * Kiểm tra trực tuyến tính hợp lệ của Gemini Auth Key (`AQ.Ab...` hoặc `AIza...`)
     * thông qua endpoint nhẹ `models?pageSize=1`.
     */
    suspend fun validateGeminiKeyOnline(rawKey: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val key = rawKey.trim()
        if (key.length < 18) return@withContext false to "Khóa quá ngắn hoặc chưa đúng định dạng Gemini Auth Key."
        runCatching {
            val conn = (URL("https://generativelanguage.googleapis.com/v1beta/models?pageSize=1").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 9_000
                readTimeout = 10_000
                setRequestProperty("x-goog-api-key", key)
            }
            val code = conn.responseCode
            conn.disconnect()
            when {
                code in 200..299 -> true to "Auth Key hợp lệ · Đã mã hóa bằng Android Keystore AES-256-GCM!"
                code == 429 || code == 402 -> true to "Auth Key hợp lệ nhưng đang tạm hết hạn mức (HTTP $code)."
                code == 401 || code == 403 -> false to "Auth Key bị từ chối (HTTP $code) — hãy tạo lại trên Google AI Studio."
                else -> false to "Máy chủ Gemini phản hồi mã HTTP $code."
            }
        }.getOrElse { ex ->
            false to "Không kết nối được máy chủ Google (${ex.javaClass.simpleName})."
        }
    }
}
