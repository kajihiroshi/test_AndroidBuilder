package com.example.sendsms

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.coroutines.resume

/** Sends SMS from the phone's own SIM and waits for the radio's "sent" result. */
object Sms {
    data class SendResult(val ok: Boolean, val info: String)

    private const val TIMEOUT_MS = 25_000L

    suspend fun send(context: Context, to: String, text: String): SendResult {
        val target = to.trim()
        if (target.isEmpty()) return SendResult(false, "No phone number")
        if (text.isEmpty()) return SendResult(false, "Empty message")
        val sms = manager(context) ?: return SendResult(false, "This device can't send SMS (no telephony / no SIM).")

        val parts = try {
            sms.divideMessage(text)
        } catch (e: Exception) {
            return SendResult(false, "Could not prepare the message: ${e.message}")
        }
        val n = parts.size
        val action = "com.example.sendsms.SENT." + UUID.randomUUID()

        // null  = timed out
        // ""    = all parts sent
        // other = error reason
        val outcome = withTimeoutOrNull(TIMEOUT_MS) {
            suspendCancellableCoroutine<String> { cont ->
                var done = 0
                var failReason: String? = null
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(c: Context, i: Intent) {
                        done++
                        if (resultCode != Activity.RESULT_OK && failReason == null) failReason = codeToMessage(resultCode)
                        if (done >= n) {
                            runCatching { context.unregisterReceiver(this) }
                            if (cont.isActive) cont.resume(failReason ?: "")
                        }
                    }
                }
                ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
                cont.invokeOnCancellation { runCatching { context.unregisterReceiver(receiver) } }

                val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                val sentIntents = ArrayList<PendingIntent>(n)
                for (i in 0 until n) {
                    sentIntents += PendingIntent.getBroadcast(
                        context, i, Intent(action).setPackage(context.packageName), flags,
                    )
                }
                try {
                    sms.sendMultipartTextMessage(target, null, parts, sentIntents, null)
                } catch (e: Exception) {
                    runCatching { context.unregisterReceiver(receiver) }
                    if (cont.isActive) cont.resume("send failed: ${e.message ?: e.javaClass.simpleName}")
                }
            }
        }
        val partsNote = if (n > 1) " ($n parts)" else ""
        return when {
            outcome == null -> SendResult(false, "No confirmation from the radio in time; it may still send.$partsNote")
            outcome.isEmpty() -> SendResult(true, "Sent to $target$partsNote")
            else -> SendResult(false, outcome)
        }
    }

    @Suppress("DEPRECATION")
    private fun manager(context: Context): SmsManager? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) context.getSystemService(SmsManager::class.java)
        else SmsManager.getDefault()
    } catch (e: Exception) {
        null
    }

    private fun codeToMessage(code: Int): String = when (code) {
        SmsManager.RESULT_ERROR_GENERIC_FAILURE -> "generic failure"
        SmsManager.RESULT_ERROR_NO_SERVICE -> "no service"
        SmsManager.RESULT_ERROR_NULL_PDU -> "null PDU"
        SmsManager.RESULT_ERROR_RADIO_OFF -> "radio off (airplane mode?)"
        else -> "error code $code"
    }
}
