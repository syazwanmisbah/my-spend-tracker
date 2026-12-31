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
import java.util.Locale

object QrPromptHelper {
    const val QR_CHANNEL_ID = "blind_qr_prompt"
    const val LOGGED_CHANNEL_ID = "expense_logged_alerts"
    const val KEY_REPLY = "key_qr_reply"
    const val KEY_CATEGORY_REPLY = "key_category_reply"

    private var activeQrNotifId: Int = -1

    private fun canPostNotifications(context: Context): Boolean {
        return Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    fun cancelActivePrompt(context: Context) {
        if (activeQrNotifId > 0) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(activeQrNotifId)
            activeQrNotifId = -1
        }
    }

    fun showPrompt(
        context: Context,
        provider: String = "Samsung Wallet QR",
        existingId: Int? = null,
        retryHint: Boolean = false
    ) {
        if (!canPostNotifications(context)) return

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(QR_CHANNEL_ID, "Samsung Wallet QR Prompt", NotificationManager.IMPORTANCE_HIGH)
        )

        val notifId = existingId ?: ((System.currentTimeMillis() % 70000).toInt() + 5000)
        activeQrNotifId = notifId

        val intent = Intent(context, QrQuickReplyReceiver::class.java).apply {
            action = "com.personal.spendtracker.QR_AMOUNT_$notifId"
            putExtra("action_mode", "qr_amount")
            putExtra("notif_id", notifId)
            putExtra("provider", provider)
        }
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
            "Amount hidden by wallet. Enter RM below, then pick a category."
        }

        val notification = NotificationCompat.Builder(context, QR_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_input_add)
            .setContentTitle("$provider Paid via Samsung Wallet")
            .setContentText(bodyText)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .addAction(action)
            .build()

        nm.notify(notifId, notification)
    }

    fun showExpenseLoggedNotification(context: Context, expense: Expense) {
        if (!canPostNotifications(context) || expense.id <= 0L) return

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                LOGGED_CHANNEL_ID,
                "Logged Transactions & Categorisation",
                NotificationManager.IMPORTANCE_HIGH
            )
        )

        val notifId = 20000 + (expense.id % 50000).toInt()
        val db = ExpenseDb.getInstance(context)
        val allCats = db.getCategories()

        val candidates = allCats.filter { !it.name.equals(expense.category, ignoreCase = true) }
        val quickTwo = candidates.take(2)
        val quickNames = quickTwo.map { it.name.lowercase(Locale.US) }.toSet()
        val remainingChoices = candidates
            .filter { it.name.lowercase(Locale.US) !in quickNames }
            .map { it.name as CharSequence }
            .take(5)
            .toTypedArray()

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            putExtra("pick_category_expense_id", expense.id)
        }
        val immutableFlag = if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
        val contentPending = PendingIntent.getActivity(
            context,
            notifId * 10,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or immutableFlag
        )

        val amtFormatted = String.format(Locale.US, "RM %.2f", expense.amount)
        val builder = NotificationCompat.Builder(context, LOGGED_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_save)
            .setContentTitle("Logged $amtFormatted • ${expense.merchant}")
            .setContentText(
                db.budgetWarning(expense.category)
                    ?: "Category: ${expense.category} (${expense.source}) • Tap to change"
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(contentPending)
            .setAutoCancel(true)

        quickTwo.forEachIndexed { index, catItem ->
            val directIntent = Intent(context, QrQuickReplyReceiver::class.java).apply {
                action = "com.personal.spendtracker.SET_CAT_${expense.id}_$index"
                putExtra("action_mode", "set_category_direct")
                putExtra("notif_id", notifId)
                putExtra("expense_id", expense.id)
                putExtra("category_name", catItem.name)
            }
            val directPending = PendingIntent.getBroadcast(
                context,
                notifId * 10 + index + 1,
                directIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or immutableFlag
            )
            builder.addAction(0, catItem.name, directPending)
        }

        val pickIntent = Intent(context, QrQuickReplyReceiver::class.java).apply {
            action = "com.personal.spendtracker.PICK_CAT_${expense.id}"
            putExtra("action_mode", "set_category_input")
            putExtra("notif_id", notifId)
            putExtra("expense_id", expense.id)
        }
        val mutableFlag = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val pickPending = PendingIntent.getBroadcast(
            context,
            notifId * 10 + 9,
            pickIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag
        )
        val catRemoteBuilder = RemoteInput.Builder(KEY_CATEGORY_REPLY)
            .setLabel("Pick or type new category")
        if (remainingChoices.isNotEmpty()) {
            catRemoteBuilder.setChoices(remainingChoices)
        }
        val pickAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_edit,
            "Category ▾",
            pickPending
        ).addRemoteInput(catRemoteBuilder.build()).build()

        builder.addAction(pickAction)
        nm.notify(notifId, builder.build())
    }

    /**
     * Extracts amount and merchant cleanly even for numbered shop names ("99 Speedmart 15.80",
     * "7-Eleven 12.50") and thousands commas ("1,250.00").
     */
    fun parseQuickReply(reply: String, defaultMerchant: String): Pair<Double, String>? {
        val trimmed = reply.trim()
        if (trimmed.isBlank()) return null

        // 1. Explicit RM / MYR prefix wins directly
        val explicitRm = Regex(
            """(?i)\b(?:RM|MYR)\s*(\d{1,3}(?:,\d{3})+(?:\.\d{1,2})?|\d+(?:[.,]\d{1,2})?)\b"""
        ).find(trimmed)
        if (explicitRm != null) {
            val amount = parseAmountToken(explicitRm.groupValues[1])
            if (amount != null && amount > 0.0) {
                return amount to cleanReplyMerchant(trimmed.removeRange(explicitRm.range), defaultMerchant)
            }
        }

        // 2. Standalone numeric tokens (ignores hyphenated names like 7-Eleven or 7-11)
        val tokenRegex = Regex(
            """(?<!\S)(\d{1,3}(?:,\d{3})+(?:\.\d{1,2})?|\d+[.,]\d{1,2}|\d+)(?!\S)"""
        )
        val tokens = tokenRegex.findAll(trimmed).toList()
        if (tokens.isEmpty()) return null

        val decimalTokens = tokens.filter { it.value.contains('.') || it.value.contains(',') }
        val chosen = when {
            decimalTokens.isNotEmpty() -> decimalTokens.last()
            tokens.size == 1 -> tokens.first()
            else -> {
                val nonBrandTokens = tokens.filterNot { match ->
                    val after = trimmed.substring(match.range.last + 1).trimStart()
                    (match.value == "99" && after.startsWith("speedmart", ignoreCase = true)) ||
                        (match.value == "7" && after.startsWith("eleven", ignoreCase = true))
                }
                nonBrandTokens.lastOrNull() ?: tokens.last()
            }
        }

        val amount = parseAmountToken(chosen.value) ?: return null
        if (amount <= 0.0) return null
        return amount to cleanReplyMerchant(trimmed.removeRange(chosen.range), defaultMerchant)
    }

    private fun parseAmountToken(raw: String): Double? {
        val normalized = if (Regex("""^\d{1,3}(?:,\d{3})+(?:\.\d{1,2})?$""").matches(raw)) {
            raw.replace(",", "")
        } else {
            raw.replace(",", ".")
        }
        return normalized.toDoubleOrNull()
    }

    private fun cleanReplyMerchant(leftover: String, defaultMerchant: String): String {
        return leftover
            .replace(Regex("""\b(?:RM|MYR)\b""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '-', ':', ',', '.')
            .ifBlank { defaultMerchant }
    }
}

class QrQuickReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val mode = intent.getStringExtra("action_mode") ?: "qr_amount"
        val notifId = intent.getIntExtra("notif_id", 5000)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val db = ExpenseDb.getInstance(context)

        when (mode) {
            "qr_amount" -> {
                val provider = intent.getStringExtra("provider") ?: "Samsung Wallet QR"
                val reply = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(QrPromptHelper.KEY_REPLY)
                    ?.toString()
                    ?.trim()
                    ?: return

                val parsed = QrPromptHelper.parseQuickReply(reply, provider)
                if (parsed == null) {
                    QrPromptHelper.showPrompt(context, provider = provider, existingId = notifId, retryHint = true)
                    return
                }

                val (amount, merchant) = parsed
                val initialCategory = TransactionParser.suggestCategory(merchant, provider)

                val saved = db.insertIfNotDuplicate(
                    Expense(
                        amount = amount,
                        merchant = merchant,
                        source = provider,
                        pkg = "manual",
                        timestamp = System.currentTimeMillis(),
                        category = initialCategory
                    ),
                    bypassDedup = true
                )

                val donePrompt = NotificationCompat.Builder(context, QrPromptHelper.QR_CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_menu_save)
                    .setContentTitle("Amount captured")
                    .setTimeoutAfter(400L)
                    .build()
                nm.notify(notifId, donePrompt)

                if (saved != null) {
                    QrPromptHelper.showExpenseLoggedNotification(context, saved)
                }
            }

            "set_category_direct" -> {
                val expenseId = intent.getLongExtra("expense_id", -1L)
                val chosenCat = intent.getStringExtra("category_name").orEmpty().trim()
                if (expenseId > 0 && chosenCat.isNotBlank()) {
                    db.updateCategory(expenseId, chosenCat)
                    confirmCategoryUpdated(context, nm, notifId, db.getExpenseById(expenseId), chosenCat)
                }
            }

            "set_category_input" -> {
                val expenseId = intent.getLongExtra("expense_id", -1L)
                val chosenCat = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(QrPromptHelper.KEY_CATEGORY_REPLY)
                    ?.toString()
                    ?.trim()
                    .orEmpty()
                if (expenseId > 0 && chosenCat.isNotBlank()) {
                    db.updateCategory(expenseId, chosenCat)
                    confirmCategoryUpdated(context, nm, notifId, db.getExpenseById(expenseId), chosenCat)
                }
            }
        }
    }

    private fun confirmCategoryUpdated(
        context: Context,
        nm: NotificationManager,
        notifId: Int,
        expense: Expense?,
        category: String
    ) {
        val title = if (expense != null) {
            String.format(Locale.US, "Saved RM %.2f • %s", expense.amount, expense.merchant)
        } else {
            "Category Updated"
        }
        val confirm = NotificationCompat.Builder(context, QrPromptHelper.LOGGED_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_save)
            .setContentTitle(title)
            .setContentText(ExpenseDb.getInstance(context).budgetWarning(category) ?: "Category: $category")
            .setTimeoutAfter(2200L)
            .setAutoCancel(true)
            .build()
        nm.notify(notifId, confirm)
    }
}
