package com.personal.spendtracker

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.Year
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.sqrt

enum class AnalyticsTimeframe(val label: String) {
    WEEKLY("Weekly"),
    MONTHLY("Monthly"),
    YEARLY("Yearly"),
    ALL_TIME("All Time")
}

private enum class MonthlyTrendView(val label: String) {
    SIX_MONTHS("6-Month Trend"),
    DAILY_PACE("Daily Pace")
}

private data class CategorySpendSlice(
    val name: String,
    val amount: Double,
    val percentage: Double,
    val count: Int,
    val color: Color,
    val containerColor: Color
)

private data class CashFlowBucket(
    val shortLabel: String,
    val detailLabel: String,
    val income: Double,
    val expense: Double
)

private data class TrendPoint(
    val shortLabel: String,
    val detailLabel: String,
    val amount: Double
)

private val ChartFallbackColorsLight = listOf(
    Color(0xFF5425B8),
    Color(0xFF773BEE),
    Color(0xFFEA580C),
    Color(0xFF2563EB),
    Color(0xFF16A34A),
    Color(0xFFD97706),
    Color(0xFFDB2777),
    Color(0xFFE11D48),
    Color(0xFF0D9488),
    Color(0xFF0284C7)
)

private val ChartFallbackColorsDark = listOf(
    Color(0xFFA78BFA),
    Color(0xFFC4B5FD),
    Color(0xFFFB923C),
    Color(0xFF60A5FA),
    Color(0xFF4ADE80),
    Color(0xFFFBBF24),
    Color(0xFFF472B6),
    Color(0xFFFB7185),
    Color(0xFF2DD4BF),
    Color(0xFF38BDF8)
)

/**
 * Full-screen dialog wrapper used when opened as a standalone modal.
 */
@Composable
fun InsightsDialog(
    db: ExpenseDb,
    expenses: List<Expense>,
    categories: List<CategoryItem>,
    month: YearMonth,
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
            BudgetAnalyticsScreen(
                db = db,
                allTransactions = expenses,
                categories = categories,
                initialMonth = month,
                onClose = onDismiss
            )
        }
    }
}

/**
 * Dedicated Budget & Analytics screen (reusable both as the Reports tab and a full-screen modal).
 */
