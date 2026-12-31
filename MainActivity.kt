package com.personal.spendtracker

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.*

data class Expense(
    val id: Long = 0,
    val amount: Double,
    val merchant: String,
    val source: String,
    val pkg: String,
    val timestamp: Long
)

class ExpenseDb(context: Context) : SQLiteOpenHelper(context, "expenses.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE expenses (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                amount REAL NOT NULL,
                merchant TEXT NOT NULL,
                source TEXT NOT NULL,
                pkg TEXT NOT NULL,
                timestamp INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    fun insertIfNotDuplicate(expense: Expense): Boolean {
        val db = writableDatabase
        if (expense.pkg != "manual") {
            val cursor = db.rawQuery(
                """
                SELECT id FROM expenses
                WHERE ABS(amount - ?) < 0.005
                  AND (
                    (pkg != ? AND pkg != 'manual' AND ABS(timestamp - ?) <= 90000)
                    OR (pkg = ? AND merchant = ? AND ABS(timestamp - ?) <= 5000)
                  )
                LIMIT 1
                """.trimIndent(),
                arrayOf(
                    expense.amount.toString(),
                    expense.pkg,
                    expense.timestamp.toString(),
                    expense.pkg,
                    expense.merchant,
                    expense.timestamp.toString()
                )
            )
            val isDuplicate = cursor.use { it.moveToFirst() }
            if (isDuplicate) return false
        }

        val values = ContentValues().apply {
            put("amount", expense.amount)
            put("merchant", expense.merchant)
            put("source", expense.source)
            put("pkg", expense.pkg)
            put("timestamp", expense.timestamp)
        }
        db.insert("expenses", null, values)
        return true
    }

    fun getAll(): List<Expense> {
        val list = mutableListOf<Expense>()
        readableDatabase.rawQuery(
            "SELECT id, amount, merchant, source, pkg, timestamp FROM expenses ORDER BY timestamp DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    Expense(
                        id = c.getLong(0),
                        amount = c.getDouble(1),
                        merchant = c.getString(2),
                        source = c.getString(3),
                        pkg = c.getString(4),
                        timestamp = c.getLong(5)
                    )
                )
            }
        }
        return list
    }

    fun deleteById(id: Long) {
        writableDatabase.delete("expenses", "id = ?", arrayOf(id.toString()))
    }

    fun exportCsv(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val sb = StringBuilder("Date,Merchant,Amount_MYR,Source\n")
        for (e in getAll()) {
            val safeMerchant = "\"${e.merchant.replace("\"", "\"\"")}\""
            val safeSource = "\"${e.source.replace("\"", "\"\"")}\""
            val formattedAmt = String.format(Locale.US, "%.2f", e.amount)
            sb.append("${sdf.format(Date(e.timestamp))},$safeMerchant,$formattedAmt,$safeSource\n")
        }
        return sb.toString()
    }
}

object TransactionParser {
    private val allowedPackages = setOf(
        "com.maybank2u.life",
        "com.samsung.android.spay",
        "my.com.tngdigital.ewallet",
        "com.cimb.cimbocto",
        "com.justgodigital",
        "com.google.android.apps.messaging"
    )

    private val maybankCard = Regex("""spent\s+RM\s*([\d,]+(?:\.\d{1,2})?)\s+at\s+(.+?)\s+with\s+your""", RegexOption.IGNORE_CASE)
    private val maybankQr = Regex("""Successful\s+payment\s+of\s+RM\s*([\d,]+(?:\.\d{1,2})?)\s+to\s+(.+?)\.\s*REF:""", RegexOption.IGNORE_CASE)
    private val spayCard = Regex("""^(.+?)\s+MYR\s+([\d,]+(?:\.\d{1,2})?)$""")
    private val tngToll = Regex("""RM\s*([\d,]+(?:\.\d{1,2})?)\s+was\s+deducted\s+via\s+RFID""", RegexOption.IGNORE_CASE)
    private val tngMerchant = Regex("""(?:payment\s+of|paid)\s+RM\s*([\d,]+(?:\.\d{1,2})?)\s+(?:to|at)\s+(.+?)(?:\s+on\s+|\.|$)""", RegexOption.IGNORE_CASE)
    private val justGoToll = Regex("""RM\s*([\d,]+(?:\.\d{1,2})?)\s+charged\s+at\s+(.+?)\s+on\s+""", RegexOption.IGNORE_CASE)
    private val cimbQr = Regex("""Successful\s+DuitNow\s+QR\s+for\s+RM\s*([\d,]+(?:\.\d{1,2})?)\s+to\s+(.+?)\s+on\s+""", RegexOption.IGNORE_CASE)
    private val smsBill = Regex("""RM0\s+([A-Za-z0-9]+):\s+Thank\s+you\s+for\s+your\s+payment\s+of\s+RM\s*([\d,]+(?:\.\d{1,2})?)""", RegexOption.IGNORE_CASE)

