package com.personal.spendtracker

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
    val colors = SpendTheme.colors
    val spacing = SpendTheme.spacing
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
    val amountsHidden = ThemePreferences.hideAmounts

    // Period-level transactions for Financial Overview cards
    val periodTransactions = remember(expenses, month) {
        if (month == null) expenses else expenses.filter { monthOf(it.timestamp) == month }
    }

    val periodIncome = remember(periodTransactions) {
        periodTransactions.filter { it.isIncome }.sumOf { it.amount }
    }

    val periodExpenses = remember(periodTransactions) {
        periodTransactions.filter { !it.isIncome }.sumOf { it.amount }
    }

    // Filtered list for Recent Transactions & Hero total
    val filteredExpenses = remember(periodTransactions, selectedFilter) {
        if (selectedFilter == "All") {
            periodTransactions
        } else {
            periodTransactions.filter { it.category.equals(selectedFilter, ignoreCase = true) }
        }
    }

    val heroSpending = remember(filteredExpenses) {
        filteredExpenses.filter { !it.isIncome }.sumOf { it.amount }
    }

    // Monthly budget usage (evaluated against selected month, or current month when viewing All Time)
    val budgetMonth = month ?: currentMonth
    val monthlyBudgetTotal = remember(categories) {
        categories.filter { it.budget > 0.0 }.sumOf { it.budget }
    }
    val monthlyBudgetSpent = remember(expenses, categories, budgetMonth) {
        val budgetedNames = categories
            .filter { it.budget > 0.0 }
            .map { it.name.lowercase(Locale.US) }
            .toSet()
        expenses.filter {
            !it.isIncome &&
                monthOf(it.timestamp) == budgetMonth &&
                it.category.lowercase(Locale.US) in budgetedNames
        }.sumOf { it.amount }
    }

    val quickActions = remember(listenerOn, expenses.isEmpty()) {
        listOf(
            QuickActionSpec(
                label = "Listener",
                icon = SpendIcons.Radar,
                statusDotColor = if (listenerOn) BrandPalette.Success else BrandPalette.Danger,
                onClick = {
                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }
            ),
            QuickActionSpec(
                label = "Categories",
                icon = SpendIcons.Grid,
                onClick = { showCategoriesDialog = true }
            ),
            QuickActionSpec(
                label = "Budget & Chart",
                icon = SpendIcons.BarChart,
                onClick = { showInsights = true }
            ),
            QuickActionSpec(
                label = "CSV Export",
                icon = SpendIcons.FileExport,
                onClick = {
                    if (expenses.isEmpty()) {
                        showMessage("No transactions to export yet")
                    } else {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "My Spend Tracker CSV")
                            putExtra(Intent.EXTRA_TEXT, db.exportCsv())
                        }
                        context.startActivity(Intent.createChooser(share, "Export CSV"))
                    }
                }
            ),
            QuickActionSpec(
                label = "Backup",
                icon = SpendIcons.CloudUpload,
                onClick = {
                    val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                    backupLauncher.launch("spend-backup-$date.json")
                }
            ),
            QuickActionSpec(
                label = "Restore",
                icon = SpendIcons.CloudDownload,
                onClick = {
                    restoreLauncher.launch(arrayOf("application/json", "text/json", "*/*"))
                }
            ),
            QuickActionSpec(
                label = "Debug",
                icon = SpendIcons.Terminal,
                onClick = { showDebugDialog = true }
            )
        )
    }

    val filterChipNames = remember(categories) {
        val requiredOrder = listOf(
            "Food", "Transport", "Shopping", "Groceries",
            "Bills", "Entertainment", "Healthcare"
        )
        val dbNames = categories.map { it.name }
        val ordered = mutableListOf("All")
        // Add existing categories in DB order (pinned first, Other last), ensuring required standard chips appear
        for (name in dbNames) {
            if (!name.equals("Other", ignoreCase = true) && ordered.none { it.equals(name, true) }) {
                ordered.add(name)
            }
        }
        for (std in requiredOrder) {
            if (ordered.none { it.equals(std, true) }) {
                ordered.add(std)
            }
        }
        ordered.add("Other")
        ordered
    }

    Scaffold(
        containerColor = colors.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddDialog = true },
                shape = RoundedCornerShape(18.dp),
                containerColor = colors.brandPrimary,
                contentColor = if (colors.isDark) Color(0xFF1A0942) else Color.White
            ) {
                Icon(
                    imageVector = SpendIcons.Plus,
                    contentDescription = "Add transaction",
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(
                start = spacing.screenHorizontal,
                end = spacing.screenHorizontal,
                top = 14.dp,
                bottom = 96.dp
            ),
            verticalArrangement = Arrangement.spacedBy(spacing.sectionGap)
        ) {
            // A. Dashboard Header & Hero Card
            item(key = "hero_header") {
                DashboardHeroHeader(
                    month = month,
                    canGoForward = (monthOffset ?: 0) < 0,
                    heroSpending = heroSpending,
                    selectedCategory = selectedFilter,
                    transactionCount = filteredExpenses.size,
                    listenerOn = listenerOn,
                    amountsHidden = amountsHidden,
                    onPreviousMonth = { monthOffset = (monthOffset ?: 0) - 1 },
                    onNextMonth = { monthOffset = (monthOffset ?: 0) + 1 },
                    onToggleAllTime = { monthOffset = if (monthOffset == null) 0 else null },
                    onToggleHideAmounts = { ThemePreferences.toggleHideAmounts(context) },
                    onOpenListenerSettings = {
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    }
                )
            }

            // Optional notification permission banner on Android 13+
            if (!notifPermOn && Build.VERSION.SDK_INT >= 33) {
                item(key = "notif_perm_banner") {
                    Surface(
                        shape = RoundedCornerShape(SpendRadius.md),
                        color = colors.accentLavender,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(SpendRadius.md))
                            .clickable { permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Enable Quick-Reply & Payment Alerts",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.brandPrimary
                                )
                                Text(
                                    text = "Tap to allow logged payment & blind-QR popups",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary
                                )
                            }
                            Icon(
                                imageVector = SpendIcons.ChevronRight,
                                contentDescription = null,
                                tint = colors.brandPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            // B. Financial Overview Grid
            item(key = "financial_overview") {
                FinancialOverviewGrid(
                    totalIncome = periodIncome,
                    totalExpenses = periodExpenses,
                    monthlyBudgetTotal = monthlyBudgetTotal,
                    monthlyBudgetSpent = monthlyBudgetSpent,
                    amountsHidden = amountsHidden,
                    isAllTimeMode = (month == null),
                    onOpenBudget = { showInsights = true }
                )
            }

            // C. Quick Actions
            item(key = "quick_actions") {
                QuickActionsRow(actions = quickActions)
            }

            // D. Category Filters
            item(key = "category_filters") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Categories",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary
                        )
                        if (!selectedFilter.equals("All", ignoreCase = true)) {
                            Text(
                                text = "Show All",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.brandSecondary,
                                modifier = Modifier.clickable { selectedFilter = "All" }
                            )
                        }
                    }

                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(filterChipNames, key = { it }) { catName ->
                            CategoryChip(
                                label = catName,
                                selected = selectedFilter.equals(catName, ignoreCase = true),
                                onClick = { selectedFilter = catName }
                            )
                        }
                    }
                }
            }

            // E. Recent Transactions Header
            item(key = "recent_transactions_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Recent Transactions",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "${filteredExpenses.size} ${if (filteredExpenses.size == 1) "entry" else "entries"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                }
            }

            // Recent Transactions List or Empty State
            if (filteredExpenses.isEmpty()) {
                item(key = "empty_transactions") {
                    EmptyTransactionsCard(
                        selectedFilter = selectedFilter,
                        isAllTime = (month == null),
                        onAddClick = { showAddDialog = true }
                    )
                }
            } else {
                items(filteredExpenses, key = { it.id }) { item ->
                    ExpenseCard(
                        item = item,
                        showYear = (month == null),
                        amountsHidden = amountsHidden,
                        onCategorize = { editingExpense = item },
                        onEditDetails = { detailsExpense = item },
                        onDelete = { pendingDeleteExpense = item }
                    )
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
        InsightsDialog(
            db = db,
            expenses = remember(expenses) { expenses.filter { !it.isIncome } },
            categories = categories,
            month = month ?: currentMonth,
            onDismiss = { showInsights = false }
        )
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
