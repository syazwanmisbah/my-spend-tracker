package com.personal.spendtracker

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlin.math.abs

enum class TripBreakdownTab(val label: String) {
    BY_DAY("By Day"),
    SPLIT("Split"),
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

private fun sanitizeMoneyDecimalInput(raw: String, maxWholeDigits: Int = 9): String {
    val normalized = raw.replace(',', '.')
    val sb = StringBuilder()
    var hasDot = false
    var decimals = 0
    var wholeDigits = 0
    for (ch in normalized) {
        if (ch.isDigit()) {
            if (hasDot) {
                if (decimals < 2) {
                    sb.append(ch)
                    decimals++
                }
            } else if (wholeDigits < maxWholeDigits) {
                sb.append(ch)
                wholeDigits++
            }
        } else if (ch == '.' && !hasDot) {
            if (sb.isEmpty()) {
                sb.append('0')
                wholeDigits = 1
            }
            sb.append('.')
            hasDot = true
        }
    }
    return sb.toString()
}

private fun sanitizePercentDecimalInput(raw: String): String =
    sanitizeMoneyDecimalInput(raw, maxWholeDigits = 3)

/**
 * Exact string-to-sen parser without floating-point drift (e.g. "33.34" -> 3334L).
 */
private fun parseRmInputToCents(raw: String): Long {
    val cleaned = raw.trim().replace(',', '.')
    if (cleaned.isBlank()) return 0L
    val parts = cleaned.split('.', limit = 2)
    val whole = parts[0].filter { it.isDigit() }.toLongOrNull() ?: 0L
    val decDigits = parts.getOrNull(1)?.filter { it.isDigit() }.orEmpty()
    val sen = when (decDigits.length) {
        0 -> 0L
        1 -> (decDigits.toLongOrNull() ?: 0L) * 10L
        else -> decDigits.take(2).toLongOrNull() ?: 0L
    }
    return (whole * 100L + sen).coerceAtLeast(0L)
}

private fun formatCentsPlainInput(cents: Long): String {
    val safe = cents.coerceAtLeast(0L)
    return String.format(Locale.US, "%d.%02d", safe / 100L, safe % 100L)
}

private fun roundFxToRmCents(foreignAmount: Double, rate: Double): Long {
    if (foreignAmount <= 0.0 || rate <= 0.0 || foreignAmount.isNaN() || rate.isNaN()) return 0L
    val exactRm = BigDecimal.valueOf(foreignAmount)
        .multiply(BigDecimal.valueOf(rate))
        .setScale(2, RoundingMode.HALF_UP)
    return exactRm.movePointRight(2).toLong().coerceAtLeast(0L)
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

private sealed class TripTimelineItem {
    abstract val timestamp: Long
    abstract val sortTieBreaker: Long

    data class MePaid(val expense: Expense) : TripTimelineItem() {
        override val timestamp: Long get() = expense.timestamp
        override val sortTieBreaker: Long get() = expense.id
    }

    data class FriendPaid(val friendExpense: TripFriendExpense) : TripTimelineItem() {
        override val timestamp: Long get() = friendExpense.timestamp
        override val sortTieBreaker: Long get() = friendExpense.id
    }
}

private data class TripDayGroup(
    val dayDate: LocalDate,
    val label: String,
    val myPaidCents: Long,
    val myShareCents: Long,
    val items: List<TripTimelineItem>
)

private fun sharePlainTextToWhatsAppOrChooser(context: Context, tripName: String, summaryText: String) {
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "$tripName — Trip Split Summary")
        putExtra(Intent.EXTRA_TEXT, summaryText)
    }
    runCatching {
        context.startActivity(
            Intent.createChooser(sendIntent, "Share Trip Summary (WhatsApp)").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }
}

/**
 * Dedicated Travel Mode Screen — manages Local & Overseas trips, optional Splid-style group
 * expense splitting (Equal, Percentage, Custom), settle-up tracking, and per-trip breakdowns.
 */
@Composable
fun TravelScreen(
    db: ExpenseDb,
    trips: List<Trip>,
    allTransactions: List<Expense>,
    creditCards: List<CreditCardAccount>,
    categories: List<CategoryItem> = emptyList(),
    allTripMembers: List<TripMember>? = null,
    allMeSplits: Map<Long, TripExpenseSplit>? = null,
    allFriendExpenses: List<TripFriendExpense>? = null,
    allTripSettlements: List<TripSettlement>? = null,
    onBackToHome: (() -> Unit)? = null,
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

    val effectiveCategories = remember(categories, LiveSync.revision) {
        categories.ifEmpty { db.getCategories() }
    }
    val effectiveMembers = remember(allTripMembers, LiveSync.revision) {
        allTripMembers ?: db.getAllTripMembers()
    }
    val effectiveMeSplits = remember(allMeSplits, LiveSync.revision) {
        allMeSplits ?: db.getAllTripExpenseSplits()
    }
    val effectiveFriendExpenses = remember(allFriendExpenses, LiveSync.revision) {
        allFriendExpenses ?: db.getAllTripFriendExpenses()
    }
    val effectiveSettlements = remember(allTripSettlements, LiveSync.revision) {
        allTripSettlements ?: db.getAllTripSettlements()
    }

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

    // Group splitting modal states
    var showFriendsSheet by remember { mutableStateOf(false) }
    var splittingMeExpense by remember { mutableStateOf<Expense?>(null) }
    var showAddGroupExpenseSheet by remember { mutableStateOf(false) }
    var editingFriendExpense by remember { mutableStateOf<TripFriendExpense?>(null) }
    var deletingFriendExpense by remember { mutableStateOf<TripFriendExpense?>(null) }

    val tripMembers = remember(effectiveMembers, selectedTrip?.id) {
        val tid = selectedTrip?.id ?: -1L
        if (tid <= 0L) emptyList() else effectiveMembers.filter { it.tripId == tid }
    }

    val selectedTripMeRecords = remember(allTransactions, selectedTrip?.id) {
        val tid = selectedTrip?.id ?: -1L
        if (tid <= 0L) {
            emptyList()
        } else {
            allTransactions
                .filter { it.tripId == tid }
                .sortedWith(compareByDescending<Expense> { it.timestamp }.thenByDescending { it.id })
        }
    }

    val selectedTripMeSpendingRecords = remember(selectedTripMeRecords, creditCards) {
        selectedTripMeRecords.filter { it.isSpendingRecord(creditCards) }
    }

    val tripMeSplits = remember(effectiveMeSplits, selectedTripMeRecords) {
        val ids = selectedTripMeRecords.map { it.id }.toHashSet()
        effectiveMeSplits.filterKeys { it in ids }
    }

    val tripFriendExpenses = remember(effectiveFriendExpenses, selectedTrip?.id) {
        val tid = selectedTrip?.id ?: -1L
        if (tid <= 0L) emptyList() else effectiveFriendExpenses.filter { it.tripId == tid }
    }

    val tripSettlements = remember(effectiveSettlements, selectedTrip?.id) {
        val tid = selectedTrip?.id ?: -1L
        if (tid <= 0L) emptyList() else effectiveSettlements.filter { it.tripId == tid }
    }

    val splitComputation = remember(
        tripMembers,
        selectedTripMeSpendingRecords,
        tripMeSplits,
        tripFriendExpenses,
        tripSettlements
    ) {
        TripSplitEngine.computeTripSummary(
            members = tripMembers,
            meSpendingExpenses = selectedTripMeSpendingRecords,
            meExpenseSplits = tripMeSplits,
            friendExpenses = tripFriendExpenses,
            settlements = tripSettlements
        )
    }

    val participantNameByUid = remember(splitComputation.participants) {
        splitComputation.participants.associate { it.uid to it.name }
    }

    val myPaidRm = remember(splitComputation.myPaidCents) {
        TripSplitEngine.centsToRm(splitComputation.myPaidCents)
    }
    val myShareRm = remember(splitComputation.myShareCents) {
        TripSplitEngine.centsToRm(splitComputation.myShareCents)
    }

    val unassignedCardOnTrip = remember(selectedTripMeSpendingRecords, creditCards) {
        selectedTripMeSpendingRecords.filter { it.needsCardSelection(creditCards) }
    }

    // Category Breakdown tracks "My share" across Me-paid and Friend-paid trip expenses
    val categoryBreakdown = remember(
        selectedTripMeSpendingRecords,
        tripMeSplits,
        tripFriendExpenses,
        splitComputation.myShareCents
    ) {
        val centsByCat = mutableMapOf<String, Long>()
        val countByCat = mutableMapOf<String, Int>()

        for (exp in selectedTripMeSpendingRecords) {
            val myCents = TripSplitEngine.myShareForMeExpenseCents(exp, tripMeSplits[exp.id])
            if (myCents > 0L) {
                val cat = exp.category.trim().ifBlank { "Other" }
                centsByCat[cat] = (centsByCat[cat] ?: 0L) + myCents
                countByCat[cat] = (countByCat[cat] ?: 0) + 1
            }
        }

        for (fExp in tripFriendExpenses) {
            val normalized = if (fExp.sharesCents.isEmpty() && fExp.percentagesBps.isEmpty()) {
                mapOf(fExp.paidByMemberUid to fExp.amountCents)
            } else if (fExp.sharesCents.values.sum() == fExp.amountCents) {
                fExp.sharesCents
            } else {
                TripSplitEngine.rescaleSharesToTotalCents(
                    existingShares = fExp.sharesCents,
                    mode = fExp.splitMode,
                    newTotalCents = fExp.amountCents,
                    percentagesBps = fExp.percentagesBps
                )
            }
            val myCents = normalized[TripSplitEngine.ME_UID] ?: 0L
            if (myCents > 0L) {
                val cat = fExp.category.trim().ifBlank { "Other" }
                centsByCat[cat] = (centsByCat[cat] ?: 0L) + myCents
                countByCat[cat] = (countByCat[cat] ?: 0) + 1
            }
        }

        val totalMyShareCents = centsByCat.values.sum()
        if (totalMyShareCents <= 0L) {
            emptyList()
        } else {
            centsByCat.entries.map { (catName, cents) ->
                val pct = (cents.toDouble() / totalMyShareCents.toDouble()) * 100.0
                TripCategoryRow(
                    name = catName,
                    amountRm = TripSplitEngine.centsToRm(cents),
                    percentage = pct,
                    txCount = countByCat[catName] ?: 1
                )
            }.sortedByDescending { it.amountRm }
        }
    }

    // Account Breakdown strictly tracks what "Me" paid across Credit Cards & Savings (QR)
    // Friend-paid expenses NEVER appear in Card or QR totals.
    val accountBreakdown = remember(selectedTripMeSpendingRecords, creditCards) {
        val rows = mutableListOf<TripAccountRow>()

        for (card in creditCards) {
            val matching = selectedTripMeSpendingRecords.filter { exp ->
                exp.resolvedTrackedAccount(creditCards)?.equals(card.name, ignoreCase = true) == true
            }
            rows.add(
                TripAccountRow(
                    label = card.name,
                    subtitle = "Credit card (paid by Me)",
                    amountRm = matching.sumOf { it.amount },
                    txCount = matching.size,
                    isPrimaryAccount = true
                )
            )
        }

        val savingsMatching = selectedTripMeSpendingRecords.filter { exp ->
            exp.resolvedTrackedAccount(creditCards)
                ?.equals(CardAccountsRegistry.SAVINGS_QR_ACCOUNT, ignoreCase = true) == true
        }
        rows.add(
            TripAccountRow(
                label = CardAccountsRegistry.SAVINGS_QR_ACCOUNT,
                subtitle = "QR & bank scan payments (paid by Me)",
                amountRm = savingsMatching.sumOf { it.amount },
                txCount = savingsMatching.size,
                isPrimaryAccount = true
            )
        )

        val nonTracked = selectedTripMeSpendingRecords.filter { exp ->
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
                        subtitle = "Other method (paid by Me)",
                        amountRm = list.sumOf { it.amount },
                        txCount = list.size,
                        isPrimaryAccount = false
                    )
                )
            }

