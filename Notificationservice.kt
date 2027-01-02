package com.personal.spendtracker

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object NotificationDebugLog {
    private const val PREFS = "spend_debug_prefs"
    private const val KEY_LOGS = "recent_logs"
    private const val KEY_SEEN = "seen_sbn_keys"
    private const val KEY_LOG_ALL = "log_all_apps"
    private const val SEP = "|||ENTRY|||"

    val smsPackages = setOf(
        "com.google.android.apps.messaging",
        "com.samsung.android.messaging"
    )

    fun isLogAllEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_LOG_ALL, false)
    }

    fun setLogAllEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_LOG_ALL, enabled).apply()
    }

    @Synchronized
    fun markSeenIfNew(context: Context, key: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_SEEN, "")?.split(SEP)?.filter { it.isNotBlank() } ?: emptyList()
        if (key in existing) return false
        val updated = (listOf(key) + existing).take(100).joinToString(SEP)
        prefs.edit().putString(KEY_SEEN, updated).apply()
        return true
    }

    @Synchronized
    fun add(context: Context, pkg: String, title: String, text: String, status: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val safeTitle = title.replace(SEP, " ")
        val safeText = text.replace(SEP, " ")
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val entry = "[$time][$status] $pkg\nTitle: $safeTitle\nText: $safeText"
        val existing = prefs.getString(KEY_LOGS, "")?.split(SEP)?.filter { it.isNotBlank() } ?: emptyList()
        val updated = (listOf(entry) + existing).take(20).joinToString(SEP)
        prefs.edit().putString(KEY_LOGS, updated).apply()
    }

    fun getAll(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getString(KEY_LOGS, "")
            ?.split(SEP)
            ?.filter { entry ->
                entry.isNotBlank() &&
                    !(smsPackages.any { entry.contains(it) } && entry.contains("[SKIP]"))
            }
            ?: emptyList()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_LOGS).apply()
    }
}

class ExpenseNotificationService : NotificationListenerService() {
    private var lastQrPromptAt = 0L
    private var lastAutoExpenseAt = 0L

