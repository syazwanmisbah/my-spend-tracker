package com.personal.spendtracker

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale

/**
 * Persists last backup and restore metadata in SharedPreferences so Backup & Restore,
 * Notification Centre reminders, and Settings share one reactive source of truth.
 */
object BackupPreferences {
    private const val PREFS_NAME = "spend_backup_prefs"
    private const val KEY_LAST_BACKUP_AT = "last_backup_at"
    private const val KEY_LAST_BACKUP_FILE = "last_backup_file"
    private const val KEY_LAST_BACKUP_BYTES = "last_backup_bytes"
    private const val KEY_LAST_BACKUP_TX = "last_backup_tx"
    private const val KEY_LAST_BACKUP_CATS = "last_backup_cats"
    private const val KEY_LAST_BACKUP_CARDS = "last_backup_cards"
    private const val KEY_LAST_BACKUP_TRIPS = "last_backup_trips"
    private const val KEY_LAST_BACKUP_SHOPS = "last_backup_shops"

    private const val KEY_LAST_RESTORE_AT = "last_restore_at"
    private const val KEY_LAST_RESTORE_FILE = "last_restore_file"
    private const val KEY_LAST_RESTORE_ADDED = "last_restore_added"
    private const val KEY_LAST_RESTORE_SKIPPED = "last_restore_skipped"

    var lastBackupAt by mutableStateOf(0L)
        private set
    var lastBackupFileName by mutableStateOf("")
        private set
    var lastBackupSizeBytes by mutableStateOf(0L)
        private set
    var lastBackupTxCount by mutableStateOf(0)
        private set
    var lastBackupCategoryCount by mutableStateOf(0)
        private set
    var lastBackupCardCount by mutableStateOf(0)
        private set
    var lastBackupTripCount by mutableStateOf(0)
        private set
    var lastBackupShopCount by mutableStateOf(0)
        private set

    var lastRestoreAt by mutableStateOf(0L)
        private set
    var lastRestoreFileName by mutableStateOf("")
        private set
    var lastRestoreAdded by mutableStateOf(0)
        private set
    var lastRestoreSkipped by mutableStateOf(0)
        private set

    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        lastBackupAt = prefs.getLong(KEY_LAST_BACKUP_AT, 0L)
        lastBackupFileName = prefs.getString(KEY_LAST_BACKUP_FILE, "") ?: ""
        lastBackupSizeBytes = prefs.getLong(KEY_LAST_BACKUP_BYTES, 0L)
        lastBackupTxCount = prefs.getInt(KEY_LAST_BACKUP_TX, 0)
        lastBackupCategoryCount = prefs.getInt(KEY_LAST_BACKUP_CATS, 0)
        lastBackupCardCount = prefs.getInt(KEY_LAST_BACKUP_CARDS, 0)
        lastBackupTripCount = prefs.getInt(KEY_LAST_BACKUP_TRIPS, 0)
        lastBackupShopCount = prefs.getInt(KEY_LAST_BACKUP_SHOPS, 0)

        lastRestoreAt = prefs.getLong(KEY_LAST_RESTORE_AT, 0L)
        lastRestoreFileName = prefs.getString(KEY_LAST_RESTORE_FILE, "") ?: ""
        lastRestoreAdded = prefs.getInt(KEY_LAST_RESTORE_ADDED, 0)
        lastRestoreSkipped = prefs.getInt(KEY_LAST_RESTORE_SKIPPED, 0)
        initialized = true
    }

    fun recordBackup(
        context: Context,
        fileName: String,
        sizeBytes: Long,
        txCount: Int,
        categoryCount: Int,
        cardCount: Int,
        tripCount: Int,
        shopCount: Int
    ) {
        init(context)
        val now = System.currentTimeMillis()
        val cleanName = fileName.trim().ifBlank { "kirakira-backup.json" }
        lastBackupAt = now
        lastBackupFileName = cleanName
        lastBackupSizeBytes = sizeBytes
        lastBackupTxCount = txCount
        lastBackupCategoryCount = categoryCount
        lastBackupCardCount = cardCount
        lastBackupTripCount = tripCount
        lastBackupShopCount = shopCount

        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_BACKUP_AT, now)
            .putString(KEY_LAST_BACKUP_FILE, cleanName)
            .putLong(KEY_LAST_BACKUP_BYTES, sizeBytes)
            .putInt(KEY_LAST_BACKUP_TX, txCount)
            .putInt(KEY_LAST_BACKUP_CATS, categoryCount)
            .putInt(KEY_LAST_BACKUP_CARDS, cardCount)
            .putInt(KEY_LAST_BACKUP_TRIPS, tripCount)
            .putInt(KEY_LAST_BACKUP_SHOPS, shopCount)
            .apply()
    }

    fun recordRestore(
        context: Context,
        fileName: String,
        added: Int,
        skipped: Int
    ) {
        init(context)
        val now = System.currentTimeMillis()
        val cleanName = fileName.trim().ifBlank { "kirakira-backup.json" }
        lastRestoreAt = now
        lastRestoreFileName = cleanName
        lastRestoreAdded = added
        lastRestoreSkipped = skipped

        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_RESTORE_AT, now)
            .putString(KEY_LAST_RESTORE_FILE, cleanName)
            .putInt(KEY_LAST_RESTORE_ADDED, added)
            .putInt(KEY_LAST_RESTORE_SKIPPED, skipped)
            .apply()
    }
}