    fun isBlindSamsungQr(pkg: String, text: String): Boolean {
        return pkg == "com.samsung.android.spay" &&
            text.contains("Payment completed", ignoreCase = true) &&
            !text.contains("MYR", ignoreCase = true)
    }

    fun parse(pkg: String, title: String, text: String, timestamp: Long): Expense? {
        if (pkg !in allowedPackages || text.isBlank()) return null

        return when (pkg) {
            "com.maybank2u.life" -> {
                maybankCard.find(text)?.let {
                    return make(it.groupValues[1], it.groupValues[2], "Maybank Card", pkg, timestamp)
                }
                maybankQr.find(text)?.let {
                    return make(it.groupValues[1], it.groupValues[2], "MAE Scan & Pay", pkg, timestamp)
                }
                null
            }
            "com.samsung.android.spay" -> {
                if (title.contains("Promo", true) || text.contains("Tap for details", true)) return null
                spayCard.find(text.trim())?.let {
                    make(it.groupValues[2], it.groupValues[1], "Samsung Pay ($title)", pkg, timestamp)
                }
            }
            "my.com.tngdigital.ewallet" -> {
                if (title.contains("Reminder", true) ||
                    text.contains("will commence", true) ||
                    text.contains("cashed in", true) ||
                    text.contains("transferred", true)
                ) return null

                tngToll.find(text)?.let {
                    return make(it.groupValues[1], "RFID Toll", "TNG eWallet", pkg, timestamp)
                }
                tngMerchant.find(text)?.let {
                    return make(it.groupValues[1], it.groupValues[2], "TNG eWallet", pkg, timestamp)
                }
                null
            }
            "com.justgodigital" -> {
                justGoToll.find(text)?.let {
                    make(it.groupValues[1], "ANPR Toll (${it.groupValues[2]})", "JustGo", pkg, timestamp)
                }
            }
            "com.cimb.cimbocto" -> {
                cimbQr.find(text)?.let {
                    make(it.groupValues[1], it.groupValues[2], "CIMB OCTO QR", pkg, timestamp)
                }
            }
            "com.google.android.apps.messaging" -> {
                smsBill.find(text)?.let {
                    make(it.groupValues[2], "${it.groupValues[1]} Bill", "SMS Receipt", pkg, timestamp)
                }
            }
            else -> null
        }
    }

    private fun make(raw: String, merchant: String, source: String, pkg: String, ts: Long): Expense? {
        val amount = raw.replace(",", "").toDoubleOrNull() ?: return null
        val cleanMerchant = merchant.replace(Regex("""\*+"""), "").replace(Regex("""\s+"""), " ").trim()
        return Expense(amount = amount, merchant = cleanMerchant, source = source, pkg = pkg, timestamp = ts)
    }
}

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
                pkg = "manual",
                timestamp = System.currentTimeMillis()
            )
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

class ExpenseNotificationService : NotificationListenerService() {
    private var lastQrPromptAt = 0L

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName == packageName || sbn.isOngoing) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getString(Notification.EXTRA_TITLE) ?: ""
        val text = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            ?: ""

        if (TransactionParser.isBlindSamsungQr(sbn.packageName, text)) {
            val now = System.currentTimeMillis()
            if (now - lastQrPromptAt > 10_000L) {
                lastQrPromptAt = now
                QrPromptHelper.showPrompt(applicationContext)
            }
            return
        }

        val expense = TransactionParser.parse(sbn.packageName, title, text, sbn.postTime)
        if (expense != null) {
            ExpenseDb(applicationContext).insertIfNotDuplicate(expense)
        }
    }
}

class MainActivity : ComponentActivity() {
    private var resumeTick by mutableStateOf(0)

    override fun onResume() {
        super.onResume()
        resumeTick++
    }