@Composable
fun BudgetAnalyticsScreen(
    db: ExpenseDb,
    allTransactions: List<Expense>,
    categories: List<CategoryItem>,
    initialMonth: YearMonth = YearMonth.now(),
    onClose: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val colors = SpendTheme.colors
    val spacing = SpendTheme.spacing
    val zone = remember { ZoneId.systemDefault() }
    val today = remember { LocalDate.now(zone) }
    val currentMonth = remember { YearMonth.now(zone) }
    val amountsHidden = ThemePreferences.hideAmounts

    var timeframe by remember { mutableStateOf(AnalyticsTimeframe.MONTHLY) }
    var weekOffset by remember { mutableStateOf(0) }
    var monthOffset by remember(initialMonth) {
        mutableStateOf(
            (initialMonth.year - currentMonth.year) * 12 +
                (initialMonth.monthValue - currentMonth.monthValue)
        )
    }
    var yearOffset by remember(initialMonth) {
        mutableStateOf(initialMonth.year - currentMonth.year)
    }
    var monthlyTrendView by remember { mutableStateOf(MonthlyTrendView.SIX_MONTHS) }
    var budgetTarget by remember { mutableStateOf<CategoryItem?>(null) }

    val selectedWeekStart = remember(today, weekOffset) {
        today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusWeeks(weekOffset.toLong())
    }
    val selectedWeekEnd = remember(selectedWeekStart) { selectedWeekStart.plusDays(6) }
    val selectedMonth = remember(currentMonth, monthOffset) {
        currentMonth.plusMonths(monthOffset.toLong())
    }
    val selectedYear = remember(today, yearOffset) { today.year + yearOffset }

    val periodLabel = remember(timeframe, selectedWeekStart, selectedWeekEnd, selectedMonth, selectedYear, allTransactions) {
        val dayMonthFmt = DateTimeFormatter.ofPattern("dd MMM", Locale.US)
        val dayMonthYearFmt = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.US)
        val monthYearFmt = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)
        when (timeframe) {
            AnalyticsTimeframe.WEEKLY -> {
                if (selectedWeekStart.year == selectedWeekEnd.year) {
                    "${selectedWeekStart.format(dayMonthFmt)} – ${selectedWeekEnd.format(dayMonthYearFmt)}"
                } else {
                    "${selectedWeekStart.format(dayMonthYearFmt)} – ${selectedWeekEnd.format(dayMonthYearFmt)}"
                }
            }
            AnalyticsTimeframe.MONTHLY -> selectedMonth.format(monthYearFmt)
            AnalyticsTimeframe.YEARLY -> selectedYear.toString()
            AnalyticsTimeframe.ALL_TIME -> {
                if (allTransactions.isEmpty()) {
                    "All Time"
                } else {
                    val minDate = Instant.ofEpochMilli(allTransactions.minOf { it.timestamp })
                        .atZone(zone)
                        .toLocalDate()
                    "${minDate.format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.US))} – Present"
                }
            }
        }
    }

    val canNavigateNext = when (timeframe) {
        AnalyticsTimeframe.WEEKLY -> weekOffset < 0
        AnalyticsTimeframe.MONTHLY -> monthOffset < 0
        AnalyticsTimeframe.YEARLY -> yearOffset < 0
        AnalyticsTimeframe.ALL_TIME -> false
    }

    val periodTransactions = remember(
        allTransactions,
        timeframe,
        selectedWeekStart,
        selectedWeekEnd,
        selectedMonth,
        selectedYear
    ) {
        when (timeframe) {
            AnalyticsTimeframe.WEEKLY -> {
                val startMs = selectedWeekStart.atStartOfDay(zone).toInstant().toEpochMilli()
                val endMs = selectedWeekEnd.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
                allTransactions.filter { it.timestamp in startMs..endMs }
            }
            AnalyticsTimeframe.MONTHLY -> {
                allTransactions.filter { monthOf(it.timestamp) == selectedMonth }
            }
            AnalyticsTimeframe.YEARLY -> {
                allTransactions.filter {
                    Instant.ofEpochMilli(it.timestamp).atZone(zone).year == selectedYear
                }
            }
            AnalyticsTimeframe.ALL_TIME -> allTransactions
        }
    }

    val periodExpensesList = remember(periodTransactions) {
        periodTransactions.filter { !it.isIncome }
    }
    val periodIncomeTotal = remember(periodTransactions) {
        periodTransactions.filter { it.isIncome }.sumOf { it.amount }
    }
    val periodExpenseTotal = remember(periodExpensesList) {
        periodExpensesList.sumOf { it.amount }
    }
    val expenseTxCount = periodExpensesList.size

    val elapsedDaysInPeriod = remember(
        timeframe,
        weekOffset,
        selectedWeekStart,
        selectedMonth,
        currentMonth,
        yearOffset,
        selectedYear,
        allTransactions,
        today
    ) {
        when (timeframe) {
            AnalyticsTimeframe.WEEKLY -> {
                if (weekOffset == 0) {
                    (ChronoUnit.DAYS.between(selectedWeekStart, today).toInt() + 1).coerceIn(1, 7)
                } else 7
            }
            AnalyticsTimeframe.MONTHLY -> {
                when {
                    selectedMonth == currentMonth -> today.dayOfMonth.coerceAtLeast(1)
                    selectedMonth.isBefore(currentMonth) -> selectedMonth.lengthOfMonth()
                    else -> 1
                }
            }
            AnalyticsTimeframe.YEARLY -> {
                if (yearOffset == 0) today.dayOfYear.coerceAtLeast(1)
                else Year.of(selectedYear).length()
            }
            AnalyticsTimeframe.ALL_TIME -> {
                if (allTransactions.isEmpty()) {
                    1
                } else {
                    val minDate = Instant.ofEpochMilli(allTransactions.minOf { it.timestamp })
                        .atZone(zone)
                        .toLocalDate()
                    val end = if (today.isAfter(minDate)) today else minDate
                    (ChronoUnit.DAYS.between(minDate, end).toInt() + 1).coerceAtLeast(1)
                }
            }
        }
    }

    val dailyAverageSpend = if (elapsedDaysInPeriod > 0) {
        periodExpenseTotal / elapsedDaysInPeriod.toDouble()
    } else 0.0

    val totalMonthlyBudget = remember(categories) {
        categories.filter { it.budget > 0.0 }.sumOf { it.budget }
    }
    val budgetedCategoryKeys = remember(categories) {
        categories.filter { it.budget > 0.0 }.map { it.name.lowercase(Locale.US) }.toSet()
    }

    val (effectiveBudgetTarget, effectiveBudgetSpent, budgetBasisNote) = remember(
        timeframe,
        totalMonthlyBudget,
        budgetedCategoryKeys,
        periodExpensesList,
        allTransactions,
        selectedMonth,
        currentMonth
    ) {
        if (totalMonthlyBudget <= 0.0) {
            Triple(0.0, 0.0, "Tap any category below to set a monthly budget")
        } else {
            when (timeframe) {
                AnalyticsTimeframe.MONTHLY -> {
                    val spent = periodExpensesList
                        .filter { it.category.lowercase(Locale.US) in budgetedCategoryKeys }
                        .sumOf { it.amount }
                    Triple(
                        totalMonthlyBudget,
                        spent,
                        "Sum of budgeted categories for ${selectedMonth.format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.US))}"
                    )
                }
                AnalyticsTimeframe.WEEKLY -> {
                    val daysInAnchorMonth = YearMonth.from(selectedWeekStart).lengthOfMonth().toDouble()
                    val weeklyTarget = totalMonthlyBudget * (7.0 / daysInAnchorMonth)
                    val spent = periodExpensesList
                        .filter { it.category.lowercase(Locale.US) in budgetedCategoryKeys }
                        .sumOf { it.amount }
                    Triple(
                        weeklyTarget,
                        spent,
                        "Prorated 7-day target from ${formatFintechMoney(totalMonthlyBudget, false)}/mo budget"
                    )
                }
                AnalyticsTimeframe.YEARLY -> {
                    val annualTarget = totalMonthlyBudget * 12.0
                    val spent = periodExpensesList
                        .filter { it.category.lowercase(Locale.US) in budgetedCategoryKeys }
                        .sumOf { it.amount }
                    Triple(
                        annualTarget,
                        spent,
                        "Annualized target (12 × ${formatFintechMoney(totalMonthlyBudget, false)}/mo)"
                    )
                }
                AnalyticsTimeframe.ALL_TIME -> {
                    val currentMonthSpent = allTransactions
                        .filter {
                            !it.isIncome &&
                                monthOf(it.timestamp) == currentMonth &&
                                it.category.lowercase(Locale.US) in budgetedCategoryKeys
                        }
                        .sumOf { it.amount }
                    Triple(
                        totalMonthlyBudget,
                        currentMonthSpent,
                        "Current month (${currentMonth.format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.US))}) budget status"
                    )
                }
            }
        }
    }

    val categorySlices = remember(periodExpensesList, categories, colors.isDark, CategoryPalette.styleRevision) {
        if (periodExpensesList.isEmpty() || periodExpenseTotal <= 0.0) {
            emptyList()
        } else {
            val canonicalNames = categories.associate { it.name.lowercase(Locale.US) to it.name }
            val grouped = periodExpensesList.groupBy { it.category.trim().lowercase(Locale.US) }
            val paletteFallback = if (colors.isDark) ChartFallbackColorsDark else ChartFallbackColorsLight
            val usedColors = mutableSetOf<Color>()

            grouped.entries
                .map { (key, list) ->
                    val displayName = canonicalNames[key]
                        ?: list.first().category.trim().ifBlank { "Other" }
                    val sum = list.sumOf { it.amount }
                    Triple(displayName, sum, list.size)
                }
                .filter { it.second > 0.0 }
                .sortedByDescending { it.second }
                .mapIndexed { idx, (name, sum, count) ->
                    val baseVisual = CategoryPalette.resolve(name, colors.isDark)
                    val chosenColor = if (baseVisual.tint !in usedColors) {
                        baseVisual.tint
                    } else {
                        paletteFallback.firstOrNull { it !in usedColors }
                            ?: paletteFallback[idx % paletteFallback.size]
                    }
                    usedColors.add(chosenColor)
                    CategorySpendSlice(
                        name = name,
                        amount = sum,
                        percentage = (sum / periodExpenseTotal) * 100.0,
                        count = count,
                        color = chosenColor,
                        containerColor = baseVisual.container
                    )
                }
        }
    }

    val cashFlowBuckets = remember(
        allTransactions,
        timeframe,
        selectedWeekStart,
        selectedMonth,
        selectedYear,
        currentMonth
    ) {
        buildCashFlowBuckets(
            allTransactions = allTransactions,
            timeframe = timeframe,
            selectedWeekStart = selectedWeekStart,
            selectedMonth = selectedMonth,
            selectedYear = selectedYear,
            currentMonth = currentMonth,
            zone = zone
        )
    }

    val trendPoints = remember(
        allTransactions,
        timeframe,
        monthlyTrendView,
        selectedWeekStart,
        selectedMonth,
        selectedYear,
        currentMonth,
        today
    ) {
        buildSpendingTrendPoints(
            allTransactions = allTransactions,
            timeframe = timeframe,
            monthlyTrendView = monthlyTrendView,
            selectedWeekStart = selectedWeekStart,
            selectedMonth = selectedMonth,
            selectedYear = selectedYear,
            currentMonth = currentMonth,
            today = today,
            zone = zone
        )
    }

    val budgetReferenceMonth = if (timeframe == AnalyticsTimeframe.MONTHLY) selectedMonth else currentMonth
    val monthlySpendByCategory = remember(allTransactions, budgetReferenceMonth) {
        allTransactions
            .filter { !it.isIncome && monthOf(it.timestamp) == budgetReferenceMonth }
            .groupBy { it.category.trim().lowercase(Locale.US) }
            .mapValues { (_, list) -> list.sumOf { it.amount } }
    }

    val containerModifier = if (onClose != null) {
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    } else {
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
    }

    Column(modifier = containerModifier) {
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
                        text = "Budget & Analytics",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "Interactive financial insights",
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
                bottom = if (onClose != null) 36.dp else 88.dp
            ),
            verticalArrangement = Arrangement.spacedBy(spacing.sectionGap)
        ) {
            item(key = "timeframe_switcher") {
                TimeframeSegmentedBar(
                    selected = timeframe,
                    onSelect = { timeframe = it }
                )
            }

            item(key = "period_overview_hero") {
                AnalyticsOverviewHeroCard(
                    timeframe = timeframe,
                    periodLabel = periodLabel,
                    totalSpend = periodExpenseTotal,
                    dailyAverage = dailyAverageSpend,
                    elapsedDays = elapsedDaysInPeriod,
                    expenseCount = expenseTxCount,
                    highestCategory = categorySlices.firstOrNull(),
                    amountsHidden = amountsHidden,
                    canGoForward = canNavigateNext,
                    onPrevious = {
                        when (timeframe) {
                            AnalyticsTimeframe.WEEKLY -> weekOffset -= 1
                            AnalyticsTimeframe.MONTHLY -> monthOffset -= 1
                            AnalyticsTimeframe.YEARLY -> yearOffset -= 1
                            AnalyticsTimeframe.ALL_TIME -> {}
                        }
                    },
                    onNext = {
                        if (canNavigateNext) {
                            when (timeframe) {
                                AnalyticsTimeframe.WEEKLY -> weekOffset += 1
                                AnalyticsTimeframe.MONTHLY -> monthOffset += 1
                                AnalyticsTimeframe.YEARLY -> yearOffset += 1
                                AnalyticsTimeframe.ALL_TIME -> {}
                            }
                        }
                    }
                )
            }

            item(key = "budget_health_card") {
                BudgetUtilisationCard(
                    budgetTarget = effectiveBudgetTarget,
                    budgetSpent = effectiveBudgetSpent,
                    basisNote = budgetBasisNote,
                    amountsHidden = amountsHidden
                )
            }

            item(key = "category_donut_chart") {
                InteractiveCategoryDonutCard(
                    slices = categorySlices,
                    totalSpend = periodExpenseTotal,
                    amountsHidden = amountsHidden
                )
            }

            item(key = "income_vs_expenses_chart") {
                IncomeVsExpensesCard(
                    periodIncome = periodIncomeTotal,
                    periodExpense = periodExpenseTotal,
                    buckets = cashFlowBuckets,
                    amountsHidden = amountsHidden
                )
            }

            item(key = "spending_trends_line_chart") {
                SpendingTrendsLineCard(
                    timeframe = timeframe,
                    monthlyTrendView = monthlyTrendView,
                    onToggleMonthlyTrendView = { monthlyTrendView = it },
                    points = trendPoints,
                    amountsHidden = amountsHidden
                )
            }

            if (categorySlices.isNotEmpty()) {
                item(key = "highest_categories_card") {
                    HighestSpendingCategoriesCard(
                        slices = categorySlices,
                        amountsHidden = amountsHidden
                    )
                }
            }

            item(key = "category_budgets_manager") {
                CategoryBudgetsManagerCard(
                    categories = categories,
                    referenceMonth = budgetReferenceMonth,
                    spentByCategory = monthlySpendByCategory,
                    amountsHidden = amountsHidden,
                    onEditBudget = { cat -> budgetTarget = cat }
                )
            }
        }
    }

    budgetTarget?.let { cat ->
        var amountText by remember(cat.id) {
            mutableStateOf(if (cat.budget > 0) String.format(Locale.US, "%.2f", cat.budget) else "")
        }
        AlertDialog(
            onDismissRequest = { budgetTarget = null },
            containerColor = colors.surfaceCard,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text("${cat.name} Monthly Budget") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Set a monthly spending limit for ${cat.name}. Alerts trigger at 80% and 100%.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                    OutlinedTextField(
                        value = amountText,
                        onValueChange = { amountText = it },
                        label = { Text("Monthly ${ThemePreferences.currencySymbol} (empty = remove)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        shape = RoundedCornerShape(SpendRadius.md)
                    )
                }
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.brandPrimary,
                        contentColor = colors.onBrandPrimary
                    ),
                    onClick = {
                        val value = if (amountText.isBlank()) {
                            0.0
                        } else {
                            amountText.replace(",", ".").toDoubleOrNull()
                        }
                        if (value != null && value >= 0.0) {
                            db.setBudget(cat.id, value)
                            budgetTarget = null
                        }
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { budgetTarget = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun TimeframeSegmentedBar(
    selected: AnalyticsTimeframe,
    onSelect: (AnalyticsTimeframe) -> Unit
) {
    val colors = SpendTheme.colors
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
            AnalyticsTimeframe.values().forEach { mode ->
                val isSelected = selected == mode
                Surface(
                    shape = RoundedCornerShape(SpendRadius.pill),
                    color = if (isSelected) colors.brandPrimary else Color.Transparent,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(SpendRadius.pill))
                        .clickable { onSelect(mode) }
                ) {
                    Text(
                        text = mode.label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) colors.onBrandPrimary else colors.textSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(vertical = 9.dp, horizontal = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun AnalyticsOverviewHeroCard(
    timeframe: AnalyticsTimeframe,
    periodLabel: String,
    totalSpend: Double,
    dailyAverage: Double,
    elapsedDays: Int,
    expenseCount: Int,
    highestCategory: CategorySpendSlice?,
    amountsHidden: Boolean,
    canGoForward: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit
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
                color = Color.White.copy(alpha = 0.15f)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    if (timeframe != AnalyticsTimeframe.ALL_TIME) {
                        IconButton(
                            onClick = onPrevious,
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                imageVector = SpendIcons.ChevronLeft,
                                contentDescription = "Previous period",
                                tint = colors.onHeroPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    Text(
                        text = periodLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onHeroPrimary,
                        modifier = Modifier.padding(
                            horizontal = if (timeframe == AnalyticsTimeframe.ALL_TIME) 10.dp else 4.dp,
                            vertical = if (timeframe == AnalyticsTimeframe.ALL_TIME) 5.dp else 0.dp
                        )
                    )

                    if (timeframe != AnalyticsTimeframe.ALL_TIME) {
                        IconButton(
                            onClick = onNext,
                            enabled = canGoForward,
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                imageVector = SpendIcons.ChevronRight,
                                contentDescription = "Next period",
                                tint = if (canGoForward) {
                                    colors.onHeroPrimary
                                } else {
                                    colors.onHeroSecondary.copy(alpha = 0.35f)
                                },
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            Text(
                text = "$expenseCount ${if (expenseCount == 1) "expense" else "expenses"}",
                style = MaterialTheme.typography.labelMedium,
                color = colors.onHeroSecondary
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "${timeframe.label.uppercase(Locale.US)} SPENDING OVERVIEW",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onHeroSecondary
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = formatFintechMoney(totalSpend, masked = amountsHidden),
            style = MaterialTheme.typography.displayLarge,
            color = colors.onHeroPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(SpendRadius.md),
                color = Color.White.copy(alpha = 0.13f),
                modifier = Modifier.weight(1f)
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Text(
                        text = "Daily Average ($elapsedDays d)",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onHeroSecondary
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = formatFintechMoney(dailyAverage, masked = amountsHidden),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.onHeroPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(SpendRadius.md),
                color = Color.White.copy(alpha = 0.13f),
                modifier = Modifier.weight(1f)
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Text(
                        text = "Top Category",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onHeroSecondary
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = if (highestCategory != null) {
                            val pct = if (amountsHidden) "••%" else String.format(Locale.US, "%.0f%%", highestCategory.percentage)
                            "${highestCategory.name} ($pct)"
                        } else {
                            "None yet"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.onHeroPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun BudgetUtilisationCard(
    budgetTarget: Double,
    budgetSpent: Double,
    basisNote: String,
    amountsHidden: Boolean
) {
    val colors = SpendTheme.colors
    val hasBudget = budgetTarget > 0.0
    val ratio = if (hasBudget) budgetSpent / budgetTarget else 0.0
    val remaining = budgetTarget - budgetSpent
    val isOver = hasBudget && remaining < -0.005

    val statusColor = when {
        !hasBudget -> colors.brandPrimary
        isOver -> colors.danger
        ratio >= 0.8 -> colors.warning
        else -> colors.success
    }
    val statusContainer = when {
        !hasBudget -> colors.accentLavender
        isOver -> colors.dangerContainer
        ratio >= 0.8 -> colors.warningContainer
        else -> colors.successContainer
    }

    FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Budget Utilisation",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Text(
                    text = basisNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            }

            Surface(
                shape = RoundedCornerShape(SpendRadius.pill),
                color = statusContainer
            ) {
                Text(
                    text = when {
                        !hasBudget -> "No Limit Set"
                        amountsHidden -> "••%"
                        else -> String.format(Locale.US, "%.1f%% used", ratio * 100.0)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = statusColor,
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                )
            }
        }

        if (hasBudget) {
            Spacer(modifier = Modifier.height(14.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(SpendRadius.pill))
                    .background(colors.progressTrack)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(ratio.coerceIn(0.0, 1.0).toFloat())
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(SpendRadius.pill))
                        .background(statusColor)
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = "Budgeted Spend",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary
                    )
                    Text(
                        text = "${formatFintechMoney(budgetSpent, amountsHidden)} / ${formatFintechMoney(budgetTarget, amountsHidden)}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary
                    )
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = if (isOver) "Over Budget" else "Remaining Budget",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isOver) colors.danger else colors.textSecondary
                    )
                    Text(
                        text = formatFintechMoney(abs(remaining), amountsHidden),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (isOver) colors.danger else colors.success
                    )
                }
            }
        }
    }
}

/**
 * Interactive Donut Chart — Tap slices or legend chips to inspect category figures
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InteractiveCategoryDonutCard(
    slices: List<CategorySpendSlice>,
    totalSpend: Double,
    amountsHidden: Boolean
) {
    val colors = SpendTheme.colors
    var selectedCategoryName by remember(slices) { mutableStateOf<String?>(null) }
    val selectedSlice = remember(slices, selectedCategoryName) {
        slices.firstOrNull { it.name.equals(selectedCategoryName, ignoreCase = true) }
    }

    FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Spending by Category",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Text(
                    text = if (slices.isEmpty()) "No expenses in this period" else "Tap chart slice or chip to inspect",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            }

            if (selectedSlice != null) {
                Text(
                    text = "Reset",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.brandSecondary,
                    modifier = Modifier.clickable { selectedCategoryName = null }
                )
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        if (slices.isEmpty()) {
            EmptyChartPlaceholder(message = "Add or capture expenses to view category distribution.")
        } else {
            val sliceRanges = remember(slices) {
                val list = mutableListOf<Triple<CategorySpendSlice, Float, Float>>()
                var cursor = 0f
                val total = slices.sumOf { it.amount }.coerceAtLeast(0.01)
                slices.forEachIndexed { index, slice ->
                    val sweep = if (index == slices.lastIndex) {
                        (360f - cursor).coerceAtLeast(0f)
                    } else {
                        ((slice.amount / total) * 360.0).toFloat().coerceAtLeast(1.5f)
                    }
                    list.add(Triple(slice, cursor, (cursor + sweep).coerceAtMost(360f)))
                    cursor = (cursor + sweep).coerceAtMost(360f)
                }
                list
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(228.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(
                    modifier = Modifier
                        .size(212.dp)
                        .pointerInput(sliceRanges) {
                            detectTapGestures { tapOffset ->
                                val cx = size.width / 2f
                                val cy = size.height / 2f
                                val dx = tapOffset.x - cx
                                val dy = tapOffset.y - cy
                                val dist = sqrt(dx * dx + dy * dy)
                                val ringStroke = 28.dp.toPx()
                                val outerR = (minOf(size.width, size.height) / 2f) - 6.dp.toPx()
                                val innerR = outerR - ringStroke

                                if (dist < innerR * 0.85f) {
                                    selectedCategoryName = null
                                } else if (dist <= outerR * 1.15f) {
                                    val deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
                                    val clockwiseFromTop = ((deg + 90f) % 360f + 360f) % 360f
                                    val hit = sliceRanges.firstOrNull { (_, start, end) ->
                                        clockwiseFromTop >= start && clockwiseFromTop <= end
                                    }?.first
                                    if (hit != null) {
                                        selectedCategoryName = if (selectedCategoryName.equals(hit.name, true)) {
                                            null
                                        } else {
                                            hit.name
                                        }
                                    }
                                }
                            }
                        }
                ) {
                    val baseStroke = 26.dp.toPx()
                    val selectedStroke = 32.dp.toPx()
                    val gapDegrees = if (sliceRanges.size > 1) 2.4f else 0f
                    val dimmedAlpha = if (colors.isDark) 0.42f else 0.32f

                    // Subtle background ring track for dark-surface definition
                    val trackInset = (selectedStroke - baseStroke) / 2f + baseStroke / 2f + 4.dp.toPx()
                    val trackDiameter = minOf(size.width, size.height) - trackInset * 2f
                    drawArc(
                        color = colors.progressTrack.copy(alpha = if (colors.isDark) 0.55f else 0.65f),
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(
                            (size.width - trackDiameter) / 2f,
                            (size.height - trackDiameter) / 2f
                        ),
                        size = Size(trackDiameter, trackDiameter),
                        style = Stroke(width = baseStroke, cap = StrokeCap.Butt)
                    )

                    sliceRanges.forEach { (slice, startClockwise, endClockwise) ->
                        val isSelected = selectedSlice?.name.equals(slice.name, ignoreCase = true)
                        val strokePx = if (isSelected) selectedStroke else baseStroke
                        val inset = (selectedStroke - strokePx) / 2f + strokePx / 2f + 4.dp.toPx()
                        val diameter = minOf(size.width, size.height) - inset * 2f
                        val rawSweep = endClockwise - startClockwise
                        val adjustedGap = if (rawSweep > gapDegrees * 2f) gapDegrees else 0f
                        val drawStart = -90f + startClockwise + adjustedGap / 2f
                        val drawSweep = (rawSweep - adjustedGap).coerceAtLeast(1f)
                        val alpha = when {
                            selectedSlice == null -> 1f
                            isSelected -> 1f
                            else -> dimmedAlpha
                        }

                        drawArc(
                            color = slice.color.copy(alpha = alpha),
                            startAngle = drawStart,
                            sweepAngle = drawSweep,
                            useCenter = false,
                            topLeft = Offset(
                                (size.width - diameter) / 2f,
                                (size.height - diameter) / 2f
                            ),
                            size = Size(diameter, diameter),
                            style = Stroke(width = strokePx, cap = StrokeCap.Butt)
                        )
                    }
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.widthIn(max = 128.dp)
                ) {
                    if (selectedSlice != null) {
                        Text(
                            text = selectedSlice.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = selectedSlice.color,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = formatFintechMoney(selectedSlice.amount, amountsHidden),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (amountsHidden) {
                                "${selectedSlice.count} tx"
                            } else {
                                String.format(Locale.US, "%.1f%% • %d tx", selectedSlice.percentage, selectedSlice.count)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary
                        )
                    } else {
                        Text(
                            text = "Total Spend",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = formatFintechMoney(totalSpend, amountsHidden),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${slices.size} ${if (slices.size == 1) "category" else "categories"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                slices.forEach { slice ->
                    val isSelected = selectedSlice?.name.equals(slice.name, ignoreCase = true)
                    Surface(
                        shape = RoundedCornerShape(SpendRadius.pill),
                        color = if (isSelected) {
                            slice.color.copy(alpha = if (colors.isDark) 0.24f else 0.16f)
                        } else {
                            colors.surfaceSubtle
                        },
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) slice.color else colors.cardBorder
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(SpendRadius.pill))
                            .clickable {
                                selectedCategoryName = if (isSelected) null else slice.name
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(slice.color)
                            )
                            Text(
                                text = slice.name,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = colors.textPrimary
                            )
                            Text(
                                text = if (amountsHidden) "••%" else String.format(Locale.US, "%.0f%%", slice.percentage),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Income vs Expenses Comparison Card + Interactive Grouped Bar Chart
 */
@Composable
private fun IncomeVsExpensesCard(
    periodIncome: Double,
    periodExpense: Double,
    buckets: List<CashFlowBucket>,
    amountsHidden: Boolean
) {
    val colors = SpendTheme.colors
    val netFlow = periodIncome - periodExpense
    val savingsRate = if (periodIncome > 0.0) ((netFlow / periodIncome) * 100.0) else null

    var selectedBucketIndex by remember(buckets) {
        mutableStateOf(buckets.lastIndex.coerceAtLeast(0))
    }
    val safeIndex = selectedBucketIndex.coerceIn(0, (buckets.size - 1).coerceAtLeast(0))
    val activeBucket = buckets.getOrNull(safeIndex)

    FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Income vs Expenses",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Text(
                    text = "Tap any bar group to compare cash flow",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            }

            if (savingsRate != null) {
                val positive = savingsRate >= 0.0
                Surface(
                    shape = RoundedCornerShape(SpendRadius.pill),
                    color = if (positive) colors.successContainer else colors.dangerContainer
                ) {
                    Text(
                        text = if (amountsHidden) {
                            "Savings ••%"
                        } else {
                            String.format(Locale.US, "Savings %.0f%%", savingsRate)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (positive) colors.success else colors.danger,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CashFlowMiniStat(
                modifier = Modifier.weight(1f),
                label = "Income",
                value = formatFintechMoney(periodIncome, amountsHidden),
                accent = colors.success
            )
            CashFlowMiniStat(
                modifier = Modifier.weight(1f),
                label = "Expenses",
                value = formatFintechMoney(periodExpense, amountsHidden),
                accent = colors.chartExpenseBar
            )
            CashFlowMiniStat(
                modifier = Modifier.weight(1f),
                label = "Net Flow",
                value = formatFintechMoney(netFlow, amountsHidden, showPlusForPositive = true),
                accent = if (netFlow >= -0.004) colors.success else colors.danger
            )
        }

        if (buckets.isNotEmpty()) {
            Spacer(modifier = Modifier.height(14.dp))

            activeBucket?.let { bucket ->
                val bucketNet = bucket.income - bucket.expense
                Surface(
                    shape = RoundedCornerShape(SpendRadius.sm),
                    color = colors.surfaceSubtle,
                    border = BorderStroke(1.dp, colors.cardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = bucket.detailLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.brandPrimary
                        )
                        Text(
                            text = "In ${formatFintechMoney(bucket.income, amountsHidden)} • Out ${formatFintechMoney(bucket.expense, amountsHidden)} (${formatFintechMoney(bucketNet, amountsHidden, showPlusForPositive = true)})",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            val maxBarVal = remember(buckets) {
                buckets.maxOfOrNull { max(it.income, it.expense) }?.coerceAtLeast(1.0) ?: 1.0
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(164.dp)
                    .pointerInput(buckets.size) {
                        detectTapGestures { offset ->
                            if (buckets.isNotEmpty() && size.width > 0) {
                                val slot = size.width.toFloat() / buckets.size
                                val idx = (offset.x / slot).toInt().coerceIn(0, buckets.lastIndex)
                                selectedBucketIndex = idx
                            }
                        }
                    }
            ) {
                val topPad = 8.dp.toPx()
                val bottomPad = 6.dp.toPx()
                val chartHeight = (size.height - topPad - bottomPad).coerceAtLeast(10f)
                val slotWidth = size.width / buckets.size.toFloat()
                val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)

                for (step in 0..3) {
                    val y = topPad + chartHeight * (step / 3f)
                    drawLine(
                        color = colors.chartGrid,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = if (step < 3) dashEffect else null
                    )
                }

                buckets.forEachIndexed { idx, bucket ->
                    val slotLeft = idx * slotWidth
                    val isSelected = idx == safeIndex

                    if (isSelected) {
                        drawRoundRect(
                            color = colors.accentLavender.copy(alpha = if (colors.isDark) 0.55f else 0.7f),
                            topLeft = Offset(slotLeft + 2.dp.toPx(), 2.dp.toPx()),
                            size = Size((slotWidth - 4.dp.toPx()).coerceAtLeast(4f), size.height - 2.dp.toPx()),
                            cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx())
                        )
                    }

                    val barWidth = (slotWidth * 0.28f).coerceIn(4.dp.toPx(), 16.dp.toPx())
                    val pairGap = (slotWidth * 0.06f).coerceIn(2.dp.toPx(), 5.dp.toPx())
                    val groupWidth = barWidth * 2f + pairGap
                    val startX = slotLeft + (slotWidth - groupWidth) / 2f
                    val baselineY = topPad + chartHeight

                    val incomeHeight = ((bucket.income / maxBarVal).toFloat() * chartHeight)
                        .coerceAtLeast(if (bucket.income > 0.0) 3.dp.toPx() else 0f)
                    val expenseHeight = ((bucket.expense / maxBarVal).toFloat() * chartHeight)
                        .coerceAtLeast(if (bucket.expense > 0.0) 3.dp.toPx() else 0f)

                    if (incomeHeight > 0f) {
                        drawRoundRect(
                            color = colors.success,
                            topLeft = Offset(startX, baselineY - incomeHeight),
                            size = Size(barWidth, incomeHeight),
                            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                        )
                    }

                    if (expenseHeight > 0f) {
                        drawRoundRect(
                            color = colors.chartExpenseBar,
                            topLeft = Offset(startX + barWidth + pairGap, baselineY - expenseHeight),
                            size = Size(barWidth, expenseHeight),
                            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                        )
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth()) {
                buckets.forEachIndexed { idx, bucket ->
                    val showLabel = buckets.size <= 8 || idx % 2 == 0 || idx == safeIndex
                    Text(
                        text = if (showLabel) bucket.shortLabel else "",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (idx == safeIndex) FontWeight.Bold else FontWeight.Normal,
                        color = if (idx == safeIndex) colors.brandPrimary else colors.textSecondary,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier
                            .weight(1f)
                            .clickable { selectedBucketIndex = idx }
                    )
                }
            }
        }
    }
}

@Composable
private fun CashFlowMiniStat(
    modifier: Modifier = Modifier,
    label: String,
    value: String,
    accent: Color
) {
    val colors = SpendTheme.colors
    Surface(
        shape = RoundedCornerShape(SpendRadius.sm),
        color = colors.surfaceSubtle,
        border = BorderStroke(1.dp, colors.cardBorder),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(accent)
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary
                )
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Interactive Smooth Line Chart — Monthly & Daily Spending Trends
 */
@Composable
private fun SpendingTrendsLineCard(
    timeframe: AnalyticsTimeframe,
    monthlyTrendView: MonthlyTrendView,
    onToggleMonthlyTrendView: (MonthlyTrendView) -> Unit,
    points: List<TrendPoint>,
    amountsHidden: Boolean
) {
    val colors = SpendTheme.colors
    var selectedPointIndex by remember(points) {
        mutableStateOf(points.lastIndex.coerceAtLeast(0))
    }
    val safeIndex = selectedPointIndex.coerceIn(0, (points.size - 1).coerceAtLeast(0))
    val activePoint = points.getOrNull(safeIndex)
    val averagePointAmount = remember(points) {
        if (points.isEmpty()) 0.0 else points.sumOf { it.amount } / points.size.toDouble()
    }

    FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Spending Trends",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Text(
                    text = "Tap along the curve to inspect values",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            }

            if (timeframe == AnalyticsTimeframe.MONTHLY) {
                Surface(
                    shape = RoundedCornerShape(SpendRadius.pill),
                    color = colors.surfaceSubtle,
                    border = BorderStroke(1.dp, colors.cardBorder)
                ) {
                    Row(modifier = Modifier.padding(3.dp)) {
                        MonthlyTrendView.values().forEach { mode ->
                            val isSelected = monthlyTrendView == mode
                            Surface(
                                shape = RoundedCornerShape(SpendRadius.pill),
                                color = if (isSelected) colors.brandPrimary else Color.Transparent,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(SpendRadius.pill))
                                    .clickable { onToggleMonthlyTrendView(mode) }
                            ) {
                                Text(
                                    text = if (mode == MonthlyTrendView.SIX_MONTHS) "6M" else "Daily",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isSelected) colors.onBrandPrimary else colors.textSecondary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (points.isEmpty()) {
            EmptyChartPlaceholder(message = "Not enough data points yet to plot a trend line.")
        } else {
            activePoint?.let { pt ->
                val diffPct = if (averagePointAmount > 0.005) {
                    ((pt.amount - averagePointAmount) / averagePointAmount) * 100.0
                } else null

                Surface(
                    shape = RoundedCornerShape(SpendRadius.sm),
                    color = colors.surfaceSubtle,
                    border = BorderStroke(1.dp, colors.cardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = pt.detailLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary
                            )
                            Text(
                                text = formatFintechMoney(pt.amount, amountsHidden),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = colors.brandPrimary
                            )
                        }

                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "Period Avg: ${formatFintechMoney(averagePointAmount, amountsHidden)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary
                            )
                            if (diffPct != null && !amountsHidden) {
                                val above = diffPct > 0.5
                                Text(
                                    text = when {
                                        abs(diffPct) <= 0.5 -> "At average"
                                        above -> String.format(Locale.US, "+%.0f%% vs avg", diffPct)
                                        else -> String.format(Locale.US, "%.0f%% vs avg", diffPct)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (above) colors.danger else colors.success
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            val maxPointVal = remember(points) {
                (points.maxOfOrNull { it.amount } ?: 0.0).coerceAtLeast(1.0)
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(168.dp)
                    .pointerInput(points.size) {
                        detectTapGestures { tapOffset ->
                            if (points.isNotEmpty()) {
                                val padX = 14.dp.toPx()
                                val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
                                val idx = if (points.size == 1) {
                                    0
                                } else {
                                    val ratio = ((tapOffset.x - padX) / usableW).coerceIn(0f, 1f)
                                    (ratio * points.lastIndex + 0.5f).toInt().coerceIn(0, points.lastIndex)
                                }
                                selectedPointIndex = idx
                            }
                        }
                    }
            ) {
                val padX = 14.dp.toPx()
                val padTop = 14.dp.toPx()
                val padBottom = 10.dp.toPx()
                val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
                val usableH = (size.height - padTop - padBottom).coerceAtLeast(10f)
                val baselineY = padTop + usableH
                val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)

                for (step in 0..3) {
                    val y = padTop + usableH * (step / 3f)
                    drawLine(
                        color = colors.chartGrid,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = if (step < 3) dashEffect else null
                    )
                }

                val coords = points.mapIndexed { idx, pt ->
                    val x = if (points.size == 1) {
                        size.width / 2f
                    } else {
                        padX + (idx.toFloat() / points.lastIndex.toFloat()) * usableW
                    }
                    val y = baselineY - ((pt.amount / maxPointVal).toFloat() * usableH)
                    Offset(x, y)
                }

                if (coords.size >= 2) {
                    val strokePath = Path().apply {
                        moveTo(coords.first().x, coords.first().y)
                        for (i in 0 until coords.lastIndex) {
                            val p0 = coords[i]
                            val p1 = coords[i + 1]
                            val midX = (p0.x + p1.x) / 2f
                            cubicTo(midX, p0.y, midX, p1.y, p1.x, p1.y)
                        }
                    }

                    val fillPath = Path().apply {
                        addPath(strokePath)
                        lineTo(coords.last().x, baselineY)
                        lineTo(coords.first().x, baselineY)
                        close()
                    }

                    val fillStartColor = if (colors.isDark) {
                        colors.brandPrimary.copy(alpha = 0.36f)
                    } else {
                        colors.brandSecondary.copy(alpha = 0.22f)
                    }

                    drawPath(
                        path = fillPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(fillStartColor, fillStartColor.copy(alpha = 0.0f)),
                            startY = padTop,
                            endY = baselineY
                        )
                    )

                    drawPath(
                        path = strokePath,
                        color = colors.brandPrimary,
                        style = Stroke(
                            width = 2.8.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )
                }

                val selCoord = coords[safeIndex]
                drawLine(
                    color = colors.brandSecondary.copy(alpha = if (colors.isDark) 0.65f else 0.5f),
                    start = Offset(selCoord.x, padTop / 2f),
                    end = Offset(selCoord.x, baselineY),
                    strokeWidth = 1.2.dp.toPx(),
                    pathEffect = dashEffect
                )

                val showAllDots = coords.size <= 14
                coords.forEachIndexed { idx, ptOffset ->
                    if (idx == safeIndex) {
                        drawCircle(
                            color = colors.brandPrimary.copy(alpha = if (colors.isDark) 0.32f else 0.24f),
                            radius = 9.dp.toPx(),
                            center = ptOffset
                        )
                        drawCircle(
                            color = colors.surfaceCard,
                            radius = 5.dp.toPx(),
                            center = ptOffset
                        )
                        drawCircle(
                            color = colors.brandPrimary,
                            radius = 3.5.dp.toPx(),
                            center = ptOffset
                        )
                    } else if (showAllDots) {
                        drawCircle(
                            color = colors.surfaceCard,
                            radius = 3.5.dp.toPx(),
                            center = ptOffset
                        )
                        drawCircle(
                            color = colors.chartExpenseBar,
                            radius = 2.3.dp.toPx(),
                            center = ptOffset
                        )
                    }
                }
            }

            if (points.size <= 12) {
                Row(modifier = Modifier.fillMaxWidth()) {
                    points.forEachIndexed { idx, pt ->
                        val show = points.size <= 8 || idx % 2 == 0 || idx == safeIndex
                        Text(
                            text = if (show) pt.shortLabel else "",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (idx == safeIndex) FontWeight.Bold else FontWeight.Normal,
                            color = if (idx == safeIndex) colors.brandPrimary else colors.textSecondary,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            modifier = Modifier
                                .weight(1f)
                                .clickable { selectedPointIndex = idx }
                        )
                    }
                }
            } else {
                val tickIndices = listOf(0, points.size / 4, points.size / 2, (points.size * 3) / 4, points.lastIndex)
                    .distinct()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    tickIndices.forEach { idx ->
                        Text(
                            text = points[idx].shortLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (idx == safeIndex) FontWeight.Bold else FontWeight.Normal,
                            color = if (idx == safeIndex) colors.brandPrimary else colors.textSecondary,
                            modifier = Modifier.clickable { selectedPointIndex = idx }
                        )
                    }
                }
            }
        }
    }
}

/**
 * Highest Spending Categories Leaderboard
 */
@Composable
private fun HighestSpendingCategoriesCard(
    slices: List<CategorySpendSlice>,
    amountsHidden: Boolean
) {
    val colors = SpendTheme.colors
    val topSlices = remember(slices) { slices.take(5) }
    val leaderMax = topSlices.firstOrNull()?.amount?.coerceAtLeast(0.01) ?: 1.0

    FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "Highest Spending Categories",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = colors.textPrimary
        )
        Text(
            text = "Top categories ranked by share of period spending",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary
        )

        Spacer(modifier = Modifier.height(14.dp))

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            topSlices.forEachIndexed { index, slice ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(slice.containerColor),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = SpendIcons.forCategory(slice.name),
                                contentDescription = slice.name,
                                tint = slice.color,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "#${index + 1}  ${slice.name}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                            Text(
                                text = "${slice.count} ${if (slice.count == 1) "transaction" else "transactions"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary
                            )
                        }

                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = formatFintechMoney(slice.amount, amountsHidden),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary
                            )
                            Text(
                                text = if (amountsHidden) "••%" else String.format(Locale.US, "%.1f%%", slice.percentage),
                                style = MaterialTheme.typography.labelSmall,
                                color = slice.color,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(SpendRadius.pill))
                            .background(colors.progressTrack)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth((slice.amount / leaderMax).coerceIn(0.0, 1.0).toFloat())
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(SpendRadius.pill))
                                .background(slice.color)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Interactive Category Monthly Budgets Manager
 */
@Composable
private fun CategoryBudgetsManagerCard(
    categories: List<CategoryItem>,
    referenceMonth: YearMonth,
    spentByCategory: Map<String, Double>,
    amountsHidden: Boolean,
    onEditBudget: (CategoryItem) -> Unit
) {
    val colors = SpendTheme.colors
    val monthLabel = remember(referenceMonth) {
        referenceMonth.format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.US))
    }
    val sortedCategories = remember(categories, spentByCategory) {
        categories.sortedWith(
            compareByDescending<CategoryItem> { it.budget > 0.0 }
                .thenByDescending { spentByCategory[it.name.lowercase(Locale.US)] ?: 0.0 }
        )
    }

    FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Category Monthly Budgets",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Text(
                    text = "$monthLabel • Tap any category to set or edit limit",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            sortedCategories.forEach { cat ->
                val spent = spentByCategory[cat.name.lowercase(Locale.US)] ?: 0.0
                val hasBudget = cat.budget > 0.0
                val ratio = if (hasBudget) spent / cat.budget else 0.0
                val remaining = cat.budget - spent
                val isOver = hasBudget && remaining < -0.005
                val visual = CategoryPalette.resolve(cat.name, colors.isDark, cat.colorHex)

                val barColor = when {
                    !hasBudget -> visual.tint
                    isOver -> colors.danger
                    ratio >= 0.8 -> colors.warning
                    else -> colors.brandPrimary
                }

                Surface(
                    shape = RoundedCornerShape(SpendRadius.md),
                    color = colors.surfaceSubtle,
                    border = BorderStroke(1.dp, colors.cardBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(SpendRadius.md))
                        .clickable { onEditBudget(cat) }
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(visual.container),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = SpendIcons.forCategory(cat.name, explicitKey = cat.iconKey),
                                    contentDescription = cat.name,
                                    tint = visual.tint,
                                    modifier = Modifier.size(17.dp)
                                )
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = cat.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = if (hasBudget) {
                                        "${formatFintechMoney(spent, amountsHidden)} of ${formatFintechMoney(cat.budget, amountsHidden)}"
                                    } else {
                                        "${formatFintechMoney(spent, amountsHidden)} spent • Tap to set budget"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary
                                )
                            }

                            Column(horizontalAlignment = Alignment.End) {
                                if (hasBudget) {
                                    Text(
                                        text = if (amountsHidden) "••%" else String.format(Locale.US, "%.0f%%", ratio * 100.0),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = barColor
                                    )
                                    Text(
                                        text = if (isOver) {
                                            "Over ${formatFintechMoney(abs(remaining), amountsHidden)}"
                                        } else {
                                            "${formatFintechMoney(remaining, amountsHidden)} left"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isOver) colors.danger else colors.textSecondary
                                    )
                                } else {
                                    Icon(
                                        imageVector = SpendIcons.Edit,
                                        contentDescription = "Set budget",
                                        tint = colors.brandSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }

                        if (hasBudget) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(SpendRadius.pill))
                                    .background(colors.progressTrack)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(ratio.coerceIn(0.0, 1.0).toFloat())
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(SpendRadius.pill))
                                        .background(barColor)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyChartPlaceholder(message: String) {
    val colors = SpendTheme.colors
    Surface(
        shape = RoundedCornerShape(SpendRadius.md),
        color = colors.surfaceSubtle,
        border = BorderStroke(1.dp, colors.cardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(vertical = 26.dp, horizontal = 16.dp)
        )
    }
}

private fun buildCashFlowBuckets(
    allTransactions: List<Expense>,
    timeframe: AnalyticsTimeframe,
    selectedWeekStart: LocalDate,
    selectedMonth: YearMonth,
    selectedYear: Int,
    currentMonth: YearMonth,
    zone: ZoneId
): List<CashFlowBucket> {
    return when (timeframe) {
        AnalyticsTimeframe.WEEKLY -> {
            val shortFmt = DateTimeFormatter.ofPattern("EEE", Locale.US)
            val fullFmt = DateTimeFormatter.ofPattern("EEE, dd MMM", Locale.US)
            (0..6).map { offset ->
                val day = selectedWeekStart.plusDays(offset.toLong())
                val sMs = day.atStartOfDay(zone).toInstant().toEpochMilli()
                val eMs = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
                val dayTx = allTransactions.filter { it.timestamp in sMs..eMs }
                CashFlowBucket(
                    shortLabel = day.format(shortFmt),
                    detailLabel = day.format(fullFmt),
                    income = dayTx.filter { it.isIncome }.sumOf { it.amount },
                    expense = dayTx.filter { !it.isIncome }.sumOf { it.amount }
                )
            }
        }
        AnalyticsTimeframe.MONTHLY -> {
            val shortFmt = DateTimeFormatter.ofPattern("MMM", Locale.US)
            val fullFmt = DateTimeFormatter.ofPattern("MMM yyyy", Locale.US)
            (5 downTo 0).map { back ->
                val m = selectedMonth.minusMonths(back.toLong())
                val mTx = allTransactions.filter { monthOf(it.timestamp) == m }
                CashFlowBucket(
                    shortLabel = m.format(shortFmt),
                    detailLabel = m.format(fullFmt),
                    income = mTx.filter { it.isIncome }.sumOf { it.amount },
                    expense = mTx.filter { !it.isIncome }.sumOf { it.amount }
                )
            }
        }
        AnalyticsTimeframe.YEARLY -> {
            val shortFmt = DateTimeFormatter.ofPattern("MMM", Locale.US)
            val fullFmt = DateTimeFormatter.ofPattern("MMM yyyy", Locale.US)
            (1..12).map { monthNum ->
                val m = YearMonth.of(selectedYear, monthNum)
                val mTx = allTransactions.filter { monthOf(it.timestamp) == m }
                CashFlowBucket(
                    shortLabel = m.format(shortFmt).take(3),
                    detailLabel = m.format(fullFmt),
                    income = mTx.filter { it.isIncome }.sumOf { it.amount },
                    expense = mTx.filter { !it.isIncome }.sumOf { it.amount }
                )
            }
        }
        AnalyticsTimeframe.ALL_TIME -> {
            val earliestMonth = allTransactions.minOfOrNull { it.timestamp }
                ?.let { monthOf(it) }
                ?: currentMonth.minusMonths(5)
            val monthsSpan = (currentMonth.year - earliestMonth.year) * 12 +
                (currentMonth.monthValue - earliestMonth.monthValue) + 1

            if (monthsSpan <= 12) {
                val count = monthsSpan.coerceIn(6, 12)
                val shortFmt = DateTimeFormatter.ofPattern("MMM", Locale.US)
                val fullFmt = DateTimeFormatter.ofPattern("MMM yyyy", Locale.US)
                ((count - 1) downTo 0).map { back ->
                    val m = currentMonth.minusMonths(back.toLong())
                    val mTx = allTransactions.filter { monthOf(it.timestamp) == m }
                    CashFlowBucket(
                        shortLabel = m.format(shortFmt),
                        detailLabel = m.format(fullFmt),
                        income = mTx.filter { it.isIncome }.sumOf { it.amount },
                        expense = mTx.filter { !it.isIncome }.sumOf { it.amount }
                    )
                }
            } else {
                val startYear = earliestMonth.year.coerceAtLeast(currentMonth.year - 5)
                (startYear..currentMonth.year).map { yr ->
                    val yTx = allTransactions.filter {
                        Instant.ofEpochMilli(it.timestamp).atZone(zone).year == yr
                    }
                    CashFlowBucket(
                        shortLabel = yr.toString(),
                        detailLabel = "Year $yr",
                        income = yTx.filter { it.isIncome }.sumOf { it.amount },
                        expense = yTx.filter { !it.isIncome }.sumOf { it.amount }
                    )
                }
            }
        }
    }
}

private fun buildSpendingTrendPoints(
    allTransactions: List<Expense>,
    timeframe: AnalyticsTimeframe,
    monthlyTrendView: MonthlyTrendView,
    selectedWeekStart: LocalDate,
    selectedMonth: YearMonth,
    selectedYear: Int,
    currentMonth: YearMonth,
    today: LocalDate,
    zone: ZoneId
): List<TrendPoint> {
    val expensesOnly = allTransactions.filter { !it.isIncome }
    return when (timeframe) {
        AnalyticsTimeframe.WEEKLY -> {
            val shortFmt = DateTimeFormatter.ofPattern("EEE", Locale.US)
            val fullFmt = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy", Locale.US)
            (0..6).map { offset ->
                val day = selectedWeekStart.plusDays(offset.toLong())
                val sMs = day.atStartOfDay(zone).toInstant().toEpochMilli()
                val eMs = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
                val sum = expensesOnly.filter { it.timestamp in sMs..eMs }.sumOf { it.amount }
                TrendPoint(day.format(shortFmt), day.format(fullFmt), sum)
            }
        }
        AnalyticsTimeframe.MONTHLY -> {
            if (monthlyTrendView == MonthlyTrendView.SIX_MONTHS) {
                val shortFmt = DateTimeFormatter.ofPattern("MMM", Locale.US)
                val fullFmt = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)
                (5 downTo 0).map { back ->
                    val m = selectedMonth.minusMonths(back.toLong())
                    val sum = expensesOnly.filter { monthOf(it.timestamp) == m }.sumOf { it.amount }
                    TrendPoint(m.format(shortFmt), m.format(fullFmt), sum)
                }
            } else {
                val lastDay = if (selectedMonth == currentMonth) {
                    today.dayOfMonth.coerceAtLeast(1)
                } else {
                    selectedMonth.lengthOfMonth()
                }
                val fullFmt = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.US)
                (1..lastDay).map { dayNum ->
                    val day = selectedMonth.atDay(dayNum)
                    val sMs = day.atStartOfDay(zone).toInstant().toEpochMilli()
                    val eMs = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
                    val sum = expensesOnly.filter { it.timestamp in sMs..eMs }.sumOf { it.amount }
                    TrendPoint(dayNum.toString(), day.format(fullFmt), sum)
                }
            }
        }
        AnalyticsTimeframe.YEARLY -> {
            val shortFmt = DateTimeFormatter.ofPattern("MMM", Locale.US)
            val fullFmt = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)
            (1..12).map { monthNum ->
                val m = YearMonth.of(selectedYear, monthNum)
                val sum = expensesOnly.filter { monthOf(it.timestamp) == m }.sumOf { it.amount }
                TrendPoint(m.format(shortFmt), m.format(fullFmt), sum)
            }
        }
        AnalyticsTimeframe.ALL_TIME -> {
            val earliestMonth = expensesOnly.minOfOrNull { it.timestamp }
                ?.let { monthOf(it) }
                ?: currentMonth.minusMonths(5)
            val monthsSpan = (currentMonth.year - earliestMonth.year) * 12 +
                (currentMonth.monthValue - earliestMonth.monthValue) + 1

            if (monthsSpan <= 12) {
                val count = monthsSpan.coerceIn(6, 12)
                val shortFmt = DateTimeFormatter.ofPattern("MMM", Locale.US)
                val fullFmt = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)
                ((count - 1) downTo 0).map { back ->
                    val m = currentMonth.minusMonths(back.toLong())
                    val sum = expensesOnly.filter { monthOf(it.timestamp) == m }.sumOf { it.amount }
                    TrendPoint(m.format(shortFmt), m.format(fullFmt), sum)
                }
            } else {
                val startYear = earliestMonth.year.coerceAtLeast(currentMonth.year - 5)
                (startYear..currentMonth.year).map { yr ->
                    val sum = expensesOnly.filter {
                        Instant.ofEpochMilli(it.timestamp).atZone(zone).year == yr
                    }.sumOf { it.amount }
                    TrendPoint(yr.toString(), "Year $yr", sum)
                }
            }
        }
    }
}
