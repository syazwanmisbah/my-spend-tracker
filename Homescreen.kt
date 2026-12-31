package com.personal.spendtracker

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.util.Date
import java.util.Locale

private fun isListenerEnabled(context: Context): Boolean {
    val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: ""
    return enabled.contains(context.packageName)
}

private fun hasPostNotifPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= 33) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    } else true
}

fun monthOf(timestamp: Long): YearMonth =
    YearMonth.from(Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()))

@Composable
fun HomeScreen(db: ExpenseDb, resumeTick: Int, initialPickExpenseId: Long) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var expenses by remember { mutableStateOf(db.getAll()) }
    var categories by remember { mutableStateOf(db.getCategories()) }
    var selectedFilter by remember { mutableStateOf("All") }
    // 0 = this month, -1 = last month, null = all time
    var monthOffset by remember { mutableStateOf<Int?>(0) }
    var listenerOn by remember { mutableStateOf(isListenerEnabled(context)) }
    var notifPermOn by remember { mutableStateOf(hasPostNotifPermission(context)) }

    var showAddDialog by remember { mutableStateOf(false) }
    var showCategoriesDialog by remember { mutableStateOf(false) }
    var showDebugDialog by remember { mutableStateOf(false) }
    var showInsights by remember { mutableStateOf(false) }
    var detailsExpense by remember { mutableStateOf<Expense?>(null) }
    var pendingDeleteExpense by remember { mutableStateOf<Expense?>(null) }
    var editingExpense by remember {
        mutableStateOf(
            if (initialPickExpenseId > 0) db.getExpenseById(initialPickExpenseId) else null
        )
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notifPermOn = granted
    }

    fun showMessage(message: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    val backupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            try {
                val json = db.exportBackup()
                val stream = context.contentResolver.openOutputStream(uri, "wt")
                    ?: throw IllegalStateException("Unable to open backup destination")
                stream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                showMessage("Backup saved")
            } catch (_: Exception) {
                showMessage("Backup failed. Please try again.")
            }
        }
    }

    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                val stream = context.contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Unable to open backup file")
                val json = stream.use { it.readBytes().toString(Charsets.UTF_8) }
                val (added, skipped) = db.restoreBackup(json)
                expenses = db.getAll()
                categories = db.getCategories()
                showMessage("Restored: $added added, $skipped skipped")
            } catch (_: Exception) {
                showMessage("Restore failed: not a valid backup file. Nothing changed.")
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!notifPermOn && Build.VERSION.SDK_INT >= 33) {
            permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(resumeTick, LiveSync.revision) {
        expenses = db.getAll()
        categories = db.getCategories()
        if (selectedFilter != "All" && categories.none { it.name.equals(selectedFilter, true) }) {
            selectedFilter = "All"
        }
        listenerOn = isListenerEnabled(context)
        notifPermOn = hasPostNotifPermission(context)
    }

    val currentMonth = remember(resumeTick) { YearMonth.now() }
    val month = monthOffset?.let { currentMonth.plusMonths(it.toLong()) }
    val filteredExpenses = remember(expenses, month, selectedFilter) {
        expenses.filter {
            (month == null || monthOf(it.timestamp) == month) &&
                (selectedFilter == "All" || it.category.equals(selectedFilter, ignoreCase = true))
        }
    }
    val displayedTotal = remember(filteredExpenses) { filteredExpenses.sumOf { it.amount } }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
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
            MonthSelector(
                month = month,
                canGoForward = (monthOffset ?: 0) < 0,
                onPrevious = { monthOffset = (monthOffset ?: 0) - 1 },
                onNext = { monthOffset = (monthOffset ?: 0) + 1 },
                onToggleAll = { monthOffset = if (monthOffset == null) 0 else null }
            )
            Text(
                text = String.format(Locale.US, "RM %.2f", displayedTotal),
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = if (listenerOn) {
                    "● Auto-Listener Active • ${filteredExpenses.size} shown ($selectedFilter)"
                } else {
                    "○ Listener OFF — Enable below to capture payments"
                },
                color = if (listenerOn) Color(0xFF2E7D32) else Color(0xFFC62828),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )

            Spacer(modifier = Modifier.height(10.dp))

            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    if (!listenerOn) {
                        Button(onClick = {
                            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        }) {
                            Text("Enable Listener")
                        }
                    } else {
                        OutlinedButton(
                            onClick = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text("Listener")
                        }
                    }
                }

                item {
                    OutlinedButton(
                        onClick = { showCategoriesDialog = true },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("Categories")
                    }
                }

                item {
                    OutlinedButton(
                        onClick = { showDebugDialog = true },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("Debug")
                    }
                }

                if (expenses.isNotEmpty()) {
                    item {
                        OutlinedButton(
                            onClick = {
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, "My Spend Tracker CSV")
                                    putExtra(Intent.EXTRA_TEXT, db.exportCsv())
                                }
                                context.startActivity(Intent.createChooser(share, "Export CSV"))
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text("CSV")
                        }
                    }
                }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    OutlinedButton(
                        onClick = {
                            val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                            backupLauncher.launch("spend-backup-$date.json")
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("Backup")
                    }
                }
                item {
                    OutlinedButton(
                        onClick = { restoreLauncher.launch(arrayOf("application/json", "text/json", "*/*")) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("Restore")
                    }
                }
                item {
                    OutlinedButton(
                        onClick = { showInsights = true },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("Budget & Chart")
                    }
                }
            }

            if (!notifPermOn && Build.VERSION.SDK_INT >= 33) {
                Spacer(modifier = Modifier.height(8.dp))
                FilledTonalButton(onClick = {
                    permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }) {
                    Text("Allow Logged & QR Notification Popups")
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val filterNames = listOf("All") + categories.map { it.name }
                items(filterNames) { catName ->
                    CategoryChip(
                        label = catName,
                        selected = selectedFilter.equals(catName, ignoreCase = true),
                        onClick = { selectedFilter = catName }
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (filteredExpenses.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "No transactions in '$selectedFilter' for this period.\nTap + to test or make a card/QR payment.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(filteredExpenses, key = { it.id }) { item ->
                        ExpenseCard(
                            item = item,
                            showYear = (month == null),
                            onEdit = { editingExpense = item },
                            onDelete = { pendingDeleteExpense = item }
                        )
                    }
                }
            }
        }
    }

    pendingDeleteExpense?.let { target ->
        DeleteDialog(
            target = target,
            onDismiss = { pendingDeleteExpense = null },
            onConfirm = {
                pendingDeleteExpense = null
                db.deleteById(target.id)
                scope.launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    val result = snackbarHostState.showSnackbar(
                        message = String.format(Locale.US, "Deleted RM %.2f • %s", target.amount, target.merchant),
                        actionLabel = "Undo",
                        duration = SnackbarDuration.Short
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        val restorePkg = if (target.pkg == "manual" && target.source.contains("QR", ignoreCase = true)) {
                            "manual_restored"
                        } else {
                            target.pkg
                        }
                        db.insertIfNotDuplicate(target.copy(id = 0, pkg = restorePkg), bypassDedup = true)
                    }
                }
            }
        )
    }

    editingExpense?.let { target ->
        CategorizeDialog(
            db = db,
            target = target,
            categories = categories,
            onEditDetails = {
                editingExpense = null
                detailsExpense = target
            },
            onDismiss = { editingExpense = null }
        )
    }

    detailsExpense?.let { target ->
        EditExpenseDialog(db, target, onDismiss = { detailsExpense = null })
    }

    if (showInsights) {
        InsightsDialog(db, expenses, categories, month ?: currentMonth, onDismiss = { showInsights = false })
    }

    if (showCategoriesDialog) {
        CategoriesDialog(db, categories, onDismiss = { showCategoriesDialog = false })
    }

    if (showAddDialog) {
        AddExpenseDialog(
            db = db,
            categories = categories,
            selectedFilter = selectedFilter,
            onDismiss = { showAddDialog = false },
            onSaved = { if (monthOffset != null) monthOffset = 0 }
        )
    }

    if (showDebugDialog) {
        DebugDialog(onDismiss = { showDebugDialog = false })
    }
}
