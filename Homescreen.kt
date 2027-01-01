package com.personal.spendtracker

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

fun monthOf(timestamp: Long): YearMonth =
    YearMonth.from(Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()))

/**
 * Backward-compatible entry wrapper delegating to the 4-tab AppNavigationShell.
 */
@Composable
fun HomeScreen(db: ExpenseDb, resumeTick: Int, initialPickExpenseId: Long) {
    var pendingPickCatId by remember(initialPickExpenseId) { mutableStateOf(initialPickExpenseId) }
    AppNavigationShell(
        db = db,
        resumeTick = resumeTick,
        initialPickCategoryExpenseId = pendingPickCatId,
        onConsumeDeepLinkIds = { pendingPickCatId = -1L }
    )
}

/**
 * Home Dashboard Tab Content rendered inside AppNavigationShell.
 */
@Composable
fun HomeTabContent(
    expenses: List<Expense>,
    categories: List<CategoryItem>,
    creditCards: List<CreditCardAccount>,
    filterChipNames: List<String>,
    selectedFilter: String,
    filterState: TransactionFilterState,
    month: YearMonth?,
    currentMonth: YearMonth,
    monthOffset: Int?,
    listenerOn: Boolean,
    notifPermOn: Boolean,
    listState: LazyListState,
    onChangeMonthOffset: (Int?) -> Unit,
    onChangeCategoryFilter: (String) -> Unit,
    onChangeFilterState: (TransactionFilterState) -> Unit,
    onResetAllFilters: () -> Unit,
    onRequestNotifPermission: () -> Unit,
    onOpenFilterSheet: () -> Unit,
    onOpenAddTransaction: () -> Unit,
    onOpenQuickCategorize: (Expense) -> Unit,
    onOpenFullEdit: (Expense) -> Unit,
    onOpenPickCard: (Expense) -> Unit,
    onOpenDelete: (Expense) -> Unit,
    onOpenManageCards: () -> Unit,
    onOpenListener: (ListenerTab) -> Unit,
    onOpenCategories: () -> Unit,
    onOpenReportsTab: () -> Unit,
    onOpenBackupRestore: () -> Unit,
    onOpenCsvExport: () -> Unit
) {
    val context = LocalContext.current
    val colors = SpendTheme.colors
    val spacing = SpendTheme.spacing
    val amountsHidden = ThemePreferences.hideAmounts

    // Monthly Card & QR Account Totals — computed for the selected month before list filters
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

    // Period-level transactions for Financial Overview cards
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

    // Monthly budget usage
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

    val quickActions = remember(listenerOn) {
        listOf(
            QuickActionSpec(
                label = "Listener",
                icon = SpendIcons.Radar,
                statusDotColor = if (listenerOn) BrandPalette.Success else BrandPalette.Danger,
                onClick = { onOpenListener(ListenerTab.OVERVIEW) }
            ),
            QuickActionSpec(
                label = "Categories",
                icon = SpendIcons.Grid,
                onClick = onOpenCategories
            ),
            QuickActionSpec(
                label = "Budget & Chart",
                icon = SpendIcons.BarChart,
                onClick = onOpenReportsTab
            ),
            QuickActionSpec(
                label = "Backup & Restore",
                icon = SpendIcons.CloudUpload,
                onClick = onOpenBackupRestore
            ),
            QuickActionSpec(
                label = "CSV Export",
                icon = SpendIcons.FileExport,
                onClick = onOpenCsvExport
            ),
            QuickActionSpec(
                label = "Debug",
                icon = SpendIcons.Terminal,
                onClick = { onOpenListener(ListenerTab.DEBUG) }
            )
        )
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

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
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
                onPreviousMonth = { onChangeMonthOffset((monthOffset ?: 0) - 1) },
                onNextMonth = { onChangeMonthOffset((monthOffset ?: 0) + 1) },
                onToggleAllTime = { onChangeMonthOffset(if (monthOffset == null) 0 else null) },
                onToggleHideAmounts = { ThemePreferences.toggleHideAmounts(context) },
                onOpenListenerSettings = { onOpenListener(ListenerTab.OVERVIEW) }
            )
        }

        // A2. Compact Monthly Card & QR Accounts Strip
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
                    onChangeFilterState(filterState.copy(paymentMethod = nextMethod))
                },
                onManageCards = onOpenManageCards,
                onResolveUnassigned = {
                    unassignedCardTransactions.firstOrNull()?.let { onOpenPickCard(it) }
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
                        .clickable { onRequestNotifPermission() }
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

        // B. Financial Overview Grid (Budget tile jumps directly to Reports tab)
        item(key = "financial_overview") {
            FinancialOverviewGrid(
                totalIncome = periodIncome,
                totalExpenses = periodExpenses,
                monthlyBudgetTotal = monthlyBudgetTotal,
                monthlyBudgetSpent = monthlyBudgetSpent,
                amountsHidden = amountsHidden,
                isAllTimeMode = (month == null),
                onOpenBudget = onOpenReportsTab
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
                            modifier = Modifier.clickable { onChangeCategoryFilter("All") }
                        )
                    }
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(filterChipNames, key = { it }) { catName ->
                        CategoryChip(
                            label = catName,
                            selected = selectedFilter.equals(catName, ignoreCase = true),
                            onClick = { onChangeCategoryFilter(catName) }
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
                        onChangeFilterState(filterState.copy(searchQuery = query))
                    },
                    onSortChange = { sort ->
                        onChangeFilterState(filterState.copy(sortOption = sort))
                    },
                    onOpenFilterSheet = onOpenFilterSheet,
                    onClearPaymentFilter = {
                        onChangeFilterState(filterState.copy(paymentMethod = "All"))
                    },
                    onClearTypeFilter = {
                        onChangeFilterState(filterState.copy(typeFilter = TransactionTypeFilter.ALL))
                    },
                    onClearDateFilter = {
                        onChangeFilterState(
                            filterState.copy(
                                datePreset = DateRangePreset.SELECTED_PERIOD,
                                customStartDate = null,
                                customEndDate = null
                            )
                        )
                    },
                    onResetAll = onResetAllFilters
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
                    onResetFilters = onResetAllFilters,
                    onAddClick = onOpenAddTransaction
                )
            }
        } else {
            items(filteredExpenses, key = { it.id }) { item ->
                ExpenseCard(
                    item = item,
                    showYear = showYearOnCards,
                    amountsHidden = amountsHidden,
                    onCategorize = { onOpenQuickCategorize(item) },
                    onEditDetails = { onOpenFullEdit(item) },
                    onPickCard = { onOpenPickCard(item) },
                    onDelete = { onOpenDelete(item) }
                )
            }
        }
    }
}
