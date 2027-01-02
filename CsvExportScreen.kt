package com.personal.spendtracker

import android.content.Context
import android.content.Intent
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

enum class CsvDatePreset(val label: String) {
    THIS_MONTH("This Month"),
    LAST_MONTH("Last Month"),
    LAST_30_DAYS("Last 30 Days"),
    THIS_YEAR("This Year"),
    ALL_TIME("All Time"),
    CUSTOM("Custom Range")
}

enum class CsvTypeSelection(val label: String) {
    BOTH("Both"),
    EXPENSES("Expenses Only"),
    INCOME("Income Only")
}

enum class CsvTripScope(val label: String) {
    ALL("All Records"),
    EVERYDAY_ONLY("Everyday Only"),
    TRIPS_ONLY("Travel Trips Only"),
    SPECIFIC_TRIP("Specific Trip")
}

private enum class CsvExportDestination {
    SAVE_FILE,
    SHARE_SHEET
}

private data class CsvExportBanner(
    val isError: Boolean,
    val title: String,
    val detail: String
)

/**
 * Persists last CSV export metadata in SharedPreferences for export history & Settings.
 */
object CsvExportPreferences {
    private const val PREFS_NAME = "spend_csv_export_prefs"
    private const val KEY_LAST_EXPORT_AT = "last_csv_export_at"
    private const val KEY_LAST_EXPORT_FILE = "last_csv_export_file"
    private const val KEY_LAST_EXPORT_ROWS = "last_csv_export_rows"
    private const val KEY_LAST_EXPORT_MODE = "last_csv_export_mode"

    var lastExportAt by mutableStateOf(0L)
        private set
    var lastExportFileName by mutableStateOf("")
        private set
    var lastExportRowCount by mutableStateOf(0)
        private set
    var lastExportMode by mutableStateOf("")
        private set

    private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        lastExportAt = prefs.getLong(KEY_LAST_EXPORT_AT, 0L)
        lastExportFileName = prefs.getString(KEY_LAST_EXPORT_FILE, "") ?: ""
        lastExportRowCount = prefs.getInt(KEY_LAST_EXPORT_ROWS, 0)
        lastExportMode = prefs.getString(KEY_LAST_EXPORT_MODE, "") ?: ""
        initialized = true
    }

    fun recordExport(
        context: Context,
        fileName: String,
        rowCount: Int,
        mode: String
    ) {
        init(context)
        val now = System.currentTimeMillis()
        lastExportAt = now
        lastExportFileName = fileName
        lastExportRowCount = rowCount
        lastExportMode = mode

        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_EXPORT_AT, now)
            .putString(KEY_LAST_EXPORT_FILE, fileName)
            .putInt(KEY_LAST_EXPORT_ROWS, rowCount)
            .putString(KEY_LAST_EXPORT_MODE, mode)
            .apply()
    }
}

/**
 * Generates CSV content matching `ExpenseDb.exportCsv()`
 * (`Date,Merchant,Category,Amount_MYR,Source,Trip,Trip_Type,Foreign_Amount,Foreign_Currency,Exchange_Rate`),
 * with an optional extended-columns mode (`+Payment_Method,Type,Notes`).
 */
