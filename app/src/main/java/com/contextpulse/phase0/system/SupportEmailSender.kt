package com.contextpulse.phase0.system

import android.content.Context
import android.os.Build
import android.util.Patterns
import com.example.BuildConfig
import com.example.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class SupportRequest(
    val category: String,
    val subject: String,
    val message: String,
    val contactName: String = "",
    val contactEmail: String = "",
    val includeDeviceInfo: Boolean = true
)

sealed class SupportSendResult {
    object Success : SupportSendResult()
    data class Error(val userMessage: String) : SupportSendResult()
}

/**
 * Dispatches structured in-app support emails directly over HTTPS without opening
 * an external mail client or revealing the destination support inbox to the user.
 */
object SupportEmailSender {

    private const val ENDPOINT_SCHEME_HOST = "https://formsubmit.co/ajax/"
    private const val APP_REFERER_URL = "https://sahirahmed.github.io/ContextPulse/"
    private const val APP_ORIGIN_URL = "https://sahirahmed.github.io"
    private const val BROWSER_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    // Destination inbox kept strictly internal to the transport layer and never surfaced in UI/logs.
    private const val DESTINATION_INBOX = "sahir01ahmed@gmail.com"

    const val MAX_SUBJECT_LENGTH = 120
    const val MAX_MESSAGE_LENGTH = 4000
    const val MAX_NAME_LENGTH = 100
    const val MAX_EMAIL_LENGTH = 160

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    fun isValidOptionalEmail(email: String): Boolean {
        val trimmed = email.trim()
        if (trimmed.isEmpty()) return true
        if (trimmed.length > MAX_EMAIL_LENGTH) return false
        if (trimmed.contains('\r') || trimmed.contains('\n')) return false
        return Patterns.EMAIL_ADDRESS.matcher(trimmed).matches()
    }

    private fun sanitizeSingleLine(value: String, maxLen: Int): String {
        return value
            .replace("\r", " ")
            .replace("\n", " ")
            .trim()
            .take(maxLen)
    }

    private fun sanitizeMultiline(value: String, maxLen: Int): String {
        return value
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .trim()
            .take(maxLen)
    }

    private data class ParsedDelivery(
        val isSuccess: Boolean,
        val serverMessageLower: String,
        val isHttpOk: Boolean
    )

