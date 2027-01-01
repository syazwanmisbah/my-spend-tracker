package com.personal.spendtracker

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class AppNotificationType(val label: String, val filterLabel: String) {
    TRANSACTION("Transaction Detected", "Transactions"),
    BUDGET("Budget Alert", "Budgets"),
    BACKUP("Backup Reminder", "Backups"),
    SYSTEM("System", "System")
}

enum class NotificationFilterTab(val label: String) {
    ALL("All"),
    UNREAD("Unread"),
    TRANSACTION("Transactions"),
    BUDGET("Budgets"),
    BACKUP("Backups"),
    SYSTEM("System")
}

enum class NotificationTargetAction {
    OPEN_TRANSACTION,
    PICK_CARD,
    OPEN_BUDGETS,
    OPEN_BACKUP,
    OPEN_LISTENER
}

data class AppNotificationItem(
    val id: String,
    val dedupKey: String,
    val type: AppNotificationType,
    val title: String,
    val body: String,
    val timestamp: Long,
    val isRead: Boolean,
    val severity: Int = 0, // 0 = normal/info, 1 = warning, 2 = danger/critical
    val relatedExpenseId: Long = -1L,
    val relatedCategory: String = "",
    val targetAction: NotificationTargetAction = NotificationTargetAction.OPEN_LISTENER
)

/**
 * Thread-safe persistent Notification Centre manager backed by SharedPreferences.
 * Records background transaction detections & budget alerts and synthesizes live reminders.
 */
object AppNotificationCenter {
    private const val PREFS_NAME = "spend_notification_centre_prefs"
    private const val KEY_ITEMS_JSON = "items_json"
    private const val KEY_DISMISSED_KEYS = "dismissed_keys"
    private const val KEY_FIRST_INIT_AT = "first_init_at"
    private const val KEY_SEEDED_HISTORY = "seeded_history"

    private const val KEY_PREF_TX_ALERTS = "pref_tx_alerts"
    private const val KEY_PREF_BUDGET_ALERTS = "pref_budget_alerts"
    private const val KEY_PREF_BACKUP_ALERTS = "pref_backup_alerts"
    private const val KEY_PREF_SYSTEM_ALERTS = "pref_system_alerts"
    private const val KEY_PREF_BACKUP_DAYS = "pref_backup_reminder_days"

    private const val MAX_STORED_ITEMS = 120

    private val LOCK = Any()

    @Volatile
    private var initialized = false

    @Volatile
    private var firstInitAt: Long = 0L

    @Volatile
    private var cachedItems: List<AppNotificationItem> = emptyList()

    @Volatile
    private var dismissedKeys: MutableSet<String> = mutableSetOf()

    var transactionAlertsEnabled by mutableStateOf(true)
        private set
    var budgetAlertsEnabled by mutableStateOf(true)
        private set
    var backupRemindersEnabled by mutableStateOf(true)
        private set
    var systemAlertsEnabled by mutableStateOf(true)
        private set
    var backupReminderDays by mutableStateOf(7)
        private set

    var unreadCount by mutableStateOf(0)
        private set

    var revision by mutableStateOf(0L)
        private set

    fun init(context: Context) {
        if (initialized) return
        synchronized(LOCK) {
            if (initialized) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            val savedFirstInit = prefs.getLong(KEY_FIRST_INIT_AT, 0L)
            if (savedFirstInit <= 0L) {
                firstInitAt = now
                prefs.edit().putLong(KEY_FIRST_INIT_AT, now).apply()
            } else {
                firstInitAt = savedFirstInit
            }

            transactionAlertsEnabled = prefs.getBoolean(KEY_PREF_TX_ALERTS, true)
            budgetAlertsEnabled = prefs.getBoolean(KEY_PREF_BUDGET_ALERTS, true)
            backupRemindersEnabled = prefs.getBoolean(KEY_PREF_BACKUP_ALERTS, true)
            systemAlertsEnabled = prefs.getBoolean(KEY_PREF_SYSTEM_ALERTS, true)
            backupReminderDays = prefs.getInt(KEY_PREF_BACKUP_DAYS, 7).coerceIn(1, 90)

            val rawDismissed = prefs.getString(KEY_DISMISSED_KEYS, "") ?: ""
            dismissedKeys = rawDismissed
                .split("|||")
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .toMutableSet()

            val rawJson = prefs.getString(KEY_ITEMS_JSON, null)
            cachedItems = if (!rawJson.isNullOrBlank()) {
                runCatching { parseItemsJson(JSONArray(rawJson)) }.getOrDefault(emptyList())
            } else {
                emptyList()
            }

            initialized = true
        }
        publishState()
    }

    fun getItems(context: Context? = null): List<AppNotificationItem> {
        if (context != null && !initialized) init(context)
        return cachedItems
    }

