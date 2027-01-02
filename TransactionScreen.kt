package com.personal.spendtracker

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class TransactionSortOption(val label: String, val shortLabel: String) {
    DATE_DESC("Date: Newest first", "Newest"),
    DATE_ASC("Date: Oldest first", "Oldest"),
    AMOUNT_DESC("Amount: High to low", "Highest RM"),
    AMOUNT_ASC("Amount: Low to high", "Lowest RM")
}

enum class DateRangePreset(val label: String) {
    SELECTED_PERIOD("Selected Period"),
    TODAY("Today"),
    LAST_7_DAYS("Last 7 Days"),
    LAST_30_DAYS("Last 30 Days"),
    CUSTOM("Custom Range")
}

enum class TransactionTypeFilter(val label: String) {
    ALL("All"),
    EXPENSE_ONLY("Expenses"),
    INCOME_ONLY("Income")
}

data class TransactionFilterState(
    val searchQuery: String = "",
    val paymentMethod: String = "All",
    val typeFilter: TransactionTypeFilter = TransactionTypeFilter.ALL,
    val datePreset: DateRangePreset = DateRangePreset.SELECTED_PERIOD,
    val customStartDate: LocalDate? = null,
    val customEndDate: LocalDate? = null,
    val sortOption: TransactionSortOption = TransactionSortOption.DATE_DESC
) {
    val activeFilterCount: Int
        get() {
            var count = 0
            if (!paymentMethod.equals("All", ignoreCase = true)) count++
            if (typeFilter != TransactionTypeFilter.ALL) count++
            if (datePreset != DateRangePreset.SELECTED_PERIOD) count++
            return count
        }

    fun hasAnyConstraint(selectedCategory: String): Boolean {
        return searchQuery.isNotBlank() ||
            !selectedCategory.equals("All", ignoreCase = true) ||
            activeFilterCount > 0
    }

    fun dateRangeLabel(): String? {
        val fmt = DateTimeFormatter.ofPattern("dd MMM", Locale.US)
        return when (datePreset) {
            DateRangePreset.SELECTED_PERIOD -> null
            DateRangePreset.TODAY -> "Today"
            DateRangePreset.LAST_7_DAYS -> "Last 7 Days"
            DateRangePreset.LAST_30_DAYS -> "Last 30 Days"
            DateRangePreset.CUSTOM -> {
                val s = customStartDate?.format(fmt) ?: "Start"
                val e = customEndDate?.format(fmt) ?: "Now"
                "$s – $e"
            }
        }
    }
}

val DefaultPaymentMethods = listOf(
    CardAccountsRegistry.SAVINGS_QR_ACCOUNT,
    "ShopeePay",
    "TNG eWallet",
    "Cash",
    "Bank Transfer",
    CardAccountsRegistry.OTHER_NON_CARD_METHOD
)

fun buildPaymentMethodOptions(
    cards: List<CreditCardAccount> = CardAccountsRegistry.getCards(),
    currentSelection: String = ""
): List<String> {
    val ordered = mutableListOf<String>()
    cards.forEach { card ->
        if (ordered.none { it.equals(card.name, ignoreCase = true) }) {
            ordered.add(card.name)
        }
    }
    DefaultPaymentMethods.forEach { method ->
        if (ordered.none { it.equals(method, ignoreCase = true) }) {
            ordered.add(method)
        }
    }
    val cleanSelection = currentSelection.trim()
    if (cleanSelection.isNotBlank() &&
        !cleanSelection.equals("Pick Card", ignoreCase = true) &&
        ordered.none { it.equals(cleanSelection, ignoreCase = true) }
    ) {
        ordered.add(0, cleanSelection)
    }
    return ordered
}

private val IncomePresetCategories = listOf(
    "Salary",
    "Bonus",
    "Freelance",
    "Transfer",
    "Refund",
    "Other"
)

/**
 * Applies period/date-range, category, tracked account / payment method, type, search query, and sort order.
 */
fun filterAndSortTransactions(
    allExpenses: List<Expense>,
    headerMonth: YearMonth?,
    selectedCategory: String,
    filterState: TransactionFilterState,
    creditCards: List<CreditCardAccount> = CardAccountsRegistry.getCards()
): List<Expense> {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)

    val dateBounds: Pair<Long, Long>? = when (filterState.datePreset) {
        DateRangePreset.SELECTED_PERIOD -> null
        DateRangePreset.TODAY -> {
            val start = today.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
            start to end
        }
        DateRangePreset.LAST_7_DAYS -> {
            val start = today.minusDays(6).atStartOfDay(zone).toInstant().toEpochMilli()
            val end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
            start to end
        }
        DateRangePreset.LAST_30_DAYS -> {
            val start = today.minusDays(29).atStartOfDay(zone).toInstant().toEpochMilli()
            val end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
            start to end
        }
        DateRangePreset.CUSTOM -> {
            val sDate = filterState.customStartDate
            val eDate = filterState.customEndDate
            val start = sDate?.atStartOfDay(zone)?.toInstant()?.toEpochMilli() ?: Long.MIN_VALUE
            val end = eDate?.plusDays(1)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli()?.minus(1L)
                ?: Long.MAX_VALUE
            if (start <= end) start to end else end to start
        }
    }

    val q = filterState.searchQuery.trim().lowercase(Locale.US)
    val filterMethod = filterState.paymentMethod.trim()
    val isFilteringTrackedAccount = filterMethod.equals(CardAccountsRegistry.SAVINGS_QR_ACCOUNT, ignoreCase = true) ||
        creditCards.any { it.name.equals(filterMethod, ignoreCase = true) }

    val filtered = allExpenses.filter { item ->
        val matchesDate = if (dateBounds != null) {
            item.timestamp in dateBounds.first..dateBounds.second
        } else {
            headerMonth == null || monthOf(item.timestamp) == headerMonth
        }
        if (!matchesDate) return@filter false

        val matchesType = when (filterState.typeFilter) {
            TransactionTypeFilter.ALL -> true
            TransactionTypeFilter.EXPENSE_ONLY -> !item.isIncome
            TransactionTypeFilter.INCOME_ONLY -> item.isIncome
        }
        if (!matchesType) return@filter false

        val matchesCategory = selectedCategory.equals("All", ignoreCase = true) ||
            item.category.equals(selectedCategory, ignoreCase = true)
        if (!matchesCategory) return@filter false

        val resolvedMethod = item.resolvedPaymentMethod()
        val trackedAccount = item.resolvedTrackedAccount(creditCards)
        val matchesPayment = when {
            filterMethod.isBlank() || filterMethod.equals("All", ignoreCase = true) -> true
            filterMethod.equals(ACCOUNT_FILTER_TOTAL_CARD_AND_QR, ignoreCase = true) ->
                trackedAccount != null
            isFilteringTrackedAccount ->
                trackedAccount?.equals(filterMethod, ignoreCase = true) == true
            else ->
                resolvedMethod.equals(filterMethod, ignoreCase = true)
        }
        if (!matchesPayment) return@filter false

        if (q.isBlank()) {
            true
        } else {
            val amtPlain = String.format(Locale.US, "%.2f", item.amount)
            val fxPlain = if (item.foreignAmount > 0.0) {
                "${item.foreignCurrency.lowercase(Locale.US)} ${String.format(Locale.US, "%.2f", item.foreignAmount)}"
            } else ""
            item.merchant.lowercase(Locale.US).contains(q) ||
                item.notes.lowercase(Locale.US).contains(q) ||
                item.category.lowercase(Locale.US).contains(q) ||
                resolvedMethod.lowercase(Locale.US).contains(q) ||
                item.source.lowercase(Locale.US).contains(q) ||
                amtPlain.contains(q) ||
                fxPlain.contains(q)
        }
    }

    return when (filterState.sortOption) {
        TransactionSortOption.DATE_DESC -> filtered.sortedWith(
            compareByDescending<Expense> { it.timestamp }.thenByDescending { it.id }
        )
        TransactionSortOption.DATE_ASC -> filtered.sortedWith(
            compareBy<Expense> { it.timestamp }.thenBy { it.id }
        )
        TransactionSortOption.AMOUNT_DESC -> filtered.sortedWith(
            compareByDescending<Expense> { it.amount }.thenByDescending { it.timestamp }
        )
        TransactionSortOption.AMOUNT_ASC -> filtered.sortedWith(
            compareBy<Expense> { it.amount }.thenByDescending { it.timestamp }
        )
    }
}