private data class VaultSnapshotInfo(
    val jsonPayload: String,
    val sizeBytes: Long,
    val transactionCount: Int,
    val incomeCount: Int,
    val expenseCount: Int,
    val categoryCount: Int,
    val cardCount: Int,
    val tripCount: Int,
    val tripMemberCount: Int,
    val splitRecordCount: Int,
    val settlementCount: Int,
    val learnedShopCount: Int
)

private data class InspectedBackupFile(
    val fileName: String,
    val sizeBytes: Long,
    val rawJson: String,
    val schemaVersion: Int,
    val transactionCount: Int,
    val incomeCount: Int,
    val expenseCount: Int,
    val categoryCount: Int,
    val cardCount: Int,
    val tripCount: Int,
    val tripMemberCount: Int,
    val splitRecordCount: Int,
    val settlementCount: Int,
    val learnedShopCount: Int,
    val earliestTimestamp: Long?,
    val latestTimestamp: Long?
)

private data class BackupStatusMessage(
    val isError: Boolean,
    val title: String,
    val detail: String
)

private const val MAX_BACKUP_FILE_BYTES = 25L * 1024L * 1024L

internal fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    }
}

private fun formatBackupTimestamp(timestamp: Long): String {
    if (timestamp <= 0L) return "Never backed up"
    return SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US).format(Date(timestamp))
}

private fun formatRelativeBackupAge(timestamp: Long): String {
    if (timestamp <= 0L) return "Create your first backup to protect your records"
    val zone = ZoneId.systemDefault()
    val backupDate = Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    val days = ChronoUnit.DAYS.between(backupDate, today).coerceAtLeast(0L)
    return when (days) {
        0L -> "Backed up today"
        1L -> "Backed up yesterday"
        else -> "Backed up $days days ago"
    }
}

private fun queryUriFileMeta(context: Context, uri: Uri): Pair<String?, Long?> {
    return runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                val name = if (nameIdx >= 0 && !cursor.isNull(nameIdx)) cursor.getString(nameIdx) else null
                val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else null
                name to size
            } else {
                null to null
            }
        } ?: (null to null)
    }.getOrDefault(null to null)
}