    fun setPreference(
        context: Context,
        txAlerts: Boolean = transactionAlertsEnabled,
        budgetAlerts: Boolean = budgetAlertsEnabled,
        backupAlerts: Boolean = backupRemindersEnabled,
        systemAlerts: Boolean = systemAlertsEnabled,
        reminderDays: Int = backupReminderDays
    ) {
        init(context)
        val cleanDays = reminderDays.coerceIn(1, 90)
        synchronized(LOCK) {
            transactionAlertsEnabled = txAlerts
            budgetAlertsEnabled = budgetAlerts
            backupRemindersEnabled = backupAlerts
            systemAlertsEnabled = systemAlerts
            backupReminderDays = cleanDays

            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_PREF_TX_ALERTS, txAlerts)
                .putBoolean(KEY_PREF_BUDGET_ALERTS, budgetAlerts)
                .putBoolean(KEY_PREF_BACKUP_ALERTS, backupAlerts)
                .putBoolean(KEY_PREF_SYSTEM_ALERTS, systemAlerts)
                .putInt(KEY_PREF_BACKUP_DAYS, cleanDays)
                .apply()
        }
        publishState()
    }

    private fun isAutoDetectedRecord(expense: Expense): Boolean {
        if (expense.isIncome) return false
        val pkg = expense.pkg.trim()
        if (pkg.isBlank() || pkg == "manual_restored") return false
        if (pkg == "manual") {
            val isManualForm = expense.source.equals("Manual Entry", ignoreCase = true) ||
                expense.source.startsWith("Manual (", ignoreCase = true)
            return !isManualForm && expense.source.contains("QR", ignoreCase = true)
        }
        return true
    }

    /**
     * Called directly by ExpenseNotificationService and QrQuickReplyReceiver when a live payment is captured.
     */
    fun recordDetectedTransaction(context: Context, expense: Expense) {
        init(context)
        if (!transactionAlertsEnabled || expense.id <= 0L) return

        CardAccountsRegistry.init(context)
        val cards = CardAccountsRegistry.getCards(context)
        val needsCard = expense.needsCardSelection(cards)
        val methodLabel = if (needsCard) {
            "Card selection needed"
        } else {
            expense.resolvedTrackedAccount(cards) ?: expense.resolvedPaymentMethod()
        }
        val amtText = String.format(Locale.US, "RM %.2f", expense.amount)
        val dedupKey = "tx_detected_${expense.id}"

        val newItem = AppNotificationItem(
            id = "notif_${UUID.randomUUID().toString().replace("-", "").take(12)}",
            dedupKey = dedupKey,
            type = AppNotificationType.TRANSACTION,
            title = if (needsCard) {
                "Card Payment Detected • Pick Card"
            } else {
                "New Transaction Detected"
            },
            body = "$amtText at ${expense.merchant} • ${expense.category} ($methodLabel)",
            timestamp = expense.timestamp.takeIf { it > 0L } ?: System.currentTimeMillis(),
            isRead = false,
            severity = if (needsCard) 1 else 0,
            relatedExpenseId = expense.id,
            relatedCategory = expense.category,
            targetAction = if (needsCard) {
                NotificationTargetAction.PICK_CARD
            } else {
                NotificationTargetAction.OPEN_TRANSACTION
            }
        )

        var changed = false
        synchronized(LOCK) {
            if (dedupKey in dismissedKeys) return
            val existingIdx = cachedItems.indexOfFirst { it.dedupKey == dedupKey }
            val mutable = cachedItems.toMutableList()
            if (existingIdx >= 0) {
                val old = mutable[existingIdx]
                val updated = old.copy(
                    title = newItem.title,
                    body = newItem.body,
                    severity = newItem.severity,
                    relatedCategory = newItem.relatedCategory,
                    targetAction = newItem.targetAction
                )
                if (updated != old) {
                    mutable[existingIdx] = updated
                    persistItemsLocked(context, mutable)
                    changed = true
                }
            } else {
                mutable.add(0, newItem)
                persistItemsLocked(context, mutable)
                changed = true
            }
        }
        if (changed) publishState()
    }

    /**
     * Evaluates a category's monthly budget immediately after a background or quick-reply capture.
     */
    fun checkAndRecordBudgetAlert(context: Context, db: ExpenseDb, category: String) {
        init(context)
        if (!budgetAlertsEnabled || category.isBlank()) return

        val catItem = db.getCategories().firstOrNull { it.name.equals(category.trim(), ignoreCase = true) }
            ?: return
        if (catItem.budget <= 0.0) return

        val currentMonth = YearMonth.now()
        val zone = ZoneId.systemDefault()
        val start = currentMonth.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = currentMonth.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val cards = CardAccountsRegistry.getCards(context)

        val spent = db.getAll()
            .filter { exp ->
                exp.timestamp in start until end &&
                    exp.category.equals(catItem.name, ignoreCase = true) &&
                    exp.isSpendingRecord(cards)
            }
            .sumOf { it.amount }

        val catKey = catItem.name.lowercase(Locale.US)
        val key80 = "budget_80_${currentMonth}_$catKey"
        val key100 = "budget_100_${currentMonth}_$catKey"
        val ratio = spent / catItem.budget
        val now = System.currentTimeMillis()

        var changed = false
        synchronized(LOCK) {
            val mutable = cachedItems.toMutableList()
            if (spent > catItem.budget + 0.005) {
                // Remove 80% warning once 100% is exceeded
                if (mutable.removeAll { it.dedupKey == key80 }) changed = true
                if (key100 !in dismissedKeys) {
                    val over = spent - catItem.budget
                    val body = String.format(
                        Locale.US,
                        "Spent RM %.2f of RM %.2f limit for %s (over by RM %.2f).",
                        spent,
                        catItem.budget,
                        currentMonth,
                        over
                    )
                    changed = upsertLocked(
                        list = mutable,
                        dedupKey = key100,
                        type = AppNotificationType.BUDGET,
                        title = "${catItem.name} Budget Exceeded",
                        body = body,
                        timestamp = now,
                        severity = 2,
                        relatedCategory = catItem.name,
                        targetAction = NotificationTargetAction.OPEN_BUDGETS,
                        forceUnreadOnInsert = true
                    ) || changed
                }
            } else if (ratio >= 0.80) {
                if (mutable.removeAll { it.dedupKey == key100 }) changed = true
                if (key80 !in dismissedKeys) {
                    val pct = (ratio * 100.0).toInt()
                    val left = (catItem.budget - spent).coerceAtLeast(0.0)
                    val body = String.format(
                        Locale.US,
                        "Spent RM %.2f of RM %.2f monthly budget • RM %.2f remaining.",
                        spent,
                        catItem.budget,
                        left
                    )
                    changed = upsertLocked(
                        list = mutable,
                        dedupKey = key80,
                        type = AppNotificationType.BUDGET,
                        title = "${catItem.name} at $pct% of Budget",
                        body = body,
                        timestamp = now,
                        severity = 1,
                        relatedCategory = catItem.name,
                        targetAction = NotificationTargetAction.OPEN_BUDGETS,
                        forceUnreadOnInsert = true
                    ) || changed
                }
            }

            if (changed) {
                persistItemsLocked(context, mutable)
            }
        }
        if (changed) publishState()
    }

    /**
     * Synchronizes all live alerts (seeded history, budget thresholds, backup reminders & system health).
     */
    fun syncWithAppState(
        context: Context,
        allTransactions: List<Expense>,
        categories: List<CategoryItem>,
        creditCards: List<CreditCardAccount>,
        listenerOn: Boolean,
        notifPermOn: Boolean
    ) {
        init(context)
        BackupPreferences.init(context)

        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val currentMonth = YearMonth.now(zone)

        var changed = false
        synchronized(LOCK) {
            val mutable = cachedItems.toMutableList()
            val existingIds = allTransactions.map { it.id }.toHashSet()

            // 0. Prune transaction notifications pointing to deleted records
            if (mutable.removeAll { it.relatedExpenseId > 0L && it.relatedExpenseId !in existingIds }) {
                changed = true
            }

            // 1. Seed existing auto-detected transactions on first install as already read
            val alreadySeeded = prefs.getBoolean(KEY_SEEDED_HISTORY, false)
            if (!alreadySeeded) {
                val recentDetected = allTransactions
                    .filter { isAutoDetectedRecord(it) }
                    .take(10)
                    .reversed()
                for (tx in recentDetected) {
                    val key = "tx_detected_${tx.id}"
                    if (mutable.none { it.dedupKey == key } && key !in dismissedKeys) {
                        val needsCard = tx.needsCardSelection(creditCards)
                        val methodLabel = if (needsCard) {
                            "Card selection needed"
                        } else {
                            tx.resolvedTrackedAccount(creditCards) ?: tx.resolvedPaymentMethod()
                        }
                        mutable.add(
                            0,
                            AppNotificationItem(
                                id = "notif_${UUID.randomUUID().toString().replace("-", "").take(12)}",
                                dedupKey = key,
                                type = AppNotificationType.TRANSACTION,
                                title = if (needsCard) "Card Payment Detected • Pick Card" else "Transaction Detected",
                                body = String.format(
                                    Locale.US,
                                    "RM %.2f at %s • %s (%s)",
                                    tx.amount,
                                    tx.merchant,
                                    tx.category,
                                    methodLabel
                                ),
                                timestamp = tx.timestamp,
                                isRead = !needsCard,
                                severity = if (needsCard) 1 else 0,
                                relatedExpenseId = tx.id,
                                relatedCategory = tx.category,
                                targetAction = if (needsCard) {
                                    NotificationTargetAction.PICK_CARD
                                } else {
                                    NotificationTargetAction.OPEN_TRANSACTION
                                }
                            )
                        )
                        changed = true
                    }
                }
                prefs.edit().putBoolean(KEY_SEEDED_HISTORY, true).apply()
            } else if (transactionAlertsEnabled) {
                // Keep existing detected-transaction cards in sync if merchant/category/card was edited
                val txById = allTransactions.associateBy { it.id }
                for (idx in mutable.indices) {
                    val item = mutable[idx]
                    if (item.type == AppNotificationType.TRANSACTION && item.relatedExpenseId > 0L) {
                        val tx = txById[item.relatedExpenseId] ?: continue
                        val needsCard = tx.needsCardSelection(creditCards)
                        val methodLabel = if (needsCard) {
                            "Card selection needed"
                        } else {
                            tx.resolvedTrackedAccount(creditCards) ?: tx.resolvedPaymentMethod()
                        }
                        val updatedTitle = if (needsCard) {
                            "Card Payment Detected • Pick Card"
                        } else {
                            "New Transaction Detected"
                        }
                        val updatedBody = String.format(
                            Locale.US,
                            "RM %.2f at %s • %s (%s)",
                            tx.amount,
                            tx.merchant,
                            tx.category,
                            methodLabel
                        )
                        val updatedTarget = if (needsCard) {
                            NotificationTargetAction.PICK_CARD
                        } else {
                            NotificationTargetAction.OPEN_TRANSACTION
                        }
                        val updatedSeverity = if (needsCard) 1 else 0
                        if (item.title != updatedTitle ||
                            item.body != updatedBody ||
                            item.targetAction != updatedTarget ||
                            item.severity != updatedSeverity
                        ) {
                            mutable[idx] = item.copy(
                                title = updatedTitle,
                                body = updatedBody,
                                severity = updatedSeverity,
                                relatedCategory = tx.category,
                                targetAction = updatedTarget
                            )
                            changed = true
                        }
                    }
                }
            }

            // 2. Budget Threshold Alerts (80% approaching & 100% exceeded for current month)
            if (budgetAlertsEnabled) {
                val monthExpenses = allTransactions.filter {
                    monthOf(it.timestamp) == currentMonth && it.isSpendingRecord(creditCards)
                }
                val activeBudgetCategories = categories.filter { it.budget > 0.0 }
                val activeCatKeys = activeBudgetCategories.map { it.name.lowercase(Locale.US) }.toSet()

                // Clean up current-month alerts for categories whose budget was removed
                val monthPrefix80 = "budget_80_${currentMonth}_"
                val monthPrefix100 = "budget_100_${currentMonth}_"
                if (mutable.removeAll { item ->
                        (item.dedupKey.startsWith(monthPrefix80) && item.dedupKey.removePrefix(monthPrefix80) !in activeCatKeys) ||
                            (item.dedupKey.startsWith(monthPrefix100) && item.dedupKey.removePrefix(monthPrefix100) !in activeCatKeys)
                    }
                ) {
                    changed = true
                }

                for (cat in activeBudgetCategories) {
                    val catKey = cat.name.lowercase(Locale.US)
                    val key80 = "$monthPrefix80$catKey"
                    val key100 = "$monthPrefix100$catKey"
                    val spent = monthExpenses
                        .filter { it.category.equals(cat.name, ignoreCase = true) }
                        .sumOf { it.amount }
                    val ratio = spent / cat.budget

                    when {
                        spent > cat.budget + 0.005 -> {
                            if (mutable.removeAll { it.dedupKey == key80 }) changed = true
                            if (key100 !in dismissedKeys) {
                                val over = spent - cat.budget
                                val body = String.format(
                                    Locale.US,
                                    "Spent RM %.2f of RM %.2f monthly budget (over by RM %.2f).",
                                    spent,
                                    cat.budget,
                                    over
                                )
                                changed = upsertLocked(
                                    list = mutable,
                                    dedupKey = key100,
                                    type = AppNotificationType.BUDGET,
                                    title = "${cat.name} Budget Exceeded",
                                    body = body,
                                    timestamp = now,
                                    severity = 2,
                                    relatedCategory = cat.name,
                                    targetAction = NotificationTargetAction.OPEN_BUDGETS,
                                    forceUnreadOnInsert = true
                                ) || changed
                            }
                        }
                        ratio >= 0.80 -> {
                            if (mutable.removeAll { it.dedupKey == key100 }) changed = true
                            if (key80 !in dismissedKeys) {
                                val pct = (ratio * 100.0).toInt()
                                val left = (cat.budget - spent).coerceAtLeast(0.0)
                                val body = String.format(
                                    Locale.US,
                                    "Spent RM %.2f of RM %.2f monthly budget • RM %.2f remaining.",
                                    spent,
                                    cat.budget,
                                    left
                                )
                                changed = upsertLocked(
                                    list = mutable,
                                    dedupKey = key80,
                                    type = AppNotificationType.BUDGET,
                                    title = "${cat.name} at $pct% of Budget",
                                    body = body,
                                    timestamp = now,
                                    severity = 1,
                                    relatedCategory = cat.name,
                                    targetAction = NotificationTargetAction.OPEN_BUDGETS,
                                    forceUnreadOnInsert = true
                                ) || changed
                            }
                        }
                        else -> {
                            if (mutable.removeAll { it.dedupKey == key80 || it.dedupKey == key100 }) {
                                changed = true
                            }
                        }
                    }
                }
            }

            // 3. Backup Reminders
            val lastBackupAt = BackupPreferences.lastBackupAt
            if (!backupRemindersEnabled || allTransactions.isEmpty()) {
                if (mutable.removeAll { it.dedupKey.startsWith("backup_reminder_") }) {
                    changed = true
                }
            } else if (lastBackupAt <= 0L) {
                if (mutable.removeAll { it.dedupKey.startsWith("backup_reminder_due_") }) {
                    changed = true
                }
                val neverKey = "backup_reminder_never"
                if (neverKey !in dismissedKeys) {
                    val txCount = allTransactions.size
                    changed = upsertLocked(
                        list = mutable,
                        dedupKey = neverKey,
                        type = AppNotificationType.BACKUP,
                        title = "Backup Reminder • No Backup Saved Yet",
                        body = "You have $txCount recorded ${if (txCount == 1) "transaction" else "transactions"} on this phone. Export a JSON backup to protect your financial history.",
                        timestamp = now,
                        severity = 1,
                        targetAction = NotificationTargetAction.OPEN_BACKUP,
                        forceUnreadOnInsert = true
                    ) || changed
                }
            } else {
                if (mutable.removeAll { it.dedupKey == "backup_reminder_never" }) {
                    changed = true
                }
                val backupDate = Instant.ofEpochMilli(lastBackupAt).atZone(zone).toLocalDate()
                val daysSince = ChronoUnit.DAYS.between(backupDate, today).coerceAtLeast(0L)

                if (daysSince >= backupReminderDays.toLong()) {
                    val cycle = daysSince / backupReminderDays.toLong()
                    val dueKey = "backup_reminder_due_${lastBackupAt}_$cycle"
                    if (mutable.removeAll {
                            it.dedupKey.startsWith("backup_reminder_due_") && it.dedupKey != dueKey
                        }
                    ) {
                        changed = true
                    }
                    if (dueKey !in dismissedKeys) {
                        val dateText = SimpleDateFormat("dd MMM yyyy", Locale.US).format(Date(lastBackupAt))
                        val fileLabel = BackupPreferences.lastBackupFileName.ifBlank { "spend-backup.json" }
                        changed = upsertLocked(
                            list = mutable,
                            dedupKey = dueKey,
                            type = AppNotificationType.BACKUP,
                            title = "Backup Recommended ($daysSince days ago)",
                            body = "Last backup ($fileLabel) was saved on $dateText. Tap to export an updated snapshot.",
                            timestamp = now,
                            severity = 1,
                            targetAction = NotificationTargetAction.OPEN_BACKUP,
                            forceUnreadOnInsert = true
                        ) || changed
                    }
                } else {
                    if (mutable.removeAll { it.dedupKey.startsWith("backup_reminder_") }) {
                        changed = true
                    }
                }
            }

            // 4. System Notifications (Listener health, popup permission, unassigned cards)
            if (systemAlertsEnabled) {
                val listenerOffKey = "sys_listener_inactive"
                if (!listenerOn) {
                    if (listenerOffKey !in dismissedKeys) {
                        changed = upsertLocked(
                            list = mutable,
                            dedupKey = listenerOffKey,
                            type = AppNotificationType.SYSTEM,
                            title = "Auto-Listener Is Paused",
                            body = "Notification Access is disabled. Bank, e-wallet, and QR payments won't be captured automatically until enabled.",
                            timestamp = now,
                            severity = 2,
                            targetAction = NotificationTargetAction.OPEN_LISTENER,
                            forceUnreadOnInsert = true
                        ) || changed
                    }
                } else {
                    if (mutable.removeAll { it.dedupKey == listenerOffKey }) changed = true
                    dismissedKeys.remove(listenerOffKey)
                }

                val permBlockedKey = "sys_notif_perm_blocked"
                if (!notifPermOn) {
                    if (permBlockedKey !in dismissedKeys) {
                        changed = upsertLocked(
                            list = mutable,
                            dedupKey = permBlockedKey,
                            type = AppNotificationType.SYSTEM,
                            title = "Quick-Reply & Card Popups Disabled",
                            body = "Allow app notifications so blind Samsung Wallet QR prompts and card-selection alerts can appear.",
                            timestamp = now,
                            severity = 1,
                            targetAction = NotificationTargetAction.OPEN_LISTENER,
                            forceUnreadOnInsert = true
                        ) || changed
                    }
                } else {
                    if (mutable.removeAll { it.dedupKey == permBlockedKey }) changed = true
                    dismissedKeys.remove(permBlockedKey)
                }

                val unassigned = allTransactions.filter { it.needsCardSelection(creditCards) }
                if (unassigned.isNotEmpty()) {
                    val newest = unassigned.first()
                    val unassignedKey = "sys_unassigned_cards_${newest.id}_${unassigned.size}"
                    if (mutable.removeAll {
                            it.dedupKey.startsWith("sys_unassigned_cards_") && it.dedupKey != unassignedKey
                        }
                    ) {
                        changed = true
                    }
                    if (unassignedKey !in dismissedKeys) {
                        val amtStr = String.format(Locale.US, "RM %.2f", newest.amount)
                        val body = if (unassigned.size == 1) {
                            "${newest.merchant} ($amtStr) needs you to confirm which credit card was used."
                        } else {
                            "${unassigned.size} card transactions (latest: ${newest.merchant} • $amtStr) need card assignment."
                        }
                        changed = upsertLocked(
                            list = mutable,
                            dedupKey = unassignedKey,
                            type = AppNotificationType.SYSTEM,
                            title = "Credit Card Selection Needed",
                            body = body,
                            timestamp = newest.timestamp,
                            severity = 1,
                            relatedExpenseId = newest.id,
                            targetAction = NotificationTargetAction.PICK_CARD,
                            forceUnreadOnInsert = true
                        ) || changed
                    }
                } else {
                    if (mutable.removeAll { it.dedupKey.startsWith("sys_unassigned_cards_") }) {
                        changed = true
                    }
                }

                val readyKey = "sys_protection_ready"
                if (listenerOn && notifPermOn && readyKey !in dismissedKeys &&
                    mutable.none { it.type == AppNotificationType.SYSTEM }
                ) {
                    mutable.add(
                        AppNotificationItem(
                            id = "notif_${UUID.randomUUID().toString().replace("-", "").take(12)}",
                            dedupKey = readyKey,
                            type = AppNotificationType.SYSTEM,
                            title = "Auto-Listener Protection Active",
                            body = "Monitoring ${TransactionParser.allowedPackages.size} banking, wallet, toll & bill apps locally on your phone.",
                            timestamp = firstInitAt,
                            isRead = true,
                            severity = 0,
                            targetAction = NotificationTargetAction.OPEN_LISTENER
                        )
                    )
                    changed = true
                }
            }

            if (changed) {
                persistItemsLocked(context, mutable)
            }
        }

        if (changed) publishState()
    }

    fun markRead(context: Context, notificationId: String, read: Boolean = true) {
        init(context)
        var changed = false
        synchronized(LOCK) {
            val updated = cachedItems.map { item ->
                if (item.id == notificationId && item.isRead != read) {
                    changed = true
                    item.copy(isRead = read)
                } else {
                    item
                }
            }
            if (changed) persistItemsLocked(context, updated)
        }
        if (changed) publishState()
    }

    fun markAllRead(context: Context) {
        init(context)
        var changed = false
        synchronized(LOCK) {
            val updated = cachedItems.map { item ->
                if (!item.isRead) {
                    changed = true
                    item.copy(isRead = true)
                } else {
                    item
                }
            }
            if (changed) persistItemsLocked(context, updated)
        }
        if (changed) publishState()
    }

    fun dismissNotification(context: Context, notificationId: String) {
        init(context)
        var changed = false
        synchronized(LOCK) {
            val target = cachedItems.firstOrNull { it.id == notificationId } ?: return
            dismissedKeys.add(target.dedupKey)
            val updated = cachedItems.filterNot { it.id == notificationId }
            persistItemsLocked(context, updated, saveDismissed = true)
            changed = true
        }
        if (changed) publishState()
    }

    fun clearReadNotifications(context: Context): Int {
        init(context)
        var removed = 0
        synchronized(LOCK) {
            val readItems = cachedItems.filter { it.isRead }
            if (readItems.isEmpty()) return 0
            removed = readItems.size
            readItems.forEach { dismissedKeys.add(it.dedupKey) }
            val remaining = cachedItems.filterNot { it.isRead }
            persistItemsLocked(context, remaining, saveDismissed = true)
        }
        if (removed > 0) publishState()
        return removed
    }

    private fun upsertLocked(
        list: MutableList<AppNotificationItem>,
        dedupKey: String,
        type: AppNotificationType,
        title: String,
        body: String,
        timestamp: Long,
        severity: Int,
        relatedExpenseId: Long = -1L,
        relatedCategory: String = "",
        targetAction: NotificationTargetAction,
        forceUnreadOnInsert: Boolean
    ): Boolean {
        val existingIdx = list.indexOfFirst { it.dedupKey == dedupKey }
        return if (existingIdx >= 0) {
            val old = list[existingIdx]
            val updated = old.copy(
                title = title,
                body = body,
                severity = severity,
                relatedExpenseId = relatedExpenseId,
                relatedCategory = relatedCategory,
                targetAction = targetAction
            )
            if (updated != old) {
                list[existingIdx] = updated
                true
            } else {
                false
            }
        } else {
            list.add(
                0,
                AppNotificationItem(
                    id = "notif_${UUID.randomUUID().toString().replace("-", "").take(12)}",
                    dedupKey = dedupKey,
                    type = type,
                    title = title,
                    body = body,
                    timestamp = timestamp,
                    isRead = !forceUnreadOnInsert,
                    severity = severity,
                    relatedExpenseId = relatedExpenseId,
                    relatedCategory = relatedCategory,
                    targetAction = targetAction
                )
            )
            true
        }
    }

    private fun persistItemsLocked(
        context: Context,
        items: List<AppNotificationItem>,
        saveDismissed: Boolean = false
    ) {
        val sortedTrimmed = items
            .sortedByDescending { it.timestamp }
            .take(MAX_STORED_ITEMS)
        cachedItems = sortedTrimmed

        val arr = JSONArray()
        for (item in sortedTrimmed) {
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("dedupKey", item.dedupKey)
                    .put("type", item.type.name)
                    .put("title", item.title)
                    .put("body", item.body)
                    .put("timestamp", item.timestamp)
                    .put("isRead", item.isRead)
                    .put("severity", item.severity)
                    .put("relatedExpenseId", item.relatedExpenseId)
                    .put("relatedCategory", item.relatedCategory)
                    .put("targetAction", item.targetAction.name)
            )
        }

        val editor = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ITEMS_JSON, arr.toString())

        if (saveDismissed) {
            val cappedDismissed = dismissedKeys.toList().takeLast(300)
            dismissedKeys = cappedDismissed.toMutableSet()
            editor.putString(KEY_DISMISSED_KEYS, cappedDismissed.joinToString("|||"))
        }

        editor.apply()
    }

    private fun parseItemsJson(arr: JSONArray): List<AppNotificationItem> {
        val result = mutableListOf<AppNotificationItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val type = runCatching {
                AppNotificationType.valueOf(o.optString("type", AppNotificationType.SYSTEM.name))
            }.getOrDefault(AppNotificationType.SYSTEM)
            val action = runCatching {
                NotificationTargetAction.valueOf(
                    o.optString("targetAction", NotificationTargetAction.OPEN_LISTENER.name)
                )
            }.getOrDefault(NotificationTargetAction.OPEN_LISTENER)

            result.add(
                AppNotificationItem(
                    id = o.optString("id", "notif_$i"),
                    dedupKey = o.optString("dedupKey", "key_$i"),
                    type = type,
                    title = o.optString("title", "Notification"),
                    body = o.optString("body", ""),
                    timestamp = o.optLong("timestamp", 0L),
                    isRead = o.optBoolean("isRead", false),
                    severity = o.optInt("severity", 0),
                    relatedExpenseId = o.optLong("relatedExpenseId", -1L),
                    relatedCategory = o.optString("relatedCategory", ""),
                    targetAction = action
                )
            )
        }
        return result.sortedByDescending { it.timestamp }
    }

    private fun publishState() {
        val unread = cachedItems.count { !it.isRead }
        val nextRev = System.currentTimeMillis()
        if (Looper.myLooper() == Looper.getMainLooper()) {
            unreadCount = unread
            revision = nextRev
        } else {
            Handler(Looper.getMainLooper()).post {
                unreadCount = unread
                revision = nextRev
            }
        }
    }
}