private fun sanitizeDecimalInput(raw: String, maxWholeDigits: Int = 9): String {
    val normalized = raw.replace(',', '.')
    val sb = StringBuilder()
    var hasDot = false
    var decimals = 0
    var wholeCount = 0
    for (ch in normalized) {
        if (ch.isDigit()) {
            if (hasDot) {
                if (decimals < 2) {
                    sb.append(ch)
                    decimals++
                }
            } else if (wholeCount < maxWholeDigits) {
                sb.append(ch)
                wholeCount++
            }
        } else if (ch == '.' && !hasDot) {
            if (sb.isEmpty()) {
                sb.append('0')
                wholeCount = 1
            }
            sb.append('.')
            hasDot = true
        }
    }
    return sb.toString()
}

private fun roundMoney2(value: Double): Double {
    if (value.isNaN() || value.isInfinite() || value <= 0.0) return 0.0
    return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).toDouble()
}

private fun formatInitialForeignInput(amount: Double): String {
    if (amount <= 0.0) return ""
    val roundedInt = amount.toLong()
    return if (kotlin.math.abs(amount - roundedInt.toDouble()) < 0.0001) {
        roundedInt.toString()
    } else {
        String.format(Locale.US, "%.2f", amount)
    }
}

private fun quickIncrementValuesForCurrency(currency: String): List<Int> {
    return when (currency.trim().uppercase(Locale.US)) {
        "JPY", "KRW" -> listOf(500, 1000, 2000, 5000, 10000)
        "IDR", "VND" -> listOf(10000, 25000, 50000, 100000, 250000)
        "THB", "TWD", "INR", "PHP" -> listOf(50, 100, 200, 500, 1000)
        else -> listOf(5, 10, 20, 50, 100)
    }
}

private fun localDateToUtcMillis(date: LocalDate): Long =
    date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun utcMillisToLocalDate(millis: Long): LocalDate =
    Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

/**
 * Search Bar + Sort Dropdown + Filter Button + Active Filter Summary Chips
 */
@Composable
fun TransactionSearchAndFilterBar(
    filterState: TransactionFilterState,
    onSearchChange: (String) -> Unit,
    onSortChange: (TransactionSortOption) -> Unit,
    onOpenFilterSheet: () -> Unit,
    onClearPaymentFilter: () -> Unit,
    onClearTypeFilter: () -> Unit,
    onClearDateFilter: () -> Unit,
    onResetAll: () -> Unit
) {
    val colors = SpendTheme.colors
    var sortMenuExpanded by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(SpendRadius.md),
                color = colors.surfaceCard,
                border = BorderStroke(1.dp, colors.cardBorder)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 46.dp)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = SpendIcons.Search,
                        contentDescription = "Search",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )

                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (filterState.searchQuery.isEmpty()) {
                            Text(
                                text = "Search shop, notes, RM...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = filterState.searchQuery,
                            onValueChange = onSearchChange,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.textPrimary),
                            cursorBrush = SolidColor(colors.brandPrimary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    if (filterState.searchQuery.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(colors.surfaceSubtle)
                                .clickable { onSearchChange("") },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = SpendIcons.Close,
                                contentDescription = "Clear search",
                                tint = colors.textSecondary,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }

            Box {
                val isNonDefaultSort = filterState.sortOption != TransactionSortOption.DATE_DESC
                Surface(
                    shape = RoundedCornerShape(SpendRadius.md),
                    color = if (isNonDefaultSort) colors.accentLavender else colors.surfaceCard,
                    border = BorderStroke(
                        1.dp,
                        if (isNonDefaultSort) colors.brandPrimary else colors.cardBorder
                    ),
                    modifier = Modifier
                        .height(46.dp)
                        .clip(RoundedCornerShape(SpendRadius.md))
                        .clickable { sortMenuExpanded = true }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = SpendIcons.Sort,
                            contentDescription = "Sort transactions",
                            tint = colors.brandPrimary,
                            modifier = Modifier.size(17.dp)
                        )
                        Text(
                            text = filterState.sortOption.shortLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textPrimary
                        )
                    }
                }

                DropdownMenu(
                    expanded = sortMenuExpanded,
                    onDismissRequest = { sortMenuExpanded = false }
                ) {
                    TransactionSortOption.values().forEach { option ->
                        val selected = filterState.sortOption == option
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = option.label,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (selected) colors.brandPrimary else colors.textPrimary
                                )
                            },
                            trailingIcon = if (selected) {
                                {
                                    Icon(
                                        imageVector = SpendIcons.Check,
                                        contentDescription = null,
                                        tint = colors.brandPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            } else null,
                            onClick = {
                                sortMenuExpanded = false
                                onSortChange(option)
                            }
                        )
                    }
                }
            }

            val activeCount = filterState.activeFilterCount
            Surface(
                shape = RoundedCornerShape(SpendRadius.md),
                color = if (activeCount > 0) colors.brandPrimary else colors.surfaceCard,
                border = BorderStroke(
                    1.dp,
                    if (activeCount > 0) colors.brandPrimary else colors.cardBorder
                ),
                modifier = Modifier
                    .height(46.dp)
                    .clip(RoundedCornerShape(SpendRadius.md))
                    .clickable { onOpenFilterSheet() }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    val fg = if (activeCount > 0) colors.onBrandPrimary else colors.brandPrimary
                    Icon(
                        imageVector = SpendIcons.Filter,
                        contentDescription = "Filters",
                        tint = fg,
                        modifier = Modifier.size(18.dp)
                    )
                    if (activeCount > 0) {
                        Text(
                            text = activeCount.toString(),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = fg
                        )
                    }
                }
            }
        }

        val dateChipLabel = filterState.dateRangeLabel()
        if (filterState.activeFilterCount > 0) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (filterState.typeFilter != TransactionTypeFilter.ALL) {
                    item(key = "active_type") {
                        ActiveFilterPill(
                            label = filterState.typeFilter.label,
                            onRemove = onClearTypeFilter
                        )
                    }
                }
                if (!filterState.paymentMethod.equals("All", ignoreCase = true)) {
                    item(key = "active_method") {
                        ActiveFilterPill(
                            label = accountFilterDisplayLabel(filterState.paymentMethod),
                            onRemove = onClearPaymentFilter
                        )
                    }
                }
                if (dateChipLabel != null) {
                    item(key = "active_date") {
                        ActiveFilterPill(
                            label = dateChipLabel,
                            onRemove = onClearDateFilter
                        )
                    }
                }
                item(key = "clear_all_filters") {
                    Text(
                        text = "Reset all",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.brandSecondary,
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .clickable { onResetAll() }
                    )
                }
            }
        }
    }
}