    private fun executeRequest(httpRequest: Request): ParsedDelivery {
        httpClient.newCall(httpRequest).execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            val json = runCatching { JSONObject(rawBody) }.getOrNull()
            val serverMsgLower = json?.optString("message", "")?.lowercase().orEmpty()

            if (!response.isSuccessful) {
                return ParsedDelivery(
                    isSuccess = false,
                    serverMessageLower = serverMsgLower,
                    isHttpOk = false
                )
            }

            if (json == null) {
                return ParsedDelivery(isSuccess = true, serverMessageLower = "", isHttpOk = true)
            }

            val successRaw = json.opt("success")
            val succeeded = when (successRaw) {
                is Boolean -> successRaw
                is String -> successRaw.equals("true", ignoreCase = true) || successRaw == "1"
                is Number -> successRaw.toInt() == 1
                else -> false
            }

            return ParsedDelivery(
                isSuccess = succeeded,
                serverMessageLower = serverMsgLower,
                isHttpOk = true
            )
        }
    }

    suspend fun sendSupportEmail(
        context: Context,
        request: SupportRequest
    ): SupportSendResult = withContext(Dispatchers.IO) {
        val cleanCategory = sanitizeSingleLine(request.category, 60).ifBlank { "General Support" }
        val cleanSubject = sanitizeSingleLine(request.subject, MAX_SUBJECT_LENGTH)
        val cleanMessage = sanitizeMultiline(request.message, MAX_MESSAGE_LENGTH)
        val cleanName = sanitizeSingleLine(request.contactName, MAX_NAME_LENGTH)
        val cleanEmail = sanitizeSingleLine(request.contactEmail, MAX_EMAIL_LENGTH)

        if (cleanMessage.isBlank()) {
            return@withContext SupportSendResult.Error("Please enter a message describing how we can help.")
        }

        if (!isValidOptionalEmail(cleanEmail)) {
            return@withContext SupportSendResult.Error("Please enter a valid contact email address or leave it blank.")
        }

        val appName = runCatching { context.getString(R.string.app_name) }.getOrDefault("ContextPulse")
        val appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
        val emailSubject = if (cleanSubject.isNotBlank()) {
            "[$appName Support] $cleanCategory: $cleanSubject"
        } else {
            "[$appName Support] $cleanCategory"
        }

        val fields = linkedMapOf<String, String>().apply {
            put("_subject", emailSubject)
            put("_template", "table")
            put("_captcha", "false")
            put("_url", APP_REFERER_URL)
            if (cleanEmail.isNotBlank()) {
                put("_replyto", cleanEmail)
                put("email", cleanEmail)
            }
            put("app_name", appName)
            put("app_version", appVersion)
            put("category", cleanCategory)
            if (cleanSubject.isNotBlank()) {
                put("subject", cleanSubject)
            }
            put("message", cleanMessage)
            if (cleanName.isNotBlank()) {
                put("name", cleanName)
            }
            if (cleanName.isBlank() && cleanEmail.isBlank()) {
                put("contact_information", "Not provided")
            }
            if (request.includeDeviceInfo) {
                val deviceSummary =
                    "${Build.MANUFACTURER} ${Build.MODEL} • Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
                put("device_info", deviceSummary)
            }
        }

        val endpointUrl = ENDPOINT_SCHEME_HOST + DESTINATION_INBOX

        try {
            // Primary attempt: JSON AJAX request with browser-compatible Origin/Referer/User-Agent headers
            val jsonPayload = JSONObject().apply {
                fields.forEach { (k, v) -> put(k, v) }
            }
            val jsonBody = jsonPayload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
            val jsonRequest = Request.Builder()
                .url(endpointUrl)
                .post(jsonBody)
                .addHeader("Accept", "application/json")
                .addHeader("Content-Type", "application/json")
                .addHeader("Referer", APP_REFERER_URL)
                .addHeader("Origin", APP_ORIGIN_URL)
                .addHeader("User-Agent", BROWSER_USER_AGENT)
                .build()

            var delivery = executeRequest(jsonRequest)

            // Fallback: if rejected for non-activation header/format reasons, retry as form-urlencoded
            if (!delivery.isSuccess && !delivery.serverMessageLower.contains("activat")) {
                val formBuilder = FormBody.Builder()
                fields.forEach { (k, v) -> formBuilder.add(k, v) }
                val formRequest = Request.Builder()
                    .url(endpointUrl)
                    .post(formBuilder.build())
                    .addHeader("Accept", "application/json")
                    .addHeader("Referer", APP_REFERER_URL)
                    .addHeader("Origin", APP_ORIGIN_URL)
                    .addHeader("User-Agent", BROWSER_USER_AGENT)
                    .build()
                delivery = executeRequest(formRequest)
            }

            if (delivery.isSuccess) {
                SupportSendResult.Success
            } else {
                // Map server responses to safe messages without ever exposing internal inbox or raw responses
                val msg = delivery.serverMessageLower
                when {
                    msg.contains("activat") -> SupportSendResult.Error(
                        "Support inbox requires one-time activation. Please open the FormSubmit activation email in the support inbox (check Spam/Junk too), click Activate Form, and send again."
                    )
                    msg.contains("rate") || msg.contains("limit") || msg.contains("too many") -> SupportSendResult.Error(
                        "Too many messages sent recently. Please wait a minute and try again."
                    )
                    !delivery.isHttpOk -> SupportSendResult.Error(
                        "Unable to reach support servers right now. Please try again later."
                    )
                    else -> SupportSendResult.Error(
                        "Unable to deliver your message right now. Please try again in a moment."
                    )
                }
            }
        } catch (_: IOException) {
            SupportSendResult.Error("No internet connection detected. Please check your connection and try again.")
        } catch (_: Exception) {
            SupportSendResult.Error("Something went wrong while sending your message. Please try again.")
        }
    }
}