private val MoneyMaskRegex = Regex(
    """\b(?:RM|MYR)\s*[\d,]+(?:\.\d{1,2})?""",
    RegexOption.IGNORE_CASE
)

private fun maskAmountsInNotification(text: String, masked: Boolean): String {
    if (!masked) return text
    return MoneyMaskRegex.replace(text, "${ThemePreferences.currencySymbol} ••••")
}

private fun formatNotificationTime(timestamp: Long): String {
    if (timestamp <= 0L) return ""
    val now = System.currentTimeMillis()
    val diffMs = (now - timestamp).coerceAtLeast(0L)
    val diffMins = diffMs / 60_000L
    if (diffMins < 1L) return "Just now"
    if (diffMins < 60L) return "${diffMins}m ago"

    val zone = ZoneId.systemDefault()
    val itemDate = Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    val timePart = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))

    return when {
        itemDate == today -> "Today, $timePart"
        itemDate == today.minusDays(1) -> "Yesterday, $timePart"
        itemDate.year == today.year ->
            SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(timestamp))
        else ->
            SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(timestamp))
    }
}

/**
 * Full-screen dialog wrapper for the Notification Centre (also reusable directly as a bottom-nav tab).
 */
@Composable
fun NotificationCentreDialog(
    onOpenTransaction: (Long) -> Unit,
    onPickCardForTransaction: (Long) -> Unit,
    onOpenBudgets: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenListener: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = true
        )
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = SpendTheme.colors.background
        ) {
            NotificationCentreScreen(
                onOpenTransaction = { id ->
                    onDismiss()
                    onOpenTransaction(id)
                },
                onPickCardForTransaction = { id ->
                    onDismiss()
                    onPickCardForTransaction(id)
                },
                onOpenBudgets = {
                    onDismiss()
                    onOpenBudgets()
                },
                onOpenBackup = {
                    onDismiss()
                    onOpenBackup()
                },
                onOpenListener = {
                    onDismiss()
                    onOpenListener()
                },
                onClose = onDismiss
            )
        }
    }
}

