package com.contextpulse.phase0.system

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.telephony.SmsManager
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.contextpulse.phase0.model.SmsRecipient
import java.util.concurrent.ConcurrentHashMap

/**
 * Handles automated SMS text message dispatch for "Auto-Send Text Message" mode rules
 * (both upon entering a context and upon leaving a context).
 */
object SmsAutomationHelper {

    private const val TAG = "SmsAutomationHelper"
    private const val DEDUPE_COOLDOWN_MS = 5000L
    private val lastDispatchTimestamps = ConcurrentHashMap<String, Long>()

    fun hasSmsPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.SEND_SMS
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Dispatches an SMS message to all configured [recipients].
     * Enforces a short cooldown per [dedupeKey] and checks runtime [Manifest.permission.SEND_SMS].
     */
    fun sendAutomatedSms(
        context: Context,
        recipients: List<SmsRecipient>,
        messageBody: String,
        dedupeKey: String,
        isExitAction: Boolean = false
    ): Boolean {
        val cleanMessage = messageBody.trim()
        val validRecipients = recipients
            .map { it.copy(phoneNumber = it.phoneNumber.trim()) }
            .filter { it.phoneNumber.isNotBlank() }
            .distinctBy { it.phoneNumber }

        if (validRecipients.isEmpty() || cleanMessage.isBlank()) {
            return false
        }

        val now = SystemClock.elapsedRealtime()
        val lastSent = lastDispatchTimestamps[dedupeKey]
        if (lastSent != null && (now - lastSent) < DEDUPE_COOLDOWN_MS) {
            Log.d(TAG, "Skipping duplicate SMS dispatch for key=$dedupeKey within cooldown window")
            return false
        }

        if (!hasSmsPermission(context)) {
            Log.w(TAG, "SEND_SMS permission not granted; cannot send automated text message.")
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                Toast.makeText(
                    context.applicationContext,
                    "Auto-SMS skipped: Grant SMS permission in Permissions tab",
                    Toast.LENGTH_SHORT
                ).show()
            }
            return false
        }

        val smsManager: SmsManager = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to obtain SmsManager", e)
            return false
        } ?: return false

        var sentCount = 0
        for (recipient in validRecipients) {
            try {
                val parts = smsManager.divideMessage(cleanMessage)
                if (parts != null && parts.size > 1) {
                    smsManager.sendMultipartTextMessage(
                        recipient.phoneNumber,
                        null,
                        parts,
                        null,
                        null
                    )
                } else {
                    smsManager.sendTextMessage(
                        recipient.phoneNumber,
                        null,
                        cleanMessage,
                        null,
                        null
                    )
                }
                sentCount++
                Log.i(
                    TAG,
                    "Sent ${if (isExitAction) "exit" else "arrival"} SMS to ${recipient.displayLabel()}"
                )
            } catch (e: Exception) {
                Log.e(TAG, "Error sending SMS to ${recipient.phoneNumber}", e)
            }
        }

        if (sentCount > 0) {
            lastDispatchTimestamps[dedupeKey] = now
            val phaseLabel = if (isExitAction) "exit SMS" else "SMS"
            val namesSummary = validRecipients.take(2).joinToString(", ") {
                it.name.ifBlank { it.phoneNumber }
            } + if (validRecipients.size > 2) " +${validRecipients.size - 2}" else ""
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                Toast.makeText(
                    context.applicationContext,
                    "ContextPulse: Sent $phaseLabel to $namesSummary",
                    Toast.LENGTH_SHORT
                ).show()
            }
            return true
        }
        return false
    }
}
