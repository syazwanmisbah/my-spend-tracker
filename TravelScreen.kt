package com.personal.spendtracker

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlin.math.abs

enum class TripBreakdownTab(val label: String) {
    BY_DAY("By Day"),
    BY_CATEGORY("By Category"),
    BY_ACCOUNT("By Account")
}

data class OverseasCurrencyPreset(
    val code: String,
    val label: String,
    val sampleRateToRm: String
)

val OverseasCurrencyPresets = listOf(
    OverseasCurrencyPreset("JPY", "Japanese Yen", "0.0300"),
    OverseasCurrencyPreset("THB", "Thai Baht", "0.1300"),
    OverseasCurrencyPreset("SGD", "Singapore Dollar", "3.3500"),
    OverseasCurrencyPreset("USD", "US Dollar", "4.4500"),
    OverseasCurrencyPreset("EUR", "Euro", "4.8500"),
    OverseasCurrencyPreset("IDR", "Indonesian Rupiah", "0.00028"),
    OverseasCurrencyPreset("KRW", "Korean Won", "0.0032"),
    OverseasCurrencyPreset("GBP", "British Pound", "5.6500"),
    OverseasCurrencyPreset("AUD", "Australian Dollar", "2.9000"),
    OverseasCurrencyPreset("CNY", "Chinese Yuan", "0.6200"),
    OverseasCurrencyPreset("TWD", "Taiwan Dollar", "0.1380"),
    OverseasCurrencyPreset("VND", "Vietnamese Dong", "0.00018")
)

private val ForeignGroupingFormat = DecimalFormat("#,##0.##", DecimalFormatSymbols(Locale.US))
private val ExchangeRateFormat = DecimalFormat("0.######", DecimalFormatSymbols(Locale.US))

fun formatForeignAmountText(
    amount: Double,
    currency: String,
    masked: Boolean = ThemePreferences.hideAmounts
): String {
    val ccy = currency.trim().uppercase(Locale.US).ifBlank { "FX" }
    if (masked) return "$ccy ••••"
    return "$ccy ${ForeignGroupingFormat.format(abs(amount))}"
}

fun formatExchangeRateText(rate: Double): String {
    if (rate <= 0.0) return "1"
    return ExchangeRateFormat.format(rate)
}

fun sanitizeRateInput(raw: String): String {
    val normalized = raw.replace(',', '.')
    val sb = StringBuilder()
    var hasDot = false
    var decimals = 0
    for (ch in normalized) {
        if (ch.isDigit()) {
            if (hasDot) {
                if (decimals < 6) {
                    sb.append(ch)
                    decimals++
                }
            } else if (sb.length < 7) {
                sb.append(ch)
            }
        } else if (ch == '.' && !hasDot) {
            if (sb.isEmpty()) sb.append('0')
            sb.append('.')
            hasDot = true
        }
    }
    return sb.toString()
}

private fun sanitizeBudgetDecimalInput(raw: String): String {
    val normalized = raw.replace(',', '.')
    val sb = StringBuilder()
    var hasDot = false
    var decimals = 0
    for (ch in normalized) {
        if (ch.isDigit()) {
            if (hasDot) {
                if (decimals < 2) {
                    sb.append(ch)
                    decimals++
                }
            } else if (sb.length < 9) {
                sb.append(ch)
            }
        } else if (ch == '.' && !hasDot) {
            if (sb.isEmpty()) sb.append('0')
            sb.append('.')
            hasDot = true
        }
    }
    return sb.toString()
}

private fun tripLocalDateToEpochStart(date: LocalDate, zone: ZoneId): Long =
    date.atStartOfDay(zone).toInstant().toEpochMilli()

private fun tripEpochToLocalDate(millis: Long, zone: ZoneId): LocalDate =
    if (millis <= 0L) LocalDate.now(zone) else Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

private fun tripLocalDateToUtcMillis(date: LocalDate): Long =
    date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun tripUtcMillisToLocalDate(millis: Long): LocalDate =
    Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

private data class TripCategoryRow(
    val name: String,
    val amountRm: Double,
    val percentage: Double,
    val txCount: Int
)

private data class TripAccountRow(
    val label: String,
    val subtitle: String,
    val amountRm: Double,
    val txCount: Int,
    val isPrimaryAccount: Boolean
)

private data class TripDayGroup(
    val dayDate: LocalDate,
    val label: String,
    val totalRm: Double,
    val records: List<Expense>
)

/**
 * Dedicated Travel Mode Screen — manages Local & Overseas trips and shows per-trip totals,
 * budget left, and breakdowns by category, by account (each card + Savings (QR)), and by day.
 */