/**
 * Modern Fintech Notification Centre Screen.
 */
@Composable
fun NotificationCentreScreen(
    onOpenTransaction: (Long) -> Unit = {},
    onPickCardForTransaction: (Long) -> Unit = {},
    onOpenBudgets: () -> Unit = {},
    onOpenBackup: () -> Unit = {},
    onOpenListener: () -> Unit = {},
    onClose: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val colors = SpendTheme.colors
    val spacing = SpendTheme.spacing
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val amountsHidden = ThemePreferences.hideAmounts

    LaunchedEffect(context) {
        AppNotificationCenter.init(context)
    }

    val items = remember(AppNotificationCenter.revision) {
        AppNotificationCenter.getItems(context)
    }
    val unreadTotal = AppNotificationCenter.unreadCount

    var selectedTab by remember { mutableStateOf(NotificationFilterTab.ALL) }
    var headerMenuExpanded by remember { mutableStateOf(false) }

    fun showToast(msg: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    val filteredItems = remember(items, selectedTab) {
        when (selectedTab) {
            NotificationFilterTab.ALL -> items
            NotificationFilterTab.UNREAD -> items.filter { !it.isRead }
            NotificationFilterTab.TRANSACTION -> items.filter { it.type == AppNotificationType.TRANSACTION }
            NotificationFilterTab.BUDGET -> items.filter { it.type == AppNotificationType.BUDGET }
            NotificationFilterTab.BACKUP -> items.filter { it.type == AppNotificationType.BACKUP }
            NotificationFilterTab.SYSTEM -> items.filter { it.type == AppNotificationType.SYSTEM }
        }
    }

    val txCount = remember(items) { items.count { it.type == AppNotificationType.TRANSACTION } }
    val budgetCount = remember(items) { items.count { it.type == AppNotificationType.BUDGET } }
    val backupCount = remember(items) { items.count { it.type == AppNotificationType.BACKUP } }
    val systemCount = remember(items) { items.count { it.type == AppNotificationType.SYSTEM } }
    val hasReadItems = remember(items) { items.any { it.isRead } }

    Scaffold(
        containerColor = colors.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .statusBarsPadding()
        ) {
            // Top App Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.screenHorizontal, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (onClose != null) {
                        Surface(
                            shape = CircleShape,
                            color = colors.surfaceCard,
                            border = BorderStroke(1.dp, colors.cardBorder),
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable { onClose() }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = SpendIcons.ChevronLeft,
                                    contentDescription = "Back",
                                    tint = colors.textPrimary,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }

                    Column {
                        Text(
                            text = "Notifications",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "Detected spend, budget alerts & reminders",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = colors.surfaceCard,
                        border = BorderStroke(1.dp, colors.cardBorder),
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable { ThemePreferences.toggleHideAmounts(context) }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (amountsHidden) SpendIcons.EyeOff else SpendIcons.Eye,
                                contentDescription = if (amountsHidden) "Show amounts" else "Hide amounts",
                                tint = colors.brandPrimary,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }

                    Box {
                        Surface(
                            shape = CircleShape,
                            color = colors.surfaceCard,
                            border = BorderStroke(1.dp, colors.cardBorder),
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable { headerMenuExpanded = true }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = SpendIcons.MoreVert,
                                    contentDescription = "Notification actions",
                                    tint = colors.textPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = headerMenuExpanded,
                            onDismissRequest = { headerMenuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Mark all as read") },
                                enabled = unreadTotal > 0,
                                leadingIcon = {
                                    Icon(
                                        imageVector = SpendIcons.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(17.dp)
                                    )
                                },
                                onClick = {
                                    headerMenuExpanded = false
                                    AppNotificationCenter.markAllRead(context)
                                    showToast("All notifications marked as read")
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Clear read notifications") },
                                enabled = hasReadItems,
                                leadingIcon = {
                                    Icon(
                                        imageVector = SpendIcons.Trash,
                                        contentDescription = null,
                                        modifier = Modifier.size(17.dp)
                                    )
                                },
                                onClick = {
                                    headerMenuExpanded = false
                                    val cleared = AppNotificationCenter.clearReadNotifications(context)
                                    showToast("Cleared $cleared read ${if (cleared == 1) "notification" else "notifications"}")
                                }
                            )
                        }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = spacing.screenHorizontal,
                    end = spacing.screenHorizontal,
                    top = 4.dp,
                    bottom = 36.dp
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. Purple Summary Hero Card
                item(key = "notifications_hero") {
                    NotificationSummaryHeroCard(
                        unreadCount = unreadTotal,
                        totalCount = items.size,
                        txCount = txCount,
                        budgetCount = budgetCount,
                        backupCount = backupCount,
                        systemCount = systemCount,
                        onMarkAllRead = {
                            AppNotificationCenter.markAllRead(context)
                            showToast("All notifications marked as read")
                        }
                    )
                }

                // 2. Filter Chips Bar
                item(key = "notifications_filter_chips") {
                    val tabCounts = remember(items, unreadTotal, txCount, budgetCount, backupCount, systemCount) {
                        listOf(
                            NotificationFilterTab.ALL to items.size,
                            NotificationFilterTab.UNREAD to unreadTotal,
                            NotificationFilterTab.TRANSACTION to txCount,
                            NotificationFilterTab.BUDGET to budgetCount,
                            NotificationFilterTab.BACKUP to backupCount,
                            NotificationFilterTab.SYSTEM to systemCount
                        )
                    }

                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(tabCounts, key = { it.first.name }) { (tab, count) ->
                            val selected = selectedTab == tab
                            Surface(
                                shape = RoundedCornerShape(SpendRadius.pill),
                                color = if (selected) colors.brandPrimary else colors.surfaceCard,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) colors.brandPrimary else colors.cardBorder
                                ),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(SpendRadius.pill))
                                    .clickable { selectedTab = tab }
                            ) {
                                Text(
                                    text = "${tab.label} ($count)",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) {
                                        if (colors.isDark) Color(0xFF1A0942) else Color.White
                                    } else {
                                        colors.textPrimary
                                    },
                                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }

                // 3. Notification Feed or Clean Empty State
                if (filteredItems.isEmpty()) {
                    item(key = "empty_notifications") {
                        EmptyNotificationsCard(
                            selectedTab = selectedTab,
                            onShowAll = { selectedTab = NotificationFilterTab.ALL }
                        )
                    }
                } else {
                    items(filteredItems, key = { it.id }) { item ->
                        NotificationItemCard(
                            item = item,
                            amountsHidden = amountsHidden,
                            onOpen = {
                                AppNotificationCenter.markRead(context, item.id, read = true)
                                when (item.targetAction) {
                                    NotificationTargetAction.OPEN_TRANSACTION -> {
                                        if (item.relatedExpenseId > 0L) {
                                            onOpenTransaction(item.relatedExpenseId)
                                        }
                                    }
                                    NotificationTargetAction.PICK_CARD -> {
                                        if (item.relatedExpenseId > 0L) {
                                            onPickCardForTransaction(item.relatedExpenseId)
                                        }
                                    }
                                    NotificationTargetAction.OPEN_BUDGETS -> onOpenBudgets()
                                    NotificationTargetAction.OPEN_BACKUP -> onOpenBackup()
                                    NotificationTargetAction.OPEN_LISTENER -> onOpenListener()
                                }
                            },
                            onToggleRead = {
                                val nextRead = !item.isRead
                                AppNotificationCenter.markRead(context, item.id, read = nextRead)
                            },
                            onDismiss = {
                                AppNotificationCenter.dismissNotification(context, item.id)
                                showToast("Notification dismissed")
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationSummaryHeroCard(
    unreadCount: Int,
    totalCount: Int,
    txCount: Int,
    budgetCount: Int,
    backupCount: Int,
    systemCount: Int,
    onMarkAllRead: () -> Unit
) {
    val colors = SpendTheme.colors

    FintechHeroCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(SpendRadius.pill),
                color = Color.White.copy(alpha = 0.16f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(
                                if (unreadCount > 0) Color(0xFFFBBF24) else Color(0xFF22B573)
                            )
                    )
                    Text(
                        text = if (unreadCount > 0) "$unreadCount UNREAD" else "ALL CAUGHT UP",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.onHeroPrimary
                    )
                }
            }

            if (unreadCount > 0) {
                Surface(
                    shape = RoundedCornerShape(SpendRadius.pill),
                    color = Color.White,
                    modifier = Modifier
                        .clip(RoundedCornerShape(SpendRadius.pill))
                        .clickable { onMarkAllRead() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = SpendIcons.Check,
                            contentDescription = null,
                            tint = BrandPalette.DeepPurple,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = "Mark all read",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = BrandPalette.DeepPurple
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = if (unreadCount > 0) {
                "$unreadCount New ${if (unreadCount == 1) "Alert" else "Alerts"}"
            } else {
                "Inbox Up to Date"
            },
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = colors.onHeroPrimary
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = "$totalCount recent ${if (totalCount == 1) "notification" else "notifications"} across your activity",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onHeroSecondary
        )

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            HeroCounterChip(modifier = Modifier.weight(1f), label = "Detected", count = txCount)
            HeroCounterChip(modifier = Modifier.weight(1f), label = "Budgets", count = budgetCount)
            HeroCounterChip(modifier = Modifier.weight(1f), label = "Backups", count = backupCount)
            HeroCounterChip(modifier = Modifier.weight(1f), label = "System", count = systemCount)
        }
    }
}

@Composable
private fun HeroCounterChip(
    modifier: Modifier = Modifier,
    label: String,
    count: Int
) {
    val colors = SpendTheme.colors
    Surface(
        shape = RoundedCornerShape(SpendRadius.md),
        color = Color.White.copy(alpha = 0.13f),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = colors.onHeroPrimary
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onHeroSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotificationItemCard(
    item: AppNotificationItem,
    amountsHidden: Boolean,
    onOpen: () -> Unit,
    onToggleRead: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = SpendTheme.colors
    var menuExpanded by remember { mutableStateOf(false) }

    val (icon, tint, container) = resolveNotificationVisual(item, colors)
    val actionHint = when (item.targetAction) {
        NotificationTargetAction.OPEN_TRANSACTION -> "View transaction"
        NotificationTargetAction.PICK_CARD -> "Pick credit card"
        NotificationTargetAction.OPEN_BUDGETS -> "View budgets"
        NotificationTargetAction.OPEN_BACKUP -> "Open backup vault"
        NotificationTargetAction.OPEN_LISTENER -> "Open Auto-Listener"
    }

    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) {
                onDismiss()
                true
            } else {
                false
            }
        }
    )

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = true,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 4.dp, vertical = 2.dp)
                    .clip(RoundedCornerShape(SpendRadius.card))
                    .background(colors.danger)
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterEnd
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = SpendIcons.Trash,
                        contentDescription = "Dismiss",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Dismiss",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White
                    )
                }
            }
        }
    ) {
        Surface(
            shape = RoundedCornerShape(SpendRadius.card),
            color = colors.surfaceCard,
            border = BorderStroke(
                width = if (!item.isRead) 1.4.dp else 1.dp,
                color = if (!item.isRead) {
                    colors.brandSecondary.copy(alpha = 0.55f)
                } else {
                    colors.cardBorder
                }
            ),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(SpendRadius.card))
                .clickable { onOpen() }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Type / Category Squircle Badge
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (item.isRead) container.copy(alpha = 0.72f) else container
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = item.type.label,
                        tint = tint,
                        modifier = Modifier.size(21.dp)
                    )
                }

                // Title, Unread Dot, Body & Metadata Footer
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        if (!item.isRead) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(colors.brandSecondary)
                            )
                        }

                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = if (!item.isRead) FontWeight.Bold else FontWeight.SemiBold,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Text(
                        text = maskAmountsInNotification(item.body, amountsHidden),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (!item.isRead) colors.textPrimary.copy(alpha = 0.88f) else colors.textSecondary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(SpendRadius.xs),
                                color = colors.surfaceSubtle
                            ) {
                                Text(
                                    text = item.type.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tint,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }

                            Text(
                                text = formatNotificationTime(item.timestamp),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary
                            )
                        }

                        Text(
                            text = actionHint,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.brandPrimary
                        )
                    }
                }

                // Read/Unread & Dismiss Menu
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = SpendIcons.MoreVert,
                            contentDescription = "Notification options",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(if (item.isRead) "Mark as unread" else "Mark as read") },
                            leadingIcon = {
                                Icon(
                                    imageVector = SpendIcons.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onToggleRead()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(actionHint) },
                            leadingIcon = {
                                Icon(
                                    imageVector = SpendIcons.ChevronRight,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onOpen()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Dismiss", color = colors.danger) },
                            leadingIcon = {
                                Icon(
                                    imageVector = SpendIcons.Trash,
                                    contentDescription = null,
                                    tint = colors.danger,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onDismiss()
                            }
                        )
                    }
                }
            }
        }
    }
}