fun buildCompatibleCsvContent(
    records: List<Expense>,
    tripsById: Map<Long, Trip> = emptyMap(),
    includeExtendedColumns: Boolean = false,
    maskAmountsForPreview: Boolean = false
): String {
    val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    val sb = StringBuilder()
    if (includeExtendedColumns) {
        sb.append(
            "Date,Merchant,Category,Amount_MYR,Source,Trip,Trip_Type,Foreign_Amount,Foreign_Currency,Exchange_Rate,Payment_Method,Type,Notes\n"
        )
    } else {
        sb.append(
            "Date,Merchant,Category,Amount_MYR,Source,Trip,Trip_Type,Foreign_Amount,Foreign_Currency,Exchange_Rate\n"
        )
    }

    for (e in records) {
        val safeMerchant = "\"${e.merchant.replace("\"", "\"\"")}\""
        val safeCat = "\"${e.category.replace("\"", "\"\"")}\""
        val safeSource = "\"${e.source.replace("\"", "\"\"")}\""
        val signedAmt = if (e.isIncome) -e.amount else e.amount
        val formattedAmt = if (maskAmountsForPreview) {
            "••••"
        } else {
            String.format(Locale.US, "%.2f", signedAmt)
        }

        val linkedTrip = e.tripId?.let { tripsById[it] }
        val safeTripName = "\"${(linkedTrip?.name ?: "Everyday").replace("\"", "\"\"")}\""
        val safeTripType = "\"${(linkedTrip?.type?.label ?: "Everyday").replace("\"", "\"\"")}\""
        val fxAmt = when {
            e.foreignAmount <= 0.0 -> ""
            maskAmountsForPreview -> "••••"
            else -> String.format(Locale.US, "%.2f", e.foreignAmount)
        }
        val safeFxCcy = "\"${e.foreignCurrency.replace("\"", "\"\"")}\""
        val fxRate = if (e.exchangeRate > 0.0) String.format(Locale.US, "%.6f", e.exchangeRate) else ""

        if (includeExtendedColumns) {
            val safeMethod = "\"${e.resolvedPaymentMethod().replace("\"", "\"\"")}\""
            val typeText = if (e.isIncome) "\"INCOME\"" else "\"EXPENSE\""
            val cleanNotes = e.notes.replace("\r", " ").replace("\n", " ").replace("\"", "\"\"")
            val safeNotes = "\"$cleanNotes\""
            sb.append(
                "${sdf.format(Date(e.timestamp))},$safeMerchant,$safeCat,$formattedAmt,$safeSource,$safeTripName,$safeTripType,$fxAmt,$safeFxCcy,$fxRate,$safeMethod,$typeText,$safeNotes\n"
            )
        } else {
            sb.append(
                "${sdf.format(Date(e.timestamp))},$safeMerchant,$safeCat,$formattedAmt,$safeSource,$safeTripName,$safeTripType,$fxAmt,$safeFxCcy,$fxRate\n"
            )
        }
    }
    return sb.toString()
}

private fun queryCsvDisplayName(context: Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && !cursor.isNull(idx)) cursor.getString(idx) else null
            } else null
        }
    }.getOrNull()
}

private fun csvLocalDateToUtcMillis(date: LocalDate): Long =
    date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun csvUtcMillisToLocalDate(millis: Long): LocalDate =
    Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

/**
 * Full-screen dialog wrapper for the dedicated CSV Export interface.
 */
@Composable
fun CsvExportDialog(
    allTransactions: List<Expense>,
    categories: List<CategoryItem>,
    initialMonth: YearMonth? = YearMonth.now(),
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
            navigationBarColor = colors.surfaceCard
        )
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = colors.background
        ) {
            CsvExportScreen(
                allTransactions = allTransactions,
                categories = categories,
                initialMonth = initialMonth,
                onClose = onDismiss
            )
        }
    }
}