@Composable
fun TravelScreen(
    db: ExpenseDb,
    trips: List<Trip>,
    allTransactions: List<Expense>,
    creditCards: List<CreditCardAccount>,
    onOpenAddForTrip: (Trip) -> Unit,
    onOpenEditTransaction: (Expense) -> Unit,
    onOpenQuickCategorize: (Expense) -> Unit,
    onOpenPickCard: (Expense) -> Unit,
    onOpenMoveTransaction: (Expense) -> Unit,
    onOpenDeleteTransaction: (Expense) -> Unit,
    onOpenManageCards: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val colors = SpendTheme.colors
    val spacing = SpendTheme.spacing
    val zone = remember { ZoneId.systemDefault() }
    val amountsHidden = ThemePreferences.hideAmounts
    val activeTrip = remember(trips) { trips.firstOrNull { it.isActive } }

    var selectedTripId by remember {
        mutableStateOf(activeTrip?.id ?: trips.firstOrNull()?.id ?: -1L)
    }

    LaunchedEffect(trips, activeTrip?.id) {
        val exists = trips.any { it.id == selectedTripId }
        if (!exists) {
            selectedTripId = activeTrip?.id ?: trips.firstOrNull()?.id ?: -1L
        }
    }

    val selectedTrip = remember(trips, selectedTripId) {
        trips.firstOrNull { it.id == selectedTripId } ?: activeTrip ?: trips.firstOrNull()
    }

    var breakdownTab by remember { mutableStateOf(TripBreakdownTab.BY_DAY) }
    var showCreateTripSheet by remember { mutableStateOf(false) }
    var editingTrip by remember { mutableStateOf<Trip?>(null) }
    var deletingTrip by remember { mutableStateOf<Trip?>(null) }

    val selectedTripRecords = remember(allTransactions, selectedTrip?.id) {
        val tid = selectedTrip?.id ?: -1L
        if (tid <= 0L) {
            emptyList()
        } else {
            allTransactions
                .filter { it.tripId == tid }
                .sortedWith(compareByDescending<Expense> { it.timestamp }.thenByDescending { it.id })
        }
    }

    val selectedTripSpendingRecords = remember(selectedTripRecords, creditCards) {
        selectedTripRecords.filter { it.isSpendingRecord(creditCards) }
    }

    val tripTotalSpentRm = remember(selectedTripSpendingRecords) {
        selectedTripSpendingRecords.sumOf { it.amount }
    }

    val unassignedCardOnTrip = remember(selectedTripSpendingRecords, creditCards) {
        selectedTripSpendingRecords.filter { it.needsCardSelection(creditCards) }
    }

    val categoryBreakdown = remember(selectedTripSpendingRecords, tripTotalSpentRm) {
        if (selectedTripSpendingRecords.isEmpty()) {
            emptyList()
        } else {
            selectedTripSpendingRecords
                .groupBy { it.category.trim().ifBlank { "Other" } }
                .map { (catName, list) ->
                    val sum = list.sumOf { it.amount }
                    val pct = if (tripTotalSpentRm > 0.0) (sum / tripTotalSpentRm) * 100.0 else 0.0
                    TripCategoryRow(
                        name = catName,
                        amountRm = sum,
                        percentage = pct,
                        txCount = list.size
                    )
                }
                .sortedByDescending { it.amountRm }
        }
    }

    val accountBreakdown = remember(selectedTripSpendingRecords, creditCards) {
        val rows = mutableListOf<TripAccountRow>()

        // 1. Each configured Credit Card
        for (card in creditCards) {
            val matching = selectedTripSpendingRecords.filter { exp ->
                exp.resolvedTrackedAccount(creditCards)?.equals(card.name, ignoreCase = true) == true
            }
            rows.add(
                TripAccountRow(
                    label = card.name,
                    subtitle = "Credit card",
                    amountRm = matching.sumOf { it.amount },
                    txCount = matching.size,
                    isPrimaryAccount = true
                )
            )
        }

        // 2. Savings (QR)
        val savingsMatching = selectedTripSpendingRecords.filter { exp ->
            exp.resolvedTrackedAccount(creditCards)
                ?.equals(CardAccountsRegistry.SAVINGS_QR_ACCOUNT, ignoreCase = true) == true
        }
        rows.add(
            TripAccountRow(
                label = CardAccountsRegistry.SAVINGS_QR_ACCOUNT,
                subtitle = "QR & bank scan payments",
                amountRm = savingsMatching.sumOf { it.amount },
                txCount = savingsMatching.size,
                isPrimaryAccount = true
            )
        )

        // 3. Other methods actually used on this trip (Cash, eWallets, unassigned card taps, etc.)
        val nonTracked = selectedTripSpendingRecords.filter { exp ->
            exp.resolvedTrackedAccount(creditCards) == null
        }
        nonTracked
            .groupBy { exp ->
                if (exp.needsCardSelection(creditCards)) {
                    "Unassigned Card (Pick Card)"
                } else {
                    exp.resolvedPaymentMethod()
                }
            }
            .entries
            .sortedByDescending { entry -> entry.value.sumOf { it.amount } }
            .forEach { (methodName, list) ->
                rows.add(
                    TripAccountRow(
                        label = methodName,
                        subtitle = "Other payment method on trip",
                        amountRm = list.sumOf { it.amount },
                        txCount = list.size,
                        isPrimaryAccount = false
                    )
                )
            }

        rows
    }

    val dayGroups = remember(selectedTripRecords, creditCards, zone) {
        val dayFmt = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy", Locale.US)
        selectedTripRecords
            .groupBy { Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate() }
            .entries
            .sortedByDescending { it.key }
            .map { (day, records) ->
                val daySpend = records.filter { it.isSpendingRecord(creditCards) }.sumOf { it.amount }
                TripDayGroup(
                    dayDate = day,
                    label = day.format(dayFmt),
                    totalRm = daySpend,
                    records = records
                )
            }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        // Top Header Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.screenHorizontal, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Travel Mode",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Text(
                    text = "Local & overseas trips separated from everyday spend",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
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

                Button(
                    onClick = { showCreateTripSheet = true },
                    shape = RoundedCornerShape(SpendRadius.pill),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.brandPrimary,
                        contentColor = colors.onBrandPrimary
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = SpendIcons.Plus,
                        contentDescription = null,
                        tint = colors.onBrandPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "New Trip",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.onBrandPrimary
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
                bottom = 92.dp
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Live Travel Mode Banner
            item(key = "travel_mode_live_status") {
                TravelModeStatusBanner(
                    activeTrip = activeTrip,
                    onStopTrip = {
                        if (activeTrip != null) {
                            db.setActiveTrip(activeTrip.id, active = false)
                            onShowMessage("Travel Mode stopped for '${activeTrip.name}'")
                        }
                    },
                    onSelectActiveTrip = {
                        if (activeTrip != null) selectedTripId = activeTrip.id
                    }
                )
            }

            if (trips.isEmpty()) {
                item(key = "empty_trips_state") {
                    EmptyTripsPlaceholderCard(onCreateTrip = { showCreateTripSheet = true })
                }
            } else {
                // 2. Horizontal Trip Switcher
                item(key = "trip_selector_strip") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Your Trips (${trips.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                            Text(
                                text = "Only 1 trip active at a time",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary
                            )
                        }

                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(trips, key = { it.id }) { trip ->
                                val isSelected = selectedTrip?.id == trip.id
                                TripSelectorPill(
                                    trip = trip,
                                    selected = isSelected,
                                    onClick = { selectedTripId = trip.id }
                                )
                            }
                        }
                    }
                }

                // 3. Selected Trip Hero Card
                if (selectedTrip != null) {
                    item(key = "selected_trip_hero") {
                        SelectedTripHeroCard(
                            trip = selectedTrip,
                            totalSpentRm = tripTotalSpentRm,
                            recordCount = selectedTripSpendingRecords.size,
                            amountsHidden = amountsHidden,
                            zone = zone,
                            onToggleActive = {
                                val nextActive = !selectedTrip.isActive
                                db.setActiveTrip(selectedTrip.id, active = nextActive)
                                onShowMessage(
                                    if (nextActive) {
                                        "Travel Mode ON • Routing new expenses to '${selectedTrip.name}'"
                                    } else {
                                        "Travel Mode stopped"
                                    }
                                )
                            },
                            onAddExpenseToTrip = { onOpenAddForTrip(selectedTrip) },
                            onEditTrip = { editingTrip = selectedTrip },
                            onDeleteTrip = { deletingTrip = selectedTrip }
                        )
                    }

                    // 4. Unassigned Card Warning on Selected Trip (if any)
                    if (unassignedCardOnTrip.isNotEmpty()) {
                        item(key = "trip_unassigned_card_banner") {
                            Surface(
                                shape = RoundedCornerShape(SpendRadius.md),
                                color = colors.warningContainer,
                                border = BorderStroke(1.dp, colors.warning.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(SpendRadius.md))
                                    .clickable {
                                        unassignedCardOnTrip.firstOrNull()?.let { onOpenPickCard(it) }
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "⚠ ${unassignedCardOnTrip.size} trip card ${if (unassignedCardOnTrip.size == 1) "payment needs" else "payments need"} card selection",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.textPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Pick Card",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.warning
                                    )
                                }
                            }
                        }
                    }

                    // 5. Breakdown Tab Bar (By Day | By Category | By Account)
                    item(key = "trip_breakdown_tabs") {
                        TripBreakdownSegmentedBar(
                            selected = breakdownTab,
                            onSelect = { breakdownTab = it }
                        )
                    }

                    // 6. Breakdown Content
                    when (breakdownTab) {
                        TripBreakdownTab.BY_CATEGORY -> {
                            item(key = "trip_by_category_card") {
                                TripCategoryBreakdownCard(
                                    rows = categoryBreakdown,
                                    amountsHidden = amountsHidden
                                )
                            }
                        }

                        TripBreakdownTab.BY_ACCOUNT -> {
                            item(key = "trip_by_account_card") {
                                TripAccountBreakdownCard(
                                    rows = accountBreakdown,
                                    totalSpentRm = tripTotalSpentRm,
                                    amountsHidden = amountsHidden,
                                    onManageCards = onOpenManageCards
                                )
                            }
                        }

                        TripBreakdownTab.BY_DAY -> {
                            if (dayGroups.isEmpty()) {
                                item(key = "empty_trip_days") {
                                    FintechSurfaceCard(
                                        modifier = Modifier.fillMaxWidth(),
                                        contentPadding = PaddingValues(vertical = 28.dp, horizontal = 20.dp)
                                    ) {
                                        Column(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(48.dp)
                                                    .clip(CircleShape)
                                                    .background(colors.surfaceSubtle),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = SpendIcons.Plane,
                                                    contentDescription = null,
                                                    tint = colors.brandPrimary,
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                            Text(
                                                text = "No trip expenses yet",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = colors.textPrimary
                                            )
                                            Text(
                                                text = if (selectedTrip.isActive) {
                                                    "Travel Mode is ON for '${selectedTrip.name}'. Auto-captured, QR, and manual expenses now save directly to this trip."
                                                } else {
                                                    "Start Travel Mode above to capture automatically, add a trip expense manually, or move an existing record here."
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.textSecondary,
                                                textAlign = TextAlign.Center
                                            )
                                            FilledTonalButton(onClick = { onOpenAddForTrip(selectedTrip) }) {
                                                Icon(
                                                    imageVector = SpendIcons.Plus,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Add Trip Expense")
                                            }
                                        }
                                    }
                                }
                            } else {
                                items(dayGroups, key = { it.dayDate.toEpochDay() }) { group ->
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 4.dp, vertical = 2.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = group.label,
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.Bold,
                                                color = colors.textSecondary
                                            )
                                            Text(
                                                text = formatFintechMoney(group.totalRm, masked = amountsHidden),
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.Bold,
                                                color = colors.brandPrimary
                                            )
                                        }

                                        group.records.forEach { record ->
                                            TripTransactionRowCard(
                                                item = record,
                                                creditCards = creditCards,
                                                amountsHidden = amountsHidden,
                                                onEdit = { onOpenEditTransaction(record) },
                                                onCategorize = { onOpenQuickCategorize(record) },
                                                onPickCard = { onOpenPickCard(record) },
                                                onMove = { onOpenMoveTransaction(record) },
                                                onMoveToEveryday = {
                                                    db.assignExpenseTrip(record.id, null)
                                                    onShowMessage("Moved '${record.merchant}' to Everyday Spending")
                                                },
                                                onDelete = { onOpenDeleteTransaction(record) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateTripSheet) {
        TripEditorSheet(
            existingTrip = null,
            hasAnotherActiveTrip = activeTrip != null,
            onSave = { name, type, startMs, endMs, budgetRm, ccy, rate, startNow ->
                val created = db.createTrip(
                    name = name,
                    type = type,
                    startDate = startMs,
                    endDate = endMs,
                    budgetRm = budgetRm,
                    currency = ccy,
                    defaultRate = rate,
                    activateImmediately = startNow
                )
                showCreateTripSheet = false
                if (created != null) {
                    selectedTripId = created.id
                    onShowMessage(
                        if (created.isActive) "Created & started '${created.name}'"
                        else "Trip '${created.name}' created"
                    )
                }
            },
            onDismiss = { showCreateTripSheet = false }
        )
    }

    editingTrip?.let { tripToEdit ->
        TripEditorSheet(
            existingTrip = tripToEdit,
            hasAnotherActiveTrip = activeTrip != null && activeTrip.id != tripToEdit.id,
            onSave = { name, type, startMs, endMs, budgetRm, ccy, rate, _ ->
                val updated = db.updateTrip(
                    tripId = tripToEdit.id,
                    name = name,
                    type = type,
                    startDate = startMs,
                    endDate = endMs,
                    budgetRm = budgetRm,
                    currency = ccy,
                    defaultRate = rate
                )
                editingTrip = null
                if (updated != null) {
                    onShowMessage("Updated '${updated.name}'")
                }
            },
            onDismiss = { editingTrip = null }
        )
    }

    deletingTrip?.let { targetTrip ->
        val recordCountForTrip = remember(allTransactions, targetTrip.id) {
            allTransactions.count { it.tripId == targetTrip.id }
        }
        DeleteTripConfirmDialog(
            trip = targetTrip,
            recordCount = recordCountForTrip,
            onConfirmDelete = {
                val moved = db.deleteTripAndDetachRecords(targetTrip.id)
                deletingTrip = null
                onShowMessage(
                    if (moved > 0) {
                        "Deleted '${targetTrip.name}' • Moved $moved ${if (moved == 1) "record" else "records"} to Everyday Spending"
                    } else {
                        "Deleted '${targetTrip.name}'"
                    }
                )
            },
            onDismiss = { deletingTrip = null }
        )
    }
}

@Composable
fun TravelModeStatusBanner(
    activeTrip: Trip?,
    onStopTrip: () -> Unit,
    onSelectActiveTrip: (() -> Unit)? = null,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null
) {
    val colors = SpendTheme.colors

    if (activeTrip != null) {
        val subtitle = if (activeTrip.isOverseas) {
            "Overseas (${activeTrip.currency} • 1 ${activeTrip.currency} = RM ${formatExchangeRateText(activeTrip.defaultRate)}) — New expenses route here"
        } else {
            "Local Trip (RM) — Auto-captured, QR & manual expenses route here"
        }

        Surface(
            shape = RoundedCornerShape(SpendRadius.card),
            color = colors.successContainer,
            border = BorderStroke(1.2.dp, colors.success.copy(alpha = 0.55f)),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(SpendRadius.card))
                .let { base ->
                    if (onSelectActiveTrip != null) base.clickable { onSelectActiveTrip() } else base
                }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.success.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = SpendIcons.Plane,
                        contentDescription = "Travel Mode Active",
                        tint = colors.success,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(colors.success)
                        )
                        Text(
                            text = "TRAVEL MODE ON • ${activeTrip.name}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (actionLabel != null && onActionClick != null) {
                        Surface(
                            shape = RoundedCornerShape(SpendRadius.pill),
                            color = colors.surfaceCard,
                            border = BorderStroke(1.dp, colors.cardBorder),
                            modifier = Modifier
                                .clip(RoundedCornerShape(SpendRadius.pill))
                                .clickable { onActionClick() }
                        ) {
                            Text(
                                text = actionLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = colors.brandPrimary,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(SpendRadius.pill),
                        color = colors.dangerContainer,
                        modifier = Modifier
                            .clip(RoundedCornerShape(SpendRadius.pill))
                            .clickable { onStopTrip() }
                    ) {
                        Text(
                            text = "Stop",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.danger,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                        )
                    }
                }
            }
        }
    } else {
        Surface(
            shape = RoundedCornerShape(SpendRadius.card),
            color = colors.surfaceCard,
            border = BorderStroke(1.dp, colors.cardBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.surfaceSubtle),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = SpendIcons.Plane,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Travel Mode is Off",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "New payments are going to Everyday Spending. Start a trip below when travelling.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyTripsPlaceholderCard(onCreateTrip: () -> Unit) {
    val colors = SpendTheme.colors
    FintechSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(vertical = 32.dp, horizontal = 20.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(colors.accentLavender),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = SpendIcons.Plane,
                    contentDescription = null,
                    tint = colors.brandPrimary,
                    modifier = Modifier.size(25.dp)
                )
            }

            Text(
                text = "Plan Your First Trip",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary
            )

            Text(
                text = "Create a Local (RM) or Overseas (foreign currency + rate) trip. While active, trip expenses stay completely separate from everyday totals, budgets, and charts.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(4.dp))

            Button(
                onClick = onCreateTrip,
                shape = RoundedCornerShape(SpendRadius.md),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.brandPrimary,
                    contentColor = colors.onBrandPrimary
                )
            ) {
                Icon(
                    imageVector = SpendIcons.Plus,
                    contentDescription = null,
                    tint = colors.onBrandPrimary,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Create Trip", fontWeight = FontWeight.Bold, color = colors.onBrandPrimary)
            }
        }
    }
}

@Composable
private fun TripSelectorPill(
    trip: Trip,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = SpendTheme.colors
    val bg = if (selected) colors.brandPrimary else colors.surfaceCard
    val fg = if (selected) colors.onBrandPrimary else colors.textPrimary
    val subFg = if (selected) colors.onBrandPrimary.copy(alpha = 0.82f) else colors.textSecondary
    val borderCol = when {
        selected -> colors.brandPrimary
        trip.isActive -> colors.success
        else -> colors.cardBorder
    }

    Surface(
        shape = RoundedCornerShape(SpendRadius.pill),
        color = bg,
        border = BorderStroke(if (trip.isActive && !selected) 1.5.dp else 1.dp, borderCol),
        modifier = Modifier
            .clip(RoundedCornerShape(SpendRadius.pill))
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (trip.isActive) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (selected) Color(0xFF34D399) else colors.success)
                )
            }
            Text(
                text = trip.name,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected || trip.isActive) FontWeight.Bold else FontWeight.SemiBold,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (trip.isOverseas) trip.currency else "Local",
                style = MaterialTheme.typography.labelSmall,
                color = subFg
            )
        }
    }
}

@Composable
private fun SelectedTripHeroCard(
    trip: Trip,
    totalSpentRm: Double,
    recordCount: Int,
    amountsHidden: Boolean,
    zone: ZoneId,
    onToggleActive: () -> Unit,
    onAddExpenseToTrip: () -> Unit,
    onEditTrip: () -> Unit,
    onDeleteTrip: () -> Unit
) {
    val colors = SpendTheme.colors
    val dateFmt = remember { DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.US) }
    val startStr = remember(trip.startDate, zone) {
        tripEpochToLocalDate(trip.startDate, zone).format(dateFmt)
    }
    val endStr = remember(trip.endDate, zone) {
        tripEpochToLocalDate(trip.endDate, zone).format(dateFmt)
    }

    val hasBudget = trip.budgetRm > 0.0
    val budgetLeft = trip.budgetRm - totalSpentRm
    val isOverBudget = hasBudget && budgetLeft < -0.005
    val budgetRatio = if (hasBudget) (totalSpentRm / trip.budgetRm).coerceIn(0.0, 1.0).toFloat() else 0f

    FintechHeroCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(SpendRadius.pill),
                    color = Color.White.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = if (trip.isOverseas) "OVERSEAS • ${trip.currency}" else "LOCAL • RM",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.onHeroPrimary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }

                if (trip.isActive) {
                    Surface(
                        shape = RoundedCornerShape(SpendRadius.pill),
                        color = Color(0xFF22B573).copy(alpha = 0.28f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF34D399))
                            )
                            Text(
                                text = "ACTIVE",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = colors.onHeroPrimary
                            )
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.15f),
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable { onEditTrip() }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = SpendIcons.Edit,
                            contentDescription = "Edit trip",
                            tint = colors.onHeroPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.15f),
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable { onDeleteTrip() }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = SpendIcons.Trash,
                            contentDescription = "Delete trip",
                            tint = Color(0xFFFECDD3),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = trip.name,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = colors.onHeroPrimary
        )

        Text(
            text = buildString {
                append("$startStr – $endStr")
                if (trip.isOverseas) {
                    append(" • 1 ${trip.currency} = RM ${formatExchangeRateText(trip.defaultRate)}")
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.onHeroSecondary
        )

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = "TOTAL TRIP SPENDING ($recordCount ${if (recordCount == 1) "EXPENSE" else "EXPENSES"})",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onHeroSecondary
        )

        Spacer(modifier = Modifier.height(2.dp))

        Text(
            text = formatFintechMoney(totalSpentRm, masked = amountsHidden, currency = "RM"),
            style = MaterialTheme.typography.displayLarge,
            color = colors.onHeroPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(14.dp))

        // Trip Budget Bar & Left/Over Summary
        Surface(
            shape = RoundedCornerShape(SpendRadius.md),
            color = Color.White.copy(alpha = 0.13f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (!hasBudget) {
                            "Trip Budget: Not set"
                        } else {
                            "Budget: ${formatFintechMoney(trip.budgetRm, masked = amountsHidden, currency = "RM")}"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onHeroSecondary
                    )

                    Text(
                        text = when {
                            !hasBudget -> "Tap Edit to set RM limit"
                            isOverBudget -> "Over by ${formatFintechMoney(abs(budgetLeft), masked = amountsHidden, currency = "RM")}"
                            else -> "${formatFintechMoney(budgetLeft, masked = amountsHidden, currency = "RM")} left"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (isOverBudget) Color(0xFFFCA5A5) else colors.onHeroPrimary
                    )
                }

                if (hasBudget) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(SpendRadius.pill))
                            .background(Color.White.copy(alpha = 0.22f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(budgetRatio)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(SpendRadius.pill))
                                .background(
                                    if (isOverBudget) Color(0xFFF87171) else Color(0xFF34D399)
                                )
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(SpendRadius.md),
                color = if (trip.isActive) Color(0xFFFEE2E2) else Color.White,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(SpendRadius.md))
                    .clickable { onToggleActive() }
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(vertical = 11.dp, horizontal = 10.dp)
                ) {
                    Text(
                        text = if (trip.isActive) "Stop Travel Mode" else "Start Travel Mode",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (trip.isActive) Color(0xFFB91C1C) else BrandPalette.DeepPurple
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(SpendRadius.md),
                color = Color.White.copy(alpha = 0.18f),
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(SpendRadius.md))
                    .clickable { onAddExpenseToTrip() }
            ) {
                Row(
                    modifier = Modifier.padding(vertical = 11.dp, horizontal = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = SpendIcons.Plus,
                        contentDescription = null,
                        tint = colors.onHeroPrimary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = if (trip.isOverseas) "Add ${trip.currency} / RM" else "Add Expense",
                        style = MaterialTheme.typography.labelLarge,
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
private fun TripBreakdownSegmentedBar(
    selected: TripBreakdownTab,
    onSelect: (TripBreakdownTab) -> Unit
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
            TripBreakdownTab.values().forEach { tab ->
                val isSelected = selected == tab
                Surface(
                    shape = RoundedCornerShape(SpendRadius.pill),
                    color = if (isSelected) colors.brandPrimary else Color.Transparent,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(SpendRadius.pill))
                        .clickable { onSelect(tab) }
                ) {
                    Text(
                        text = tab.label,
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
private fun TripCategoryBreakdownCard(
    rows: List<TripCategoryRow>,
    amountsHidden: Boolean
) {
    val colors = SpendTheme.colors
    val maxCatAmount = remember(rows) {
        (rows.maxOfOrNull { it.amountRm } ?: 0.0).coerceAtLeast(0.01)
    }

    FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "Trip Breakdown by Category",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = colors.textPrimary
        )
        Text(
            text = "Excluded from your everyday monthly category budgets",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary
        )

        Spacer(modifier = Modifier.height(14.dp))

        if (rows.isEmpty()) {
            Text(
                text = "No trip expenses recorded yet.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                rows.forEach { row ->
                    val visual = CategoryPalette.resolve(row.name, colors.isDark)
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
                                    .background(visual.container),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = SpendIcons.forCategory(row.name),
                                    contentDescription = row.name,
                                    tint = visual.tint,
                                    modifier = Modifier.size(18.dp)
                                )
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = row.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = "${row.txCount} ${if (row.txCount == 1) "expense" else "expenses"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary
                                )
                            }

                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = formatFintechMoney(row.amountRm, masked = amountsHidden, currency = "RM"),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = if (amountsHidden) "••%" else String.format(Locale.US, "%.1f%%", row.percentage),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = visual.tint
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
                                    .fillMaxWidth((row.amountRm / maxCatAmount).coerceIn(0.03, 1.0).toFloat())
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(SpendRadius.pill))
                                    .background(visual.tint)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TripAccountBreakdownCard(
    rows: List<TripAccountRow>,
    totalSpentRm: Double,
    amountsHidden: Boolean,
    onManageCards: () -> Unit
) {
    val colors = SpendTheme.colors

    FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Trip Breakdown by Account",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Text(
                    text = "Each credit card & Savings (QR) — excluded from Home strip",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            }

            Text(
                text = "Cards",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = colors.brandPrimary,
                modifier = Modifier.clickable { onManageCards() }
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEach { row ->
                val pct = if (totalSpentRm > 0.0 && row.amountRm > 0.0) {
                    (row.amountRm / totalSpentRm) * 100.0
                } else 0.0

                Surface(
                    shape = RoundedCornerShape(SpendRadius.md),
                    color = if (row.isPrimaryAccount) colors.surfaceSubtle else colors.background,
                    border = BorderStroke(1.dp, colors.cardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(colors.accentLavender),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (row.label.equals(CardAccountsRegistry.SAVINGS_QR_ACCOUNT, true)) {
                                    SpendIcons.Wallet
                                } else {
                                    SpendIcons.CreditCard
                                },
                                contentDescription = null,
                                tint = colors.brandPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = row.label,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                            Text(
                                text = "${row.txCount} ${if (row.txCount == 1) "tx" else "txs"} • ${row.subtitle}",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary
                            )
                        }

                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = formatFintechMoney(row.amountRm, masked = amountsHidden, currency = "RM"),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (row.amountRm > 0.0) colors.textPrimary else colors.textSecondary
                            )
                            if (row.amountRm > 0.0) {
                                Text(
                                    text = if (amountsHidden) "••%" else String.format(Locale.US, "%.0f%%", pct),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.brandPrimary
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
private fun TripTransactionRowCard(
    item: Expense,
    creditCards: List<CreditCardAccount>,
    amountsHidden: Boolean,
    onEdit: () -> Unit,
    onCategorize: () -> Unit,
    onPickCard: () -> Unit,
    onMove: () -> Unit,
    onMoveToEveryday: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = SpendTheme.colors
    val needsCard = item.needsCardSelection(creditCards)
    val catVisual = CategoryPalette.resolve(item.category, colors.isDark)
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(SpendRadius.card),
        color = colors.surfaceCard,
        border = BorderStroke(
            1.dp,
            if (needsCard) colors.warning.copy(alpha = 0.6f) else colors.cardBorder
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(SpendRadius.card))
            .clickable { onEdit() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(catVisual.container)
                    .clickable { onCategorize() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = SpendIcons.forCategory(item.category),
                    contentDescription = item.category,
                    tint = catVisual.tint,
                    modifier = Modifier.size(20.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = item.merchant,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(SpendRadius.xs),
                        color = catVisual.container,
                        modifier = Modifier
                            .clip(RoundedCornerShape(SpendRadius.xs))
                            .clickable { onCategorize() }
                    ) {
                        Text(
                            text = item.category,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = catVisual.tint,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }

                    if (needsCard) {
                        Surface(
                            shape = RoundedCornerShape(SpendRadius.xs),
                            color = colors.warningContainer,
                            modifier = Modifier
                                .clip(RoundedCornerShape(SpendRadius.xs))
                                .clickable { onPickCard() }
                        ) {
                            Text(
                                text = "Pick Card ▾",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = colors.warning,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }

                    Text(
                        text = if (needsCard) {
                            timeFmt.format(Date(item.timestamp))
                        } else {
                            "${item.resolvedPaymentMethod()} • ${timeFmt.format(Date(item.timestamp))}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (item.hasForeignFx) {
                    Text(
                        text = "${formatForeignAmountText(item.foreignAmount, item.foreignCurrency, amountsHidden)} @ ${formatExchangeRateText(item.exchangeRate)}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.brandSecondary
                    )
                }
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = formatFintechMoney(-item.amount, masked = amountsHidden, currency = "RM"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                if (item.hasForeignFx) {
                    Text(
                        text = formatForeignAmountText(item.foreignAmount, item.foreignCurrency, amountsHidden),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary
                    )
                }
            }

            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = SpendIcons.MoreVert,
                        contentDescription = "Options",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(17.dp)
                    )
                }

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(if (item.hasForeignFx) "Edit / Correct RM amount" else "Edit transaction") },
                        leadingIcon = {
                            Icon(SpendIcons.Edit, contentDescription = null, modifier = Modifier.size(17.dp))
                        },
                        onClick = {
                            menuExpanded = false
                            onEdit()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Change card / account") },
                        leadingIcon = {
                            Icon(SpendIcons.CreditCard, contentDescription = null, modifier = Modifier.size(17.dp))
                        },
                        onClick = {
                            menuExpanded = false
                            onPickCard()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Move to Everyday Spending") },
                        leadingIcon = {
                            Icon(SpendIcons.Home, contentDescription = null, modifier = Modifier.size(17.dp))
                        },
                        onClick = {
                            menuExpanded = false
                            onMoveToEveryday()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Move to another trip…") },
                        leadingIcon = {
                            Icon(SpendIcons.Plane, contentDescription = null, modifier = Modifier.size(17.dp))
                        },
                        onClick = {
                            menuExpanded = false
                            onMove()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete", color = colors.danger) },
                        leadingIcon = {
                            Icon(SpendIcons.Trash, contentDescription = null, tint = colors.danger, modifier = Modifier.size(17.dp))
                        },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        }
                    )
                }
            }
        }
    }
}

/**
 * Create & Edit Trip Modal Bottom Sheet (Local or Overseas, dates, RM budget, currency & rate).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TripEditorSheet(
    existingTrip: Trip?,
    hasAnotherActiveTrip: Boolean,
    onSave: (
        name: String,
        type: TripType,
        startDateMs: Long,
        endDateMs: Long,
        budgetRm: Double,
        currency: String,
        defaultRate: Double,
        activateImmediately: Boolean
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = SpendTheme.colors
    val zone = remember { ZoneId.systemDefault() }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isEditing = existingTrip != null

    var nameText by remember(existingTrip) { mutableStateOf(existingTrip?.name ?: "") }
    var tripType by remember(existingTrip) { mutableStateOf(existingTrip?.type ?: TripType.LOCAL) }
    var startDate by remember(existingTrip) {
        mutableStateOf(
            existingTrip?.let { tripEpochToLocalDate(it.startDate, zone) } ?: LocalDate.now(zone)
        )
    }
    var endDate by remember(existingTrip) {
        mutableStateOf(
            existingTrip?.let { tripEpochToLocalDate(it.endDate, zone) } ?: LocalDate.now(zone).plusDays(4)
        )
    }
    var budgetRmText by remember(existingTrip) {
        mutableStateOf(
            existingTrip?.budgetRm?.takeIf { it > 0.0 }?.let { String.format(Locale.US, "%.2f", it) } ?: ""
        )
    }
    var foreignCurrency by remember(existingTrip) {
        mutableStateOf(
            existingTrip?.takeIf { it.isOverseas }?.currency ?: "JPY"
        )
    }
    var defaultRateText by remember(existingTrip) {
        mutableStateOf(
            existingTrip?.takeIf { it.isOverseas }?.defaultRate?.let { formatExchangeRateText(it) } ?: "0.0300"
        )
    }
    var activateNow by remember(existingTrip) {
        mutableStateOf(!isEditing)
    }

    var pickingStart by remember { mutableStateOf(false) }
    var pickingEnd by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val dateFmt = remember { DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.US) }
    val parsedRate = defaultRateText.toDoubleOrNull() ?: 0.0
    val parsedBudget = budgetRmText.toDoubleOrNull() ?: 0.0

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
            Text(
                text = if (isEditing) "Edit Trip" else "New Trip",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary
            )

            // 1. Local vs Overseas Switch
            Surface(
                shape = RoundedCornerShape(SpendRadius.pill),
                color = colors.surfaceSubtle,
                border = BorderStroke(1.dp, colors.cardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TripType.values().forEach { t ->
                        val selected = tripType == t
                        Surface(
                            shape = RoundedCornerShape(SpendRadius.pill),
                            color = if (selected) colors.brandPrimary else Color.Transparent,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(SpendRadius.pill))
                                .clickable { tripType = t }
                        ) {
                            Text(
                                text = if (t == TripType.LOCAL) "Local (RM)" else "Overseas (FX)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) colors.onBrandPrimary else colors.textSecondary,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(vertical = 10.dp)
                            )
                        }
                    }
                }
            }

            // 2. Trip Name
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Trip Name",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textPrimary
                )
                OutlinedTextField(
                    value = nameText,
                    onValueChange = {
                        nameText = it
                        errorText = null
                    },
                    placeholder = {
                        Text(if (tripType == TripType.LOCAL) "e.g. Penang Weekend, Sabah Trip" else "e.g. Tokyo Winter, Bangkok")
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(SpendRadius.md),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // 3. Start & End Dates
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Trip Dates",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textPrimary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TripDateTile(
                        modifier = Modifier.weight(1f),
                        caption = "Start Date",
                        value = startDate.format(dateFmt),
                        onClick = { pickingStart = true }
                    )
                    TripDateTile(
                        modifier = Modifier.weight(1f),
                        caption = "End Date",
                        value = endDate.format(dateFmt),
                        onClick = { pickingEnd = true }
                    )
                }
            }

            // 4. Budget in RM
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Trip Budget in RM (Optional)",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textPrimary
                )
                OutlinedTextField(
                    value = budgetRmText,
                    onValueChange = { budgetRmText = sanitizeBudgetDecimalInput(it) },
                    placeholder = { Text("e.g. 2500.00 (leave empty for no limit)") },
                    prefix = { Text("RM ") },
                    singleLine = true,
                    shape = RoundedCornerShape(SpendRadius.md),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // 5. Overseas Currency & Default Rate to RM
            if (tripType == TripType.OVERSEAS) {
                Surface(
                    shape = RoundedCornerShape(SpendRadius.card),
                    color = colors.surfaceSubtle,
                    border = BorderStroke(1.dp, colors.cardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Overseas Currency & Exchange Rate",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            OverseasCurrencyPresets.forEach { preset ->
                                val selected = foreignCurrency.equals(preset.code, ignoreCase = true)
                                Surface(
                                    shape = RoundedCornerShape(SpendRadius.pill),
                                    color = if (selected) colors.brandPrimary else colors.surfaceCard,
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) colors.brandPrimary else colors.cardBorder
                                    ),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(SpendRadius.pill))
                                        .clickable {
                                            foreignCurrency = preset.code
                                            defaultRateText = preset.sampleRateToRm
                                            errorText = null
                                        }
                                ) {
                                    Text(
                                        text = preset.code,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) colors.onBrandPrimary else colors.textPrimary,
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedTextField(
                                value = foreignCurrency,
                                onValueChange = {
                                    val clean = it.uppercase(Locale.US).filter { ch -> ch.isLetter() }.take(5)
                                    foreignCurrency = clean
                                    errorText = null
                                },
                                label = { Text("Currency") },
                                singleLine = true,
                                shape = RoundedCornerShape(SpendRadius.md),
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                                modifier = Modifier.weight(0.75f)
                            )

                            OutlinedTextField(
                                value = defaultRateText,
                                onValueChange = {
                                    defaultRateText = sanitizeRateInput(it)
                                    errorText = null
                                },
                                label = { Text("1 ${foreignCurrency.ifBlank { "FX" }} in RM") },
                                singleLine = true,
                                shape = RoundedCornerShape(SpendRadius.md),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1.25f)
                            )
                        }

                        if (parsedRate > 0.0 && foreignCurrency.isNotBlank()) {
                            val sample100 = 100.0 * parsedRate
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "Preview: 1 %s = RM %s  •  100 %s = RM %.2f",
                                    foreignCurrency,
                                    formatExchangeRateText(parsedRate),
                                    foreignCurrency,
                                    sample100
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.brandPrimary
                            )
                        }
                    }
                }
            }

            // 6. Activate Immediately Toggle (New Trips)
            if (!isEditing) {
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
                                text = "Start Travel Mode Immediately",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                            Text(
                                text = if (hasAnotherActiveTrip) {
                                    "Stops your currently active trip and switches to this one"
                                } else {
                                    "Routes new auto-captured, QR, and manual expenses to this trip"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary
                            )
                        }
                        Switch(
                            checked = activateNow,
                            onCheckedChange = { activateNow = it },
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
            }

            if (errorText != null) {
                Text(
                    text = errorText!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.danger
                )
            }

            Button(
                onClick = {
                    val cleanName = nameText.trim()
                    if (cleanName.isBlank()) {
                        errorText = "Enter a trip name."
                        return@Button
                    }
                    if (tripType == TripType.OVERSEAS) {
                        val cleanCcy = foreignCurrency.trim().uppercase(Locale.US)
                        if (cleanCcy.isBlank() || cleanCcy == "RM" || cleanCcy == "MYR") {
                            errorText = "Choose a foreign currency code (use Local for RM trips)."
                            return@Button
                        }
                        if (parsedRate <= 0.0) {
                            errorText = "Enter a valid exchange rate to RM greater than 0."
                            return@Button
                        }
                    }

                    val startMs = tripLocalDateToEpochStart(startDate, zone)
                    val endMs = tripLocalDateToEpochStart(endDate, zone)
                    onSave(
                        cleanName,
                        tripType,
                        startMs,
                        endMs,
                        parsedBudget.coerceAtLeast(0.0),
                        if (tripType == TripType.LOCAL) "RM" else foreignCurrency.trim().uppercase(Locale.US),
                        if (tripType == TripType.LOCAL) 1.0 else parsedRate,
                        activateNow
                    )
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
                    text = if (isEditing) "Save Trip Changes" else "Create Trip",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.onBrandPrimary
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    if (pickingStart) {
        TripDatePickerDialog(
            initialDate = startDate,
            onDateSelected = { chosen ->
                startDate = chosen
                if (chosen.isAfter(endDate)) endDate = chosen
                pickingStart = false
            },
            onDismiss = { pickingStart = false }
        )
    }

    if (pickingEnd) {
        TripDatePickerDialog(
            initialDate = endDate,
            onDateSelected = { chosen ->
                endDate = chosen
                if (chosen.isBefore(startDate)) startDate = chosen
                pickingEnd = false
            },
            onDismiss = { pickingEnd = false }
        )
    }
}

@Composable
private fun TripDateTile(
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TripDatePickerDialog(
    initialDate: LocalDate,
    onDateSelected: (LocalDate) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = SpendTheme.colors
    val pickerState = rememberDatePickerState(
        initialSelectedDateMillis = tripLocalDateToUtcMillis(initialDate)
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
                    val chosen = if (millis != null) tripUtcMillisToLocalDate(millis) else initialDate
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

/**
 * Confirmation dialog before deleting a trip — explains that all records are preserved
 * and moved to Everyday Spending.
 */
@Composable
fun DeleteTripConfirmDialog(
    trip: Trip,
    recordCount: Int,
    onConfirmDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = SpendTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceCard,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        title = { Text("Delete '${trip.name}'?") },
        text = {
            Text(
                if (recordCount > 0) {
                    "This trip has $recordCount ${if (recordCount == 1) "expense" else "expenses"}. Deleting the trip will NOT delete your records — they will be moved safely to Everyday Spending."
                } else {
                    "Remove '${trip.name}'? It currently has 0 records."
                }
            )
        },
        confirmButton = {
            Button(
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.dangerSolid,
                    contentColor = colors.onDangerSolid
                ),
                onClick = onConfirmDelete
            ) {
                Text(
                    text = if (recordCount > 0) "Move Records & Delete Trip" else "Delete Trip",
                    color = colors.onDangerSolid
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

/**
 * Reusable dialog to move any transaction into a trip or back to Everyday Spending.
 */
@Composable
fun MoveToTripDialog(
    target: Expense,
    trips: List<Trip>,
    onSelectTrip: (Long?) -> Unit,
    onCreateNewTrip: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val colors = SpendTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceCard,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        title = { Text("Move Transaction") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "${target.merchant} • ${formatFintechMoney(target.amount, masked = false, currency = "RM")}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )

                val isEveryday = target.tripId == null
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isEveryday) colors.accentLavender else colors.surfaceSubtle,
                    border = BorderStroke(1.dp, if (isEveryday) colors.brandPrimary else colors.cardBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            onSelectTrip(null)
                            onDismiss()
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = SpendIcons.Home,
                            contentDescription = null,
                            tint = colors.brandPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Everyday Spending",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (isEveryday) FontWeight.Bold else FontWeight.Medium,
                                color = if (isEveryday) colors.brandPrimary else colors.textPrimary
                            )
                            Text(
                                text = "Counts in Home totals, budgets & charts",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary
                            )
                        }
                        if (isEveryday) {
                            Icon(
                                imageVector = SpendIcons.Check,
                                contentDescription = null,
                                tint = colors.brandPrimary,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }

                if (trips.isEmpty()) {
                    Text(
                        text = "No trips created yet. Open the Travel tab to create a trip first.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 240.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(trips, key = { it.id }) { trip ->
                            val selected = target.tripId == trip.id
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) colors.accentLavender else colors.surfaceSubtle,
                                border = BorderStroke(1.dp, if (selected) colors.brandPrimary else colors.cardBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        onSelectTrip(trip.id)
                                        onDismiss()
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = SpendIcons.Plane,
                                        contentDescription = null,
                                        tint = if (trip.isActive) colors.success else colors.brandSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = trip.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (selected) colors.brandPrimary else colors.textPrimary
                                        )
                                        Text(
                                            text = buildString {
                                                append(if (trip.isOverseas) "Overseas (${trip.currency})" else "Local (RM)")
                                                if (trip.isActive) append(" • Active")
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textSecondary
                                        )
                                    }
                                    if (selected) {
                                        Icon(
                                            imageVector = SpendIcons.Check,
                                            contentDescription = null,
                                            tint = colors.brandPrimary,
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
        dismissButton = if (trips.isEmpty() && onCreateNewTrip != null) {
            {
                TextButton(onClick = {
                    onDismiss()
                    onCreateNewTrip()
                }) {
                    Text("Open Travel Tab")
                }
            }
        } else null
    )
}