private fun resolveNotificationVisual(
    item: AppNotificationItem,
    colors: SpendExtendedColors
): Triple<ImageVector, Color, Color> {
    return when (item.type) {
        AppNotificationType.TRANSACTION -> {
            if (item.targetAction == NotificationTargetAction.PICK_CARD) {
                Triple(SpendIcons.CreditCard, colors.warning, colors.warningContainer)
            } else if (item.relatedCategory.isNotBlank()) {
                val catVis = CategoryPalette.resolve(item.relatedCategory, colors.isDark)
                val catIcon = SpendIcons.forCategory(item.relatedCategory)
                Triple(catIcon, catVis.tint, catVis.container)
            } else {
                Triple(SpendIcons.Radar, colors.brandPrimary, colors.accentLavender)
            }
        }
        AppNotificationType.BUDGET -> {
            if (item.severity >= 2) {
                Triple(SpendIcons.PieChart, colors.danger, colors.dangerContainer)
            } else {
                Triple(SpendIcons.PieChart, colors.warning, colors.warningContainer)
            }
        }
        AppNotificationType.BACKUP -> {
            Triple(SpendIcons.CloudUpload, colors.brandSecondary, colors.accentLavender)
        }
        AppNotificationType.SYSTEM -> {
            when {
                item.severity >= 2 -> Triple(SpendIcons.Radar, colors.danger, colors.dangerContainer)
                item.severity == 1 -> Triple(SpendIcons.Bell, colors.warning, colors.warningContainer)
                else -> Triple(SpendIcons.Shield, colors.success, colors.successContainer)
            }
        }
    }
}