/**
 * Dedicated Fintech CSV Export Screen (Date Range, Travel/Everyday Scope, Categories, Type & Confirmation).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CsvExportScreen(
    allTransactions: List<Expense>,
    categories: List<CategoryItem>,
    initialMonth: YearMonth? = YearMonth.now(),
    onClose: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val colors = SpendTheme.colors
    val spacing = SpendTheme.spacing
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val zone = remember { ZoneId.systemDefault() }
    val today = remember { LocalDate.now(zone) }
    val currentMonth = remember { YearMonth.now(zone) }
    val amountsHidden = ThemePreferences.hideAmounts

    LaunchedEffect(context) {
        CsvExportPreferences.init(context)
    }

    val allTrips = remember(LiveSync.revision) {
        runCatching { ExpenseDb.getInstance(context).getTrips() }.getOrDefault(emptyList())
    }
    val tripsById = remember(allTrips) {
        allTrips.associateBy { it.id }
    }

    val allCategoryNames = remember(categories, allTransactions) {
        val ordered = mutableListOf<String>()
        categories.forEach { cat ->
            if (!cat.name.equals("Other", ignoreCase = true) &&
                ordered.none { it.equals(cat.name, ignoreCase = true) }
            ) {
                ordered.add(cat.name)
            }
        }
        allTransactions.forEach { tx ->
            val clean = tx.category.trim()
            if (clean.isNotBlank() &&
                !clean.equals("Other", ignoreCase = true) &&
                ordered.none { it.equals(clean, ignoreCase = true) }
            ) {
                ordered.add(clean)
            }
        }
        ordered.add("Other")
        ordered
    }

    val defaultPreset = remember(initialMonth, currentMonth) {
        when {
            initialMonth == null -> CsvDatePreset.ALL_TIME
            initialMonth == currentMonth -> CsvDatePreset.THIS_MONTH
            initialMonth == currentMonth.minusMonths(1) -> CsvDatePreset.LAST_MONTH
            else -> CsvDatePreset.CUSTOM
        }
    }

    var datePreset by remember(defaultPreset) { mutableStateOf(defaultPreset) }
    var customStartDate by remember(initialMonth, defaultPreset) {
        mutableStateOf(
            if (defaultPreset == CsvDatePreset.CUSTOM && initialMonth != null) {
                initialMonth.atDay(1)
            } else {
                today.withDayOfMonth(1)
            }
        )
    }
    var customEndDate by remember(initialMonth, defaultPreset) {
        mutableStateOf(
            if (defaultPreset == CsvDatePreset.CUSTOM && initialMonth != null) {
                initialMonth.atEndOfMonth()
            } else {
                today
            }
        )
    }

    var tripScope by remember { mutableStateOf(CsvTripScope.ALL) }
    var selectedSpecificTripId by remember(allTrips) {
        mutableStateOf(allTrips.firstOrNull { it.isActive }?.id ?: allTrips.firstOrNull()?.id ?: -1L)
    }

    var typeSelection by remember { mutableStateOf(CsvTypeSelection.BOTH) }
    var selectedCategoryKeys by remember(allCategoryNames) {
        mutableStateOf(allCategoryNames.map { it.lowercase(Locale.US) }.toSet())
    }
    var includeExtendedColumns by remember { mutableStateOf(false) }

    var pickingStartDate by remember { mutableStateOf(false) }
    var pickingEndDate by remember { mutableStateOf(false) }
    var pendingConfirmDestination by remember { mutableStateOf<CsvExportDestination?>(null) }
    var pendingCsvPayload by remember { mutableStateOf<String?>(null) }
    var pendingCsvRowCount by remember { mutableStateOf(0) }
    var pendingSuggestedFileName by remember { mutableStateOf("") }
    var statusBanner by remember { mutableStateOf<CsvExportBanner?>(null) }

    fun showToast(message: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    val dateDisplayFmt = remember { DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.US) }
    val monthDisplayFmt = remember { DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US) }

    val activeRangeDescription = remember(datePreset, customStartDate, customEndDate, currentMonth, today) {
        when (datePreset) {
            CsvDatePreset.THIS_MONTH -> currentMonth.format(monthDisplayFmt)
            CsvDatePreset.LAST_MONTH -> currentMonth.minusMonths(1).format(monthDisplayFmt)
            CsvDatePreset.LAST_30_DAYS -> "${today.minusDays(29).format(dateDisplayFmt)} – ${today.format(dateDisplayFmt)}"
            CsvDatePreset.THIS_YEAR -> "Year ${today.year}"
            CsvDatePreset.ALL_TIME -> "All Recorded Dates"
            CsvDatePreset.CUSTOM -> "${customStartDate.format(dateDisplayFmt)} – ${customEndDate.format(dateDisplayFmt)}"
        }
    }

    val tripScopeDescription = remember(tripScope, selectedSpecificTripId, tripsById) {
        when (tripScope) {
            CsvTripScope.ALL -> "Everyday + All Trips"
            CsvTripScope.EVERYDAY_ONLY -> "Everyday Spending Only"
            CsvTripScope.TRIPS_ONLY -> "All Travel Trips Only"
            CsvTripScope.SPECIFIC_TRIP -> tripsById[selectedSpecificTripId]?.name ?: "Selected Trip"
        }
    }

    val matchingTransactions = remember(
        allTransactions,
        datePreset,
        customStartDate,
        customEndDate,
        tripScope,
        selectedSpecificTripId,
        typeSelection,
        selectedCategoryKeys
    ) {
        if (selectedCategoryKeys.isEmpty()) {
            emptyList()
        } else {
            val bounds: Pair<Long, Long>? = when (datePreset) {
                CsvDatePreset.THIS_MONTH -> {
                    val s = currentMonth.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
                    val e = currentMonth.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
                    s to e
                }
                CsvDatePreset.LAST_MONTH -> {
                    val lm = currentMonth.minusMonths(1)
                    val s = lm.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
                    val e = lm.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
                    s to e
                }
                CsvDatePreset.LAST_30_DAYS -> {
                    val s = today.minusDays(29).atStartOfDay(zone).toInstant().toEpochMilli()
                    val e = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
                    s to e
                }
                CsvDatePreset.THIS_YEAR -> {
                    val s = LocalDate.of(today.year, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli()
                    val e = LocalDate.of(today.year + 1, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
                    s to e
                }
                CsvDatePreset.ALL_TIME -> null
                CsvDatePreset.CUSTOM -> {
                    val first = if (customStartDate <= customEndDate) customStartDate else customEndDate
                    val last = if (customStartDate <= customEndDate) customEndDate else customStartDate
                    val s = first.atStartOfDay(zone).toInstant().toEpochMilli()
                    val e = last.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
                    s to e
                }
            }

            allTransactions
                .filter { tx ->
                    val inDate = bounds == null || tx.timestamp in bounds.first..bounds.second
                    if (!inDate) return@filter false

                    val inTripScope = when (tripScope) {
                        CsvTripScope.ALL -> true
                        CsvTripScope.EVERYDAY_ONLY -> !tx.isTripRecord
                        CsvTripScope.TRIPS_ONLY -> tx.isTripRecord
                        CsvTripScope.SPECIFIC_TRIP -> tx.tripId == selectedSpecificTripId
                    }
                    if (!inTripScope) return@filter false

                    val inType = when (typeSelection) {
                        CsvTypeSelection.BOTH -> true
                        CsvTypeSelection.EXPENSES -> !tx.isIncome
                        CsvTypeSelection.INCOME -> tx.isIncome
                    }
                    if (!inType) return@filter false

                    val catKey = tx.category.trim().ifBlank { "Other" }.lowercase(Locale.US)
                    catKey in selectedCategoryKeys
                }
                .sortedWith(compareByDescending<Expense> { it.timestamp }.thenByDescending { it.id })
        }
    }

    val matchingExpenseCount = remember(matchingTransactions) { matchingTransactions.count { !it.isIncome } }
    val matchingIncomeCount = remember(matchingTransactions) { matchingTransactions.count { it.isIncome } }
    val matchingExpenseSum = remember(matchingTransactions) {
        matchingTransactions.filter { !it.isIncome }.sumOf { it.amount }
    }
    val matchingIncomeSum = remember(matchingTransactions) {
        matchingTransactions.filter { it.isIncome }.sumOf { it.amount }
    }

    val estimatedByteSize = remember(matchingTransactions, tripsById, includeExtendedColumns) {
        buildCompatibleCsvContent(
            records = matchingTransactions,
            tripsById = tripsById,
            includeExtendedColumns = includeExtendedColumns,
            maskAmountsForPreview = false
        ).toByteArray(Charsets.UTF_8).size.toLong()
    }

    val previewLines = remember(matchingTransactions, tripsById, includeExtendedColumns, amountsHidden) {
        buildCompatibleCsvContent(
            records = matchingTransactions.take(3),
            tripsById = tripsById,
            includeExtendedColumns = includeExtendedColumns,
            maskAmountsForPreview = amountsHidden
        ).trimEnd()
    }

    val saveCsvLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        val payload = pendingCsvPayload
        val exportedRows = pendingCsvRowCount
        pendingCsvPayload = null
        if (uri == null || payload == null) return@rememberLauncherForActivityResult

        try {
            val bytes = payload.toByteArray(Charsets.UTF_8)
            val stream = runCatching {
                context.contentResolver.openOutputStream(uri, "wt")
            }.getOrNull() ?: context.contentResolver.openOutputStream(uri)
                ?: throw IllegalStateException("Unable to open the selected file destination.")

            stream.use { out ->
                out.write(bytes)
                out.flush()
            }

            val savedName = queryCsvDisplayName(context, uri)?.takeIf { it.isNotBlank() }
                ?: pendingSuggestedFileName

            CsvExportPreferences.recordExport(
                context = context,
                fileName = savedName,
                rowCount = exportedRows,
                mode = "Saved File"
            )

            statusBanner = CsvExportBanner(
                isError = false,
                title = "CSV Export Confirmed",
                detail = "$savedName (${formatByteSize(bytes.size.toLong())}) saved with $exportedRows ${if (exportedRows == 1) "transaction" else "transactions"}."
            )
            showToast("CSV saved to $savedName")
        } catch (e: Exception) {
            statusBanner = CsvExportBanner(
                isError = true,
                title = "CSV Export Failed",
                detail = e.message?.takeIf { it.isNotBlank() }
                    ?: "Unable to write the CSV file to the selected location. Please try again."
            )
            showToast("CSV export failed")
        }
    }

    val allCategoriesSelected = selectedCategoryKeys.size == allCategoryNames.size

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
                            text = "CSV Export",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "${AppBrand.NAME} spreadsheet-ready export (incl. Trips & FX)",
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
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = spacing.screenHorizontal,
                    end = spacing.screenHorizontal,
                    top = 4.dp,
                    bottom = 24.dp
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                statusBanner?.let { banner ->
                    item(key = "csv_status_banner") {
                        CsvFeedbackBannerCard(
                            banner = banner,
                            onDismiss = { statusBanner = null }
                        )
                    }
                }

                item(key = "csv_hero_summary") {
                    CsvSummaryHeroCard(
                        matchingCount = matchingTransactions.size,
                        expenseSum = matchingExpenseSum,
                        incomeSum = matchingIncomeSum,
                        rangeDescription = activeRangeDescription,
                        estimatedSizeText = formatByteSize(estimatedByteSize),
                        amountsHidden = amountsHidden
                    )
                }

                item(key = "csv_date_range_card") {
                    FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "1. Select Date Range",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "Choose a preset period or pick exact start and end dates",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CsvDatePreset.values().forEach { preset ->
                                CsvFilterPill(
                                    label = preset.label,
                                    selected = datePreset == preset,
                                    onClick = { datePreset = preset }
                                )
                            }
                        }

                        if (datePreset == CsvDatePreset.CUSTOM) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CsvDateTile(
                                    modifier = Modifier.weight(1f),
                                    caption = "From",
                                    value = customStartDate.format(dateDisplayFmt),
                                    onClick = { pickingStartDate = true }
                                )
                                CsvDateTile(
                                    modifier = Modifier.weight(1f),
                                    caption = "To",
                                    value = customEndDate.format(dateDisplayFmt),
                                    onClick = { pickingEndDate = true }
                                )
                            }
                        }
                    }
                }

                item(key = "csv_trip_scope_card") {
                    FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "2. Everyday & Travel Scope",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "Export everyday spending, Travel Mode trips, or a single trip",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val scopeOptions = remember(allTrips) {
                                if (allTrips.isEmpty()) {
                                    listOf(CsvTripScope.ALL, CsvTripScope.EVERYDAY_ONLY)
                                } else {
                                    CsvTripScope.values().toList()
                                }
                            }
                            scopeOptions.forEach { opt ->
                                CsvFilterPill(
                                    label = opt.label,
                                    selected = tripScope == opt,
                                    onClick = {
                                        tripScope = opt
                                        if (opt == CsvTripScope.SPECIFIC_TRIP || opt == CsvTripScope.TRIPS_ONLY) {
                                            datePreset = CsvDatePreset.ALL_TIME
                                        }
                                    }
                                )
                            }
                        }

                        if (tripScope == CsvTripScope.SPECIFIC_TRIP && allTrips.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                allTrips.forEach { trip ->
                                    CsvFilterPill(
                                        label = if (trip.isOverseas) "${trip.name} (${trip.currency})" else trip.name,
                                        selected = selectedSpecificTripId == trip.id,
                                        onClick = { selectedSpecificTripId = trip.id }
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "csv_type_selection_card") {
                    FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "3. Transaction Type",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "Include expenses, income, or both in your exported CSV",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )

                        Spacer(modifier = Modifier.height(12.dp))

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
                                CsvTypeSelection.values().forEach { opt ->
                                    val selected = typeSelection == opt
                                    Surface(
                                        shape = RoundedCornerShape(SpendRadius.pill),
                                        color = if (selected) colors.brandPrimary else Color.Transparent,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(SpendRadius.pill))
                                            .clickable { typeSelection = opt }
                                    ) {
                                        Text(
                                            text = opt.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (selected) colors.onBrandPrimary else colors.textSecondary,
                                            textAlign = TextAlign.Center,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(vertical = 9.dp, horizontal = 6.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "csv_categories_card") {
                    FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "4. Select Categories",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = "${selectedCategoryKeys.size} of ${allCategoryNames.size} categories selected",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (selectedCategoryKeys.isEmpty()) colors.danger else colors.textSecondary
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    text = "Select All",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (allCategoriesSelected) colors.textSecondary else colors.brandPrimary,
                                    modifier = Modifier.clickable {
                                        selectedCategoryKeys = allCategoryNames.map { it.lowercase(Locale.US) }.toSet()
                                    }
                                )
                                Text(
                                    text = "Clear",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (selectedCategoryKeys.isEmpty()) colors.textSecondary else colors.brandSecondary,
                                    modifier = Modifier.clickable {
                                        selectedCategoryKeys = emptySet()
                                    }
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            allCategoryNames.forEach { catName ->
                                val key = catName.lowercase(Locale.US)
                                val isSelected = key in selectedCategoryKeys
                                CategoryChip(
                                    label = catName,
                                    selected = isSelected,
                                    onClick = {
                                        selectedCategoryKeys = if (isSelected) {
                                            selectedCategoryKeys - key
                                        } else {
                                            selectedCategoryKeys + key
                                        }
                                    }
                                )
                            }
                        }
                    }
                }

                item(key = "csv_format_and_preview") {
                    FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "CSV Structure & Preview",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                        Text(
                            text = if (!includeExtendedColumns) {
                                "10-column layout (Date, Merchant, Category, Amount_MYR, Source, Trip, Trip_Type, Foreign_Amount, Foreign_Currency, Exchange_Rate)"
                            } else {
                                "13-column layout (+ Payment_Method, Type, Notes)"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        Surface(
                            shape = RoundedCornerShape(SpendRadius.md),
                            color = colors.surfaceSubtle,
                            border = BorderStroke(1.dp, colors.cardBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Include Payment Method, Type & Notes",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.textPrimary
                                    )
                                    Text(
                                        text = "Appends account/card, income/expense type & notes",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary
                                    )
                                }
                                Switch(
                                    checked = includeExtendedColumns,
                                    onCheckedChange = { includeExtendedColumns = it },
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

                        Spacer(modifier = Modifier.height(12.dp))

                        if (matchingTransactions.isEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(SpendRadius.md),
                                color = colors.surfaceSubtle,
                                border = BorderStroke(1.dp, colors.cardBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "No transactions match your current filters.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary,
                                        textAlign = TextAlign.Center
                                    )
                                    if (allTransactions.isNotEmpty()) {
                                        TextButton(onClick = {
                                            datePreset = CsvDatePreset.ALL_TIME
                                            tripScope = CsvTripScope.ALL
                                            typeSelection = CsvTypeSelection.BOTH
                                            selectedCategoryKeys = allCategoryNames.map { it.lowercase(Locale.US) }.toSet()
                                        }) {
                                            Text("Reset Export Filters")
                                        }
                                    }
                                }
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(SpendRadius.md),
                                color = colors.surfaceSubtle,
                                border = BorderStroke(1.dp, colors.cardBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        text = "SAMPLE OUTPUT (FIRST ${minOf(3, matchingTransactions.size)} OF ${matchingTransactions.size} ROWS)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.brandPrimary,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = previewLines,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = colors.textPrimary,
                                        maxLines = 6,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        if (CsvExportPreferences.lastExportAt > 0L) {
                            Spacer(modifier = Modifier.height(10.dp))
                            val lastDateStr = remember(CsvExportPreferences.lastExportAt) {
                                SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US)
                                    .format(Date(CsvExportPreferences.lastExportAt))
                            }
                            Text(
                                text = "Last export: $lastDateStr • ${CsvExportPreferences.lastExportFileName} (${CsvExportPreferences.lastExportRowCount} rows)",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary
                            )
                        }
                    }
                }
            }

            Surface(
                color = colors.surfaceCard,
                border = BorderStroke(1.dp, colors.cardBorder)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = spacing.screenHorizontal, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val canExport = matchingTransactions.isNotEmpty()
                    val exportBtnFg = if (canExport) colors.onBrandPrimary else colors.textSecondary.copy(alpha = 0.6f)

                    OutlinedButton(
                        enabled = canExport,
                        onClick = {
                            statusBanner = null
                            pendingConfirmDestination = CsvExportDestination.SHARE_SHEET
                        },
                        border = BorderStroke(1.dp, colors.cardBorder),
                        shape = RoundedCornerShape(SpendRadius.md),
                        modifier = Modifier
                            .weight(0.85f)
                            .height(50.dp)
                    ) {
                        Text(
                            text = "Share CSV",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Button(
                        enabled = canExport,
                        onClick = {
                            statusBanner = null
                            pendingConfirmDestination = CsvExportDestination.SAVE_FILE
                        },
                        shape = RoundedCornerShape(SpendRadius.md),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.brandPrimary,
                            contentColor = colors.onBrandPrimary,
                            disabledContainerColor = colors.surfaceSubtle,
                            disabledContentColor = colors.textSecondary.copy(alpha = 0.6f)
                        ),
                        modifier = Modifier
                            .weight(1.15f)
                            .height(50.dp)
                    ) {
                        Icon(
                            imageVector = SpendIcons.FileExport,
                            contentDescription = null,
                            tint = exportBtnFg,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(7.dp))
                        Text(
                            text = "Export CSV (${matchingTransactions.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = exportBtnFg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }

    pendingConfirmDestination?.let { destination ->
        val dateStamp = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) }
        val defaultFileName = "kirakira-export-$dateStamp.csv"
        val categorySummary = if (allCategoriesSelected) {
            "All categories (${allCategoryNames.size})"
        } else {
            "${selectedCategoryKeys.size} of ${allCategoryNames.size} selected"
        }

        AlertDialog(
            onDismissRequest = { pendingConfirmDestination = null },
            containerColor = colors.surfaceCard,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = {
                Text(
                    if (destination == CsvExportDestination.SAVE_FILE) "Confirm CSV Export"
                    else "Confirm CSV Share"
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Review your export parameters before generating the CSV.",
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
                            if (destination == CsvExportDestination.SAVE_FILE) {
                                CsvMetaRow("Suggested File", defaultFileName, monospace = true)
                            }
                            CsvMetaRow("Date Range", activeRangeDescription)
                            CsvMetaRow("Ledger Scope", tripScopeDescription)
                            CsvMetaRow("Type Filter", typeSelection.label)
                            CsvMetaRow("Categories", categorySummary)
                            CsvMetaRow(
                                "Records",
                                "${matchingTransactions.size} (${matchingExpenseCount} exp • ${matchingIncomeCount} inc)"
                            )
                            CsvMetaRow(
                                "Columns",
                                if (includeExtendedColumns) "Extended (13 cols)" else "Standard + Trips/FX (10 cols)"
                            )
                            CsvMetaRow("File Size", formatByteSize(estimatedByteSize))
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
                        val targetDest = destination
                        pendingConfirmDestination = null
                        val csvText = buildCompatibleCsvContent(
                            records = matchingTransactions,
                            tripsById = tripsById,
                            includeExtendedColumns = includeExtendedColumns,
                            maskAmountsForPreview = false
                        )
                        val rowCount = matchingTransactions.size

                        if (targetDest == CsvExportDestination.SAVE_FILE) {
                            pendingCsvPayload = csvText
                            pendingCsvRowCount = rowCount
                            pendingSuggestedFileName = defaultFileName
                            saveCsvLauncher.launch(defaultFileName)
                        } else {
                            runCatching {
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/csv"
                                    putExtra(Intent.EXTRA_SUBJECT, "${AppBrand.NAME} CSV ($activeRangeDescription)")
                                    putExtra(Intent.EXTRA_TEXT, csvText)
                                }
                                context.startActivity(Intent.createChooser(share, "Export ${AppBrand.NAME} CSV"))
                                CsvExportPreferences.recordExport(
                                    context = context,
                                    fileName = "Shared ($activeRangeDescription)",
                                    rowCount = rowCount,
                                    mode = "Shared"
                                )
                                statusBanner = CsvExportBanner(
                                    isError = false,
                                    title = "CSV Export Shared",
                                    detail = "Opened Android share sheet with $rowCount ${if (rowCount == 1) "transaction" else "transactions"} ($activeRangeDescription)."
                                )
                            }.onFailure {
                                statusBanner = CsvExportBanner(
                                    isError = true,
                                    title = "Share Failed",
                                    detail = "No compatible app was found to share CSV text."
                                )
                            }
                        }
                    }
                ) {
                    Text(
                        text = if (destination == CsvExportDestination.SAVE_FILE) "Choose Save Location" else "Share Now",
                        color = colors.onBrandPrimary
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingConfirmDestination = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (pickingStartDate) {
        CsvDatePickerModal(
            initialDate = customStartDate,
            onDateSelected = { chosen ->
                customStartDate = chosen
                if (chosen.isAfter(customEndDate)) customEndDate = chosen
                pickingStartDate = false
            },
            onDismiss = { pickingStartDate = false }
        )
    }

    if (pickingEndDate) {
        CsvDatePickerModal(
            initialDate = customEndDate,
            onDateSelected = { chosen ->
                customEndDate = chosen
                if (chosen.isBefore(customStartDate)) customStartDate = chosen
                pickingEndDate = false
            },
            onDismiss = { pickingEndDate = false }
        )
    }
}

@Composable
private fun CsvSummaryHeroCard(
    matchingCount: Int,
    expenseSum: Double,
    incomeSum: Double,
    rangeDescription: String,
    estimatedSizeText: String,
    amountsHidden: Boolean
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
                color = Color.White.copy(alpha = 0.16f)
            ) {
                Text(
                    text = rangeDescription,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onHeroPrimary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }

            Surface(
                shape = RoundedCornerShape(SpendRadius.pill),
                color = Color.White.copy(alpha = 0.14f)
            ) {
                Text(
                    text = "~$estimatedSizeText",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.onHeroPrimary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = "TRANSACTIONS READY TO EXPORT",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onHeroSecondary
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = "$matchingCount ${if (matchingCount == 1) "Record" else "Records"}",
            style = MaterialTheme.typography.displayLarge,
            color = colors.onHeroPrimary
        )

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(SpendRadius.md),
                color = Color.White.copy(alpha = 0.13f),
                modifier = Modifier.weight(1f)
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                    Text(
                        text = "Expenses Included",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onHeroSecondary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = formatFintechMoney(expenseSum, masked = amountsHidden),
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
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                    Text(
                        text = "Income Included",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onHeroSecondary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = formatFintechMoney(incomeSum, masked = amountsHidden),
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
private fun CsvFeedbackBannerCard(
    banner: CsvExportBanner,
    onDismiss: () -> Unit
) {
    val colors = SpendTheme.colors
    val container = if (banner.isError) colors.dangerContainer else colors.successContainer
    val accent = if (banner.isError) colors.danger else colors.success

    Surface(
        shape = RoundedCornerShape(SpendRadius.card),
        color = container,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (banner.isError) SpendIcons.Close else SpendIcons.Check,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(15.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = banner.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = accent
                )
                Text(
                    text = banner.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textPrimary
                )
            }

            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(24.dp)
            ) {
                Icon(
                    imageVector = SpendIcons.Close,
                    contentDescription = "Dismiss",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

@Composable
private fun CsvFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = SpendTheme.colors
    val bg = if (selected) colors.brandPrimary else colors.surfaceSubtle
    val fg = if (selected) colors.onBrandPrimary else colors.textPrimary

    Surface(
        shape = RoundedCornerShape(SpendRadius.pill),
        color = bg,
        border = BorderStroke(1.dp, if (selected) colors.brandPrimary else colors.cardBorder),
        modifier = Modifier
            .clip(RoundedCornerShape(SpendRadius.pill))
            .clickable { onClick() }
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = fg,
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun CsvDateTile(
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

@Composable
private fun CsvMetaRow(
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
            modifier = Modifier.widthIn(min = 90.dp)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CsvDatePickerModal(
    initialDate: LocalDate,
    onDateSelected: (LocalDate) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = SpendTheme.colors
    val pickerState = rememberDatePickerState(
        initialSelectedDateMillis = csvLocalDateToUtcMillis(initialDate)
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
                    val chosen = if (millis != null) csvUtcMillisToLocalDate(millis) else initialDate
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
