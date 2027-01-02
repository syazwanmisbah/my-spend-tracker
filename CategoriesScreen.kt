package com.personal.spendtracker

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class CategoryUsageTab(val label: String) {
    ALL("All"),
    IN_USE("In Use"),
    UNUSED("Unused")
}

private enum class CategorySpendScope {
    SELECTED_MONTH,
    ALL_TIME
}

private data class CategoryStats(
    val item: CategoryItem,
    val displayedExpenseSpend: Double,
    val displayedIncomeTotal: Double,
    val displayedTxCount: Int,
    val allTimeTxCount: Int,
    val tripTxCount: Int
) {
    val isSystemOther: Boolean
        get() = item.name.equals("Other", ignoreCase = true)

    val isUnused: Boolean
        get() = !isSystemOther && allTimeTxCount == 0
}

/**
 * Alias matching AppNavigationShell's CategoriesDialog invocation.
 */
@Composable
fun CategoriesDialog(
    db: ExpenseDb,
    categories: List<CategoryItem>,
    allTransactions: List<Expense>,
    referenceMonth: YearMonth = YearMonth.now(),
    initialShowAllTime: Boolean = false,
    onDismiss: () -> Unit
) {
    CategoriesManagementDialog(
        db = db,
        categories = categories,
        allTransactions = allTransactions,
        referenceMonth = referenceMonth,
        initialShowAllTime = initialShowAllTime,
        onDismiss = onDismiss
    )
}

/**
 * Full-screen Categories Management dialog launched from Home Dashboard or Settings.
 */
@Composable
fun CategoriesManagementDialog(
    db: ExpenseDb,
    categories: List<CategoryItem>,
    allTransactions: List<Expense>,
    referenceMonth: YearMonth = YearMonth.now(),
    initialShowAllTime: Boolean = false,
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
            CategoriesManagementScreen(
                db = db,
                categories = categories,
                allTransactions = allTransactions,
                referenceMonth = referenceMonth,
                initialShowAllTime = initialShowAllTime,
                onClose = onDismiss
            )
        }
    }
}

/**
 * Modern Fintech Categories Management Screen.
 * Everyday spend totals strictly exclude trip records (`!it.isTripRecord`), while all-time usage counts
 * still check trip records so categories used on trips are never misclassified as Unused.
 */