@Composable
private fun EmptyNotificationsCard(
    selectedTab: NotificationFilterTab,
    onShowAll: () -> Unit
) {
    val colors = SpendTheme.colors

    FintechSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(vertical = 32.dp, horizontal = 20.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceSubtle),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = SpendIcons.Bell,
                    contentDescription = null,
                    tint = colors.brandPrimary,
                    modifier = Modifier.size(24.dp)
                )
            }

            Text(
                text = when (selectedTab) {
                    NotificationFilterTab.UNREAD -> "No unread notifications"
                    NotificationFilterTab.ALL -> "Your notification centre is clear"
                    else -> "No ${selectedTab.label.lowercase(Locale.US)} alerts"
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary
            )

            Text(
                text = when (selectedTab) {
                    NotificationFilterTab.UNREAD ->
                        "You're all caught up on recent payment detections, budgets, and backup reminders."
                    NotificationFilterTab.BUDGET ->
                        "Alerts appear here automatically when monthly category spending reaches 80% or 100%."
                    NotificationFilterTab.BACKUP ->
                        "Your backup status looks healthy. Periodic backup reminders appear here when due."
                    else ->
                        "New payment detections, budget alerts, and system updates will appear here automatically."
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                textAlign = TextAlign.Center
            )

            if (selectedTab != NotificationFilterTab.ALL) {
                Spacer(modifier = Modifier.height(4.dp))
                FilledTonalButton(onClick = onShowAll) {
                    Text("View All Notifications")
                }
            }
        }
    }
}