    override fun onListenerConnected() {
        super.onListenerConnected()
        CardAccountsRegistry.init(applicationContext)
        AppNotificationCenter.init(applicationContext)
        val active = try {
            activeNotifications ?: emptyArray()
        } catch (_: Exception) {
            emptyArray()
        }
        val now = System.currentTimeMillis()
        for (sbn in active) {
            val isRecent = (now - sbn.postTime) in 0..900_000L
            processNotification(
                sbn = sbn,
                allowLoggedPopup = false,
                allowInteractivePrompt = isRecent
            )
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        processNotification(
            sbn = sbn,
            allowLoggedPopup = true,
            allowInteractivePrompt = true
        )
    }

    private fun processNotification(
        sbn: StatusBarNotification?,
        allowLoggedPopup: Boolean,
        allowInteractivePrompt: Boolean
    ) {
        if (sbn == null || sbn.packageName == packageName || sbn.isOngoing) return
        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        CardAccountsRegistry.init(applicationContext)

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val normalText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()
        val tickerText = notification.tickerText?.toString()?.trim().orEmpty()
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.joinToString(" ") { it.toString() }
            ?.trim()
            .orEmpty()

        val primaryText = when {
            bigText.isNotBlank() -> bigText
            normalText.isNotBlank() -> normalText
            textLines.isNotBlank() -> textLines
            subText.isNotBlank() -> subText
            tickerText.isNotBlank() -> tickerText
            else -> ""
        }
        if (primaryText.isBlank() && title.isBlank()) return

        val isSmsApp = sbn.packageName in NotificationDebugLog.smsPackages
        val isMonitoredOrLogAll = !isSmsApp && (
            sbn.packageName in TransactionParser.allowedPackages ||
                NotificationDebugLog.isLogAllEnabled(applicationContext)
            )

        // 0. Foreign-currency guard: never save as RM and never trigger a hidden-amount QR prompt.
        // Record in Debug Log only (SMS apps stay excluded to preserve SMS privacy).
        val foreignCcy = if (!isSmsApp) {
            TransactionParser.detectForeignCurrency(sbn.packageName, title, primaryText)
                ?: if (normalText.isNotBlank() && normalText != primaryText) {
                    TransactionParser.detectForeignCurrency(sbn.packageName, title, normalText)
                } else null
        } else null

        if (foreignCcy != null) {
            if (isMonitoredOrLogAll) {
                val sbnKey = "${sbn.packageName}|${sbn.id}|${sbn.postTime}|${title.hashCode()}|${primaryText.hashCode()}"
                if (NotificationDebugLog.markSeenIfNew(applicationContext, sbnKey)) {
                    NotificationDebugLog.add(
                        applicationContext,
                        sbn.packageName,
                        title,
                        primaryText,
                        "FOREIGN-CCY:$foreignCcy"
                    )
                }
            }
            return
        }

        // 1. Blind QR payment prompt (MAE or ShopeePay via Samsung Wallet)
        val blindProvider = TransactionParser.detectBlindQrProvider(sbn.packageName, title, primaryText)
        if (blindProvider != null) {
            if (!allowInteractivePrompt) return
            val sbnKey = "${sbn.packageName}|${sbn.id}|${sbn.postTime}|${title.hashCode()}|${primaryText.hashCode()}"
            if (!NotificationDebugLog.markSeenIfNew(applicationContext, sbnKey)) return

            NotificationDebugLog.add(applicationContext, sbn.packageName, title, primaryText, "QR-PROMPT:$blindProvider")
            val now = System.currentTimeMillis()
            val recentlyAutoLogged = (now - lastAutoExpenseAt) <= 15_000L
            if (!recentlyAutoLogged && (now - lastQrPromptAt) > 8_000L) {
                lastQrPromptAt = now
                QrPromptHelper.showPrompt(applicationContext, provider = blindProvider)
            }
            return
        }

        val sbnKey = "${sbn.packageName}|${sbn.id}|${sbn.postTime}|${title.hashCode()}|${primaryText.hashCode()}"
        if (!NotificationDebugLog.markSeenIfNew(applicationContext, sbnKey)) return

        // 2. Parse RM bank, wallet, or bill-payment notifications
        val parsedExpense = TransactionParser.parse(sbn.packageName, title, primaryText, sbn.postTime)
            ?: if (normalText.isNotBlank() && normalText != primaryText) {
                TransactionParser.parse(sbn.packageName, title, normalText, sbn.postTime)
            } else null

        // Only log SMS notifications if they matched an actual RM0 bill payment
        val shouldLogDebug = if (isSmsApp) {
            parsedExpense != null
        } else {
            isMonitoredOrLogAll
        }

        if (parsedExpense != null) {
            val db = ExpenseDb.getInstance(applicationContext)
            val saved = db.insertIfNotDuplicate(parsedExpense)
            if (shouldLogDebug) {
                NotificationDebugLog.add(
                    applicationContext,
                    sbn.packageName,
                    title,
                    primaryText,
                    if (saved != null) "SAVED" else "DEDUP-SKIP"
                )
            }
            if (saved != null) {
                lastAutoExpenseAt = System.currentTimeMillis()
                AppNotificationCenter.recordDetectedTransaction(applicationContext, saved)
                if (!saved.isTripRecord) {
                    AppNotificationCenter.checkAndRecordBudgetAlert(applicationContext, db, saved.category)
                }
                QrPromptHelper.cancelActivePrompt(applicationContext)
                if (allowLoggedPopup || (allowInteractivePrompt && saved.needsCardSelection())) {
                    QrPromptHelper.showExpenseLoggedNotification(applicationContext, saved)
                }
            }
        } else if (shouldLogDebug) {
            NotificationDebugLog.add(applicationContext, sbn.packageName, title, primaryText, "SKIP")
        }
    }
}
