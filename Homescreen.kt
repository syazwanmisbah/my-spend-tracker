package com.personal.spendtracker

import android.Manifest
import android.app.Activity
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
import java.time.format.DateTimeFormatter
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

    val initialPickCardId = remember {
        val act = context as? Activity
        val id = act?.intent?.getLongExtra("pick_card_expense_id", -1L) ?: -1L
        act?.intent?.removeExtra("pick_card_expense_id")
        id
    }

    var expenses by remember { mutableStateOf(db.getAll()) }
    var categories by remember { mutableStateOf(db.getCategories()) }
    var creditCards by remember { mutableStateOf(CardAccountsRegistry.getCards(context)) }
    var selectedFilter by remember { mutableStateOf("All") }
    var filterState by remember { mutableStateOf(TransactionFilterState()) }

    // 0 = this month, -1 = last month, null = all time
    var monthOffset by remember { mutableStateOf<Int?>(0) }
    var listenerOn by remember { mutableStateOf(isListenerEnabled(context)) }
    var notifPermOn by remember { mutableStateOf(hasPostNotifPermission(context)) }

    var showAddTransaction by remember { mutableStateOf(false) }
    var showFilterSheet by remember { mutableStateOf(false) }
    var showCategoriesDialog by remember { mutableStateOf(false) }
    var showManageCardsSheet by remember { mutableStateOf(false) }
    var listenerDialogTab by remember { mutableStateOf<ListenerTab?>(null) }
    var showInsights by remember { mutableStateOf(false) }

    var fullEditExpense by remember { mutableStateOf<Expense?>(null) }
    var pendingDeleteExpense by remember { mutableStateOf<Expense?>(null) }
    var pickingCardExpense by remember {
        mutableStateOf(
            if (initialPickCardId > 0) db.getExpenseById(initialPickCardId) else null
        )
    }
    var quickCategorizeExpense by remember {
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
                creditCards = CardAccountsRegistry.getCards(context)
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

    LaunchedEffect(resumeTick, LiveSync.revision, CardAccountsRegistry.revision) {
        expenses = db.getAll()
        categories = db.getCategories()
        creditCards = CardAccountsRegistry.getCards(context)
        if (selectedFilter != "All" && categories.none { it.name.equals(selectedFilter, true) }) {
            selectedFilter = "All"
        }
        listenerOn = isListenerEnabled(context)
        notifPermOn = hasPostNotifPermission(context)

        // Check if user tapped a "Which card did you use?" notification while app was alive
        val act = context as? Activity
        val nextCardId = act?.intent?.getLongExtra("pick_card_expense_id", -1L) ?: -1L
        if (nextCardId > 0) {
            act?.intent?.removeExtra("pick_card_expense_id")
            pickingCardExpense = db.getExpenseById(nextCardId)
        }
    }

    val currentMonth = remember(resumeTick) { YearMonth.now() }
    val month = monthOffset?.let { currentMonth.plusMonths(it.toLong()) }
    val amountsHidden = ThemePreferences.hideAmounts

    // Monthly Card & QR Account Totals — always computed for the selected month before list filters
    val summaryMonth = month ?: currentMonth
    val summaryMonthLabel = remember(summaryMonth) {
        summaryMonth.format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.US))
    }
    val summaryMonthTransactions = remember(expenses, summaryMonth) {
        expenses.filter { monthOf(it.timestamp) == summaryMonth }
    }

    val cardTotals = remember(summaryMonthTransactions, creditCards) {
        creditCards.map { card ->
            val sum = summaryMonthTransactions
                .filter { exp ->
                    exp.resolvedTrackedAccount(creditCards)?.equals(card.name, ignoreCase = true) == true
                }
                .sumOf { it.amount }
            card to sum
        }
    }

    val savingsQrTotal = remember(summaryMonthTransactions, creditCards) {
        summaryMonthTransactions
            .filter { exp ->
                exp.resolvedTrackedAccount(creditCards)
                    ?.equals(CardAccountsRegistry.SAVINGS_QR_ACCOUNT, ignoreCase = true) == true
            }
            .sumOf { it.amount }
    }

    val totalCardAndQr = remember(cardTotals, savingsQrTotal) {
        cardTotals.sumOf { it.second } + savingsQrTotal
    }

    val unassignedCardTransactions = remember(expenses, creditCards) {
        expenses.filter { it.needsCardSelection(creditCards) }
    }

    // Period-level transactions for Financial Overview cards (excludes income & card bill repayments from spending)
    val periodTransactions = remember(expenses, month) {
        if (month == null) expenses else expenses.filter { monthOf(it.timestamp) == month }
    }

    val periodIncome = remember(periodTransactions) {
        periodTransactions.filter { it.isIncome }.sumOf { it.amount }
    }

    val periodExpenses = remember(periodTransactions, creditCards) {
        periodTransactions.filter { it.isSpendingRecord(creditCards) }.sumOf { it.amount }
    }

    // Filtered + Sorted list for Recent Transactions & Hero total
    val filteredExpenses = remember(expenses, month, selectedFilter, filterState, creditCards) {
        filterAndSortTransactions(
            allExpenses = expenses,
            headerMonth = month,
            selectedCategory = selectedFilter,
            filterState = filterState,
            creditCards = creditCards
        )
    }

    val heroSpending = remember(filteredExpenses, filterState.typeFilter, creditCards) {
        if (filterState.typeFilter == TransactionTypeFilter.INCOME_ONLY) {
            filteredExpenses.filter { it.isIncome }.sumOf { it.amount }
        } else {
            filteredExpenses.filter { it.isSpendingRecord(creditCards) }.sumOf { it.amount }
        }
    }

    // Monthly budget usage (excludes income & credit card bill repayments)
    val budgetMonth = month ?: currentMonth
    val monthlyBudgetTotal = remember(categories) {
        categories.filter { it.budget > 0.0 }.sumOf { it.budget }
    }
    val monthlyBudgetSpent = remember(expenses, categories, budgetMonth, creditCards) {
        val budgetedNames = categories
            .filter { it.budget > 0.0 }
            .map { it.name.lowercase(Locale.US) }
            .toSet()
        expenses.filter {
            it.isSpendingRecord(creditCards) &&
                monthOf(it.timestamp) == budgetMonth &&
                it.category.lowercase(Locale.US) in budgetedNames
        }.sumOf { it.amount }
    }

    val availablePaymentMethods = remember(expenses, creditCards) {
        val merged = LinkedHashSet<String>()
        buildPaymentMethodOptions(creditCards).forEach { merged.add(it) }
        expenses.forEach { exp ->
            val resolved = exp.resolvedPaymentMethod().trim()
            if (resolved.isNotBlank() &&
                !resolved.equals("Pick Card", ignoreCase = true) &&
                merged.none { it.equals(resolved, ignoreCase = true) }
            ) {
                merged.add(resolved)
            }
        }
        merged.toList()
    }

    val quickActions = remember(listenerOn, expenses.isEmpty()) {
        listOf(
            QuickActionSpec(
                label = "Listener",
                icon = SpendIcons.Radar,
                statusDotColor = if (listenerOn) BrandPalette.Success else BrandPalette.Danger,
                onClick = { listenerDialogTab = ListenerTab.OVERVIEW }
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
                onClick = { listenerDialogTab = ListenerTab.DEBUG }
            )
        )
    }

    val filterChipNames = remember(categories) {
        val ordered = mutableListOf("All")
        for (cat in categories) {
            if (!cat.name.equals("Other", ignoreCase = true) &&
                ordered.none { it.equals(cat.name, ignoreCase = true) }
            ) {
                ordered.add(cat.name)
            }
        }
        ordered.add("Other")
        ordered
    }

    val showYearOnCards = month == null || filterState.datePreset != DateRangePreset.SELECTED_PERIOD
    val hasActiveConstraints = filterState.hasAnyConstraint(selectedFilter)
    val activeAccountLabel = remember(filterState.paymentMethod) {
        if (filterState.paymentMethod.equals("All", ignoreCase = true)) {
            null
        } else {
            accountFilterDisplayLabel(filterState.paymentMethod)
        }
    }

    Scaffold(
        containerColor = colors.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddTransaction = true },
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // A. Dashboard Header & Hero Card
            item(key = "hero_header") {
                DashboardHeroHeader(
                    month = month,
                    dateRangeOverrideLabel = filterState.dateRangeLabel(),
                    canGoForward = (monthOffset ?: 0) < 0,
                    heroSpending = heroSpending,
                    selectedCategory = selectedFilter,
                    activeAccountFilterLabel = activeAccountLabel,
                    transactionCount = filteredExpenses.size,
                    listenerOn = listenerOn,
                    amountsHidden = amountsHidden,
                    onPreviousMonth = {
                        filterState = filterState.copy(
                            datePreset = DateRangePreset.SELECTED_PERIOD,
                            customStartDate = null,
                            customEndDate = null
                        )
                        monthOffset = (monthOffset ?: 0) - 1
                    },
                    onNextMonth = {
                        filterState = filterState.copy(
                            datePreset = DateRangePreset.SELECTED_PERIOD,
                            customStartDate = null,
                            customEndDate = null
                        )
                        monthOffset = (monthOffset ?: 0) + 1
                    },
                    onToggleAllTime = {
                        filterState = filterState.copy(
                            datePreset = DateRangePreset.SELECTED_PERIOD,
                            customStartDate = null,
                            customEndDate = null
                        )
                        monthOffset = if (monthOffset == null) 0 else null
                    },
                    onToggleHideAmounts = { ThemePreferences.toggleHideAmounts(context) },
                    onOpenListenerSettings = { listenerDialogTab = ListenerTab.OVERVIEW }
                )
            }

            // A2. Compact Monthly Card & QR Accounts Strip (tap any account or Total Card + QR to filter)
            item(key = "card_and_qr_strip") {
                CardAndQrSummaryStrip(
                    monthLabel = summaryMonthLabel,
                    cardTotals = cardTotals,
                    savingsQrTotal = savingsQrTotal,
                    combinedTotal = totalCardAndQr,
                    activeAccountFilter = filterState.paymentMethod,
                    unassignedCardCount = unassignedCardTransactions.size,
                    amountsHidden = amountsHidden,
                    onSelectAccountFilter = { tappedKey ->
                        val nextMethod = if (filterState.paymentMethod.equals(tappedKey, ignoreCase = true)) {
                            "All"
                        } else {
                            tappedKey
                        }
                        filterState = filterState.copy(paymentMethod = nextMethod)
                    },
                    onManageCards = { showManageCardsSheet = true },
                    onResolveUnassigned = {
                        pickingCardExpense = unassignedCardTransactions.firstOrNull()
                    }
                )
            }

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
                                    text = "Tap to allow logged payment, card-picker & blind-QR popups",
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

            // E. Recent Transactions Header + Search, Filter & Sort Controls
            item(key = "recent_transactions_controls") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Transactions",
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

                    TransactionSearchAndFilterBar(
                        filterState = filterState,
                        onSearchChange = { query ->
                            filterState = filterState.copy(searchQuery = query)
                        },
                        onSortChange = { sort ->
                            filterState = filterState.copy(sortOption = sort)
                        },
                        onOpenFilterSheet = { showFilterSheet = true },
                        onClearPaymentFilter = {
                            filterState = filterState.copy(paymentMethod = "All")
                        },
                        onClearTypeFilter = {
                            filterState = filterState.copy(typeFilter = TransactionTypeFilter.ALL)
                        },
                        onClearDateFilter = {
                            filterState = filterState.copy(
                                datePreset = DateRangePreset.SELECTED_PERIOD,
                                customStartDate = null,
                                customEndDate = null
                            )
                        },
                        onResetAll = {
                            selectedFilter = "All"
                            filterState = TransactionFilterState()
                        }
                    )
                }
            }

            // Transaction List or Empty State
            if (filteredExpenses.isEmpty()) {
                item(key = "empty_transactions") {
                    EmptyTransactionsCard(
                        selectedFilter = selectedFilter,
                        isAllTime = (month == null),
                        hasActiveFilters = hasActiveConstraints && expenses.isNotEmpty(),
                        onResetFilters = {
                            selectedFilter = "All"
                            filterState = TransactionFilterState()
                        },
                        onAddClick = { showAddTransaction = true }
                    )
                }
            } else {
                items(filteredExpenses, key = { it.id }) { item ->
                    ExpenseCard(
                        item = item,
                        showYear = showYearOnCards,
                        amountsHidden = amountsHidden,
                        onCategorize = { quickCategorizeExpense = item },
                        onEditDetails = { fullEditExpense = item },
                        onPickCard = { pickingCardExpense = item },
                        onDelete = { pendingDeleteExpense = item }
                    )
                }
            }
        }
    }

    // Pick Card Dialog (for ambiguous/unrecognized card taps or quick account switching)
    pickingCardExpense?.let { target ->
        PickCardDialog(
            target = target,
            cards = creditCards,
            onAssignMethod = { chosenMethod ->
                db.assignPaymentMethod(target.id, chosenMethod)
                showMessage("Account set to $chosenMethod")
            },
            onManageCards = { showManageCardsSheet = true },
            onDismiss = { pickingCardExpense = null }
        )
    }

    // Manage Credit Cards Sheet (Add, Rename, Remove without altering old records)
    if (showManageCardsSheet) {
        ManageCardsSheet(
            db = db,
            cards = creditCards,
            onCardsChanged = { msg ->
                val updatedCards = CardAccountsRegistry.getCards(context)
                creditCards = updatedCards
                // Reset account filter only if user removed the card currently being filtered
                val activeMethod = filterState.paymentMethod
                if (!activeMethod.equals("All", ignoreCase = true) &&
                    !activeMethod.equals(ACCOUNT_FILTER_TOTAL_CARD_AND_QR, ignoreCase = true) &&
                    !activeMethod.equals(CardAccountsRegistry.SAVINGS_QR_ACCOUNT, ignoreCase = true) &&
                    updatedCards.none { it.name.equals(activeMethod, ignoreCase = true) } &&
                    expenses.none { it.resolvedPaymentMethod().equals(activeMethod, ignoreCase = true) }
                ) {
                    filterState = filterState.copy(paymentMethod = "All")
                }
                showMessage(msg)
            },
            onDismiss = { showManageCardsSheet = false }
        )
    }

    // Redesigned Auto-Listener & Diagnostics Screen
    listenerDialogTab?.let { startTab ->
        AutoListenerDialog(
            db = db,
            allTransactions = expenses,
            resumeTick = resumeTick,
            initialTab = startTab,
            onEditTransaction = { target -> fullEditExpense = target },
            onDismiss = { listenerDialogTab = null }
        )
    }

    if (showAddTransaction) {
        TransactionEditorDialog(
            db = db,
            categories = categories,
            allExpenses = expenses,
            existingTransaction = null,
            defaultCategory = selectedFilter,
            defaultPaymentMethod = filterState.paymentMethod,
            onSaved = { saved ->
                val savedMonth = monthOf(saved.timestamp)
                if (monthOffset != null && month != savedMonth && filterState.datePreset == DateRangePreset.SELECTED_PERIOD) {
                    val monthsDiff = (savedMonth.year - currentMonth.year) * 12 +
                        (savedMonth.monthValue - currentMonth.monthValue)
                    monthOffset = monthsDiff
                }
                showMessage(
                    if (saved.isIncome) "Income saved" else "Expense saved"
                )
            },
            onDismiss = { showAddTransaction = false }
        )
    }

    fullEditExpense?.let { target ->
        TransactionEditorDialog(
            db = db,
            categories = categories,
            allExpenses = expenses,
            existingTransaction = target,
            onRequestDelete = { itemToDelete -> pendingDeleteExpense = itemToDelete },
            onSaved = { showMessage("Transaction updated") },
            onDismiss = { fullEditExpense = null }
        )
    }

    if (showFilterSheet) {
        TransactionFilterSheet(
            currentFilter = filterState,
            selectedCategory = selectedFilter,
            availableCategories = filterChipNames,
            availablePaymentMethods = availablePaymentMethods,
            onApply = { updatedFilter, updatedCategory ->
                filterState = updatedFilter
                selectedFilter = updatedCategory
            },
            onReset = {
                selectedFilter = "All"
                filterState = TransactionFilterState()
            },
            onDismiss = { showFilterSheet = false }
        )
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
                        message = "Deleted ${formatFintechMoney(target.amount, masked = false)} • ${target.merchant}",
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

    quickCategorizeExpense?.let { target ->
        CategorizeDialog(
            db = db,
            target = target,
            categories = categories,
            onEditDetails = {
                quickCategorizeExpense = null
                fullEditExpense = target
            },
            onDismiss = { quickCategorizeExpense = null }
        )
    }

    if (showInsights) {
        val chartTransactions = remember(expenses, creditCards) {
            expenses.filter { it.isIncome || it.isSpendingRecord(creditCards) }
        }
        InsightsDialog(
            db = db,
            expenses = chartTransactions,
            categories = categories,
            month = month ?: currentMonth,
            onDismiss = { showInsights = false }
        )
    }

    if (showCategoriesDialog) {
        CategoriesDialog(
            db = db,
            categories = categories,
            allTransactions = expenses,
            referenceMonth = month ?: currentMonth,
            initialShowAllTime = (month == null),
            onDismiss = { showCategoriesDialog = false }
        )
    }
}
