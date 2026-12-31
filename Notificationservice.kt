package com.personal.spendtracker

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.text.SimpleDateFormat
import java.util.*

object NotificationDebugLog {
    private const val PREFS = "spend_debug_prefs"
    private const val KEY_LOGS = "recent_logs"
    private const val KEY_SEEN = "seen_sbn_keys"
    private const val SEP = "|||ENTRY|||"

    fun markSeenIfNew(context: Context, key: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_SEEN, "")?.split(SEP)?.filter { it.isNotBlank() } ?: emptyList()
        if (key in existing) return false
        val updated = (listOf(key) + existing).take(80).joinToString(SEP)
        prefs.edit().putString(KEY_SEEN, updated).apply()
        return true
    }

    fun add(context: Context, pkg: String, title: String, text: String, parsed: Boolean) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val status = if (parsed) "OK" else "SKIP"
        val entry = "[$time][$status] $pkg\nTitle: $title\nText: $text"
        val existing = prefs.getString(KEY_LOGS, "")?.split(SEP)?.filter { it.isNotBlank() } ?: emptyList()
        val updated = (listOf(entry) + existing).take(15).joinToString(SEP)
        prefs.edit().putString(KEY_LOGS, updated).apply()
    }

    fun getAll(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getString(KEY_LOGS, "")?.split(SEP)?.filter { it.isNotBlank() } ?: emptyList()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_LOGS).apply()
    }
}

class ExpenseNotificationService : NotificationListenerService() {
    private var lastQrPromptAt = 0L

    override fun onListenerConnected() {
        super.onListenerConnected()
        val active = try {
            activeNotifications ?: emptyArray()
        } catch (_: Exception) {
            emptyArray()
        }
        for (sbn in active) {
            processNotification(sbn, allowQrPopup = false)
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        processNotification(sbn, allowQrPopup = true)
    }

    private fun processNotification(sbn: StatusBarNotification?, allowQrPopup: Boolean) {
        if (sbn == null || sbn.packageName == packageName || sbn.isOngoing) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val normalText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.joinToString(" ") { it.toString() }
            ?.trim()
            .orEmpty()

        // Ignores empty "" bigText so normalText is never skipped
        val primaryText = when {
            bigText.isNotBlank() -> bigText
            normalText.isNotBlank() -> normalText
            textLines.isNotBlank() -> textLines
            else -> ""
        }
        if (primaryText.isBlank()) return

        val sbnKey = "${sbn.packageName}|${sbn.id}|${sbn.postTime}|${primaryText.hashCode()}"
        if (!NotificationDebugLog.markSeenIfNew(applicationContext, sbnKey)) return

        if (TransactionParser.isBlindSamsungQr(sbn.packageName, primaryText)) {
            if (allowQrPopup) {
                NotificationDebugLog.add(applicationContext, sbn.packageName, title, primaryText, parsed = true)
                val now = System.currentTimeMillis()
                if (now - lastQrPromptAt > 10_000L) {
                    lastQrPromptAt = now
                    QrPromptHelper.showPrompt(applicationContext)
                }
            }
            return
        }

        val expense = TransactionParser.parse(sbn.packageName, title, primaryText, sbn.postTime)
            ?: if (normalText.isNotBlank() && normalText != primaryText) {
                TransactionParser.parse(sbn.packageName, title, normalText, sbn.postTime)
            } else null

        if (sbn.packageName in TransactionParser.allowedPackages) {
            NotificationDebugLog.add(applicationContext, sbn.packageName, title, primaryText, parsed = expense != null)
        }

        if (expense != null) {
            ExpenseDb(applicationContext).insertIfNotDuplicate(expense)
        }
    }
}