@Composable
private fun ActiveFilterPill(label: String, onRemove: () -> Unit) {
    val colors = SpendTheme.colors
    Surface(
        shape = RoundedCornerShape(SpendRadius.pill),
        color = colors.accentLavender,
        border = BorderStroke(1.dp, colors.brandPrimary.copy(alpha = 0.35f)),
        modifier = Modifier
            .clip(RoundedCornerShape(SpendRadius.pill))
            .clickable { onRemove() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.brandPrimary
            )
            Icon(
                imageVector = SpendIcons.Close,
                contentDescription = "Remove $label filter",
                tint = colors.brandPrimary,
                modifier = Modifier.size(12.dp)
            )
        }
    }
}

/**
 * Multi-Filter & Sort Modal Bottom Sheet (Category, Account / Payment Method, Type, Date Range, Sort)
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TransactionFilterSheet(
    currentFilter: TransactionFilterState,
    selectedCategory: String,
    availableCategories: List<String>,
    availablePaymentMethods: List<String>,
    onApply: (TransactionFilterState, String) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = SpendTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var draftCategory by remember(selectedCategory) { mutableStateOf(selectedCategory) }
    var draftPayment by remember(currentFilter) { mutableStateOf(currentFilter.paymentMethod) }
    var draftType by remember(currentFilter) { mutableStateOf(currentFilter.typeFilter) }
    var draftDatePreset by remember(currentFilter) { mutableStateOf(currentFilter.datePreset) }
    var draftStartDate by remember(currentFilter) {
        mutableStateOf(currentFilter.customStartDate ?: LocalDate.now().minusDays(7))
    }
    var draftEndDate by remember(currentFilter) {
        mutableStateOf(currentFilter.customEndDate ?: LocalDate.now())
    }
    var draftSort by remember(currentFilter) { mutableStateOf(currentFilter.sortOption) }

    var pickingStartDate by remember { mutableStateOf(false) }
    var pickingEndDate by remember { mutableStateOf(false) }
    val dateFmt = remember { DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.US) }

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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Filter & Sort",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                TextButton(onClick = {
                    onReset()
                    onDismiss()
                }) {
                    Text("Reset All", color = colors.brandSecondary)
                }
            }

            FilterSectionBlock(title = "Transaction Type") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TransactionTypeFilter.values().forEach { tf ->
                        SelectablePill(
                            label = tf.label,
                            selected = draftType == tf,
                            onClick = { draftType = tf },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            FilterSectionBlock(title = "Date Range") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DateRangePreset.values().forEach { preset ->
                        SelectablePill(
                            label = preset.label,
                            selected = draftDatePreset == preset,
                            onClick = { draftDatePreset = preset }
                        )
                    }
                }

                if (draftDatePreset == DateRangePreset.CUSTOM) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        DateFieldTile(
                            modifier = Modifier.weight(1f),
                            caption = "From",
                            value = draftStartDate.format(dateFmt),
                            onClick = { pickingStartDate = true }
                        )
                        DateFieldTile(
                            modifier = Modifier.weight(1f),
                            caption = "To",
                            value = draftEndDate.format(dateFmt),
                            onClick = { pickingEndDate = true }
                        )
                    }
                }
            }

            FilterSectionBlock(title = "Account / Payment Method") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val methods = remember(availablePaymentMethods) {
                        listOf("All", ACCOUNT_FILTER_TOTAL_CARD_AND_QR) + availablePaymentMethods
                    }
                    methods.forEach { methodKey ->
                        SelectablePill(
                            label = accountFilterDisplayLabel(methodKey),
                            selected = draftPayment.equals(methodKey, ignoreCase = true),
                            onClick = { draftPayment = methodKey }
                        )
                    }
                }
            }

            FilterSectionBlock(title = "Category") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    availableCategories.forEach { cat ->
                        CategoryChip(
                            label = cat,
                            selected = draftCategory.equals(cat, ignoreCase = true),
                            onClick = { draftCategory = cat }
                        )
                    }
                }
            }

            FilterSectionBlock(title = "Sort By") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TransactionSortOption.values().forEach { opt ->
                        SelectablePill(
                            label = opt.label,
                            selected = draftSort == opt,
                            onClick = { draftSort = opt }
                        )
                    }
                }
            }

            Button(
                onClick = {
                    val updated = currentFilter.copy(
                        paymentMethod = draftPayment,
                        typeFilter = draftType,
                        datePreset = draftDatePreset,
                        customStartDate = if (draftDatePreset == DateRangePreset.CUSTOM) draftStartDate else null,
                        customEndDate = if (draftDatePreset == DateRangePreset.CUSTOM) draftEndDate else null,
                        sortOption = draftSort
                    )
                    onApply(updated, draftCategory)
                    onDismiss()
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
                Text(
                    text = "Apply Filters",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.onBrandPrimary
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    if (pickingStartDate) {
        FintechDatePickerModal(
            initialDate = draftStartDate,
            onDateSelected = { chosen ->
                draftStartDate = chosen
                if (chosen.isAfter(draftEndDate)) draftEndDate = chosen
                pickingStartDate = false
            },
            onDismiss = { pickingStartDate = false }
        )
    }

    if (pickingEndDate) {
        FintechDatePickerModal(
            initialDate = draftEndDate,
            onDateSelected = { chosen ->
                draftEndDate = chosen
                if (chosen.isBefore(draftStartDate)) draftStartDate = chosen
                pickingEndDate = false
            },
            onDismiss = { pickingEndDate = false }
        )
    }
}

@Composable
private fun FilterSectionBlock(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = SpendTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = colors.textSecondary
        )
        content()
    }
}

@Composable
private fun SelectablePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = SpendTheme.colors
    val bg = if (selected) colors.brandPrimary else colors.surfaceSubtle
    val fg = if (selected) colors.onBrandPrimary else colors.textPrimary
    val borderColor = if (selected) colors.brandPrimary else colors.cardBorder

    Surface(
        shape = RoundedCornerShape(SpendRadius.pill),
        color = bg,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .clip(RoundedCornerShape(SpendRadius.pill))
            .clickable { onClick() }
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DateFieldTile(
    modifier: Modifier = Modifier,
    caption: String,
    value: String,
    onClick: () -> Unit
) {
    val colors = SpendTheme.colors
    Surface(
        shape = RoundedCornerShape(SpendRadius.md),
        color = colors.surfaceSubtle,
        border = BorderStroke(1.dp, colors.cardBorder),
        modifier = modifier
            .clip(RoundedCornerShape(SpendRadius.md))
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = SpendIcons.Calendar,
                contentDescription = caption,
                tint = colors.brandPrimary,
                modifier = Modifier.size(17.dp)
            )
            Column {
                Text(
                    text = caption,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textPrimary
                )
            }
        }
    }
}

/**
 * Modern Fintech Full-Screen Add & Edit Transaction Screen
 * Supports Everyday vs Trip assignment, Overseas foreign-currency entry (foreign amount + rate -> RM),
 * and direct RM correction at any time.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TransactionEditorDialog(
    db: ExpenseDb,
    categories: List<CategoryItem>,
    allExpenses: List<Expense>,
    trips: List<Trip> = emptyList(),
    existingTransaction: Expense? = null,
    defaultCategory: String = "Food",
    defaultPaymentMethod: String = CardAccountsRegistry.SAVINGS_QR_ACCOUNT,
    defaultTripId: Long? = null,
    onRequestDelete: ((Expense) -> Unit)? = null,
    onSaved: (Expense) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val colors = SpendTheme.colors
    val zone = remember { ZoneId.systemDefault() }
    val isEditing = existingTransaction != null

    val availableTrips = remember(trips, LiveSync.revision) {
        trips.ifEmpty { db.getTrips() }
    }
    val activeTrip = remember(availableTrips) {
        availableTrips.firstOrNull { it.isActive }
    }

    val creditCards = remember(CardAccountsRegistry.revision) {
        CardAccountsRegistry.getCards(context)
    }
    val initialNeedsCard = remember(existingTransaction, creditCards) {
        existingTransaction?.needsCardSelection(creditCards) == true
    }

    var isIncome by remember(existingTransaction) {
        mutableStateOf(existingTransaction?.isIncome ?: false)
    }

    // Selected trip assignment (`null` = Everyday Spending)
    var selectedTripId by remember(existingTransaction, defaultTripId, activeTrip?.id) {
        val initial = when {
            existingTransaction != null -> {
                if (existingTransaction.isIncome) null else existingTransaction.tripId
            }
            defaultTripId != null && defaultTripId > 0L -> defaultTripId
            else -> activeTrip?.id
        }
        mutableStateOf(initial)
    }

    val selectedTrip = remember(availableTrips, selectedTripId) {
        selectedTripId?.let { id -> availableTrips.firstOrNull { it.id == id } }
    }

    val existingHasFx = existingTransaction?.hasForeignFx == true

    // True when entering/editing a foreign-currency amount (Overseas trip or an existing FX record)
    var useForeignEntry by remember(existingTransaction, selectedTrip?.id) {
        val startForeign = when {
            existingTransaction != null -> existingTransaction.hasForeignFx
            selectedTrip != null && selectedTrip.isOverseas -> true
            else -> false
        }
        mutableStateOf(startForeign)
    }

    var foreignCurrencyCode by remember(existingTransaction, selectedTrip?.id) {
        val ccy = when {
            existingTransaction != null && existingTransaction.foreignCurrency.isNotBlank() ->
                existingTransaction.foreignCurrency
            selectedTrip != null && selectedTrip.isOverseas -> selectedTrip.currency
            else -> ""
        }
        mutableStateOf(ccy)
    }

    var foreignAmountText by remember(existingTransaction) {
        mutableStateOf(
            if (existingHasFx) formatInitialForeignInput(existingTransaction!!.foreignAmount) else ""
        )
    }

    var exchangeRateText by remember(existingTransaction, selectedTrip?.id) {
        val rateStr = when {
            existingHasFx -> formatExchangeRateText(existingTransaction!!.exchangeRate)
            selectedTrip != null && selectedTrip.isOverseas -> formatExchangeRateText(selectedTrip.defaultRate)
            else -> ""
        }
        mutableStateOf(rateStr)
    }

    // RM amount field — auto-computed while typing foreign amount/rate unless manually overridden
    var rmAmountText by remember(existingTransaction) {
        mutableStateOf(
            existingTransaction?.let { String.format(Locale.US, "%.2f", it.amount) } ?: ""
        )
    }

    var isRmManuallyOverridden by remember(existingTransaction) {
        val initOverridden = if (existingHasFx) {
            val expected = roundMoney2(existingTransaction!!.foreignAmount * existingTransaction.exchangeRate)
            kotlin.math.abs(existingTransaction.amount - expected) >= 0.01
        } else {
            false
        }
        mutableStateOf(initOverridden)
    }

    fun recomputeRmFromForeign(fxText: String, rateStr: String) {
        val fx = fxText.toDoubleOrNull() ?: 0.0
        val r = rateStr.toDoubleOrNull() ?: 0.0
        rmAmountText = if (fx > 0.0 && r > 0.0) {
            String.format(Locale.US, "%.2f", roundMoney2(fx * r))
        } else {
            ""
        }
    }

    fun switchTripSelection(nextTripId: Long?) {
        selectedTripId = nextTripId
        val nextTrip = nextTripId?.let { id -> availableTrips.firstOrNull { it.id == id } }
        if (nextTrip != null && nextTrip.isOverseas) {
            if (!existingHasFx || foreignCurrencyCode.isBlank()) {
                useForeignEntry = true
                foreignCurrencyCode = nextTrip.currency
                exchangeRateText = formatExchangeRateText(nextTrip.defaultRate)
                if (!isRmManuallyOverridden && foreignAmountText.isNotBlank()) {
                    recomputeRmFromForeign(foreignAmountText, exchangeRateText)
                }
            }
        } else if (!existingHasFx) {
            useForeignEntry = false
        }
    }

    var description by remember(existingTransaction) {
        mutableStateOf(existingTransaction?.merchant ?: "")
    }
    var selectedCategory by remember(existingTransaction, defaultCategory) {
        mutableStateOf(
            existingTransaction?.category
                ?: if (!defaultCategory.equals("All", ignoreCase = true)) defaultCategory
                else categories.firstOrNull()?.name ?: "Food"
        )
    }
    var selectedPaymentMethod by remember(existingTransaction, defaultPaymentMethod) {
        val initial = when {
            existingTransaction == null -> {
                if (!defaultPaymentMethod.equals("All", ignoreCase = true) &&
                    !defaultPaymentMethod.equals(ACCOUNT_FILTER_TOTAL_CARD_AND_QR, ignoreCase = true)
                ) {
                    defaultPaymentMethod
                } else {
                    CardAccountsRegistry.SAVINGS_QR_ACCOUNT
                }
            }
            existingTransaction.needsCardSelection(creditCards) -> ""
            else -> existingTransaction.resolvedPaymentMethod()
        }
        mutableStateOf(initial)
    }
    val initialDateTime = remember(existingTransaction) {
        val ts = existingTransaction?.timestamp ?: System.currentTimeMillis()
        Instant.ofEpochMilli(ts).atZone(zone)
    }
    var selectedDate by remember(existingTransaction) {
        mutableStateOf(initialDateTime.toLocalDate())
    }
    var selectedTime by remember(existingTransaction) {
        mutableStateOf(initialDateTime.toLocalTime().withSecond(0).withNano(0))
    }
    var notes by remember(existingTransaction) {
        mutableStateOf(existingTransaction?.notes ?: "")
    }

    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    var showNewCategoryPrompt by remember { mutableStateOf(false) }
    var showCustomMethodPrompt by remember { mutableStateOf(false) }
    var showManageCardsSheet by remember { mutableStateOf(false) }

    val amountFocusRequester = remember { FocusRequester() }
    LaunchedEffect(isEditing) {
        if (!isEditing) {
            runCatching { amountFocusRequester.requestFocus() }
        }
    }

    val recentMerchants = remember(allExpenses, isIncome) {
        val ignored = setOf(
            "manual expense", "income", "mae qr payment", "shopeepay payment",
            "samsung wallet", "samsung wallet qr", "maybank qr", "shopeepay qr"
        )
        allExpenses
            .filter { it.isIncome == isIncome && it.merchant.trim().lowercase(Locale.US) !in ignored }
            .distinctBy { it.merchant.trim().lowercase(Locale.US) }
            .take(8)
    }

    val displayedCategories = remember(categories, isIncome, selectedCategory) {
        val base = if (isIncome) {
            val combined = mutableListOf<String>()
            IncomePresetCategories.forEach { combined.add(it) }
            categories.map { it.name }.forEach { name ->
                if (combined.none { it.equals(name, ignoreCase = true) }) combined.add(name)
            }
            combined
        } else {
            categories.map { it.name }.toMutableList()
        }
        if (selectedCategory.isNotBlank() && base.none { it.equals(selectedCategory, ignoreCase = true) }) {
            base.add(0, selectedCategory)
        }
        base
    }

    val displayedPaymentMethods = remember(creditCards, selectedPaymentMethod) {
        buildPaymentMethodOptions(creditCards, selectedPaymentMethod)
    }

    val isForeignModeActive = !isIncome && useForeignEntry &&
        (selectedTrip?.isOverseas == true || existingHasFx)
    val activeFxCurrency = remember(selectedTrip, foreignCurrencyCode) {
        when {
            selectedTrip != null && selectedTrip.isOverseas && !existingHasFx -> selectedTrip.currency
            foreignCurrencyCode.isNotBlank() -> foreignCurrencyCode.uppercase(Locale.US)
            selectedTrip != null && selectedTrip.isOverseas -> selectedTrip.currency
            else -> "USD"
        }
    }

    val parsedForeignAmount = foreignAmountText.toDoubleOrNull() ?: 0.0
    val parsedExchangeRate = exchangeRateText.toDoubleOrNull() ?: 0.0
    val parsedRmAmount = rmAmountText.toDoubleOrNull() ?: 0.0

    val canSave = if (isForeignModeActive) {
        parsedForeignAmount > 0.0 && parsedExchangeRate > 0.0 && parsedRmAmount > 0.0
    } else {
        parsedRmAmount > 0.0
    }

    val accentColor = if (isIncome) colors.success else colors.brandPrimary
    val accentOnColor = if (isIncome) colors.onSuccess else colors.onBrandPrimary
    val accentContainer = if (isIncome) colors.successContainer else colors.accentLavender
    val dateFormatter = remember { DateTimeFormatter.ofPattern("EEE, dd MMM yyyy", Locale.US) }
    val timeFormatter = remember { DateTimeFormatter.ofPattern("hh:mm a", Locale.US) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = true
        )
    ) {
        SyncSystemBars(
            statusBarColor = colors.background,
            navigationBarColor = colors.surfaceCard
        )

        Surface(
            modifier = Modifier.fillMaxSize(),
            color = colors.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = CircleShape,
                        color = colors.surfaceCard,
                        border = BorderStroke(1.dp, colors.cardBorder),
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable { onDismiss() }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = SpendIcons.Close,
                                contentDescription = "Close",
                                tint = colors.textPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    Text(
                        text = if (isEditing) "Edit Transaction" else "New Transaction",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )

                    if (isEditing && existingTransaction != null && onRequestDelete != null) {
                        Surface(
                            shape = CircleShape,
                            color = colors.dangerContainer,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable {
                                    onDismiss()
                                    onRequestDelete(existingTransaction)
                                }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = SpendIcons.Trash,
                                    contentDescription = "Delete transaction",
                                    tint = colors.danger,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    } else {
                        Spacer(modifier = Modifier.size(40.dp))
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // 1. Income / Expense Segmented Control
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
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            SegmentedTypeTab(
                                modifier = Modifier.weight(1f),
                                label = "Expense",
                                icon = SpendIcons.TrendDown,
                                selected = !isIncome,
                                activeColor = colors.brandPrimary,
                                activeContentColor = colors.onBrandPrimary,
                                onClick = {
                                    if (isIncome) {
                                        isIncome = false
                                        if (selectedCategory in IncomePresetCategories && !selectedCategory.equals("Other", true)) {
                                            selectedCategory = categories.firstOrNull()?.name ?: "Food"
                                        }
                                    }
                                }
                            )
                            SegmentedTypeTab(
                                modifier = Modifier.weight(1f),
                                label = "Income",
                                icon = SpendIcons.TrendUp,
                                selected = isIncome,
                                activeColor = colors.success,
                                activeContentColor = colors.onSuccess,
                                onClick = {
                                    if (!isIncome) {
                                        isIncome = true
                                        selectedCategory = "Salary"
                                        if (!isEditing) selectedPaymentMethod = "Bank Transfer"
                                    }
                                }
                            )
                        }
                    }

                    // 1B. Travel Mode / Everyday Destination Selector (Expenses)
                    if (!isIncome && (availableTrips.isNotEmpty() || selectedTripId != null)) {
                        FintechSurfaceCard(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(14.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = SpendIcons.Plane,
                                        contentDescription = null,
                                        tint = if (selectedTrip != null) colors.brandPrimary else colors.textSecondary,
                                        modifier = Modifier.size(17.dp)
                                    )
                                    Text(
                                        text = "Spending Ledger",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = colors.textPrimary
                                    )
                                }

                                if (selectedTrip != null) {
                                    Text(
                                        text = if (selectedTrip.isOverseas) {
                                            "Overseas (${selectedTrip.currency})"
                                        } else {
                                            "Local Trip (RM)"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.brandPrimary
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SelectablePill(
                                    label = "Everyday Spending",
                                    selected = selectedTripId == null,
                                    onClick = { switchTripSelection(null) }
                                )
                                availableTrips.forEach { trip ->
                                    val pillLabel = buildString {
                                        append(trip.name)
                                        if (trip.isOverseas) append(" (${trip.currency})")
                                        if (trip.isActive) append(" • Active")
                                    }
                                    SelectablePill(
                                        label = pillLabel,
                                        selected = selectedTripId == trip.id,
                                        onClick = { switchTripSelection(trip.id) }
                                    )
                                }
                            }
                        }
                    }

                    // 2. Amount Input Card (Foreign Currency + RM Conversion OR Standard RM)
                    FintechSurfaceCard(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(18.dp)
                    ) {
                        val canToggleFxEntry = !isIncome && (selectedTrip?.isOverseas == true || existingHasFx)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = when {
                                    isIncome -> "AMOUNT RECEIVED"
                                    isForeignModeActive -> "FOREIGN AMOUNT SPENT ($activeFxCurrency)"
                                    else -> "AMOUNT SPENT"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary
                            )

                            if (canToggleFxEntry) {
                                val switchCurrencyLabel = if (isForeignModeActive) {
                                    "Enter in RM instead"
                                } else {
                                    "Enter in $activeFxCurrency"
                                }
                                Text(
                                    text = switchCurrencyLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.brandSecondary,
                                    modifier = Modifier.clickable {
                                        val nextForeign = !useForeignEntry
                                        useForeignEntry = nextForeign
                                        if (nextForeign) {
                                            if (foreignCurrencyCode.isBlank()) {
                                                foreignCurrencyCode = selectedTrip?.currency ?: "USD"
                                            }
                                            if (exchangeRateText.isBlank()) {
                                                exchangeRateText = formatExchangeRateText(
                                                    selectedTrip?.defaultRate ?: 1.0
                                                )
                                            }
                                            if (foreignAmountText.isNotBlank() && !isRmManuallyOverridden) {
                                                recomputeRmFromForeign(foreignAmountText, exchangeRateText)
                                            }
                                        }
                                    }
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        if (isForeignModeActive) {
                            // Primary Large Foreign Amount Field
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = accentContainer
                                ) {
                                    Text(
                                        text = activeFxCurrency,
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = accentColor,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }

                                Box(
                                    modifier = Modifier.weight(1f),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    if (foreignAmountText.isEmpty()) {
                                        Text(
                                            text = "0",
                                            style = MaterialTheme.typography.displayLarge,
                                            color = colors.textSecondary.copy(alpha = 0.42f)
                                        )
                                    }
                                    BasicTextField(
                                        value = foreignAmountText,
                                        onValueChange = { raw ->
                                            val cleaned = sanitizeDecimalInput(raw, maxWholeDigits = 10)
                                            foreignAmountText = cleaned
                                            if (!isRmManuallyOverridden) {
                                                recomputeRmFromForeign(cleaned, exchangeRateText)
                                            }
                                        },
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.displayLarge.copy(
                                            color = accentColor
                                        ),
                                        cursorBrush = SolidColor(accentColor),
                                        keyboardOptions = KeyboardOptions(
                                            keyboardType = KeyboardType.Decimal,
                                            imeAction = ImeAction.Next
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .focusRequester(amountFocusRequester)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            val fxIncrements = remember(activeFxCurrency) {
                                quickIncrementValuesForCurrency(activeFxCurrency)
                            }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(fxIncrements) { addVal ->
                                    Surface(
                                        shape = RoundedCornerShape(SpendRadius.pill),
                                        color = colors.surfaceSubtle,
                                        border = BorderStroke(1.dp, colors.cardBorder),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(SpendRadius.pill))
                                            .clickable {
                                                val next = (foreignAmountText.toDoubleOrNull() ?: 0.0) + addVal
                                                foreignAmountText = formatInitialForeignInput(next)
                                                if (!isRmManuallyOverridden) {
                                                    recomputeRmFromForeign(foreignAmountText, exchangeRateText)
                                                }
                                            }
                                    ) {
                                        Text(
                                            text = "+$addVal",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = colors.brandPrimary,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                                if (foreignAmountText.isNotEmpty()) {
                                    item {
                                        Surface(
                                            shape = RoundedCornerShape(SpendRadius.pill),
                                            color = colors.dangerContainer,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(SpendRadius.pill))
                                                .clickable {
                                                    foreignAmountText = ""
                                                    isRmManuallyOverridden = false
                                                    rmAmountText = ""
                                                }
                                        ) {
                                            Text(
                                                text = "Clear",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = colors.danger,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(14.dp))

                            // Exchange Rate + Editable RM Amount Box (lets user correct exact RM later)
                            Surface(
                                shape = RoundedCornerShape(SpendRadius.md),
                                color = colors.surfaceSubtle,
                                border = BorderStroke(1.dp, colors.cardBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = if (isRmManuallyOverridden) {
                                                "RM Amount (Manually Corrected)"
                                            } else {
                                                "Converted to RM (Editable)"
                                            },
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isRmManuallyOverridden) colors.brandSecondary else colors.textPrimary
                                        )

                                        if (isRmManuallyOverridden && parsedForeignAmount > 0.0 && parsedExchangeRate > 0.0) {
                                            Text(
                                                text = "Recalculate",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = colors.brandPrimary,
                                                modifier = Modifier.clickable {
                                                    isRmManuallyOverridden = false
                                                    recomputeRmFromForeign(foreignAmountText, exchangeRateText)
                                                }
                                            )
                                        }
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        OutlinedTextField(
                                            value = exchangeRateText,
                                            onValueChange = { raw ->
                                                val cleanedRate = sanitizeRateInput(raw)
                                                exchangeRateText = cleanedRate
                                                if (!isRmManuallyOverridden) {
                                                    recomputeRmFromForeign(foreignAmountText, cleanedRate)
                                                }
                                            },
                                            label = { Text("Rate (1 $activeFxCurrency)") },
                                            singleLine = true,
                                            shape = RoundedCornerShape(SpendRadius.sm),
                                            keyboardOptions = KeyboardOptions(
                                                keyboardType = KeyboardType.Decimal,
                                                imeAction = ImeAction.Next
                                            ),
                                            modifier = Modifier.weight(0.95f)
                                        )

                                        OutlinedTextField(
                                            value = rmAmountText,
                                            onValueChange = { raw ->
                                                rmAmountText = sanitizeDecimalInput(raw)
                                                isRmManuallyOverridden = true
                                            },
                                            label = { Text("RM Amount") },
                                            prefix = { Text("RM ") },
                                            singleLine = true,
                                            shape = RoundedCornerShape(SpendRadius.sm),
                                            keyboardOptions = KeyboardOptions(
                                                keyboardType = KeyboardType.Decimal,
                                                imeAction = ImeAction.Next
                                            ),
                                            modifier = Modifier.weight(1.05f)
                                        )
                                    }

                                    Text(
                                        text = "Stores foreign amount, currency ($activeFxCurrency), rate, and RM amount. Edit RM anytime once your card statement settles.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textSecondary
                                    )
                                }
                            }
                        } else {
                            // Standard RM Entry Mode
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = accentContainer
                                ) {
                                    Text(
                                        text = if (selectedTrip != null) "RM" else ThemePreferences.currencySymbol,
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = accentColor,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }

                                Box(
                                    modifier = Modifier.weight(1f),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    if (rmAmountText.isEmpty()) {
                                        Text(
                                            text = "0.00",
                                            style = MaterialTheme.typography.displayLarge,
                                            color = colors.textSecondary.copy(alpha = 0.42f)
                                        )
                                    }
                                    BasicTextField(
                                        value = rmAmountText,
                                        onValueChange = { rmAmountText = sanitizeDecimalInput(it) },
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.displayLarge.copy(
                                            color = accentColor
                                        ),
                                        cursorBrush = SolidColor(accentColor),
                                        keyboardOptions = KeyboardOptions(
                                            keyboardType = KeyboardType.Decimal,
                                            imeAction = ImeAction.Next
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .focusRequester(amountFocusRequester)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(listOf(5, 10, 20, 50, 100)) { addVal ->
                                    Surface(
                                        shape = RoundedCornerShape(SpendRadius.pill),
                                        color = colors.surfaceSubtle,
                                        border = BorderStroke(1.dp, colors.cardBorder),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(SpendRadius.pill))
                                            .clickable {
                                                val next = (rmAmountText.toDoubleOrNull() ?: 0.0) + addVal
                                                rmAmountText = String.format(Locale.US, "%.2f", next)
                                            }
                                    ) {
                                        Text(
                                            text = "+$addVal",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = colors.brandPrimary,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                                if (rmAmountText.isNotEmpty()) {
                                    item {
                                        Surface(
                                            shape = RoundedCornerShape(SpendRadius.pill),
                                            color = colors.dangerContainer,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(SpendRadius.pill))
                                                .clickable { rmAmountText = "" }
                                        ) {
                                            Text(
                                                text = "Clear",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = colors.danger,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 3. Description / Merchant + Smart Suggestions
                    FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = if (isIncome) "Income Source / Description" else "Merchant / Description",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.textPrimary
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = description,
                            onValueChange = { next ->
                                description = next
                                if (!isEditing && !isIncome && next.length >= 3) {
                                    val suggested = TransactionParser.suggestCategory(next, "")
                                    if (!suggested.equals("Other", ignoreCase = true)) {
                                        selectedCategory = suggested
                                    }
                                }
                            },
                            placeholder = {
                                Text(
                                    when {
                                        isIncome -> "e.g. Monthly Salary, Grab Refund"
                                        selectedTrip?.isOverseas == true -> "e.g. Ichiran Ramen, Suica Top-Up, Hotel"
                                        else -> "e.g. Nasi Kandar Pelita, Zus Coffee"
                                    }
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(SpendRadius.md),
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Words,
                                imeAction = ImeAction.Next
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )

                        if (recentMerchants.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "Recent",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(recentMerchants, key = { it.id }) { sample ->
                                    Surface(
                                        shape = RoundedCornerShape(SpendRadius.pill),
                                        color = colors.surfaceSubtle,
                                        border = BorderStroke(1.dp, colors.cardBorder),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(SpendRadius.pill))
                                            .clickable {
                                                description = sample.merchant
                                                selectedCategory = sample.category
                                                val sampleMethod = sample.resolvedPaymentMethod()
                                                if (!sampleMethod.equals("Pick Card", ignoreCase = true)) {
                                                    selectedPaymentMethod = sampleMethod
                                                }
                                            }
                                    ) {
                                        Text(
                                            text = sample.merchant,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textPrimary,
                                            maxLines = 1,
                                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 4. Account / Payment Method Selection (Credit Cards & Savings (QR) first)
                    FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = SpendIcons.CreditCard,
                                    contentDescription = null,
                                    tint = colors.brandPrimary,
                                    modifier = Modifier.size(17.dp)
                                )
                                Text(
                                    text = "Account / Payment Method",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colors.textPrimary
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    text = "Cards",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.brandPrimary,
                                    modifier = Modifier.clickable { showManageCardsSheet = true }
                                )
                                Text(
                                    text = "+ Other",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.brandSecondary,
                                    modifier = Modifier.clickable { showCustomMethodPrompt = true }
                                )
                            }
                        }

                        if (initialNeedsCard && selectedPaymentMethod.isBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "⚠ Card could not be auto-detected from '${existingTransaction?.source.orEmpty()}' — please pick below.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.warning
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            displayedPaymentMethods.forEach { method ->
                                SelectablePill(
                                    label = method,
                                    selected = selectedPaymentMethod.equals(method, ignoreCase = true),
                                    onClick = { selectedPaymentMethod = method }
                                )
                            }
                        }
                    }

                    // 5. Category Selection
                    FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Category",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.textPrimary
                            )
                            Text(
                                text = "+ Custom",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.brandSecondary,
                                modifier = Modifier.clickable { showNewCategoryPrompt = true }
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            displayedCategories.forEach { catName ->
                                CategoryChip(
                                    label = catName,
                                    selected = selectedCategory.equals(catName, ignoreCase = true),
                                    onClick = { selectedCategory = catName }
                                )
                            }
                        }
                    }

                    // 6. Date & Time Selection
                    FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Date & Time",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.textPrimary
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                val today = LocalDate.now(zone)
                                Text(
                                    text = "Today",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selectedDate == today) colors.brandPrimary else colors.textSecondary,
                                    modifier = Modifier.clickable { selectedDate = today }
                                )
                                Text(
                                    text = "•",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.textSecondary
                                )
                                Text(
                                    text = "Yesterday",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selectedDate == today.minusDays(1)) colors.brandPrimary else colors.textSecondary,
                                    modifier = Modifier.clickable { selectedDate = today.minusDays(1) }
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            DateFieldTile(
                                modifier = Modifier.weight(1.2f),
                                caption = "Date",
                                value = selectedDate.format(dateFormatter),
                                onClick = { showDatePicker = true }
                            )

                            Surface(
                                shape = RoundedCornerShape(SpendRadius.md),
                                color = colors.surfaceSubtle,
                                border = BorderStroke(1.dp, colors.cardBorder),
                                modifier = Modifier
                                    .weight(0.85f)
                                    .clip(RoundedCornerShape(SpendRadius.md))
                                    .clickable { showTimePicker = true }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = SpendIcons.Clock,
                                        contentDescription = "Time",
                                        tint = colors.brandPrimary,
                                        modifier = Modifier.size(17.dp)
                                    )
                                    Column {
                                        Text(
                                            text = "Time",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textSecondary
                                        )
                                        Text(
                                            text = selectedTime.format(timeFormatter),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = colors.textPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 7. Notes
                    FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = SpendIcons.Notes,
                                contentDescription = null,
                                tint = colors.brandPrimary,
                                modifier = Modifier.size(17.dp)
                            )
                            Text(
                                text = "Notes (Optional)",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.textPrimary
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = notes,
                            onValueChange = { notes = it },
                            placeholder = { Text("Add receipt details, items, or memo...") },
                            minLines = 2,
                            maxLines = 4,
                            shape = RoundedCornerShape(SpendRadius.md),
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Sentences
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                }

                // Sticky Bottom Save Bar
                Surface(
                    color = colors.surfaceCard,
                    border = BorderStroke(1.dp, colors.cardBorder)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        val buttonFg = if (canSave) accentOnColor else colors.textSecondary.copy(alpha = 0.6f)
                        Button(
                            enabled = canSave,
                            onClick = {
                                val chosenTimestamp = ZonedDateTime.of(selectedDate, selectedTime, zone)
                                    .toInstant()
                                    .toEpochMilli()
                                val cleanMerchant = description.trim().ifBlank {
                                    if (isIncome) selectedCategory.ifBlank { "Income" } else "Manual Expense"
                                }
                                val rawChosenMethod = selectedPaymentMethod.trim()
                                val finalTripId = if (isIncome) null else selectedTripId
                                val fxAmtToSave = if (isForeignModeActive) parsedForeignAmount else 0.0
                                val fxCcyToSave = if (isForeignModeActive) activeFxCurrency else ""
                                val fxRateToSave = if (isForeignModeActive) parsedExchangeRate else 0.0

                                if (isEditing && existingTransaction != null) {
                                    val methodToPersist = if (rawChosenMethod.equals("Pick Card", ignoreCase = true)) {
                                        ""
                                    } else {
                                        rawChosenMethod
                                    }
                                    val updated = db.updateTransaction(
                                        expenseId = existingTransaction.id,
                                        amount = parsedRmAmount,
                                        merchant = cleanMerchant,
                                        category = selectedCategory,
                                        isIncome = isIncome,
                                        paymentMethod = methodToPersist,
                                        timestamp = chosenTimestamp,
                                        notes = notes,
                                        tripId = finalTripId,
                                        foreignAmount = fxAmtToSave,
                                        foreignCurrency = fxCcyToSave,
                                        exchangeRate = fxRateToSave
                                    )
                                    if (updated != null) onSaved(updated)
                                    onDismiss()
                                } else {
                                    val cleanMethod = rawChosenMethod.ifBlank { "Manual" }
                                    val saved = db.insertIfNotDuplicate(
                                        expense = Expense(
                                            amount = parsedRmAmount,
                                            merchant = cleanMerchant,
                                            source = "Manual ($cleanMethod)",
                                            pkg = "manual",
                                            timestamp = chosenTimestamp,
                                            category = selectedCategory,
                                            isIncome = isIncome,
                                            paymentMethod = cleanMethod,
                                            notes = notes.trim(),
                                            tripId = finalTripId,
                                            foreignAmount = fxAmtToSave,
                                            foreignCurrency = fxCcyToSave,
                                            exchangeRate = fxRateToSave
                                        ),
                                        bypassDedup = true,
                                        explicitEveryday = (finalTripId == null)
                                    )
                                    if (saved != null) {
                                        if (!saved.isIncome) {
                                            QrPromptHelper.showExpenseLoggedNotification(context, saved)
                                        }
                                        onSaved(saved)
                                    }
                                    onDismiss()
                                }
                            },
                            shape = RoundedCornerShape(SpendRadius.md),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = accentColor,
                                contentColor = accentOnColor,
                                disabledContainerColor = colors.surfaceSubtle,
                                disabledContentColor = colors.textSecondary.copy(alpha = 0.6f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                        ) {
                            Icon(
                                imageVector = SpendIcons.Check,
                                contentDescription = null,
                                tint = buttonFg,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = when {
                                    isEditing -> "Save Changes"
                                    isIncome -> "Save Income"
                                    selectedTrip != null -> "Save to ${selectedTrip.name}"
                                    else -> "Save Expense"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = buttonFg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }

    if (showDatePicker) {
        FintechDatePickerModal(
            initialDate = selectedDate,
            onDateSelected = {
                selectedDate = it
                showDatePicker = false
            },
            onDismiss = { showDatePicker = false }
        )
    }

    if (showTimePicker) {
        val timeState = rememberTimePickerState(
            initialHour = selectedTime.hour,
            initialMinute = selectedTime.minute,
            is24Hour = false
        )
        AlertDialog(
            onDismissRequest = { showTimePicker = false },
            containerColor = colors.surfaceCard,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text("Select Time") },
            text = {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    TimePicker(state = timeState)
                }
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.brandPrimary,
                        contentColor = colors.onBrandPrimary
                    ),
                    onClick = {
                        selectedTime = LocalTime.of(timeState.hour, timeState.minute)
                        showTimePicker = false
                    }
                ) {
                    Text("OK")
                }
            },
            dismissButton = {
                TextButton(onClick = { showTimePicker = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showNewCategoryPrompt) {
        QuickTextPromptDialog(
            title = "New Category",
            label = "Category name (e.g. Coffee, Parking)",
            onConfirm = { raw ->
                val clean = raw.trim()
                if (clean.isNotBlank()) {
                    db.addCategory(clean)
                    selectedCategory = clean
                }
                showNewCategoryPrompt = false
            },
            onDismiss = { showNewCategoryPrompt = false }
        )
    }

    if (showCustomMethodPrompt) {
        QuickTextPromptDialog(
            title = "Custom Payment Method",
            label = "Method (e.g. GrabPay, Wise, Cash)",
            onConfirm = { raw ->
                val clean = raw.trim()
                if (clean.isNotBlank()) {
                    selectedPaymentMethod = clean
                }
                showCustomMethodPrompt = false
            },
            onDismiss = { showCustomMethodPrompt = false }
        )
    }

    if (showManageCardsSheet) {
        ManageCardsSheet(
            db = db,
            cards = creditCards,
            onCardsChanged = { _ -> },
            onDismiss = { showManageCardsSheet = false }
        )
    }
}

@Composable
private fun SegmentedTypeTab(
    modifier: Modifier = Modifier,
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    activeColor: Color,
    activeContentColor: Color,
    onClick: () -> Unit
) {
    val colors = SpendTheme.colors
    val contentFg = if (selected) activeContentColor else colors.textSecondary

    Surface(
        shape = RoundedCornerShape(SpendRadius.pill),
        color = if (selected) activeColor else Color.Transparent,
        modifier = modifier
            .clip(RoundedCornerShape(SpendRadius.pill))
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentFg,
                modifier = Modifier.size(17.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                color = contentFg
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FintechDatePickerModal(
    initialDate: LocalDate,
    onDateSelected: (LocalDate) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = SpendTheme.colors
    val pickerState = rememberDatePickerState(
        initialSelectedDateMillis = localDateToUtcMillis(initialDate)
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        colors = DatePickerDefaults.colors(containerColor = colors.surfaceCard),
        confirmButton = {
            Button(
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.brandPrimary,
                    contentColor = colors.onBrandPrimary
                ),
                onClick = {
                    val millis = pickerState.selectedDateMillis
                    val chosen = if (millis != null) utcMillisToLocalDate(millis) else initialDate
                    onDateSelected(chosen)
                }
            ) {
                Text("Select")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    ) {
        DatePicker(state = pickerState)
    }
}

@Composable
private fun QuickTextPromptDialog(
    title: String,
    label: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = SpendTheme.colors
    var value by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceCard,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(label) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words)
            )
        },
        confirmButton = {
            Button(
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.brandPrimary,
                    contentColor = colors.onBrandPrimary
                ),
                onClick = { onConfirm(value) }
            ) {
                Text("Add")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