@Composable
fun CategoriesManagementScreen(
    db: ExpenseDb,
    categories: List<CategoryItem>,
    allTransactions: List<Expense>,
    referenceMonth: YearMonth = YearMonth.now(),
    initialShowAllTime: Boolean = false,
    onClose: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val colors = SpendTheme.colors
    val spacing = SpendTheme.spacing
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val amountsHidden = ThemePreferences.hideAmounts
    val creditCards = remember(CardAccountsRegistry.revision) {
        CardAccountsRegistry.getCards(context)
    }

    var usageTab by remember { mutableStateOf(CategoryUsageTab.ALL) }
    var spendScope by remember(initialShowAllTime) {
        mutableStateOf(
            if (initialShowAllTime) CategorySpendScope.ALL_TIME else CategorySpendScope.SELECTED_MONTH
        )
    }

    var showCreateSheet by remember { mutableStateOf(false) }
    var editingCategory by remember { mutableStateOf<CategoryStats?>(null) }
    var pendingDeleteSingle by remember { mutableStateOf<CategoryStats?>(null) }
    var showBatchDeleteUnusedConfirm by remember { mutableStateOf(false) }

    fun showToast(msg: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    val monthFormatted = remember(referenceMonth) {
        referenceMonth.format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.US))
    }

    val categoryStatsList = remember(categories, allTransactions, spendScope, referenceMonth, creditCards) {
        val allTimeCounts = allTransactions
            .groupBy { it.category.trim().lowercase(Locale.US) }
            .mapValues { it.value.size }

        val tripCounts = allTransactions
            .filter { it.isTripRecord }
            .groupBy { it.category.trim().lowercase(Locale.US) }
            .mapValues { it.value.size }

        // Everyday-only transactions for displayed category spend totals
        val everydayTransactions = allTransactions.filter { !it.isTripRecord }
        val scopedTransactions = if (spendScope == CategorySpendScope.ALL_TIME) {
            everydayTransactions
        } else {
            everydayTransactions.filter { monthOf(it.timestamp) == referenceMonth }
        }
        val scopedByCat = scopedTransactions.groupBy { it.category.trim().lowercase(Locale.US) }

        categories.map { cat ->
            val key = cat.name.trim().lowercase(Locale.US)
            val catScoped = scopedByCat[key].orEmpty()
            val expenseSum = catScoped.filter { it.isEverydaySpendingRecord(creditCards) }.sumOf { it.amount }
            val incomeSum = catScoped.filter { it.isIncome }.sumOf { it.amount }
            CategoryStats(
                item = cat,
                displayedExpenseSpend = expenseSum,
                displayedIncomeTotal = incomeSum,
                displayedTxCount = catScoped.size,
                allTimeTxCount = allTimeCounts[key] ?: 0,
                tripTxCount = tripCounts[key] ?: 0
            )
        }
    }

    val totalDisplayedSpend = remember(categoryStatsList) {
        categoryStatsList.sumOf { it.displayedExpenseSpend }
    }
    val maxCategorySpend = remember(categoryStatsList) {
        (categoryStatsList.maxOfOrNull { it.displayedExpenseSpend } ?: 0.0).coerceAtLeast(0.01)
    }

    val unusedStats = remember(categoryStatsList) {
        categoryStatsList.filter { it.isUnused }
    }
    val inUseCount = remember(categoryStatsList, unusedStats) {
        categoryStatsList.size - unusedStats.size
    }

    val visibleCategories = remember(categoryStatsList, usageTab) {
        val filtered = when (usageTab) {
            CategoryUsageTab.ALL -> categoryStatsList
            CategoryUsageTab.IN_USE -> categoryStatsList.filter { !it.isUnused }
            CategoryUsageTab.UNUSED -> unusedStats
        }
        filtered.sortedWith(
            compareByDescending<CategoryStats> { it.item.pinned }
                .thenBy { if (it.isSystemOther) 1 else 0 }
                .thenByDescending { it.displayedExpenseSpend }
                .thenByDescending { it.allTimeTxCount }
                .thenBy { it.item.id }
        )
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
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showCreateSheet = true },
                shape = RoundedCornerShape(18.dp),
                containerColor = colors.brandPrimary,
                contentColor = colors.onBrandPrimary,
                icon = {
                    Icon(
                        imageVector = SpendIcons.Plus,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                },
                text = {
                    Text(
                        text = "New Category",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
            )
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
                            text = "Categories",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "Customise icons, colours & notification pins",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                    }
                }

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
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = spacing.screenHorizontal,
                    end = spacing.screenHorizontal,
                    top = 4.dp,
                    bottom = 96.dp
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "categories_hero") {
                    CategoriesHeroSummaryCard(
                        totalSpend = totalDisplayedSpend,
                        totalCategories = categoryStatsList.size,
                        activeCount = inUseCount,
                        unusedCount = unusedStats.size,
                        monthLabel = monthFormatted,
                        spendScope = spendScope,
                        amountsHidden = amountsHidden,
                        onChangeScope = { spendScope = it }
                    )
                }

                item(key = "categories_filter_bar") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(
                            shape = RoundedCornerShape(SpendRadius.pill),
                            color = colors.surfaceCard,
                            border = BorderStroke(1.dp, colors.cardBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                val tabCounts = listOf(
                                    CategoryUsageTab.ALL to categoryStatsList.size,
                                    CategoryUsageTab.IN_USE to inUseCount,
                                    CategoryUsageTab.UNUSED to unusedStats.size
                                )
                                tabCounts.forEach { (tab, count) ->
                                    val selected = usageTab == tab
                                    Surface(
                                        shape = RoundedCornerShape(SpendRadius.pill),
                                        color = if (selected) colors.brandPrimary else Color.Transparent,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(SpendRadius.pill))
                                            .clickable { usageTab = tab }
                                    ) {
                                        Text(
                                            text = "${tab.label} ($count)",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (selected) colors.onBrandPrimary else colors.textSecondary,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.padding(vertical = 9.dp, horizontal = 6.dp)
                                        )
                                    }
                                }
                            }
                        }

                        if (unusedStats.isNotEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(SpendRadius.md),
                                color = colors.surfaceCard,
                                border = BorderStroke(1.dp, colors.cardBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${unusedStats.size} unused ${if (unusedStats.size == 1) "category" else "categories"}",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.textPrimary
                                        )
                                        Text(
                                            text = "0 transactions across everyday & travel records",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textSecondary
                                        )
                                    }

                                    Surface(
                                        shape = RoundedCornerShape(SpendRadius.pill),
                                        color = colors.dangerContainer,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(SpendRadius.pill))
                                            .clickable { showBatchDeleteUnusedConfirm = true }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Icon(
                                                imageVector = SpendIcons.Trash,
                                                contentDescription = null,
                                                tint = colors.danger,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = "Clean Up",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = colors.danger
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (visibleCategories.isEmpty()) {
                    item(key = "empty_categories_tab") {
                        FintechSurfaceCard(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(vertical = 28.dp, horizontal = 20.dp)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(colors.surfaceSubtle),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = SpendIcons.Check,
                                        contentDescription = null,
                                        tint = colors.success,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                Text(
                                    text = if (usageTab == CategoryUsageTab.UNUSED) {
                                        "No unused categories"
                                    } else {
                                        "No categories in this view"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = if (usageTab == CategoryUsageTab.UNUSED) {
                                        "Every category in your list is active and organised."
                                    } else {
                                        "Tap New Category below to add a custom category."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                } else {
                    items(visibleCategories, key = { it.item.id }) { stats ->
                        CategoryManagementCard(
                            stats = stats,
                            totalDisplayedSpend = totalDisplayedSpend,
                            maxCategorySpend = maxCategorySpend,
                            amountsHidden = amountsHidden,
                            onEdit = { editingCategory = stats },
                            onTogglePin = {
                                db.togglePinCategory(stats.item.id, stats.item.pinned)
                                showToast(
                                    if (stats.item.pinned) "Unpinned ${stats.item.name}"
                                    else "Pinned ${stats.item.name} to quick notifications"
                                )
                            },
                            onDeleteUnused = { pendingDeleteSingle = stats }
                        )
                    }
                }
            }
        }
    }

    if (showCreateSheet) {
        CategoryEditorSheet(
            db = db,
            existingStats = null,
            onSaved = { msg ->
                showCreateSheet = false
                showToast(msg)
            },
            onRequestDelete = null,
            onDismiss = { showCreateSheet = false }
        )
    }

    editingCategory?.let { targetStats ->
        CategoryEditorSheet(
            db = db,
            existingStats = targetStats,
            onSaved = { msg ->
                editingCategory = null
                showToast(msg)
            },
            onRequestDelete = {
                editingCategory = null
                pendingDeleteSingle = targetStats
            },
            onDismiss = { editingCategory = null }
        )
    }

    pendingDeleteSingle?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteSingle = null },
            containerColor = colors.surfaceCard,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = {
                Text(
                    if (target.isUnused) "Delete Unused Category?"
                    else "Delete '${target.item.name}'?"
                )
            },
            text = {
                Text(
                    if (target.isUnused) {
                        "'${target.item.name}' has 0 transactions and can be removed safely."
                    } else {
                        "'${target.item.name}' is currently used by ${target.allTimeTxCount} ${if (target.allTimeTxCount == 1) "transaction" else "transactions"}. Deleting it moves those entries to 'Other'."
                    }
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.dangerSolid,
                        contentColor = colors.onDangerSolid
                    ),
                    onClick = {
                        val name = target.item.name
                        if (target.isUnused) {
                            db.deleteUnusedCategories(listOf(name))
                        } else {
                            db.deleteCategory(name)
                        }
                        pendingDeleteSingle = null
                        showToast("Deleted '$name'")
                    }
                ) {
                    Text(
                        text = if (target.isUnused) "Delete" else "Move to Other & Delete",
                        color = colors.onDangerSolid
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteSingle = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showBatchDeleteUnusedConfirm && unusedStats.isNotEmpty()) {
        val namesPreview = remember(unusedStats) {
            unusedStats.joinToString(", ") { it.item.name }
        }
        AlertDialog(
            onDismissRequest = { showBatchDeleteUnusedConfirm = false },
            containerColor = colors.surfaceCard,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = {
                Text("Delete ${unusedStats.size} Unused ${if (unusedStats.size == 1) "Category" else "Categories"}?")
            },
            text = {
                Text(
                    "Remove unused categories with 0 transactions: $namesPreview?\n\nActive categories and 'Other' are never touched."
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.dangerSolid,
                        contentColor = colors.onDangerSolid
                    ),
                    onClick = {
                        val count = db.deleteUnusedCategories(unusedStats.map { it.item.name })
                        showBatchDeleteUnusedConfirm = false
                        if (usageTab == CategoryUsageTab.UNUSED) {
                            usageTab = CategoryUsageTab.ALL
                        }
                        showToast("Removed $count unused ${if (count == 1) "category" else "categories"}")
                    }
                ) {
                    Text("Delete Unused", color = colors.onDangerSolid)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteUnusedConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun CategoriesHeroSummaryCard(
    totalSpend: Double,
    totalCategories: Int,
    activeCount: Int,
    unusedCount: Int,
    monthLabel: String,
    spendScope: CategorySpendScope,
    amountsHidden: Boolean,
    onChangeScope: (CategorySpendScope) -> Unit
) {
    val colors = SpendTheme.colors

    FintechHeroCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "EVERYDAY CATEGORY SPENDING",
                style = MaterialTheme.typography.labelMedium,
                color = colors.onHeroSecondary
            )

            Surface(
                shape = RoundedCornerShape(SpendRadius.pill),
                color = Color.White.copy(alpha = 0.16f)
            ) {
                Row(modifier = Modifier.padding(3.dp)) {
                    val options = listOf(
                        CategorySpendScope.SELECTED_MONTH to monthLabel,
                        CategorySpendScope.ALL_TIME to "All Time"
                    )
                    options.forEach { (scopeOpt, label) ->
                        val selected = spendScope == scopeOpt
                        Surface(
                            shape = RoundedCornerShape(SpendRadius.pill),
                            color = if (selected) Color.White else Color.Transparent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(SpendRadius.pill))
                                .clickable { onChangeScope(scopeOpt) }
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (selected) BrandPalette.DeepPurple else colors.onHeroPrimary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = formatFintechMoney(totalSpend, masked = amountsHidden),
            style = MaterialTheme.typography.displayLarge,
            color = colors.onHeroPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            HeroMiniStatPill(
                modifier = Modifier.weight(1f),
                label = "Total",
                value = "$totalCategories"
            )
            HeroMiniStatPill(
                modifier = Modifier.weight(1f),
                label = "In Use",
                value = "$activeCount"
            )
            HeroMiniStatPill(
                modifier = Modifier.weight(1f),
                label = "Unused",
                value = "$unusedCount"
            )
        }
    }
}

@Composable
private fun HeroMiniStatPill(
    modifier: Modifier = Modifier,
    label: String,
    value: String
) {
    val colors = SpendTheme.colors
    Surface(
        shape = RoundedCornerShape(SpendRadius.md),
        color = Color.White.copy(alpha = 0.13f),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onHeroSecondary
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = colors.onHeroPrimary
            )
        }
    }
}

@Composable
private fun CategoryManagementCard(
    stats: CategoryStats,
    totalDisplayedSpend: Double,
    maxCategorySpend: Double,
    amountsHidden: Boolean,
    onEdit: () -> Unit,
    onTogglePin: () -> Unit,
    onDeleteUnused: () -> Unit
) {
    val colors = SpendTheme.colors
    val cat = stats.item
    val visual = CategoryPalette.resolve(
        categoryName = cat.name,
        isDark = colors.isDark,
        explicitHex = cat.colorHex
    )
    val iconVector = SpendIcons.forCategory(
        categoryName = cat.name,
        explicitKey = cat.iconKey
    )
    val sharePct = if (totalDisplayedSpend > 0.0 && stats.displayedExpenseSpend > 0.0) {
        (stats.displayedExpenseSpend / totalDisplayedSpend) * 100.0
    } else 0.0

    Surface(
        shape = RoundedCornerShape(SpendRadius.card),
        color = colors.surfaceCard,
        border = BorderStroke(1.dp, colors.cardBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(SpendRadius.card))
            .clickable { onEdit() }
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(visual.container),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = iconVector,
                        contentDescription = cat.name,
                        tint = visual.tint,
                        modifier = Modifier.size(22.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = cat.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        if (cat.pinned) {
                            Surface(
                                shape = RoundedCornerShape(SpendRadius.xs),
                                color = colors.accentLavender
                            ) {
                                Text(
                                    text = "★ Pin",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.brandPrimary,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }

                        if (stats.isUnused) {
                            Surface(
                                shape = RoundedCornerShape(SpendRadius.xs),
                                color = colors.surfaceSubtle,
                                border = BorderStroke(1.dp, colors.cardBorder)
                            ) {
                                Text(
                                    text = "Unused",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    val subtitle = when {
                        stats.isUnused -> "No transactions • Tap to edit or delete"
                        stats.displayedTxCount == 0 && stats.tripTxCount > 0 ->
                            "0 everyday in period • ${stats.tripTxCount} trip tx"
                        stats.displayedTxCount == 0 && stats.allTimeTxCount > 0 ->
                            "0 in period • ${stats.allTimeTxCount} all-time tx"
                        stats.displayedExpenseSpend <= 0.0 && stats.displayedIncomeTotal > 0.0 ->
                            "Income: ${formatFintechMoney(stats.displayedIncomeTotal, amountsHidden)} • ${stats.displayedTxCount} tx"
                        !amountsHidden && sharePct > 0.0 ->
                            String.format(Locale.US, "%.1f%% of everyday • %d tx", sharePct, stats.displayedTxCount)
                        else ->
                            "${stats.displayedTxCount} everyday ${if (stats.displayedTxCount == 1) "transaction" else "transactions"}"
                    }

                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = formatFintechMoney(stats.displayedExpenseSpend, masked = amountsHidden),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (stats.displayedExpenseSpend > 0.0) colors.textPrimary else colors.textSecondary
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        IconButton(
                            onClick = onTogglePin,
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                imageVector = SpendIcons.Star,
                                contentDescription = if (cat.pinned) "Unpin category" else "Pin category",
                                tint = if (cat.pinned) colors.brandSecondary else colors.textSecondary.copy(alpha = 0.6f),
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        IconButton(
                            onClick = onEdit,
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                imageVector = SpendIcons.Edit,
                                contentDescription = "Edit category",
                                tint = colors.textSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        if (stats.isUnused) {
                            IconButton(
                                onClick = onDeleteUnused,
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(
                                    imageVector = SpendIcons.Trash,
                                    contentDescription = "Delete unused category",
                                    tint = colors.danger,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (stats.displayedExpenseSpend > 0.0) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(SpendRadius.pill))
                        .background(colors.progressTrack)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth((stats.displayedExpenseSpend / maxCategorySpend).coerceIn(0.03, 1.0).toFloat())
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(SpendRadius.pill))
                            .background(visual.tint)
                    )
                }
            }
        }
    }
}

/**
 * Add / Edit Category Modal Bottom Sheet (Live Preview, Name, 12 Colours, 18 Icons, Pin & Delete)
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CategoryEditorSheet(
    db: ExpenseDb,
    existingStats: CategoryStats?,
    onSaved: (String) -> Unit,
    onRequestDelete: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val colors = SpendTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val existing = existingStats?.item
    val isEditing = existing != null
    val isSystemOther = existingStats?.isSystemOther == true

    var nameText by remember(existing) {
        mutableStateOf(existing?.name ?: "")
    }
    var selectedColorHex by remember(existing) {
        mutableStateOf(
            existing?.colorHex?.takeIf { it.isNotBlank() }
                ?: existing?.let { CategoryPalette.defaultHexFor(it.name) }
                ?: CategoryPalette.Presets[1].hex
        )
    }
    var selectedIconKey by remember(existing) {
        mutableStateOf(
            existing?.iconKey?.takeIf { it.isNotBlank() }
                ?: existing?.let { SpendIcons.defaultKeyFor(it.name) }
                ?: "tag"
        )
    }
    var pinned by remember(existing) {
        mutableStateOf(existing?.pinned ?: false)
    }
    var errorText by remember { mutableStateOf<String?>(null) }

    val previewVisual = CategoryPalette.resolve(
        categoryName = nameText.ifBlank { "Preview" },
        isDark = colors.isDark,
        explicitHex = selectedColorHex
    )
    val previewIcon = SpendIcons.forCategory(
        categoryName = nameText.ifBlank { "Preview" },
        explicitKey = selectedIconKey
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surfaceCard,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isEditing) "Edit Category" else "New Category",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )

                if (isEditing && !isSystemOther && onRequestDelete != null) {
                    TextButton(onClick = onRequestDelete) {
                        Icon(
                            imageVector = SpendIcons.Trash,
                            contentDescription = null,
                            tint = colors.danger,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (existingStats?.isUnused == true) "Delete" else "Remove",
                            color = colors.danger
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(SpendRadius.card),
                color = colors.surfaceSubtle,
                border = BorderStroke(1.dp, colors.cardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(15.dp))
                                .background(previewVisual.container),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = previewIcon,
                                contentDescription = null,
                                tint = previewVisual.tint,
                                modifier = Modifier.size(24.dp)
                            )
                        }

                        Column {
                            Text(
                                text = nameText.trim().ifBlank { "Category Preview" },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Live badge & transaction appearance",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(SpendRadius.xs),
                        color = previewVisual.container
                    ) {
                        Text(
                            text = nameText.trim().ifBlank { "Preview" },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = previewVisual.tint,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Category Name",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textPrimary
                )
                OutlinedTextField(
                    value = nameText,
                    onValueChange = {
                        nameText = it
                        errorText = null
                    },
                    enabled = !isSystemOther,
                    placeholder = { Text("e.g. Coffee, Subscriptions, Pets") },
                    singleLine = true,
                    isError = errorText != null,
                    shape = RoundedCornerShape(SpendRadius.md),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.fillMaxWidth()
                )
                if (isSystemOther) {
                    Text(
                        text = "'Other' is the system fallback category; its icon and colour can still be customised.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                } else if (errorText != null) {
                    Text(
                        text = errorText!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.danger
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Category Colour",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textPrimary
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CategoryPalette.Presets.forEach { preset ->
                        val isSelected = selectedColorHex.equals(preset.hex, ignoreCase = true)
                        val swatchColor = preset.visual(colors.isDark).tint
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(swatchColor)
                                .border(
                                    width = if (isSelected) 2.dp else 1.dp,
                                    color = if (isSelected) colors.textPrimary else colors.cardBorder,
                                    shape = CircleShape
                                )
                                .clickable { selectedColorHex = preset.hex },
                            contentAlignment = Alignment.Center
                        ) {
                            if (isSelected) {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.34f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = SpendIcons.Check,
                                        contentDescription = preset.label,
                                        tint = Color.White,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Category Icon",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textPrimary
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SpendIcons.CategoryIconOptions.forEach { opt ->
                        val isSelected = selectedIconKey.equals(opt.key, ignoreCase = true)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) previewVisual.container else colors.surfaceSubtle,
                            border = if (isSelected) {
                                BorderStroke(1.5.dp, previewVisual.tint)
                            } else {
                                BorderStroke(1.dp, colors.cardBorder)
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { selectedIconKey = opt.key }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = opt.icon,
                                    contentDescription = opt.label,
                                    tint = if (isSelected) previewVisual.tint else colors.textSecondary,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                        }
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(SpendRadius.md),
                color = colors.surfaceSubtle,
                border = BorderStroke(1.dp, colors.cardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Pin to Payment Notifications (★)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "Top 2 pinned categories appear as 1-tap notification buttons",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                    }
                    Switch(
                        checked = pinned,
                        onCheckedChange = { pinned = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = colors.onBrandPrimary,
                            checkedTrackColor = colors.brandPrimary,
                            uncheckedThumbColor = colors.textSecondary,
                            uncheckedTrackColor = colors.surfaceCard,
                            uncheckedBorderColor = colors.cardBorder
                        )
                    )
                }
            }

            Button(
                onClick = {
                    val result = if (isEditing && existing != null) {
                        db.updateCategoryDetails(
                            categoryId = existing.id,
                            rawNewName = nameText,
                            iconKey = selectedIconKey,
                            colorHex = selectedColorHex,
                            pinned = pinned
                        )
                    } else {
                        db.addCustomCategory(
                            rawName = nameText,
                            iconKey = selectedIconKey,
                            colorHex = selectedColorHex,
                            pinned = pinned
                        )
                    }

                    when (result) {
                        CategorySaveResult.SUCCESS -> {
                            onSaved(if (isEditing) "Category updated" else "Category added")
                        }
                        CategorySaveResult.DUPLICATE_NAME -> {
                            errorText = "A category with this name already exists."
                        }
                        CategorySaveResult.INVALID_NAME -> {
                            errorText = "Enter a valid category name."
                        }
                    }
                },
                shape = RoundedCornerShape(SpendRadius.md),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.brandPrimary,
                    contentColor = colors.onBrandPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                Icon(
                    imageVector = SpendIcons.Check,
                    contentDescription = null,
                    tint = colors.onBrandPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isEditing) "Save Changes" else "Create Category",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.onBrandPrimary
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