private fun inspectBackupJsonFile(
    fileName: String,
    reportedSize: Long?,
    rawJson: String
): InspectedBackupFile {
    val trimmed = rawJson.trim()
    require(trimmed.isNotBlank()) { "The selected file is empty." }

    val root = try {
        JSONObject(trimmed)
    } catch (_: Exception) {
        throw IllegalArgumentException("The selected file is not valid JSON.")
    }

    val appId = root.optString("app", "")
    val version = root.optInt("version", -1)
    require(appId == "my-spend-tracker" && version == 1) {
        "Unrecognised backup header. Expected a ${AppBrand.NAME} v1 JSON backup."
    }

    val catArray = root.optJSONArray("categories")
        ?: throw IllegalArgumentException("Backup file is missing the categories list.")
    val expenseArray = root.optJSONArray("expenses")
        ?: throw IllegalArgumentException("Backup file is missing the transactions list.")
    val shopArray = root.optJSONArray("merchants") ?: JSONArray()
    val cardArray = root.optJSONArray("credit_cards") ?: JSONArray()
    val tripArray = root.optJSONArray("trips") ?: JSONArray()
    val memberArray = root.optJSONArray("trip_members") ?: JSONArray()
    val friendExpArray = root.optJSONArray("trip_friend_expenses") ?: JSONArray()
    val settlementArray = root.optJSONArray("trip_settlements") ?: JSONArray()

    for (i in 0 until catArray.length()) {
        val c = catArray.optJSONObject(i)
            ?: throw IllegalArgumentException("Invalid category entry at row ${i + 1}.")
        if (!c.has("name") || !c.has("pinned") || c.optString("name", "").trim().isBlank()) {
            throw IllegalArgumentException("Malformed category entry at row ${i + 1}.")
        }
    }

    var validTripsCount = 0
    for (i in 0 until tripArray.length()) {
        val t = tripArray.optJSONObject(i)
            ?: throw IllegalArgumentException("Invalid trip entry at row ${i + 1}.")
        if (t.optString("name", "").trim().isNotBlank()) {
            validTripsCount++
        }
    }

    var validMemberCount = 0
    for (i in 0 until memberArray.length()) {
        val m = memberArray.optJSONObject(i)
            ?: throw IllegalArgumentException("Invalid trip member entry at row ${i + 1}.")
        if (m.optString("name", "").trim().isNotBlank() && m.optString("trip_uid", "").trim().isNotBlank()) {
            validMemberCount++
        }
    }

    var validFriendExpenseCount = 0
    for (i in 0 until friendExpArray.length()) {
        val fe = friendExpArray.optJSONObject(i)
            ?: throw IllegalArgumentException("Invalid friend expense entry at row ${i + 1}.")
        if (fe.optLong("amount_cents", 0L) > 0L && fe.optString("trip_uid", "").trim().isNotBlank()) {
            validFriendExpenseCount++
        }
    }

    var validSettlementCount = 0
    for (i in 0 until settlementArray.length()) {
        val st = settlementArray.optJSONObject(i)
            ?: throw IllegalArgumentException("Invalid trip settlement entry at row ${i + 1}.")
        if (st.optLong("amount_cents", 0L) > 0L && st.optString("trip_uid", "").trim().isNotBlank()) {
            validSettlementCount++
        }
    }

    var incomeCount = 0
    var expenseCount = 0
    var meSplitCount = 0
    var minTs: Long? = null
    var maxTs: Long? = null

    for (i in 0 until expenseArray.length()) {
        val e = expenseArray.optJSONObject(i)
            ?: throw IllegalArgumentException("Invalid transaction entry at row ${i + 1}.")
        val hasRequired = e.has("amount") && e.has("merchant") && e.has("source") &&
            e.has("pkg") && e.has("timestamp") && e.has("category")
        if (!hasRequired) {
            throw IllegalArgumentException("Transaction at row ${i + 1} is missing required fields.")
        }
        val amt = e.optDouble("amount", Double.NaN)
        if (amt.isNaN() || amt.isInfinite()) {
            throw IllegalArgumentException("Invalid transaction amount at row ${i + 1}.")
        }
        if (e.optJSONObject("expense_split") != null) {
            meSplitCount++
        }
        val ts = e.getLong("timestamp")
        if (e.optBoolean("is_income", false)) incomeCount++ else expenseCount++
        minTs = if (minTs == null || ts < minTs) ts else minTs
        maxTs = if (maxTs == null || ts > maxTs) ts else maxTs
    }

    val parsedCardsCount = CardAccountsRegistry.parseCardsArray(cardArray).size
    val effectiveBytes = reportedSize?.takeIf { it > 0L }
        ?: rawJson.toByteArray(Charsets.UTF_8).size.toLong()

    return InspectedBackupFile(
        fileName = fileName.ifBlank { "selected-backup.json" },
        sizeBytes = effectiveBytes,
        rawJson = rawJson,
        schemaVersion = version,
        transactionCount = expenseArray.length(),
        incomeCount = incomeCount,
        expenseCount = expenseCount,
        categoryCount = catArray.length(),
        cardCount = parsedCardsCount,
        tripCount = validTripsCount,
        tripMemberCount = validMemberCount,
        splitRecordCount = meSplitCount + validFriendExpenseCount,
        settlementCount = validSettlementCount,
        learnedShopCount = shopArray.length(),
        earliestTimestamp = minTs,
        latestTimestamp = maxTs
    )
}

/**
 * Full-screen unified Backup & Restore dialog wrapper launched from Home Quick Actions or Settings.
 */
@Composable
fun BackupRestoreDialog(
    db: ExpenseDb,
    allTransactions: List<Expense>,
    categories: List<CategoryItem>,
    creditCards: List<CreditCardAccount>,
    onDataRestored: (added: Int, skipped: Int) -> Unit = { _, _ -> },
    onDismiss: () -> Unit
) {
    val colors = SpendTheme.colors
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = true
        )
    ) {
        SyncSystemBars(
            statusBarColor = colors.background,
            navigationBarColor = colors.background
        )
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = colors.background
        ) {
            BackupRestoreScreen(
                db = db,
                allTransactions = allTransactions,
                categories = categories,
                creditCards = creditCards,
                onDataRestored = onDataRestored,
                onClose = onDismiss
            )
        }
    }
}

/**
 * Modern Unified Backup & Restore Management Interface.
 */