        rows
    }

    val dayGroups = remember(
        selectedTripMeRecords,
        tripFriendExpenses,
        tripMeSplits,
        creditCards,
        zone
    ) {
        val dayFmt = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy", Locale.US)
        val combined = buildList {
            selectedTripMeRecords.forEach { add(TripTimelineItem.MePaid(it)) }
            tripFriendExpenses.forEach { add(TripTimelineItem.FriendPaid(it)) }
        }.sortedWith(
            compareByDescending<TripTimelineItem> { it.timestamp }
                .thenByDescending { it.sortTieBreaker }
        )

        combined
            .groupBy { Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate() }
            .entries
            .sortedByDescending { it.key }
            .map { (day, items) ->
                var dayMyPaid = 0L
                var dayMyShare = 0L
                for (entry in items) {
                    when (entry) {
                        is TripTimelineItem.MePaid -> {
                            if (entry.expense.isSpendingRecord(creditCards)) {
                                val cents = TripSplitEngine.rmToCents(entry.expense.amount)
                                dayMyPaid += cents
                                dayMyShare += TripSplitEngine.myShareForMeExpenseCents(
                                    entry.expense,
                                    tripMeSplits[entry.expense.id]
                                )
                            }
                        }
                        is TripTimelineItem.FriendPaid -> {
                            val fe = entry.friendExpense
                            val normalized = if (fe.sharesCents.isEmpty() && fe.percentagesBps.isEmpty()) {
                                mapOf(fe.paidByMemberUid to fe.amountCents)
                            } else if (fe.sharesCents.values.sum() == fe.amountCents) {
                                fe.sharesCents
                            } else {
                                TripSplitEngine.rescaleSharesToTotalCents(
                                    existingShares = fe.sharesCents,
                                    mode = fe.splitMode,
                                    newTotalCents = fe.amountCents,
                                    percentagesBps = fe.percentagesBps
                                )
                            }
                            dayMyShare += (normalized[TripSplitEngine.ME_UID] ?: 0L)
                        }
                    }
                }
                TripDayGroup(
                    dayDate = day,
                    label = day.format(dayFmt),
                    myPaidCents = dayMyPaid,
                    myShareCents = dayMyShare,
                    items = items
                )
            }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        // Top Header Bar (shows Back to Home button whenever no trip is active)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = spacing.screenHorizontal, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (onBackToHome != null) {
                    Surface(
                        shape = CircleShape,
                        color = colors.surfaceCard,
                        border = BorderStroke(1.dp, colors.cardBorder),
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable { onBackToHome() }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = SpendIcons.ChevronLeft,
                                contentDescription = "Back to Home",
                                tint = colors.textPrimary,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Travel Mode",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Trips & group splits separated from everyday spend",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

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

                // 3. Selected Trip Hero Card (Shows "I Paid", "My Share", Friends chip & Option A Budget Left)
                if (selectedTrip != null) {
                    item(key = "selected_trip_hero") {
                        SelectedTripHeroCard(
                            trip = selectedTrip,
                            splitComputation = splitComputation,
                            meRecordCount = selectedTripMeSpendingRecords.size,
                            friendCount = tripMembers.size,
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
                            onOpenFriends = { showFriendsSheet = true },
                            onOpenSplitTab = { breakdownTab = TripBreakdownTab.SPLIT },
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

                    // 5. Breakdown Tab Bar (By Day | Split | By Category | By Account)
                    item(key = "trip_breakdown_tabs") {
                        TripBreakdownSegmentedBar(
                            selected = breakdownTab,
                            unsettledTransferCount = splitComputation.suggestedTransfers.size,
                            onSelect = { breakdownTab = it }
                        )
                    }

                    // 6. Tab Content
                    when (breakdownTab) {
                        TripBreakdownTab.SPLIT -> {
                            item(key = "trip_split_dashboard") {
                                TripGroupSplitSection(
                                    trip = selectedTrip,
                                    members = tripMembers,
                                    summary = splitComputation,
                                    settlements = tripSettlements,
                                    participantNameByUid = participantNameByUid,
                                    amountsHidden = amountsHidden,
                                    zone = zone,
                                    onOpenFriends = { showFriendsSheet = true },
                                    onAddFriendOrGroupExpense = {
                                        if (tripMembers.isEmpty()) {
                                            showFriendsSheet = true
                                            onShowMessage("Add at least 1 friend to log a friend-paid or split expense")
                                        } else {
                                            showAddGroupExpenseSheet = true
                                        }
                                    },
                                    onMarkSettlementPaid = { transfer ->
                                        val saved = db.recordTripSettlement(
                                            tripId = selectedTrip.id,
                                            fromMemberUid = transfer.fromUid,
                                            toMemberUid = transfer.toUid,
                                            amountCents = transfer.amountCents
                                        )
                                        if (saved != null) {
                                            onShowMessage(
                                                "Marked paid: ${transfer.fromName} → ${transfer.toName} (${TripSplitEngine.formatCentsRm(transfer.amountCents, masked = false)})"
                                            )
                                        }
                                    },
                                    onUndoSettlement = { settlement ->
                                        db.deleteTripSettlement(settlement.id)
                                        val fromName = participantNameByUid[settlement.fromMemberUid] ?: "Friend"
                                        val toName = participantNameByUid[settlement.toMemberUid] ?: "Friend"
                                        onShowMessage("Undid settlement: $fromName → $toName")
                                    },
                                    onShareWhatsApp = {
                                        val text = TripSplitEngine.buildWhatsAppShareSummary(
                                            trip = selectedTrip,
                                            summary = splitComputation,
                                            settlements = tripSettlements,
                                            zone = zone
                                        )
                                        sharePlainTextToWhatsAppOrChooser(context, selectedTrip.name, text)
                                    },
                                    onCopySummary = {
                                        val text = TripSplitEngine.buildWhatsAppShareSummary(
                                            trip = selectedTrip,
                                            summary = splitComputation,
                                            settlements = tripSettlements,
                                            zone = zone
                                        )
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        clipboard.setPrimaryClip(
                                            ClipData.newPlainText("${selectedTrip.name} Split Summary", text)
                                        )
                                        onShowMessage("Trip split summary copied to clipboard")
                                    }
                                )
                            }
                        }

                        TripBreakdownTab.BY_CATEGORY -> {
                            item(key = "trip_by_category_card") {
                                TripCategoryBreakdownCard(
                                    rows = categoryBreakdown,
                                    hasSplits = splitComputation.hasAnyGroupActivity,
                                    amountsHidden = amountsHidden
                                )
                            }
                        }

                        TripBreakdownTab.BY_ACCOUNT -> {
                            item(key = "trip_by_account_card") {
                                TripAccountBreakdownCard(
                                    rows = accountBreakdown,
                                    totalMePaidRm = myPaidRm,
                                    amountsHidden = amountsHidden,
                                    onManageCards = onOpenManageCards
                                )
                            }
                        }

                        TripBreakdownTab.BY_DAY -> {
                            // Compact Group Actions Strip above Day list when friends exist (or to add friends / friend-paid items)
                            item(key = "trip_day_split_toolbar") {
                                Surface(
                                    shape = RoundedCornerShape(SpendRadius.md),
                                    color = colors.surfaceCard,
                                    border = BorderStroke(1.dp, colors.cardBorder),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(SpendRadius.sm))
                                                .clickable { showFriendsSheet = true }
                                        ) {
                                            Icon(
                                                imageVector = SpendIcons.Sparkles,
                                                contentDescription = null,
                                                tint = colors.brandPrimary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = if (tripMembers.isEmpty()) {
                                                    "Travelling with friends? Tap to add friends"
                                                } else {
                                                    "Group: Me + ${tripMembers.size} ${if (tripMembers.size == 1) "friend" else "friends"} • Tap '+ Split' on any item"
                                                },
                                                style = MaterialTheme.typography.labelMedium,
                                                color = colors.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }

                                        if (tripMembers.isNotEmpty()) {
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Surface(
                                                shape = RoundedCornerShape(SpendRadius.pill),
                                                color = colors.accentLavender,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(SpendRadius.pill))
                                                    .clickable { showAddGroupExpenseSheet = true }
                                            ) {
                                                Text(
                                                    text = "+ Friend Paid",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = colors.brandPrimary,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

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
                                                    "Travel Mode is ON for '${selectedTrip.name}'. Auto-captured, QR, and manual expenses save here as 'Paid by Me, for Me only' until you tap '+ Split'."
                                                } else {
                                                    "Start Travel Mode above to capture automatically, add a trip expense manually, or add friends to split group costs."
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.textSecondary,
                                                textAlign = TextAlign.Center
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                FilledTonalButton(onClick = { onOpenAddForTrip(selectedTrip) }) {
                                                    Icon(
                                                        imageVector = SpendIcons.Plus,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text("Add My Expense")
                                                }
                                                if (tripMembers.isNotEmpty()) {
                                                    OutlinedButton(onClick = { showAddGroupExpenseSheet = true }) {
                                                        Text("+ Friend Paid")
                                                    }
                                                }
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
                                            val daySummaryText = if (
                                                splitComputation.hasAnyGroupActivity &&
                                                group.myPaidCents != group.myShareCents
                                            ) {
                                                "Paid ${TripSplitEngine.formatCentsRm(group.myPaidCents, amountsHidden)} • Share ${TripSplitEngine.formatCentsRm(group.myShareCents, amountsHidden)}"
                                            } else {
                                                TripSplitEngine.formatCentsRm(group.myShareCents, amountsHidden)
                                            }
                                            Text(
                                                text = daySummaryText,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = colors.brandPrimary
                                            )
                                        }

                                        group.items.forEach { timelineItem ->
                                            when (timelineItem) {
                                                is TripTimelineItem.MePaid -> {
                                                    val record = timelineItem.expense
                                                    val attachedSplit = tripMeSplits[record.id]
                                                    TripTransactionRowCard(
                                                        item = record,
                                                        attachedSplit = attachedSplit,
                                                        creditCards = creditCards,
                                                        amountsHidden = amountsHidden,
                                                        onEdit = { onOpenEditTransaction(record) },
                                                        onOpenSplit = { splittingMeExpense = record },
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

                                                is TripTimelineItem.FriendPaid -> {
                                                    val fe = timelineItem.friendExpense
                                                    val payerName = participantNameByUid[fe.paidByMemberUid] ?: "Friend"
                                                    TripFriendTransactionRowCard(
                                                        item = fe,
                                                        payerName = payerName,
                                                        amountsHidden = amountsHidden,
                                                        onEdit = { editingFriendExpense = fe },
                                                        onDelete = { deletingFriendExpense = fe }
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
        }
    }

    // Create Trip Sheet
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

    // Edit Trip Sheet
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

    // Delete Trip Confirmation
    deletingTrip?.let { targetTrip ->
        val recordCountForTrip = remember(allTransactions, targetTrip.id) {
            allTransactions.count { it.tripId == targetTrip.id }
        }
        val friendRecordCountForTrip = remember(effectiveFriendExpenses, targetTrip.id) {
            effectiveFriendExpenses.count { it.tripId == targetTrip.id }
        }
        DeleteTripConfirmDialog(
            trip = targetTrip,
            recordCount = recordCountForTrip,
            friendExpenseCount = friendRecordCountForTrip,
            onConfirmDelete = {
                val moved = db.deleteTripAndDetachRecords(targetTrip.id)
                deletingTrip = null
                onShowMessage(
                    if (moved > 0) {
                        "Deleted '${targetTrip.name}' • Moved $moved personal ${if (moved == 1) "record" else "records"} to Everyday Spending"
                    } else {
                        "Deleted '${targetTrip.name}'"
                    }
                )
            },
            onDismiss = { deletingTrip = null }
        )
    }

    // Friends Manager Sheet
    if (showFriendsSheet && selectedTrip != null) {
        TripFriendsSheet(
            db = db,
            trip = selectedTrip,
            members = tripMembers,
            balances = splitComputation.balances,
            amountsHidden = amountsHidden,
            onShowMessage = onShowMessage,
            onDismiss = { showFriendsSheet = false }
        )
    }

    // Include / Edit Split on an Existing "Me"-Paid Expense
    splittingMeExpense?.let { targetExpense ->
        if (selectedTrip != null) {
            TripExpenseSplitSheet(
                db = db,
                trip = selectedTrip,
                expense = targetExpense,
                existingSplit = tripMeSplits[targetExpense.id],
                members = tripMembers,
                onSavedMessage = { msg ->
                    splittingMeExpense = null
                    onShowMessage(msg)
                },
                onDismiss = { splittingMeExpense = null }
            )
        }
    }

    // Add New Friend-Paid (or Group Split) Expense Sheet
    if (showAddGroupExpenseSheet && selectedTrip != null) {
        FriendOrGroupExpenseEditorSheet(
            db = db,
            trip = selectedTrip,
            existingFriendExpense = null,
            members = tripMembers,
            categories = effectiveCategories,
            creditCards = creditCards,
            onSavedMessage = { msg ->
                showAddGroupExpenseSheet = false
                onShowMessage(msg)
            },
            onRequestDelete = null,
            onDismiss = { showAddGroupExpenseSheet = false }
        )
    }

    // Edit Existing Friend-Paid Expense Sheet
    editingFriendExpense?.let { targetFriendExp ->
        if (selectedTrip != null) {
            FriendOrGroupExpenseEditorSheet(
                db = db,
                trip = selectedTrip,
                existingFriendExpense = targetFriendExp,
                members = tripMembers,
                categories = effectiveCategories,
                creditCards = creditCards,
                onSavedMessage = { msg ->
                    editingFriendExpense = null
                    onShowMessage(msg)
                },
                onRequestDelete = {
                    editingFriendExpense = null
                    deletingFriendExpense = targetFriendExp
                },
                onDismiss = { editingFriendExpense = null }
            )
        }
    }

    // Delete Friend-Paid Expense Confirmation
    deletingFriendExpense?.let { targetFriendExp ->
        val payerName = participantNameByUid[targetFriendExp.paidByMemberUid] ?: "Friend"
        AlertDialog(
            onDismissRequest = { deletingFriendExpense = null },
            containerColor = colors.surfaceCard,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text("Delete Group Expense?") },
            text = {
                Text(
                    "Remove '${targetFriendExp.description}' (${TripSplitEngine.formatCentsRm(targetFriendExp.amountCents, masked = false)}, paid by $payerName) from this trip's split?"
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.dangerSolid,
                        contentColor = colors.onDangerSolid
                    ),
                    onClick = {
                        db.deleteTripFriendExpense(targetFriendExp.id)
                        deletingFriendExpense = null
                        onShowMessage("Removed '${targetFriendExp.description}' from group split")
                    }
                ) {
                    Text("Delete", color = colors.onDangerSolid)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingFriendExpense = null }) {
                    Text("Cancel")
                }
            }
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
                text = "Create a Local (RM) or Overseas (foreign currency + rate) trip. Add friends anytime to split group costs and settle up cleanly without affecting your everyday records.",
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
    splitComputation: TripSplitComputation,
    meRecordCount: Int,
    friendCount: Int,
    amountsHidden: Boolean,
    zone: ZoneId,
    onToggleActive: () -> Unit,
    onAddExpenseToTrip: () -> Unit,
    onOpenFriends: () -> Unit,
    onOpenSplitTab: () -> Unit,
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

    val myShareRm = TripSplitEngine.centsToRm(splitComputation.myShareCents)
    val myPaidRm = TripSplitEngine.centsToRm(splitComputation.myPaidCents)
    val totalGroupRm = TripSplitEngine.centsToRm(splitComputation.totalGroupSpendCents)

    // Option A: Trip Budget Left tracks "My Share" (your personal cost on the trip)
    val hasBudget = trip.budgetRm > 0.0
    val budgetLeft = trip.budgetRm - myShareRm
    val isOverBudget = hasBudget && budgetLeft < -0.005
    val budgetRatio = if (hasBudget) (myShareRm / trip.budgetRm).coerceIn(0.0, 1.0).toFloat() else 0f

    FintechHeroCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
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

                Surface(
                    shape = RoundedCornerShape(SpendRadius.pill),
                    color = Color.White.copy(alpha = 0.18f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(SpendRadius.pill))
                        .clickable { onOpenFriends() }
                ) {
                    Text(
                        text = if (friendCount == 0) "+ Friends" else "Me + $friendCount",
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
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF34D399))
                            )
                            Text(
                                text = "ON",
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
            text = if (splitComputation.hasAnyGroupActivity) {
                "MY SHARE OF TRIP SPENDING"
            } else {
                "MY TRIP SPENDING ($meRecordCount ${if (meRecordCount == 1) "EXPENSE" else "EXPENSES"})"
            },
            style = MaterialTheme.typography.labelSmall,
            color = colors.onHeroSecondary
        )

        Spacer(modifier = Modifier.height(2.dp))

        Text(
            text = formatFintechMoney(myShareRm, masked = amountsHidden, currency = "RM"),
            style = MaterialTheme.typography.displayLarge,
            color = colors.onHeroPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(10.dp))

        // Always display "I Paid" and "My Share" clearly side-by-side (plus Group Total if friends paid)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(SpendRadius.md),
                color = Color.White.copy(alpha = 0.13f),
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(SpendRadius.md))
                    .clickable { onOpenSplitTab() }
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                    Text(
                        text = "I Paid",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onHeroSecondary
                    )
                    Text(
                        text = formatFintechMoney(myPaidRm, masked = amountsHidden, currency = "RM"),
                        style = MaterialTheme.typography.titleSmall,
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
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(SpendRadius.md))
                    .clickable { onOpenSplitTab() }
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                    Text(
                        text = "My Share",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onHeroSecondary
                    )
                    Text(
                        text = formatFintechMoney(myShareRm, masked = amountsHidden, currency = "RM"),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.onHeroPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (splitComputation.friendExpenseCount > 0) {
                Surface(
                    shape = RoundedCornerShape(SpendRadius.md),
                    color = Color.White.copy(alpha = 0.13f),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(SpendRadius.md))
                        .clickable { onOpenSplitTab() }
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                        Text(
                            text = "Group Total",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onHeroSecondary
                        )
                        Text(
                            text = formatFintechMoney(totalGroupRm, masked = amountsHidden, currency = "RM"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.onHeroPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Trip Budget Bar & Left/Over Summary (Option A: Budget minus My Share)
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
                        } else if (splitComputation.hasAnyGroupActivity) {
                            "My Budget: ${formatFintechMoney(trip.budgetRm, masked = amountsHidden, currency = "RM")}"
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
    unsettledTransferCount: Int,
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
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            TripBreakdownTab.values().forEach { tab ->
                val isSelected = selected == tab
                val labelText = if (tab == TripBreakdownTab.SPLIT && unsettledTransferCount > 0) {
                    "Split ($unsettledTransferCount)"
                } else {
                    tab.label
                }
                Surface(
                    shape = RoundedCornerShape(SpendRadius.pill),
                    color = if (isSelected) colors.brandPrimary else Color.Transparent,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(SpendRadius.pill))
                        .clickable { onSelect(tab) }
                ) {
                    Text(
                        text = labelText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) colors.onBrandPrimary else colors.textSecondary,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(vertical = 9.dp, horizontal = 3.dp)
                    )
                }
            }
        }
    }
}

/**
 * Dedicated Group Split Tab Content:
 * Friends & Friend-Expense actions, WhatsApp Share, Per-Person Balances,
 * Fewest Payments to Settle Up (with Mark Paid), and Recorded Settlements (with Undo).
 */
@Composable
private fun TripGroupSplitSection(
    trip: Trip,
    members: List<TripMember>,
    summary: TripSplitComputation,
    settlements: List<TripSettlement>,
    participantNameByUid: Map<String, String>,
    amountsHidden: Boolean,
    zone: ZoneId,
    onOpenFriends: () -> Unit,
    onAddFriendOrGroupExpense: () -> Unit,
    onMarkSettlementPaid: (SuggestedSettlementTransfer) -> Unit,
    onUndoSettlement: (TripSettlement) -> Unit,
    onShareWhatsApp: () -> Unit,
    onCopySummary: () -> Unit
) {
    val colors = SpendTheme.colors
    val myBalance = summary.balances.firstOrNull { it.isMe }
    val settlementDateFmt = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 1. Group Overview & Quick Actions Card
        FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Group Split & Settle Up",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "Me + ${members.size} ${if (members.size == 1) "friend" else "friends"} • Friend-paid items stay out of personal totals",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // "I Paid" vs "My Share" vs "My Net Balance"
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SplitStatTile(
                    modifier = Modifier.weight(1f),
                    label = "I Paid",
                    value = TripSplitEngine.formatCentsRm(summary.myPaidCents, amountsHidden),
                    tint = colors.textPrimary
                )
                SplitStatTile(
                    modifier = Modifier.weight(1f),
                    label = "My Share",
                    value = TripSplitEngine.formatCentsRm(summary.myShareCents, amountsHidden),
                    tint = colors.brandPrimary
                )
                val myNet = myBalance?.netBalanceCents ?: 0L
                val netColor = when {
                    myNet > 0L -> colors.success
                    myNet < 0L -> colors.danger
                    else -> colors.textSecondary
                }
                val netLabel = when {
                    myNet > 0L -> "Gets Back"
                    myNet < 0L -> "I Owe"
                    else -> "Settled"
                }
                SplitStatTile(
                    modifier = Modifier.weight(1f),
                    label = netLabel,
                    value = TripSplitEngine.formatCentsRm(abs(myNet), amountsHidden),
                    tint = netColor
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenFriends,
                    border = BorderStroke(1.dp, colors.cardBorder),
                    shape = RoundedCornerShape(SpendRadius.md),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp)
                ) {
                    Icon(SpendIcons.Plus, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "Friends (${members.size + 1})",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }

                FilledTonalButton(
                    onClick = onAddFriendOrGroupExpense,
                    shape = RoundedCornerShape(SpendRadius.md),
                    modifier = Modifier.weight(1.15f),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp)
                ) {
                    Icon(SpendIcons.Plus, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "Friend Expense",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onShareWhatsApp,
                    shape = RoundedCornerShape(SpendRadius.md),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.brandPrimary,
                        contentColor = colors.onBrandPrimary
                    ),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = SpendIcons.FileExport,
                        contentDescription = null,
                        tint = colors.onBrandPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Share Summary (WhatsApp)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.onBrandPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Surface(
                    shape = RoundedCornerShape(SpendRadius.md),
                    color = colors.surfaceSubtle,
                    border = BorderStroke(1.dp, colors.cardBorder),
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(SpendRadius.md))
                        .clickable { onCopySummary() }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = SpendIcons.Copy,
                            contentDescription = "Copy text summary",
                            tint = colors.brandPrimary,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }
        }

        // 2. Fewest Simple Payments to Settle Up Card
        FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "How to Settle Up (Fewest Payments)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary
            )
            Text(
                text = "Money settled between friends never counts as your spending or income",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary
            )

            Spacer(modifier = Modifier.height(12.dp))

            if (members.isEmpty()) {
                Text(
                    text = "Tap 'Friends' above to add travel companions, then tap '+ Split' on any expense in the 'By Day' list.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            } else if (summary.suggestedTransfers.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(SpendRadius.md),
                    color = colors.successContainer,
                    border = BorderStroke(1.dp, colors.success.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = SpendIcons.Check,
                            contentDescription = null,
                            tint = colors.success,
                            modifier = Modifier.size(19.dp)
                        )
                        Text(
                            text = "Everyone is settled up!",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.success
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    summary.suggestedTransfers.forEach { tr ->
                        Surface(
                            shape = RoundedCornerShape(SpendRadius.md),
                            color = colors.surfaceSubtle,
                            border = BorderStroke(1.dp, colors.cardBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = "${tr.fromName} ➔ ${tr.toName}",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.textPrimary
                                    )
                                    Text(
                                        text = TripSplitEngine.formatCentsRm(tr.amountCents, amountsHidden),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.brandPrimary
                                    )
                                }

                                Button(
                                    onClick = { onMarkSettlementPaid(tr) },
                                    shape = RoundedCornerShape(SpendRadius.pill),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.success,
                                        contentColor = colors.onSuccess
                                    ),
                                    contentPadding = PaddingValues(horizontal = 13.dp, vertical = 7.dp)
                                ) {
                                    Icon(
                                        imageVector = SpendIcons.Check,
                                        contentDescription = null,
                                        tint = colors.onSuccess,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = "Mark Paid",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.onSuccess
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. Each Person's Balance Card
        FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Each Person's Balance",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Text(
                    text = "Group: ${TripSplitEngine.formatCentsRm(summary.totalGroupSpendCents, amountsHidden)}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textSecondary
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                summary.balances.forEach { bal ->
                    val net = bal.netBalanceCents
                    val (badgeBg, badgeFg, statusCaption) = when {
                        net > 0L -> Triple(colors.successContainer, colors.success, "Gets back")
                        net < 0L -> Triple(colors.dangerContainer, colors.danger, "Owes")
                        else -> Triple(colors.surfaceSubtle, colors.textSecondary, "Settled")
                    }
                    val signedNetText = when {
                        net > 0L -> "+${TripSplitEngine.formatCentsRm(net, amountsHidden)}"
                        net < 0L -> "-${TripSplitEngine.formatCentsRm(abs(net), amountsHidden)}"
                        else -> TripSplitEngine.formatCentsRm(0L, amountsHidden)
                    }

                    Surface(
                        shape = RoundedCornerShape(SpendRadius.md),
                        color = colors.surfaceSubtle,
                        border = BorderStroke(1.dp, colors.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = bal.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.textPrimary
                                    )
                                    if (bal.isMe) {
                                        Surface(
                                            shape = RoundedCornerShape(SpendRadius.xs),
                                            color = colors.accentLavender
                                        ) {
                                            Text(
                                                text = "You",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = colors.brandPrimary,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = "Paid ${TripSplitEngine.formatCentsRm(bal.paidExpensesCents, amountsHidden)} • Share ${TripSplitEngine.formatCentsRm(bal.shareExpensesCents, amountsHidden)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary
                                )
                            }

                            Column(horizontalAlignment = Alignment.End) {
                                Surface(
                                    shape = RoundedCornerShape(SpendRadius.pill),
                                    color = badgeBg
                                ) {
                                    Text(
                                        text = signedNetText,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = badgeFg,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                    )
                                }
                                Text(
                                    text = statusCaption,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = badgeFg
                                )
                            }
                        }
                    }
                }
            }
        }

        // 4. Recorded Settlements History (with 1-tap Undo)
        if (settlements.isNotEmpty()) {
            FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Paid Settlements (${settlements.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Text(
                    text = "Tap Undo to reverse a settlement if marked by mistake",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )

                Spacer(modifier = Modifier.height(10.dp))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    settlements.forEach { st ->
                        val fromName = participantNameByUid[st.fromMemberUid] ?: "Friend"
                        val toName = participantNameByUid[st.toMemberUid] ?: "Friend"

                        Surface(
                            shape = RoundedCornerShape(SpendRadius.md),
                            color = colors.surfaceSubtle,
                            border = BorderStroke(1.dp, colors.cardBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = "$fromName paid $toName • ${TripSplitEngine.formatCentsRm(st.amountCents, amountsHidden)}",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.textPrimary
                                    )
                                    Text(
                                        text = settlementDateFmt.format(Date(st.timestamp)),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textSecondary
                                    )
                                }

                                Surface(
                                    shape = RoundedCornerShape(SpendRadius.pill),
                                    color = colors.dangerContainer,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(SpendRadius.pill))
                                        .clickable { onUndoSettlement(st) }
                                ) {
                                    Text(
                                        text = "Undo",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.danger,
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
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

@Composable
private fun SplitStatTile(
    modifier: Modifier = Modifier,
    label: String,
    value: String,
    tint: Color
) {
    val colors = SpendTheme.colors
    Surface(
        shape = RoundedCornerShape(SpendRadius.md),
        color = colors.surfaceSubtle,
        border = BorderStroke(1.dp, colors.cardBorder),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun TripCategoryBreakdownCard(
    rows: List<TripCategoryRow>,
    hasSplits: Boolean,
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
            text = if (hasSplits) {
                "Reflects your personal share ('My Share') • Excluded from everyday monthly budgets"
            } else {
                "Excluded from your everyday monthly category budgets"
            },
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
    totalMePaidRm: Double,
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
                    text = "Paid by Me across cards & Savings (QR) — friend-paid items excluded",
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
                val pct = if (totalMePaidRm > 0.0 && row.amountRm > 0.0) {
                    (row.amountRm / totalMePaidRm) * 100.0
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

/**
 * Personal ("Me"-paid) Trip Transaction Card in the By-Day list.
 * Includes a direct 1-tap `+ Split` pill (or `Split (N) • My share RM ...` when included in a group split).
 */
@Composable
private fun TripTransactionRowCard(
    item: Expense,
    attachedSplit: TripExpenseSplit?,
    creditCards: List<CreditCardAccount>,
    amountsHidden: Boolean,
    onEdit: () -> Unit,
    onOpenSplit: () -> Unit,
    onCategorize: () -> Unit,
    onPickCard: () -> Unit,
    onMove: () -> Unit,
    onMoveToEveryday: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = SpendTheme.colors
    val needsCard = item.needsCardSelection(creditCards)
    val isSpending = item.isSpendingRecord(creditCards)
    val catVisual = CategoryPalette.resolve(item.category, colors.isDark)
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    var menuExpanded by remember { mutableStateOf(false) }

    val totalCents = TripSplitEngine.rmToCents(item.amount)
    val isSplitActive = attachedSplit != null && (
        (attachedSplit.splitMode == SplitMode.PERCENTAGE && attachedSplit.percentagesBps.isNotEmpty() &&
            !(attachedSplit.percentagesBps.size == 1 && attachedSplit.percentagesBps.containsKey(TripSplitEngine.ME_UID))) ||
            (attachedSplit.sharesCents.isNotEmpty() &&
                !TripSplitEngine.isMeOnlyShareMap(attachedSplit.sharesCents, totalCents))
        )
    val myShareCents = TripSplitEngine.myShareForMeExpenseCents(item, attachedSplit)
    val sharerCount = when {
        attachedSplit == null -> 1
        attachedSplit.splitMode == SplitMode.PERCENTAGE && attachedSplit.percentagesBps.isNotEmpty() ->
            attachedSplit.percentagesBps.count { it.value > 0 }
        else -> attachedSplit.sharesCents.count { it.value > 0L }
    }

    Surface(
        shape = RoundedCornerShape(SpendRadius.card),
        color = colors.surfaceCard,
        border = BorderStroke(
            1.dp,
            when {
                needsCard -> colors.warning.copy(alpha = 0.6f)
                isSplitActive -> colors.brandPrimary.copy(alpha = 0.45f)
                else -> colors.cardBorder
            }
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

                // Direct Option in Travel Transaction List to Include / Edit Group Split
                if (isSpending) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(SpendRadius.pill),
                            color = if (isSplitActive) colors.accentLavender else colors.surfaceSubtle,
                            border = BorderStroke(
                                1.dp,
                                if (isSplitActive) colors.brandPrimary.copy(alpha = 0.5f) else colors.cardBorder
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(SpendRadius.pill))
                                .clickable { onOpenSplit() }
                        ) {
                            Text(
                                text = if (isSplitActive) {
                                    "Split ($sharerCount) • My share ${TripSplitEngine.formatCentsRm(myShareCents, amountsHidden)}"
                                } else {
                                    "+ Split"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isSplitActive) FontWeight.Bold else FontWeight.SemiBold,
                                color = if (isSplitActive) colors.brandPrimary else colors.textSecondary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }

                        if (item.hasForeignFx) {
                            Text(
                                text = "${formatForeignAmountText(item.foreignAmount, item.foreignCurrency, amountsHidden)} @ ${formatExchangeRateText(item.exchangeRate)}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.brandSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else if (item.hasForeignFx) {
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
                if (isSplitActive) {
                    Text(
                        text = "I paid",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.brandPrimary
                    )
                } else if (item.hasForeignFx) {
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
                    if (isSpending) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (isSplitActive) "Edit / Remove group split…"
                                    else "Include in group split…"
                                )
                            },
                            leadingIcon = {
                                Icon(SpendIcons.Sparkles, contentDescription = null, modifier = Modifier.size(17.dp))
                            },
                            onClick = {
                                menuExpanded = false
                                onOpenSplit()
                            }
                        )
                    }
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
 * Friend-Paid Trip Expense Card in the By-Day list.
 * Clearly badged as "Paid by <Friend>" — stored strictly in `trip_friend_expenses` (never in personal `expenses`).
 */
@Composable
private fun TripFriendTransactionRowCard(
    item: TripFriendExpense,
    payerName: String,
    amountsHidden: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = SpendTheme.colors
    val catVisual = CategoryPalette.resolve(item.category, colors.isDark)
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    var menuExpanded by remember { mutableStateOf(false) }

    val normalizedShares = remember(item) {
        if (item.sharesCents.isEmpty() && item.percentagesBps.isEmpty()) {
            mapOf(item.paidByMemberUid to item.amountCents)
        } else if (item.sharesCents.values.sum() == item.amountCents) {
            item.sharesCents
        } else {
            TripSplitEngine.rescaleSharesToTotalCents(
                existingShares = item.sharesCents,
                mode = item.splitMode,
                newTotalCents = item.amountCents,
                percentagesBps = item.percentagesBps
            )
        }
    }
    val myShareCents = normalizedShares[TripSplitEngine.ME_UID] ?: 0L
    val sharerCount = if (item.splitMode == SplitMode.PERCENTAGE && item.percentagesBps.isNotEmpty()) {
        item.percentagesBps.count { it.value > 0 }
    } else {
        normalizedShares.count { it.value > 0L }
    }

    Surface(
        shape = RoundedCornerShape(SpendRadius.card),
        color = colors.surfaceSubtle,
        border = BorderStroke(1.dp, colors.brandSecondary.copy(alpha = 0.42f)),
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
                    .background(catVisual.container),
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
                    text = item.description,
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
                        color = colors.accentLavender
                    ) {
                        Text(
                            text = "Paid by $payerName",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.brandSecondary,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }

                    Text(
                        text = "${item.category} • ${timeFmt.format(Date(item.timestamp))}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Text(
                    text = buildString {
                        append("Split ($sharerCount) • My share ${TripSplitEngine.formatCentsRm(myShareCents, amountsHidden)}")
                        if (item.hasForeignFx) {
                            append(" • ${formatForeignAmountText(item.foreignAmount, item.foreignCurrency, amountsHidden)}")
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.brandPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = TripSplitEngine.formatCentsRm(item.amountCents, amountsHidden),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.textSecondary
                )
                Text(
                    text = "Friend paid",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.brandSecondary
                )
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
                        text = { Text("Edit group expense & split") },
                        leadingIcon = {
                            Icon(SpendIcons.Edit, contentDescription = null, modifier = Modifier.size(17.dp))
                        },
                        onClick = {
                            menuExpanded = false
                            onEdit()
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
 * Manage Trip Friends Bottom Sheet ("Me" is always included; blocks deleting friends with expenses or balances).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TripFriendsSheet(
    db: ExpenseDb,
    trip: Trip,
    members: List<TripMember>,
    balances: List<ParticipantTripBalance>,
    amountsHidden: Boolean,
    onShowMessage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = SpendTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var newFriendName by remember { mutableStateOf("") }
    var feedbackError by remember { mutableStateOf<String?>(null) }

    val balanceByUid = remember(balances) {
        balances.associateBy { it.uid }
    }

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
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Trip Friends • ${trip.name}",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary
            )
            Text(
                text = "You are always included as 'Me'. Add friends by name to split trip expenses.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary
            )

            // Add Friend Input Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = newFriendName,
                    onValueChange = {
                        newFriendName = it
                        feedbackError = null
                    },
                    placeholder = { Text("Friend's name (e.g. Amir, Sarah)") },
                    singleLine = true,
                    shape = RoundedCornerShape(SpendRadius.md),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.weight(1f)
                )

                Button(
                    onClick = {
                        val (result, addedMember) = db.addTripMember(trip.id, newFriendName)
                        when (result) {
                            CategorySaveResult.SUCCESS -> {
                                newFriendName = ""
                                feedbackError = null
                                if (addedMember != null) {
                                    onShowMessage("Added ${addedMember.name} to '${trip.name}'")
                                }
                            }
                            CategorySaveResult.DUPLICATE_NAME -> {
                                feedbackError = if (newFriendName.trim().equals("Me", ignoreCase = true)) {
                                    "'Me' is already included automatically."
                                } else {
                                    "A friend with that name is already in this trip."
                                }
                            }
                            CategorySaveResult.INVALID_NAME -> {
                                feedbackError = "Enter a valid friend name."
                            }
                        }
                    },
                    shape = RoundedCornerShape(SpendRadius.md),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.brandPrimary,
                        contentColor = colors.onBrandPrimary
                    ),
                    modifier = Modifier.height(52.dp)
                ) {
                    Icon(SpendIcons.Plus, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Add", fontWeight = FontWeight.Bold)
                }
            }

            if (feedbackError != null) {
                Surface(
                    shape = RoundedCornerShape(SpendRadius.md),
                    color = colors.dangerContainer,
                    border = BorderStroke(1.dp, colors.danger.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = feedbackError!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.danger,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            // Participant List ("Me" pinned at top + Friends)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val meNet = balanceByUid[TripSplitEngine.ME_UID]?.netBalanceCents ?: 0L
                Surface(
                    shape = RoundedCornerShape(SpendRadius.md),
                    color = colors.accentLavender,
                    border = BorderStroke(1.dp, colors.brandPrimary.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                text = "Me (Always included)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = colors.brandPrimary
                            )
                            Text(
                                text = when {
                                    meNet > 0L -> "Gets back ${TripSplitEngine.formatCentsRm(meNet, amountsHidden)}"
                                    meNet < 0L -> "Owes ${TripSplitEngine.formatCentsRm(abs(meNet), amountsHidden)}"
                                    else -> "Settled (RM 0.00)"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary
                            )
                        }
                        Icon(
                            imageVector = SpendIcons.Check,
                            contentDescription = null,
                            tint = colors.brandPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                members.forEach { member ->
                    val net = balanceByUid[member.uid]?.netBalanceCents ?: 0L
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
                                    text = member.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = when {
                                        net > 0L -> "Gets back ${TripSplitEngine.formatCentsRm(net, amountsHidden)}"
                                        net < 0L -> "Owes ${TripSplitEngine.formatCentsRm(abs(net), amountsHidden)}"
                                        else -> "RM 0.00 balance"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = when {
                                        net > 0L -> colors.success
                                        net < 0L -> colors.danger
                                        else -> colors.textSecondary
                                    }
                                )
                            }

                            IconButton(
                                onClick = {
                                    when (val res = db.removeTripMemberIfUnused(trip.id, member.uid)) {
                                        is FriendRemovalResult.Removed -> {
                                            feedbackError = null
                                            onShowMessage("Removed ${member.name}")
                                        }
                                        is FriendRemovalResult.Blocked -> {
                                            feedbackError = res.reason
                                        }
                                    }
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    imageVector = SpendIcons.Trash,
                                    contentDescription = "Remove ${member.name}",
                                    tint = colors.danger,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }
                }
            }

            Button(
                onClick = onDismiss,
                shape = RoundedCornerShape(SpendRadius.md),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.brandPrimary,
                    contentColor = colors.onBrandPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("Done", fontWeight = FontWeight.Bold, color = colors.onBrandPrimary)
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

/**
 * Split Configuration Sheet for an existing "Me"-paid trip transaction.
 * Lets the user include/exclude the expense in the group split, pick Who Paid (Me or a friend),
 * and choose Equal, Percentage, or Custom cent-exact shares.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TripExpenseSplitSheet(
    db: ExpenseDb,
    trip: Trip,
    expense: Expense,
    existingSplit: TripExpenseSplit?,
    members: List<TripMember>,
    onSavedMessage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = SpendTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val totalCents = remember(expense.amount) { TripSplitEngine.rmToCents(expense.amount) }

    val participants = remember(members) {
        TripSplitEngine.buildParticipants(members)
    }

    var quickFriendName by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }

    var paidByUid by remember(expense.id) { mutableStateOf(TripSplitEngine.ME_UID) }
    var splitMode by remember(existingSplit) {
        mutableStateOf(existingSplit?.splitMode ?: SplitMode.EQUAL)
    }

    var selectedEqualUids by remember(expense.id, existingSplit, participants.size) {
        val initial = if (existingSplit != null && existingSplit.sharesCents.isNotEmpty()) {
            existingSplit.sharesCents.filterValues { it > 0L }.keys
        } else {
            // Default to everyone on the trip when opening '+ Split' so splitting takes 1 tap
            participants.map { it.uid }.toSet()
        }
        mutableStateOf(initial.ifEmpty { setOf(TripSplitEngine.ME_UID) })
    }

    val customInputMap = remember(expense.id, existingSplit) {
        mutableStateMapOf<String, String>().apply {
            val seedShares = if (existingSplit != null && existingSplit.sharesCents.isNotEmpty()) {
                TripSplitEngine.rescaleSharesToTotalCents(
                    existingShares = existingSplit.sharesCents,
                    mode = existingSplit.splitMode,
                    newTotalCents = totalCents,
                    orderedParticipants = participants,
                    percentagesBps = existingSplit.percentagesBps
                )
            } else {
                TripSplitEngine.computeEqualSharesCents(totalCents, participants.map { it.uid }, participants)
            }
            participants.forEach { p ->
                val c = seedShares[p.uid] ?: 0L
                put(p.uid, if (c > 0L) formatCentsPlainInput(c) else "")
            }
        }
    }

    var percentEdited by remember(expense.id, existingSplit) {
        mutableStateOf(existingSplit?.splitMode == SplitMode.PERCENTAGE)
    }

    val percentInputMap = remember(expense.id, existingSplit) {
        mutableStateMapOf<String, String>().apply {
            val seedBps = when {
                existingSplit?.splitMode == SplitMode.PERCENTAGE && existingSplit.percentagesBps.isNotEmpty() ->
                    existingSplit.percentagesBps
                existingSplit?.splitMode == SplitMode.PERCENTAGE && existingSplit.sharesCents.isNotEmpty() ->
                    TripSplitEngine.deriveFallbackPercentagesBps(existingSplit.sharesCents, participants)
                else ->
                    TripSplitEngine.computeEqualPercentagesBps(participants.map { it.uid }, participants)
            }
            participants.forEach { p ->
                val bps = seedBps[p.uid] ?: 0
                put(p.uid, TripSplitEngine.formatBpsPlainInput(bps))
            }
        }
    }

    LaunchedEffect(participants.size) {
        participants.forEach { p ->
            if (!customInputMap.containsKey(p.uid)) {
                customInputMap[p.uid] = ""
            }
            if (!percentInputMap.containsKey(p.uid)) {
                percentInputMap[p.uid] = ""
            }
        }
    }

    val equalSharesPreview = remember(totalCents, selectedEqualUids, participants) {
        TripSplitEngine.computeEqualSharesCents(totalCents, selectedEqualUids, participants)
    }

    val percentBpsMap: Map<String, Int> = participants.associate { p ->
        p.uid to TripSplitEngine.parsePercentInputToBps(percentInputMap[p.uid].orEmpty())
    }
    val percentAllocatedBps = percentBpsMap.values.sum()
    val percentDiffBps = TripSplitEngine.TOTAL_PERCENT_BPS - percentAllocatedBps
    val percentSharesExact = if (percentDiffBps == 0 && totalCents > 0L) {
        TripSplitEngine.computeSharesFromPercentagesBps(
            totalCents = totalCents,
            percentagesBps = percentBpsMap.filterValues { it > 0 },
            orderedParticipants = participants
        )
    } else {
        emptyMap()
    }

    val customSharesCents: Map<String, Long> = participants.associate { p ->
        p.uid to parseRmInputToCents(customInputMap[p.uid].orEmpty())
    }
    val customAllocatedCents = customSharesCents.values.sum()
    val customDiffCents = totalCents - customAllocatedCents

    val activeSharesToSave = when (splitMode) {
        SplitMode.EQUAL -> equalSharesPreview
        SplitMode.PERCENTAGE -> percentSharesExact
        SplitMode.CUSTOM -> customSharesCents.filterValues { it > 0L }
    }
    val activePercentagesToSave = if (splitMode == SplitMode.PERCENTAGE) {
        percentBpsMap.filterValues { it > 0 }
    } else {
        emptyMap()
    }

    val isValidToSave = totalCents > 0L && when (splitMode) {
        SplitMode.EQUAL -> selectedEqualUids.isNotEmpty() && activeSharesToSave.values.sum() == totalCents
        SplitMode.PERCENTAGE ->
            percentDiffBps == 0 &&
                activePercentagesToSave.isNotEmpty() &&
                activeSharesToSave.values.sum() == totalCents
        SplitMode.CUSTOM -> customDiffCents == 0L && activeSharesToSave.isNotEmpty()
    }

    val hasExistingActiveSplit = existingSplit != null && (
        (existingSplit.splitMode == SplitMode.PERCENTAGE && existingSplit.percentagesBps.isNotEmpty() &&
            !(existingSplit.percentagesBps.size == 1 && existingSplit.percentagesBps.containsKey(TripSplitEngine.ME_UID))) ||
            !TripSplitEngine.isMeOnlyShareMap(existingSplit.sharesCents, totalCents)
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
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Split Trip Expense",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "${expense.merchant} • ${TripSplitEngine.formatCentsRm(totalCents, masked = false)}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.brandPrimary
                    )
                }

                if (hasExistingActiveSplit) {
                    TextButton(
                        onClick = {
                            db.clearMeExpenseSplit(expense.id)
                            onSavedMessage("Excluded '${expense.merchant}' from group split (Me only)")
                        }
                    ) {
                        Text("Me Only", color = colors.danger, fontWeight = FontWeight.Bold)
                    }
                }
            }

            // Inline Quick-Add Friend row if user hasn't added friends yet (or wants to add one more)
            Surface(
                shape = RoundedCornerShape(SpendRadius.md),
                color = colors.surfaceSubtle,
                border = BorderStroke(1.dp, colors.cardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = quickFriendName,
                        onValueChange = {
                            quickFriendName = it
                            errorText = null
                        },
                        placeholder = {
                            Text(
                                if (members.isEmpty()) "Add a friend to split with (e.g. Amir)"
                                else "Quick-add another friend…"
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(SpendRadius.sm),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalButton(
                        onClick = {
                            val (res, added) = db.addTripMember(trip.id, quickFriendName)
                            when (res) {
                                CategorySaveResult.SUCCESS -> {
                                    quickFriendName = ""
                                    if (added != null) {
                                        selectedEqualUids = selectedEqualUids + added.uid
                                    }
                                }
                                CategorySaveResult.DUPLICATE_NAME -> {
                                    errorText = "That name is already on this trip."
                                }
                                CategorySaveResult.INVALID_NAME -> {
                                    errorText = "Enter a friend's name."
                                }
                            }
                        }
                    ) {
                        Text("+ Add")
                    }
                }
            }

            // 1. Who Paid
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Who Paid?",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textPrimary
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    participants.forEach { p ->
                        val selected = paidByUid == p.uid
                        Surface(
                            shape = RoundedCornerShape(SpendRadius.pill),
                            color = if (selected) colors.brandPrimary else colors.surfaceSubtle,
                            border = BorderStroke(1.dp, if (selected) colors.brandPrimary else colors.cardBorder),
                            modifier = Modifier
                                .clip(RoundedCornerShape(SpendRadius.pill))
                                .clickable { paidByUid = p.uid }
                        ) {
                            Text(
                                text = p.name,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) colors.onBrandPrimary else colors.textPrimary,
                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
                if (paidByUid != TripSplitEngine.ME_UID) {
                    val chosenFriend = participants.firstOrNull { it.uid == paidByUid }?.name ?: "Friend"
                    Text(
                        text = "Note: Switching payer to $chosenFriend moves this record out of your personal spending & card/QR totals.",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.brandSecondary
                    )
                }
            }

            // 2. Who Shares It (Equal vs Percentage vs Custom)
            SplitSharesSelectorBlock(
                participants = participants,
                totalCents = totalCents,
                splitMode = splitMode,
                selectedEqualUids = selectedEqualUids,
                equalSharesPreview = equalSharesPreview,
                percentInputMap = percentInputMap,
                percentBpsMap = percentBpsMap,
                percentDiffBps = percentDiffBps,
                percentExactShares = percentSharesExact,
                customInputMap = customInputMap,
                customDiffCents = customDiffCents,
                onChangeMode = { nextMode ->
                    if (nextMode == SplitMode.PERCENTAGE && !percentEdited) {
                        val seedUids = selectedEqualUids.ifEmpty { participants.map { it.uid }.toSet() }
                        val eqBps = TripSplitEngine.computeEqualPercentagesBps(seedUids, participants)
                        participants.forEach { p ->
                            percentInputMap[p.uid] = TripSplitEngine.formatBpsPlainInput(eqBps[p.uid] ?: 0)
                        }
                    }
                    if (nextMode == SplitMode.CUSTOM) {
                        val seedShares = when (splitMode) {
                            SplitMode.EQUAL -> equalSharesPreview
                            SplitMode.PERCENTAGE -> if (percentDiffBps == 0) percentSharesExact else emptyMap()
                            SplitMode.CUSTOM -> emptyMap()
                        }
                        if (seedShares.isNotEmpty()) {
                            participants.forEach { p ->
                                val c = seedShares[p.uid] ?: 0L
                                customInputMap[p.uid] = if (c > 0L) formatCentsPlainInput(c) else ""
                            }
                        }
                    }
                    splitMode = nextMode
                },
                onToggleEqualUid = { uid ->
                    selectedEqualUids = if (uid in selectedEqualUids) {
                        selectedEqualUids - uid
                    } else {
                        selectedEqualUids + uid
                    }
                },
                onSelectAllEqual = {
                    selectedEqualUids = participants.map { it.uid }.toSet()
                },
                onPercentEdited = { percentEdited = true }
            )

            if (errorText != null) {
                Text(
                    text = errorText!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.danger
                )
            }

            Button(
                enabled = isValidToSave,
                onClick = {
                    if (paidByUid == TripSplitEngine.ME_UID) {
                        db.saveMeExpenseSplit(
                            expenseId = expense.id,
                            splitMode = splitMode,
                            sharesCents = activeSharesToSave,
                            percentagesBps = activePercentagesToSave
                        )
                        val isMeOnly = if (splitMode == SplitMode.PERCENTAGE) {
                            activePercentagesToSave.size == 1 &&
                                activePercentagesToSave.containsKey(TripSplitEngine.ME_UID)
                        } else {
                            TripSplitEngine.isMeOnlyShareMap(activeSharesToSave, totalCents)
                        }
                        onSavedMessage(
                            if (isMeOnly) "Set '${expense.merchant}' to Paid by Me, for Me only"
                            else "Saved split for '${expense.merchant}'"
                        )
                    } else {
                        val converted = db.convertMeExpenseToFriendPaid(
                            expenseId = expense.id,
                            paidByMemberUid = paidByUid,
                            splitMode = splitMode,
                            sharesCents = activeSharesToSave,
                            percentagesBps = activePercentagesToSave
                        )
                        val payerName = participants.firstOrNull { it.uid == paidByUid }?.name ?: "Friend"
                        if (converted != null) {
                            onSavedMessage("Marked '${expense.merchant}' as paid by $payerName")
                        }
                    }
                },
                shape = RoundedCornerShape(SpendRadius.md),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.brandPrimary,
                    contentColor = colors.onBrandPrimary,
                    disabledContainerColor = colors.surfaceSubtle,
                    disabledContentColor = colors.textSecondary.copy(alpha = 0.6f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                Text(
                    text = "Save Split",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (isValidToSave) colors.onBrandPrimary else colors.textSecondary.copy(alpha = 0.6f)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

/**
 * Add or Edit a Friend-Paid (or New Group Split) Trip Expense Sheet.
 * Supports Local (RM) & Overseas (FX + rate -> RM), Who Paid (Friend or Me), Category, Date,
 * and Equal / Percentage / Custom cent-exact shares.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FriendOrGroupExpenseEditorSheet(
    db: ExpenseDb,
    trip: Trip,
    existingFriendExpense: TripFriendExpense?,
    members: List<TripMember>,
    categories: List<CategoryItem>,
    creditCards: List<CreditCardAccount>,
    onSavedMessage: (String) -> Unit,
    onRequestDelete: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val colors = SpendTheme.colors
    val zone = remember { ZoneId.systemDefault() }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isEditing = existingFriendExpense != null

    val participants = remember(members) {
        TripSplitEngine.buildParticipants(members)
    }

    val defaultPayer = remember(existingFriendExpense, members) {
        existingFriendExpense?.paidByMemberUid
            ?: members.firstOrNull()?.uid
            ?: TripSplitEngine.ME_UID
    }

    var paidByUid by remember(defaultPayer) { mutableStateOf(defaultPayer) }
    var mePaymentMethod by remember(creditCards) {
        mutableStateOf(CardAccountsRegistry.SAVINGS_QR_ACCOUNT)
    }
    var description by remember(existingFriendExpense) {
        mutableStateOf(existingFriendExpense?.description ?: "")
    }
    var selectedCategory by remember(existingFriendExpense, categories) {
        mutableStateOf(existingFriendExpense?.category ?: categories.firstOrNull()?.name ?: "Food")
    }
    var notes by remember(existingFriendExpense) {
        mutableStateOf(existingFriendExpense?.notes ?: "")
    }

    val initialZdt = remember(existingFriendExpense) {
        val ts = existingFriendExpense?.timestamp ?: System.currentTimeMillis()
        Instant.ofEpochMilli(ts).atZone(zone)
    }
    var selectedDate by remember(existingFriendExpense) {
        mutableStateOf(initialZdt.toLocalDate())
    }
    val preservedTime = remember(existingFriendExpense) {
        initialZdt.toLocalTime()
    }
    var pickingDate by remember { mutableStateOf(false) }

    var useForeignEntry by remember(existingFriendExpense, trip.id) {
        mutableStateOf(existingFriendExpense?.hasForeignFx ?: trip.isOverseas)
    }
    var foreignAmountText by remember(existingFriendExpense) {
        mutableStateOf(
            existingFriendExpense?.takeIf { it.hasForeignFx }?.let {
                val rounded = it.foreignAmount.toLong()
                if (abs(it.foreignAmount - rounded.toDouble()) < 0.0001) rounded.toString()
                else String.format(Locale.US, "%.2f", it.foreignAmount)
            } ?: ""
        )
    }
    var exchangeRateText by remember(existingFriendExpense, trip.id) {
        mutableStateOf(
            existingFriendExpense?.takeIf { it.hasForeignFx }?.let { formatExchangeRateText(it.exchangeRate) }
                ?: if (trip.isOverseas) formatExchangeRateText(trip.defaultRate) else "1"
        )
    }
    var rmAmountText by remember(existingFriendExpense) {
        mutableStateOf(
            existingFriendExpense?.let { formatCentsPlainInput(it.amountCents) } ?: ""
        )
    }
    var rmManuallyEdited by remember(existingFriendExpense) { mutableStateOf(false) }

    fun recomputeRmFromFx(fxRaw: String, rateRaw: String) {
        val fx = fxRaw.toDoubleOrNull() ?: 0.0
        val r = rateRaw.toDoubleOrNull() ?: 0.0
        val cents = roundFxToRmCents(fx, r)
        rmAmountText = if (cents > 0L) formatCentsPlainInput(cents) else ""
    }

    val totalCents = parseRmInputToCents(rmAmountText)

    var splitMode by remember(existingFriendExpense) {
        mutableStateOf(existingFriendExpense?.splitMode ?: SplitMode.EQUAL)
    }
    var selectedEqualUids by remember(existingFriendExpense, participants.size) {
        val initSet = existingFriendExpense?.sharesCents?.filterValues { it > 0L }?.keys
            ?.takeIf { it.isNotEmpty() }
            ?: participants.map { it.uid }.toSet()
        mutableStateOf(initSet)
    }

    val customInputMap = remember(existingFriendExpense) {
        mutableStateMapOf<String, String>().apply {
            val initShares = existingFriendExpense?.sharesCents.orEmpty()
            participants.forEach { p ->
                val c = initShares[p.uid] ?: 0L
                put(p.uid, if (c > 0L) formatCentsPlainInput(c) else "")
            }
        }
    }

    var percentEdited by remember(existingFriendExpense) {
        mutableStateOf(existingFriendExpense?.splitMode == SplitMode.PERCENTAGE)
    }

    val percentInputMap = remember(existingFriendExpense) {
        mutableStateMapOf<String, String>().apply {
            val seedBps = when {
                existingFriendExpense?.splitMode == SplitMode.PERCENTAGE &&
                    existingFriendExpense.percentagesBps.isNotEmpty() ->
                    existingFriendExpense.percentagesBps
                existingFriendExpense?.splitMode == SplitMode.PERCENTAGE &&
                    existingFriendExpense.sharesCents.isNotEmpty() ->
                    TripSplitEngine.deriveFallbackPercentagesBps(existingFriendExpense.sharesCents, participants)
                else ->
                    TripSplitEngine.computeEqualPercentagesBps(participants.map { it.uid }, participants)
            }
            participants.forEach { p ->
                put(p.uid, TripSplitEngine.formatBpsPlainInput(seedBps[p.uid] ?: 0))
            }
        }
    }

    val equalSharesPreview = remember(totalCents, selectedEqualUids, participants) {
        TripSplitEngine.computeEqualSharesCents(totalCents, selectedEqualUids, participants)
    }

    val percentBpsMap: Map<String, Int> = participants.associate { p ->
        p.uid to TripSplitEngine.parsePercentInputToBps(percentInputMap[p.uid].orEmpty())
    }
    val percentAllocatedBps = percentBpsMap.values.sum()
    val percentDiffBps = TripSplitEngine.TOTAL_PERCENT_BPS - percentAllocatedBps
    val percentSharesExact = if (percentDiffBps == 0 && totalCents > 0L) {
        TripSplitEngine.computeSharesFromPercentagesBps(
            totalCents = totalCents,
            percentagesBps = percentBpsMap.filterValues { it > 0 },
            orderedParticipants = participants
        )
    } else {
        emptyMap()
    }

    val customSharesCents: Map<String, Long> = participants.associate { p ->
        p.uid to parseRmInputToCents(customInputMap[p.uid].orEmpty())
    }
    val customAllocatedCents = customSharesCents.values.sum()
    val customDiffCents = totalCents - customAllocatedCents

    val activeSharesToSave = when (splitMode) {
        SplitMode.EQUAL -> equalSharesPreview
        SplitMode.PERCENTAGE -> percentSharesExact
        SplitMode.CUSTOM -> customSharesCents.filterValues { it > 0L }
    }
    val activePercentagesToSave = if (splitMode == SplitMode.PERCENTAGE) {
        percentBpsMap.filterValues { it > 0 }
    } else {
        emptyMap()
    }

    val parsedFxAmount = foreignAmountText.toDoubleOrNull() ?: 0.0
    val parsedFxRate = exchangeRateText.toDoubleOrNull() ?: 0.0
    val fxValid = !useForeignEntry || (parsedFxAmount > 0.0 && parsedFxRate > 0.0)

    val canSave = totalCents > 0L && fxValid && when (splitMode) {
        SplitMode.EQUAL -> selectedEqualUids.isNotEmpty() && activeSharesToSave.values.sum() == totalCents
        SplitMode.PERCENTAGE ->
            percentDiffBps == 0 &&
                activePercentagesToSave.isNotEmpty() &&
                activeSharesToSave.values.sum() == totalCents
        SplitMode.CUSTOM -> customDiffCents == 0L && activeSharesToSave.isNotEmpty()
    }

    val dateFmt = remember { DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.US) }
    val meMethods = remember(creditCards, mePaymentMethod) {
        buildPaymentMethodOptions(creditCards, mePaymentMethod)
    }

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
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isEditing) "Edit Group Expense" else "New Friend / Group Expense",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )

                if (isEditing && onRequestDelete != null) {
                    TextButton(onClick = onRequestDelete) {
                        Icon(
                            imageVector = SpendIcons.Trash,
                            contentDescription = null,
                            tint = colors.danger,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Delete", color = colors.danger)
                    }
                }
            }

            // 1. Who Paid
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Who Paid?",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textPrimary
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    participants.forEach { p ->
                        val selected = paidByUid == p.uid
                        Surface(
                            shape = RoundedCornerShape(SpendRadius.pill),
                            color = if (selected) colors.brandPrimary else colors.surfaceSubtle,
                            border = BorderStroke(1.dp, if (selected) colors.brandPrimary else colors.cardBorder),
                            modifier = Modifier
                                .clip(RoundedCornerShape(SpendRadius.pill))
                                .clickable { paidByUid = p.uid }
                        ) {
                            Text(
                                text = p.name,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) colors.onBrandPrimary else colors.textPrimary,
                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
                            )
                        }
                    }
                }

                if (paidByUid != TripSplitEngine.ME_UID) {
                    Text(
                        text = "Friend-paid expenses never count in your personal records, Card/QR strip, or everyday budgets.",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary
                    )
                } else {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "My Account / Payment Method",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        meMethods.forEach { method ->
                            val selected = mePaymentMethod.equals(method, ignoreCase = true)
                            Surface(
                                shape = RoundedCornerShape(SpendRadius.pill),
                                color = if (selected) colors.accentLavender else colors.surfaceSubtle,
                                border = BorderStroke(1.dp, if (selected) colors.brandPrimary else colors.cardBorder),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(SpendRadius.pill))
                                    .clickable { mePaymentMethod = method }
                            ) {
                                Text(
                                    text = method,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) colors.brandPrimary else colors.textPrimary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 2. Description
            OutlinedTextField(
                value = description,
                onValueChange = { next ->
                    description = next
                    if (!isEditing && next.length >= 3) {
                        val suggested = TransactionParser.suggestCategory(next, "")
                        if (!suggested.equals("Other", ignoreCase = true)) {
                            selectedCategory = suggested
                        }
                    }
                },
                label = { Text("Description (e.g. Seafood Dinner, Grab, Hotel)") },
                singleLine = true,
                shape = RoundedCornerShape(SpendRadius.md),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                modifier = Modifier.fillMaxWidth()
            )

            // 3. Amount (Overseas FX or RM)
            Surface(
                shape = RoundedCornerShape(SpendRadius.card),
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
                            text = if (useForeignEntry && trip.isOverseas) {
                                "Amount (${trip.currency} → RM)"
                            } else {
                                "Amount (RM)"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.textPrimary
                        )

                        if (trip.isOverseas) {
                            Text(
                                text = if (useForeignEntry) "Enter in RM instead" else "Enter in ${trip.currency}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = colors.brandSecondary,
                                modifier = Modifier.clickable { useForeignEntry = !useForeignEntry }
                            )
                        }
                    }

                    if (useForeignEntry && trip.isOverseas) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = foreignAmountText,
                                onValueChange = { raw ->
                                    val cleaned = sanitizeMoneyDecimalInput(raw, maxWholeDigits = 10)
                                    foreignAmountText = cleaned
                                    if (!rmManuallyEdited) {
                                        recomputeRmFromFx(cleaned, exchangeRateText)
                                    }
                                },
                                label = { Text("${trip.currency} Amount") },
                                singleLine = true,
                                shape = RoundedCornerShape(SpendRadius.sm),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f)
                            )

                            OutlinedTextField(
                                value = exchangeRateText,
                                onValueChange = { raw ->
                                    val cleaned = sanitizeRateInput(raw)
                                    exchangeRateText = cleaned
                                    if (!rmManuallyEdited) {
                                        recomputeRmFromFx(foreignAmountText, cleaned)
                                    }
                                },
                                label = { Text("Rate to RM") },
                                singleLine = true,
                                shape = RoundedCornerShape(SpendRadius.sm),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(0.9f)
                            )
                        }
                    }

                    OutlinedTextField(
                        value = rmAmountText,
                        onValueChange = { raw ->
                            rmAmountText = sanitizeMoneyDecimalInput(raw)
                            if (useForeignEntry) rmManuallyEdited = true
                        },
                        label = { Text("Total in RM") },
                        prefix = { Text("RM ") },
                        singleLine = true,
                        shape = RoundedCornerShape(SpendRadius.sm),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // 4. Equal vs Percentage vs Custom Shares
            SplitSharesSelectorBlock(
                participants = participants,
                totalCents = totalCents,
                splitMode = splitMode,
                selectedEqualUids = selectedEqualUids,
                equalSharesPreview = equalSharesPreview,
                percentInputMap = percentInputMap,
                percentBpsMap = percentBpsMap,
                percentDiffBps = percentDiffBps,
                percentExactShares = percentSharesExact,
                customInputMap = customInputMap,
                customDiffCents = customDiffCents,
                onChangeMode = { nextMode ->
                    if (nextMode == SplitMode.PERCENTAGE && !percentEdited) {
                        val seedUids = selectedEqualUids.ifEmpty { participants.map { it.uid }.toSet() }
                        val eqBps = TripSplitEngine.computeEqualPercentagesBps(seedUids, participants)
                        participants.forEach { p ->
                            percentInputMap[p.uid] = TripSplitEngine.formatBpsPlainInput(eqBps[p.uid] ?: 0)
                        }
                    }
                    if (nextMode == SplitMode.CUSTOM) {
                        val seedShares = when (splitMode) {
                            SplitMode.EQUAL -> equalSharesPreview
                            SplitMode.PERCENTAGE -> if (percentDiffBps == 0) percentSharesExact else emptyMap()
                            SplitMode.CUSTOM -> emptyMap()
                        }
                        if (seedShares.isNotEmpty()) {
                            participants.forEach { p ->
                                val c = seedShares[p.uid] ?: 0L
                                customInputMap[p.uid] = if (c > 0L) formatCentsPlainInput(c) else ""
                            }
                        }
                    }
                    splitMode = nextMode
                },
                onToggleEqualUid = { uid ->
                    selectedEqualUids = if (uid in selectedEqualUids) {
                        selectedEqualUids - uid
                    } else {
                        selectedEqualUids + uid
                    }
                },
                onSelectAllEqual = {
                    selectedEqualUids = participants.map { it.uid }.toSet()
                },
                onPercentEdited = { percentEdited = true }
            )

            // 5. Category & Date
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Category & Date",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textPrimary
                )
                TripDateTile(
                    modifier = Modifier.fillMaxWidth(),
                    caption = "Expense Date",
                    value = selectedDate.format(dateFmt),
                    onClick = { pickingDate = true }
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    categories.forEach { cat ->
                        CategoryChip(
                            label = cat.name,
                            selected = selectedCategory.equals(cat.name, ignoreCase = true),
                            onClick = { selectedCategory = cat.name }
                        )
                    }
                }
            }

            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text("Notes (Optional)") },
                singleLine = true,
                shape = RoundedCornerShape(SpendRadius.md),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth()
            )

            Button(
                enabled = canSave,
                onClick = {
                    val cleanDesc = description.trim().ifBlank { "Group Expense" }
                    val chosenTime = if (isEditing) preservedTime else LocalTime.now(zone)
                    val chosenTs = ZonedDateTime.of(selectedDate, chosenTime, zone).toInstant().toEpochMilli()
                    val fxAmt = if (useForeignEntry && trip.isOverseas) parsedFxAmount else 0.0
                    val fxCcy = if (useForeignEntry && trip.isOverseas) trip.currency else ""
                    val fxRate = if (useForeignEntry && trip.isOverseas) parsedFxRate else 0.0

                    if (paidByUid != TripSplitEngine.ME_UID) {
                        val payerName = participants.firstOrNull { it.uid == paidByUid }?.name ?: "Friend"
                        db.saveTripFriendExpense(
                            existingId = existingFriendExpense?.id ?: 0L,
                            tripId = trip.id,
                            paidByMemberUid = paidByUid,
                            description = cleanDesc,
                            category = selectedCategory,
                            amountCents = totalCents,
                            foreignAmount = fxAmt,
                            foreignCurrency = fxCcy,
                            exchangeRate = fxRate,
                            splitMode = splitMode,
                            sharesCents = activeSharesToSave,
                            timestamp = chosenTs,
                            notes = notes,
                            percentagesBps = activePercentagesToSave
                        )
                        onSavedMessage(
                            if (isEditing) "Updated '$cleanDesc'"
                            else "Saved '$cleanDesc' (paid by $payerName)"
                        )
                    } else {
                        if (isEditing && existingFriendExpense != null) {
                            // Update fields first, then atomically convert Friend -> Me
                            db.saveTripFriendExpense(
                                existingId = existingFriendExpense.id,
                                tripId = trip.id,
                                paidByMemberUid = existingFriendExpense.paidByMemberUid,
                                description = cleanDesc,
                                category = selectedCategory,
                                amountCents = totalCents,
                                foreignAmount = fxAmt,
                                foreignCurrency = fxCcy,
                                exchangeRate = fxRate,
                                splitMode = splitMode,
                                sharesCents = activeSharesToSave,
                                timestamp = chosenTs,
                                notes = notes,
                                percentagesBps = activePercentagesToSave
                            )
                            db.convertFriendExpenseToMePaid(
                                friendExpenseId = existingFriendExpense.id,
                                paymentMethod = mePaymentMethod,
                                splitMode = splitMode,
                                sharesCents = activeSharesToSave,
                                percentagesBps = activePercentagesToSave
                            )
                            onSavedMessage("Converted '$cleanDesc' to Paid by Me")
                        } else {
                            val cleanMethod = mePaymentMethod.trim().ifBlank { "Manual" }
                            val savedMe = db.insertIfNotDuplicate(
                                expense = Expense(
                                    amount = TripSplitEngine.centsToRm(totalCents),
                                    merchant = cleanDesc,
                                    source = "Manual ($cleanMethod)",
                                    pkg = "manual",
                                    timestamp = chosenTs,
                                    category = selectedCategory,
                                    isIncome = false,
                                    paymentMethod = cleanMethod,
                                    notes = notes.trim(),
                                    tripId = trip.id,
                                    foreignAmount = fxAmt,
                                    foreignCurrency = fxCcy,
                                    exchangeRate = fxRate
                                ),
                                bypassDedup = true,
                                explicitEveryday = false
                            )
                            if (savedMe != null) {
                                db.saveMeExpenseSplit(
                                    expenseId = savedMe.id,
                                    splitMode = splitMode,
                                    sharesCents = activeSharesToSave,
                                    percentagesBps = activePercentagesToSave
                                )
                                onSavedMessage("Saved '$cleanDesc' to '${trip.name}' with split")
                            }
                        }
                    }
                },
                shape = RoundedCornerShape(SpendRadius.md),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.brandPrimary,
                    contentColor = colors.onBrandPrimary,
                    disabledContainerColor = colors.surfaceSubtle,
                    disabledContentColor = colors.textSecondary.copy(alpha = 0.6f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                Text(
                    text = if (isEditing) "Save Changes" else "Save Group Expense",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (canSave) colors.onBrandPrimary else colors.textSecondary.copy(alpha = 0.6f)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    if (pickingDate) {
        TripDatePickerDialog(
            initialDate = selectedDate,
            onDateSelected = { chosen ->
                selectedDate = chosen
                pickingDate = false
            },
            onDismiss = { pickingDate = false }
        )
    }
}

/**
 * Shared Equal / Percentage / Custom Cent-Exact Share Allocation Component used by both split sheets.
 */
@Composable
private fun SplitSharesSelectorBlock(
    participants: List<TripParticipant>,
    totalCents: Long,
    splitMode: SplitMode,
    selectedEqualUids: Set<String>,
    equalSharesPreview: Map<String, Long>,
    percentInputMap: MutableMap<String, String>,
    percentBpsMap: Map<String, Int>,
    percentDiffBps: Int,
    percentExactShares: Map<String, Long>,
    customInputMap: MutableMap<String, String>,
    customDiffCents: Long,
    onChangeMode: (SplitMode) -> Unit,
    onToggleEqualUid: (String) -> Unit,
    onSelectAllEqual: () -> Unit,
    onPercentEdited: () -> Unit
) {
    val colors = SpendTheme.colors

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Who Shares It?",
                style = MaterialTheme.typography.labelLarge,
                color = colors.textPrimary
            )
            when (splitMode) {
                SplitMode.EQUAL -> {
                    if (selectedEqualUids.size < participants.size) {
                        Text(
                            text = "Select All",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.brandPrimary,
                            modifier = Modifier.clickable { onSelectAllEqual() }
                        )
                    }
                }
                SplitMode.PERCENTAGE -> {
                    Text(
                        text = "Reset Equal %",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.brandPrimary,
                        modifier = Modifier.clickable {
                            val eqBps = TripSplitEngine.computeEqualPercentagesBps(
                                selectedUids = participants.map { it.uid },
                                orderedParticipants = participants
                            )
                            participants.forEach { p ->
                                percentInputMap[p.uid] = TripSplitEngine.formatBpsPlainInput(eqBps[p.uid] ?: 0)
                            }
                            onPercentEdited()
                        }
                    )
                }
                SplitMode.CUSTOM -> Unit
            }
        }

        // Equal | Percentage | Custom Segmented Toggle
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
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SplitMode.values().forEach { mode ->
                    val selected = splitMode == mode
                    Surface(
                        shape = RoundedCornerShape(SpendRadius.pill),
                        color = if (selected) colors.brandPrimary else Color.Transparent,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(SpendRadius.pill))
                            .clickable { onChangeMode(mode) }
                    ) {
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) colors.onBrandPrimary else colors.textSecondary,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(vertical = 9.dp, horizontal = 4.dp)
                        )
                    }
                }
            }
        }

        when (splitMode) {
            SplitMode.EQUAL -> {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    participants.forEach { p ->
                        val checked = p.uid in selectedEqualUids
                        val shareCents = equalSharesPreview[p.uid] ?: 0L
                        Surface(
                            shape = RoundedCornerShape(SpendRadius.md),
                            color = if (checked) colors.accentLavender else colors.surfaceSubtle,
                            border = BorderStroke(
                                1.dp,
                                if (checked) colors.brandPrimary.copy(alpha = 0.55f) else colors.cardBorder
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(SpendRadius.md))
                                .clickable { onToggleEqualUid(p.uid) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = null
                                    )
                                    Text(
                                        text = p.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = if (checked) FontWeight.Bold else FontWeight.Medium,
                                        color = colors.textPrimary
                                    )
                                }

                                Text(
                                    text = if (checked) {
                                        TripSplitEngine.formatCentsRm(shareCents, masked = false)
                                    } else {
                                        "RM 0.00"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (checked) colors.brandPrimary else colors.textSecondary
                                )
                            }
                        }
                    }
                    if (selectedEqualUids.isEmpty()) {
                        Text(
                            text = "Select at least 1 person to share this expense.",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.danger
                        )
                    }
                }
            }

            SplitMode.PERCENTAGE -> {
                val blankUids = participants
                    .filter { percentInputMap[it.uid].orEmpty().isBlank() }
                    .map { it.uid }
                val zeroBpsUids = participants
                    .filter { (percentBpsMap[it.uid] ?: 0) == 0 }
                    .map { it.uid }
                val unfilledUids = blankUids.ifEmpty { zeroBpsUids }
                val canSplitRemaining = percentDiffBps > 0 && unfilledUids.isNotEmpty()

                Surface(
                    shape = RoundedCornerShape(SpendRadius.sm),
                    color = when {
                        percentDiffBps == 0 -> colors.successContainer
                        percentDiffBps < 0 -> colors.dangerContainer
                        else -> colors.warningContainer
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val statusMsg = when {
                        percentDiffBps == 0 && totalCents > 0L ->
                            "Exact 100.00%! Shares add up to ${TripSplitEngine.formatCentsRm(totalCents, masked = false)}"
                        percentDiffBps == 0 ->
                            "Exact 100.00% assigned — enter total RM above"
                        percentDiffBps > 0 ->
                            "Remaining to assign: ${TripSplitEngine.formatBpsLabel(percentDiffBps)}"
                        else ->
                            "Over 100.00% by: ${TripSplitEngine.formatBpsLabel(abs(percentDiffBps))}"
                    }
                    val statusFg = when {
                        percentDiffBps == 0 -> colors.success
                        percentDiffBps < 0 -> colors.danger
                        else -> colors.warning
                    }
                    Text(
                        text = statusMsg,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = statusFg,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }

                if (canSplitRemaining) {
                    OutlinedButton(
                        onClick = {
                            val updated = TripSplitEngine.splitRemainingPercentageEquallyBps(
                                currentBps = percentBpsMap,
                                unfilledUids = unfilledUids,
                                orderedParticipants = participants
                            )
                            participants.forEach { p ->
                                percentInputMap[p.uid] = TripSplitEngine.formatBpsPlainInput(updated[p.uid] ?: 0)
                            }
                            onPercentEdited()
                        },
                        shape = RoundedCornerShape(SpendRadius.pill),
                        border = BorderStroke(1.dp, colors.brandPrimary.copy(alpha = 0.5f)),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Split remaining ${TripSplitEngine.formatBpsLabel(percentDiffBps)} equally (${unfilledUids.size} unfilled)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.brandPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    participants.forEach { p ->
                        val bps = percentBpsMap[p.uid] ?: 0
                        val liveCents = if (percentDiffBps == 0 && totalCents > 0L) {
                            percentExactShares[p.uid] ?: 0L
                        } else {
                            TripSplitEngine.previewShareFromBpsCents(totalCents, bps)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1.05f)) {
                                Text(
                                    text = p.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (totalCents > 0L) {
                                        TripSplitEngine.formatCentsRm(liveCents, masked = false)
                                    } else {
                                        "RM 0.00"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (bps > 0) colors.brandPrimary else colors.textSecondary
                                )
                            }

                            OutlinedTextField(
                                value = percentInputMap[p.uid].orEmpty(),
                                onValueChange = { raw ->
                                    percentInputMap[p.uid] = sanitizePercentDecimalInput(raw)
                                    onPercentEdited()
                                },
                                suffix = { Text("%") },
                                placeholder = { Text("0") },
                                singleLine = true,
                                shape = RoundedCornerShape(SpendRadius.sm),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(0.95f)
                            )
                        }
                    }
                }
            }

            SplitMode.CUSTOM -> {
                // Custom Cent-Exact Amounts Mode
                Surface(
                    shape = RoundedCornerShape(SpendRadius.sm),
                    color = when {
                        totalCents <= 0L -> colors.surfaceSubtle
                        customDiffCents == 0L -> colors.successContainer
                        else -> colors.warningContainer
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val statusMsg = when {
                        totalCents <= 0L -> "Enter the expense total above first"
                        customDiffCents == 0L -> "Exact match! Shares add up to ${TripSplitEngine.formatCentsRm(totalCents, masked = false)}"
                        customDiffCents > 0L -> "Remaining to assign: ${TripSplitEngine.formatCentsRm(customDiffCents, masked = false)}"
                        else -> "Over total by: ${TripSplitEngine.formatCentsRm(abs(customDiffCents), masked = false)}"
                    }
                    val statusFg = when {
                        totalCents <= 0L -> colors.textSecondary
                        customDiffCents == 0L -> colors.success
                        else -> colors.warning
                    }
                    Text(
                        text = statusMsg,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = statusFg,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    participants.forEach { p ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(0.9f)) {
                                Text(
                                    text = p.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary
                                )
                                if (totalCents > 0L && customDiffCents != 0L) {
                                    Text(
                                        text = "Fill left",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.brandPrimary,
                                        modifier = Modifier.clickable {
                                            val othersSum = participants
                                                .filter { it.uid != p.uid }
                                                .sumOf { parseRmInputToCents(customInputMap[it.uid].orEmpty()) }
                                            val leftover = (totalCents - othersSum).coerceAtLeast(0L)
                                            customInputMap[p.uid] = if (leftover > 0L) formatCentsPlainInput(leftover) else ""
                                        }
                                    )
                                }
                            }

                            OutlinedTextField(
                                value = customInputMap[p.uid].orEmpty(),
                                onValueChange = { raw ->
                                    customInputMap[p.uid] = sanitizeMoneyDecimalInput(raw)
                                },
                                prefix = { Text("RM ") },
                                placeholder = { Text("0.00") },
                                singleLine = true,
                                shape = RoundedCornerShape(SpendRadius.sm),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1.1f)
                            )
                        }
                    }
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

            // 4. Personal Trip Budget in RM (Compared against My Share)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "My Trip Budget in RM (Optional)",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textPrimary
                )
                OutlinedTextField(
                    value = budgetRmText,
                    onValueChange = { budgetRmText = sanitizeMoneyDecimalInput(it) },
                    placeholder = { Text("e.g. 2500.00 (tracks against My Share)") },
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
 * Confirmation dialog before deleting a trip — explains that all personal ("Me"-paid) records
 * are preserved and moved to Everyday Spending while friend-only group items are cleared.
 */
@Composable
fun DeleteTripConfirmDialog(
    trip: Trip,
    recordCount: Int,
    friendExpenseCount: Int = 0,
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
                buildString {
                    if (recordCount > 0) {
                        append("Your $recordCount personal ${if (recordCount == 1) "expense" else "expenses"} will NOT be deleted — they will move safely to Everyday Spending.")
                    } else {
                        append("Remove '${trip.name}'?")
                    }
                    if (friendExpenseCount > 0) {
                        append(" ($friendExpenseCount friend-paid group ${if (friendExpenseCount == 1) "entry" else "entries"} & group splits on this trip will be cleared so they never mix into your personal records.)")
                    }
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
                    text = if (recordCount > 0) "Move My Records & Delete Trip" else "Delete Trip",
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
 * Reusable dialog to move any personal transaction into a trip or back to Everyday Spending.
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
