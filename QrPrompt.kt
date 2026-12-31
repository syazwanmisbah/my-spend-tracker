package com.personal.spendtracker

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import java.util.*

object QrPromptHelper {
    const val CHANNEL_ID = "blind_qr_prompt"
    const val KEY_REPLY = "key_qr_reply"

    fun showPrompt(context: Context, existingId: Int? = null, retryHint: Boolean = false) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Samsung Wallet QR Prompt", NotificationManager.IMPORTANCE_HIGH)
        )

        val notifId = existingId ?: ((System.currentTimeMillis() % 80000).toInt() + 5000)
        val intent = Intent(context, QrQuickReplyReceiver::class.java).putExtra("notif_id", notifId)
        val mutableFlag = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            notifId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag
        )

        val remoteInput = RemoteInput.Builder(KEY_REPLY)
            .setLabel("e.g. 12.50 or 12.50 Mamak")
            .build()

        val action = NotificationCompat.Action.Builder(
            android.R.drawable.ic_input_add,
            "Enter RM Amount",
            pendingIntent
        ).addRemoteInput(remoteInput).build()

        val bodyText = if (retryHint) {
            "Couldn't find a number — type e.g. 12.50 or 12.50 Mamak"
        } else {
            "Samsung Wallet hid the QR amount. Tap below to log it fast."
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_input_add)
            .setContentTitle("Maybank QR Paid via Samsung Wallet")
            .setContentText(bodyText)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .addAction(action)
            .build()

        nm.notify(notifId, notification)
    }
}

class QrQuickReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val notifId = intent.getIntExtra("notif_id", 5000)
        val reply = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(QrPromptHelper.KEY_REPLY)
            ?.toString()
            ?.trim()
            ?: return

        val numMatch = Regex("""\d+(?:[.,]\d{1,2})?""").find(reply)
        val amount = numMatch?.value?.replace(",", ".")?.toDoubleOrNull()

        if (numMatch == null || amount == null || amount <= 0.0) {
            QrPromptHelper.showPrompt(context, existingId = notifId, retryHint = true)
            return
        }

        val leftover = reply.removeRange(numMatch.range)
            .replace(Regex("""\bRM\b""", RegexOption.IGNORE_CASE), "")
            .trim(' ', '-', ':', ',')
        val merchant = leftover.ifBlank { "Maybank QR" }

        ExpenseDb(context).insertIfNotDuplicate(
            Expense(
                amount = amount,
                merchant = merchant,
                source = "Samsung Wallet QR",
                pkg = "spay_qr_prompt",
                timestamp = System.currentTimeMillis()
            ),
            bypassDedup = true
        )

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val done = NotificationCompat.Builder(context, QrPromptHelper.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_input_add)
            .setContentTitle(String.format(Locale.US, "Saved RM %.2f", amount))
            .setContentText(merchant)
            .setTimeoutAfter(2500L)
            .build()
        nm.notify(notifId, done)
    }
}