@Composable
fun BackupRestoreScreen(
    db: ExpenseDb,
    allTransactions: List<Expense>,
    categories: List<CategoryItem>,
    creditCards: List<CreditCardAccount>,
    onDataRestored: (added: Int, skipped: Int) -> Unit = { _, _ -> },
    onClose: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val colors = SpendTheme.colors
    val spacing = SpendTheme.spacing
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(context) {
        BackupPreferences.init(context)
    }

    var statusBanner by remember { mutableStateOf<BackupStatusMessage?>(null) }
    var showCreateBackupConfirm by remember { mutableStateOf(false) }
    var pendingExportSnapshot by remember { mutableStateOf<VaultSnapshotInfo?>(null) }
    var pendingSuggestedName by remember { mutableStateOf("") }
    var pendingRestoreFile by remember { mutableStateOf<InspectedBackupFile?>(null) }

    fun showSnackbarMsg(msg: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    val currentSnapshot = remember(allTransactions, categories, creditCards, LiveSync.revision) {
        val json = db.exportBackup()
        val bytes = json.toByteArray(Charsets.UTF_8).size.toLong()
        val parsedRoot = runCatching { JSONObject(json) }.getOrNull()
        val shopCount = parsedRoot?.optJSONArray("merchants")?.length() ?: 0
        val tripCount = parsedRoot?.optJSONArray("trips")?.length() ?: 0
        val memberCount = parsedRoot?.optJSONArray("trip_members")?.length() ?: 0
        val friendExpCount = parsedRoot?.optJSONArray("trip_friend_expenses")?.length() ?: 0
        val settlementCount = parsedRoot?.optJSONArray("trip_settlements")?.length() ?: 0
        val meSplitCount = db.getAllTripExpenseSplits().size
        val inc = allTransactions.count { it.isIncome }
        VaultSnapshotInfo(
            jsonPayload = json,
            sizeBytes = bytes,
            transactionCount = allTransactions.size,
            incomeCount = inc,
            expenseCount = allTransactions.size - inc,
            categoryCount = categories.size,
            cardCount = creditCards.size,
            tripCount = tripCount,
            tripMemberCount = memberCount,
            splitRecordCount = meSplitCount + friendExpCount,
            settlementCount = settlementCount,
            learnedShopCount = shopCount
        )
    }

    val backupCreateLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val snapshot = pendingExportSnapshot
        pendingExportSnapshot = null
        if (uri == null || snapshot == null) return@rememberLauncherForActivityResult

        try {
            val payloadBytes = snapshot.jsonPayload.toByteArray(Charsets.UTF_8)
            val stream = runCatching {
                context.contentResolver.openOutputStream(uri, "wt")
            }.getOrNull() ?: context.contentResolver.openOutputStream(uri)
                ?: throw IllegalStateException("Unable to open the selected destination.")

            stream.use { out ->
                out.write(payloadBytes)
                out.flush()
            }

            val (resolvedName, _) = queryUriFileMeta(context, uri)
            val finalFileName = resolvedName?.takeIf { it.isNotBlank() } ?: pendingSuggestedName

            BackupPreferences.recordBackup(
                context = context,
                fileName = finalFileName,
                sizeBytes = payloadBytes.size.toLong(),
                txCount = snapshot.transactionCount,
                categoryCount = snapshot.categoryCount,
                cardCount = snapshot.cardCount,
                tripCount = snapshot.tripCount,
                shopCount = snapshot.learnedShopCount
            )

            statusBanner = BackupStatusMessage(
                isError = false,
                title = "Backup Saved Successfully",
                detail = "$finalFileName (${formatByteSize(payloadBytes.size.toLong())}) • " +
                    "${snapshot.transactionCount} transactions, ${snapshot.tripCount} ${if (snapshot.tripCount == 1) "trip" else "trips"}, " +
                    "${snapshot.tripMemberCount} ${if (snapshot.tripMemberCount == 1) "friend" else "friends"}, " +
                    "${snapshot.categoryCount} categories."
            )
            showSnackbarMsg("Backup saved to $finalFileName")
        } catch (e: Exception) {
            statusBanner = BackupStatusMessage(
                isError = true,
                title = "Backup Failed",
                detail = e.message?.takeIf { it.isNotBlank() }
                    ?: "Could not write backup file to the selected folder. Please try again."
            )
            showSnackbarMsg("Backup failed. Please try again.")
        }
    }

    val restoreOpenLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult

        try {
            val (queriedName, queriedSize) = queryUriFileMeta(context, uri)
            if (queriedSize != null && queriedSize > MAX_BACKUP_FILE_BYTES) {
                throw IllegalArgumentException("Selected file is too large to be a valid JSON backup.")
            }

            val inputStream = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Unable to read the selected file.")

            val rawBytes = inputStream.use { it.readBytes() }
            if (rawBytes.size.toLong() > MAX_BACKUP_FILE_BYTES) {
                throw IllegalArgumentException("Selected file exceeds the maximum backup size.")
            }

            val rawJson = rawBytes.toString(Charsets.UTF_8)
            val inspected = inspectBackupJsonFile(
                fileName = queriedName ?: "kirakira-backup.json",
                reportedSize = queriedSize ?: rawBytes.size.toLong(),
                rawJson = rawJson
            )

            statusBanner = null
            pendingRestoreFile = inspected
        } catch (e: Exception) {
            pendingRestoreFile = null
            val reason = e.message?.takeIf { it.isNotBlank() }
                ?: "The selected file is not a valid backup."
            statusBanner = BackupStatusMessage(
                isError = true,
                title = "Invalid Backup File — Nothing Changed",
                detail = reason
            )
            showSnackbarMsg("Restore cancelled: invalid backup file")
        }
    }

    val lastBackupAt = BackupPreferences.lastBackupAt
    val daysSinceBackup = remember(lastBackupAt) {
        if (lastBackupAt <= 0L) {
            Long.MAX_VALUE
        } else {
            val zone = ZoneId.systemDefault()
            val d0 = Instant.ofEpochMilli(lastBackupAt).atZone(zone).toLocalDate()
            ChronoUnit.DAYS.between(d0, LocalDate.now(zone)).coerceAtLeast(0L)
        }
    }

    Scaffold(
        containerColor = colors.background,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    shape = RoundedCornerShape(SpendRadius.md),
                    containerColor = if (colors.isDark) Color(0xFF2A2145) else BrandPalette.LightTextPrimary,
                    contentColor = Color.White
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = spacing.screenHorizontal, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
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
                            text = "Backup & Restore",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "${AppBrand.NAME} local JSON vault & safe merge",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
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
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                statusBanner?.let { banner ->
                    item(key = "backup_status_banner") {
                        BackupFeedbackBannerCard(
                            banner = banner,
                            onDismiss = { statusBanner = null }
                        )
                    }
                }

                item(key = "backup_hero_card") {
                    BackupHeroCard(
                        lastBackupAt = lastBackupAt,
                        daysSinceBackup = daysSinceBackup,
                        lastBackupFileName = BackupPreferences.lastBackupFileName
                    )
                }

                item(key = "backup_primary_actions") {
                    UnifiedBackupActionsCard(
                        snapshotSizeText = formatByteSize(currentSnapshot.sizeBytes),
                        txCount = currentSnapshot.transactionCount,
                        tripCount = currentSnapshot.tripCount,
                        onCreateBackupClick = {
                            statusBanner = null
                            showCreateBackupConfirm = true
                        },
                        onRestoreBackupClick = {
                            statusBanner = null
                            restoreOpenLauncher.launch(
                                arrayOf("application/json", "text/json", "*/*")
                            )
                        }
                    )
                }

                item(key = "current_vault_info") {
                    CurrentSnapshotInfoCard(snapshot = currentSnapshot)
                }

                item(key = "last_backup_file_info") {
                    LastBackupFileDetailsCard(
                        lastBackupAt = BackupPreferences.lastBackupAt,
                        lastBackupFileName = BackupPreferences.lastBackupFileName,
                        lastBackupSizeBytes = BackupPreferences.lastBackupSizeBytes,
                        lastBackupTxCount = BackupPreferences.lastBackupTxCount,
                        lastBackupTripCount = BackupPreferences.lastBackupTripCount,
                        lastBackupCatCount = BackupPreferences.lastBackupCategoryCount,
                        lastBackupCardCount = BackupPreferences.lastBackupCardCount,
                        lastBackupShopCount = BackupPreferences.lastBackupShopCount,
                        lastRestoreAt = BackupPreferences.lastRestoreAt,
                        lastRestoreFileName = BackupPreferences.lastRestoreFileName,
                        lastRestoreAdded = BackupPreferences.lastRestoreAdded,
                        lastRestoreSkipped = BackupPreferences.lastRestoreSkipped
                    )
                }

                item(key = "backup_safety_notes") {
                    BackupSafetyGuaranteesCard()
                }
            }
        }
    }

    if (showCreateBackupConfirm) {
        val dateStamp = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) }
        val defaultFileName = "kirakira-backup-$dateStamp.json"

        AlertDialog(
            onDismissRequest = { showCreateBackupConfirm = false },
            containerColor = colors.surfaceCard,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text("Create JSON Backup?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Export a complete snapshot of your ${AppBrand.NAME} data (including Travel Mode trips, friends, splits & settlements) to a location of your choice.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )

                    Surface(
                        shape = RoundedCornerShape(SpendRadius.md),
                        color = colors.surfaceSubtle,
                        border = BorderStroke(1.dp, colors.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            MetadataRow("Suggested File", defaultFileName, monospace = true)
                            MetadataRow("Estimated Size", formatByteSize(currentSnapshot.sizeBytes))
                            MetadataRow(
                                "Transactions",
                                "${currentSnapshot.transactionCount} (${currentSnapshot.expenseCount} exp • ${currentSnapshot.incomeCount} inc)"
                            )
                            MetadataRow(
                                "Trips & Group Splits",
                                "${currentSnapshot.tripCount} trips • ${currentSnapshot.tripMemberCount} friends • ${currentSnapshot.splitRecordCount} splits • ${currentSnapshot.settlementCount} settlements"
                            )
                            MetadataRow("Categories", "${currentSnapshot.categoryCount} (incl. pins, budgets & icons)")
                            MetadataRow("Credit Cards", "${currentSnapshot.cardCount}")
                            MetadataRow("Shop Rules", "${currentSnapshot.learnedShopCount} learned merchants")
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.brandPrimary,
                        contentColor = colors.onBrandPrimary
                    ),
                    onClick = {
                        showCreateBackupConfirm = false
                        pendingExportSnapshot = currentSnapshot
                        pendingSuggestedName = defaultFileName
                        backupCreateLauncher.launch(defaultFileName)
                    }
                ) {
                    Text("Choose Save Location", color = colors.onBrandPrimary)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateBackupConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    pendingRestoreFile?.let { fileInfo ->
        val dateSpanText = remember(fileInfo.earliestTimestamp, fileInfo.latestTimestamp) {
            val fmt = SimpleDateFormat("dd MMM yyyy", Locale.US)
            if (fileInfo.earliestTimestamp != null && fileInfo.latestTimestamp != null) {
                "${fmt.format(Date(fileInfo.earliestTimestamp))} – ${fmt.format(Date(fileInfo.latestTimestamp))}"
            } else {
                "No transactions in file"
            }
        }

        AlertDialog(
            onDismissRequest = { pendingRestoreFile = null },
            containerColor = colors.surfaceCard,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text("Confirm Restore & Merge") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Review the selected backup file below before merging into your current data.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )

                    Surface(
                        shape = RoundedCornerShape(SpendRadius.md),
                        color = colors.surfaceSubtle,
                        border = BorderStroke(1.dp, colors.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            MetadataRow("File Name", fileInfo.fileName, monospace = true)
                            MetadataRow("File Size", formatByteSize(fileInfo.sizeBytes))
                            MetadataRow("Format", "${AppBrand.NAME} JSON v${fileInfo.schemaVersion}")
                            MetadataRow(
                                "Transactions",
                                "${fileInfo.transactionCount} (${fileInfo.expenseCount} exp • ${fileInfo.incomeCount} inc)"
                            )
                            MetadataRow(
                                "Trips & Group Splits",
                                "${fileInfo.tripCount} trips • ${fileInfo.tripMemberCount} friends • ${fileInfo.splitRecordCount} splits • ${fileInfo.settlementCount} settlements"
                            )
                            MetadataRow("Date Span", dateSpanText)
                            MetadataRow("Categories", "${fileInfo.categoryCount}")
                            MetadataRow("Credit Cards", "${fileInfo.cardCount}")
                            MetadataRow("Shop Rules", "${fileInfo.learnedShopCount}")
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(SpendRadius.sm),
                        color = colors.accentLavender,
                        border = BorderStroke(1.dp, colors.brandPrimary.copy(alpha = 0.3f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Safe Merge: Existing transactions, trips, friends, splits, settlements, category settings, and credit cards remain intact. Legacy v1 backups also restore cleanly.",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.brandPrimary,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.brandPrimary,
                        contentColor = colors.onBrandPrimary
                    ),
                    onClick = {
                        val target = fileInfo
                        pendingRestoreFile = null
                        try {
                            val (added, skipped) = db.restoreBackup(target.rawJson)
                            BackupPreferences.recordRestore(
                                context = context,
                                fileName = target.fileName,
                                added = added,
                                skipped = skipped
                            )
                            onDataRestored(added, skipped)
                            statusBanner = BackupStatusMessage(
                                isError = false,
                                title = "Restore Complete",
                                detail = "Merged from ${target.fileName}: $added ${if (added == 1) "record" else "records"} added, " +
                                    "$skipped existing ${if (skipped == 1) "record" else "records"} skipped."
                            )
                            showSnackbarMsg("Restored: $added added, $skipped skipped")
                        } catch (e: Exception) {
                            statusBanner = BackupStatusMessage(
                                isError = true,
                                title = "Restore Failed — Nothing Changed",
                                detail = e.message?.takeIf { it.isNotBlank() }
                                    ?: "Backup file could not be merged. Existing data remains untouched."
                            )
                            showSnackbarMsg("Restore failed: nothing changed")
                        }
                    }
                ) {
                    Text("Restore & Merge", color = colors.onBrandPrimary)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRestoreFile = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun BackupFeedbackBannerCard(
    banner: BackupStatusMessage,
    onDismiss: () -> Unit
) {
    val colors = SpendTheme.colors
    val containerColor = if (banner.isError) colors.dangerContainer else colors.successContainer
    val accentColor = if (banner.isError) colors.danger else colors.success
    val icon = if (banner.isError) SpendIcons.Close else SpendIcons.Check

    Surface(
        shape = RoundedCornerShape(SpendRadius.card),
        color = containerColor,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(16.dp))
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = banner.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = accentColor
                )
                Text(
                    text = banner.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textPrimary
                )
            }

            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(26.dp)
            ) {
                Icon(
                    imageVector = SpendIcons.Close,
                    contentDescription = "Dismiss message",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

@Composable
private fun BackupHeroCard(
    lastBackupAt: Long,
    daysSinceBackup: Long,
    lastBackupFileName: String
) {
    val colors = SpendTheme.colors

    val (badgeLabel, dotColor) = when {
        lastBackupAt <= 0L -> "NO BACKUP RECORDED" to Color(0xFFFBBF24)
        daysSinceBackup <= 7L -> "BACKUP UP TO DATE" to Color(0xFF34D399)
        else -> "BACKUP RECOMMENDED" to Color(0xFFF59E0B)
    }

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
                            .background(dotColor)
                    )
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.onHeroPrimary
                    )
                }
            }

            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = SpendIcons.Shield,
                    contentDescription = null,
                    tint = colors.onHeroPrimary,
                    modifier = Modifier.size(19.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "LAST BACKUP DATE",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onHeroSecondary
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = formatBackupTimestamp(lastBackupAt),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = colors.onHeroPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = if (lastBackupAt > 0L && lastBackupFileName.isNotBlank()) {
                "${formatRelativeBackupAge(lastBackupAt)} • $lastBackupFileName"
            } else {
                formatRelativeBackupAge(lastBackupAt)
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.onHeroSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun UnifiedBackupActionsCard(
    snapshotSizeText: String,
    txCount: Int,
    tripCount: Int,
    onCreateBackupClick: () -> Unit,
    onRestoreBackupClick: () -> Unit
) {
    val colors = SpendTheme.colors

    FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(SpendRadius.md))
                .clickable { onCreateBackupClick() }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(colors.accentLavender),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = SpendIcons.CloudUpload,
                    contentDescription = "Create Backup",
                    tint = colors.brandPrimary,
                    modifier = Modifier.size(21.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "Create Backup",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Text(
                    text = "Save $txCount records & $tripCount ${if (tripCount == 1) "trip" else "trips"} (~$snapshotSizeText) to JSON",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            }

            Button(
                onClick = onCreateBackupClick,
                shape = RoundedCornerShape(SpendRadius.sm),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.brandPrimary,
                    contentColor = colors.onBrandPrimary
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "Backup",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = colors.onBrandPrimary
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.divider)
        )
        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(SpendRadius.md))
                .clickable { onRestoreBackupClick() }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(colors.surfaceSubtle),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = SpendIcons.CloudDownload,
                    contentDescription = "Restore Backup",
                    tint = colors.brandSecondary,
                    modifier = Modifier.size(21.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "Restore Backup",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Text(
                    text = "Inspect & merge a backup file (new or legacy v1) safely",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            }

            FilledTonalButton(
                onClick = onRestoreBackupClick,
                shape = RoundedCornerShape(SpendRadius.sm),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "Restore",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun CurrentSnapshotInfoCard(snapshot: VaultSnapshotInfo) {
    val colors = SpendTheme.colors

    FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Current Device Vault",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Text(
                    text = "Data currently stored on this phone ready for backup",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Surface(
                shape = RoundedCornerShape(SpendRadius.pill),
                color = colors.surfaceSubtle,
                border = BorderStroke(1.dp, colors.cardBorder)
            ) {
                Text(
                    text = formatByteSize(snapshot.sizeBytes),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.brandPrimary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SnapshotMetricPill(
                modifier = Modifier.weight(1f),
                label = "Transactions",
                value = snapshot.transactionCount.toString(),
                icon = SpendIcons.Notes
            )
            SnapshotMetricPill(
                modifier = Modifier.weight(1f),
                label = "Trips & Splits",
                value = "${snapshot.tripCount} / ${snapshot.splitRecordCount}",
                icon = SpendIcons.Plane
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SnapshotMetricPill(
                modifier = Modifier.weight(1f),
                label = "Categories",
                value = snapshot.categoryCount.toString(),
                icon = SpendIcons.Grid
            )
            SnapshotMetricPill(
                modifier = Modifier.weight(1f),
                label = "Credit Cards",
                value = snapshot.cardCount.toString(),
                icon = SpendIcons.CreditCard
            )
        }
    }
}

@Composable
private fun SnapshotMetricPill(
    modifier: Modifier = Modifier,
    label: String,
    value: String,
    icon: ImageVector
) {
    val colors = SpendTheme.colors
    Surface(
        shape = RoundedCornerShape(SpendRadius.md),
        color = colors.surfaceSubtle,
        border = BorderStroke(1.dp, colors.cardBorder),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(colors.accentLavender),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = colors.brandPrimary, modifier = Modifier.size(16.dp))
            }
            Column {
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun LastBackupFileDetailsCard(
    lastBackupAt: Long,
    lastBackupFileName: String,
    lastBackupSizeBytes: Long,
    lastBackupTxCount: Int,
    lastBackupTripCount: Int,
    lastBackupCatCount: Int,
    lastBackupCardCount: Int,
    lastBackupShopCount: Int,
    lastRestoreAt: Long,
    lastRestoreFileName: String,
    lastRestoreAdded: Int,
    lastRestoreSkipped: Int
) {
    val colors = SpendTheme.colors

    FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "Backup File Information",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = colors.textPrimary
        )
        Text(
            text = "Metadata recorded from your most recent export and restore",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary
        )

        Spacer(modifier = Modifier.height(12.dp))

        if (lastBackupAt <= 0L) {
            Surface(
                shape = RoundedCornerShape(SpendRadius.md),
                color = colors.surfaceSubtle,
                border = BorderStroke(1.dp, colors.cardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "No backup file has been exported from this device yet. Tap 'Backup' above to save a JSON backup file to Downloads, Documents, or Google Drive.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(14.dp)
                )
            }
        } else {
            Surface(
                shape = RoundedCornerShape(SpendRadius.md),
                color = colors.surfaceSubtle,
                border = BorderStroke(1.dp, colors.cardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    MetadataRow("Last File", lastBackupFileName.ifBlank { "kirakira-backup.json" }, monospace = true)
                    MetadataRow("Exported On", formatBackupTimestamp(lastBackupAt))
                    MetadataRow("File Size", formatByteSize(lastBackupSizeBytes))
                    MetadataRow("Schema", "${AppBrand.NAME} • JSON v1 (UTF-8)")
                    MetadataRow(
                        "Saved Contents",
                        "$lastBackupTxCount tx • $lastBackupTripCount trips • $lastBackupCatCount categories • $lastBackupCardCount cards • $lastBackupShopCount shops"
                    )
                }
            }
        }

        if (lastRestoreAt > 0L) {
            Spacer(modifier = Modifier.height(10.dp))

            Surface(
                shape = RoundedCornerShape(SpendRadius.md),
                color = colors.surfaceSubtle,
                border = BorderStroke(1.dp, colors.cardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    MetadataRow("Last Restore File", lastRestoreFileName.ifBlank { "kirakira-backup.json" }, monospace = true)
                    MetadataRow("Restored On", formatBackupTimestamp(lastRestoreAt))
                    MetadataRow("Merge Summary", "+$lastRestoreAdded added • $lastRestoreSkipped skipped")
                }
            }
        }
    }
}

@Composable
private fun BackupSafetyGuaranteesCard() {
    val colors = SpendTheme.colors

    FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "How Backup & Merge Works",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = colors.textPrimary
        )

        Spacer(modifier = Modifier.height(10.dp))

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SafetyBulletRow(
                title = "Complete Fidelity",
                body = "Saves every transaction field, Travel Mode trips, trip friends, equal & custom splits, friend-paid group items, settlements, categories, learned merchant rules, and credit cards."
            )
            SafetyBulletRow(
                title = "Backward-Compatible Merge",
                body = "Restoring older backup files without trips or splits works seamlessly alongside new backups without overwriting existing records."
            )
            SafetyBulletRow(
                title = "Atomic Validation",
                body = "Files are validated before any database transaction begins so malformed files leave your stored data unchanged."
            )
        }
    }
}

@Composable
private fun SafetyBulletRow(title: String, body: String) {
    val colors = SpendTheme.colors
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .padding(top = 3.dp)
                .size(18.dp)
                .clip(CircleShape)
                .background(colors.accentLavender),
            contentAlignment = Alignment.Center
        ) {
            Icon(SpendIcons.Check, contentDescription = null, tint = colors.brandPrimary, modifier = Modifier.size(11.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary
            )
        }
    }
}

@Composable
private fun MetadataRow(
    label: String,
    value: String,
    monospace: Boolean = false
) {
    val colors = SpendTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
            modifier = Modifier.widthIn(min = 92.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.SansSerif,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}