    private fun isListenerEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: ""
        return enabled.contains(packageName)
    }

    private fun hasPostNotifPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= 33) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val db = ExpenseDb(this)

        setContent {
            MaterialTheme {
                var expenses by remember { mutableStateOf(db.getAll()) }
                var listenerOn by remember { mutableStateOf(isListenerEnabled()) }
                var notifPermOn by remember { mutableStateOf(hasPostNotifPermission()) }
                var showAddDialog by remember { mutableStateOf(false) }

                val permLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    notifPermOn = granted
                }

                LaunchedEffect(resumeTick) {
                    expenses = db.getAll()
                    listenerOn = isListenerEnabled()
                    notifPermOn = hasPostNotifPermission()
                }

                val total = expenses.sumOf { it.amount }
                val sdf = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()) }

                Scaffold(
                    floatingActionButton = {
                        FloatingActionButton(onClick = { showAddDialog = true }) {
                            Text("+", style = MaterialTheme.typography.headlineSmall)
                        }
                    }
                ) { padding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .padding(16.dp)
                    ) {
                        Text(
                            text = String.format(Locale.US, "RM %.2f", total),
                            style = MaterialTheme.typography.headlineLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (listenerOn) {
                                "● Auto-Listener Active • ${expenses.size} transactions"
                            } else {
                                "○ Listener OFF — Enable below to capture payments"
                            },
                            color = if (listenerOn) Color(0xFF2E7D32) else Color(0xFFC62828),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!listenerOn) {
                                Button(onClick = {
                                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                }) {
                                    Text("Enable Notification Access")
                                }
                            } else {
                                OutlinedButton(onClick = {
                                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                }) {
                                    Text("Listener Settings")
                                }
                            }

                            if (expenses.isNotEmpty()) {
                                OutlinedButton(onClick = {
                                    val share = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, "My Spend Tracker CSV")
                                        putExtra(Intent.EXTRA_TEXT, db.exportCsv())
                                    }
                                    startActivity(Intent.createChooser(share, "Export CSV"))
                                }) {
                                    Text("Export CSV")
                                }
                            }
                        }

                        if (!notifPermOn && Build.VERSION.SDK_INT >= 33) {
                            Spacer(modifier = Modifier.height(8.dp))
                            FilledTonalButton(onClick = {
                                permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }) {
                                Text("Allow QR Quick-Reply Popups")
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        if (expenses.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "No expenses recorded yet.\nTap + to test or make a card/QR payment.",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        } else {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(expenses, key = { it.id }) { item ->
                                    Card(modifier = Modifier.fillMaxWidth()) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(12.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(item.merchant, fontWeight = FontWeight.SemiBold)
                                                Text(
                                                    "${item.source} • ${sdf.format(Date(item.timestamp))}",
                                                    style = MaterialTheme.typography.bodySmall
                                                )
                                            }
                                            Column(horizontalAlignment = Alignment.End) {
                                                Text(
                                                    String.format(Locale.US, "RM %.2f", item.amount),
                                                    fontWeight = FontWeight.Bold
                                                )
                                                TextButton(
                                                    onClick = {
                                                        db.deleteById(item.id)
                                                        expenses = db.getAll()
                                                    },
                                                    contentPadding = PaddingValues(0.dp)
                                                ) {
                                                    Text("Delete", style = MaterialTheme.typography.labelSmall)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (showAddDialog) {
                    var merchant by remember { mutableStateOf("") }
                    var amountText by remember { mutableStateOf("") }
                    AlertDialog(
                        onDismissRequest = { showAddDialog = false },
                        title = { Text("Add Manual Expense") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = merchant,
                                    onValueChange = { merchant = it },
                                    label = { Text("Merchant (e.g. Nasi Kandar)") }
                                )
                                OutlinedTextField(
                                    value = amountText,
                                    onValueChange = { amountText = it },
                                    label = { Text("Amount (RM)") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                                )
                            }
                        },
                        confirmButton = {
                            Button(onClick = {
                                val amt = amountText.replace(",", ".").toDoubleOrNull()
                                if (amt != null && amt > 0) {
                                    db.insertIfNotDuplicate(
                                        Expense(
                                            amount = amt,
                                            merchant = merchant.trim().ifBlank { "Manual Expense" },
                                            source = "Manual Entry",
                                            pkg = "manual",
                                            timestamp = System.currentTimeMillis()
                                        )
                                    )
                                    expenses = db.getAll()
                                    showAddDialog = false
                                }
                            }) {
                                Text("Save")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showAddDialog = false }) {
                                Text("Cancel")
                            }
                        }
                    )
                }
            }
        }
    }
}
