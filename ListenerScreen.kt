package com.personal.spendtracker

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ListenerTab(val label: String) {
    OVERVIEW("Monitoring"),
    HISTORY("Detected"),
    DEBUG("Debug Log")
}

private enum class DetectionKind(val label: String) {
    AUTO_CAPTURED("Auto-Captured"),
    PAIRED_QR_BANK("Paired QR + Bank"),
    QR_QUICK_REPLY("QR Quick-Reply")
}

private enum class DetectionHistoryFilter(val label: String) {
    ALL("All Detected"),
    AUTO_CAPTURED("Auto-Captured"),
    PAIRED("Paired QR + Bank"),
    QR_REPLY("QR Quick-Reply")
}

private enum class DebugStatusFilter(val label: String) {
    ALL("All"),
    SAVED("Saved"),
    QR_PROMPT("QR Prompt"),
    FOREIGN("Foreign"),
    DEDUP("Deduped"),
    SKIPPED("Skipped")
}

private data class MonitoredChannelSpec(
    val name: String,
    val packages: Set<String>,
    val sourceKeywords: List<String>,
    val capabilities: String,
    val icon: ImageVector,
    val accentHex: String
)

private data class SimulatorPreviewVisual(
    val container: Color,
    val tint: Color,
    val heading: String,
    val details: String
)

private data class ParsedDebugEntry(
    val raw: String,
    val time: String,
    val statusCode: String,
    val pkg: String,
    val title: String,
    val body: String
) {
    val bucket: DebugStatusFilter
        get() = when {
            statusCode.equals("SAVED", ignoreCase = true) -> DebugStatusFilter.SAVED
            statusCode.startsWith("QR-PROMPT", ignoreCase = true) -> DebugStatusFilter.QR_PROMPT
            statusCode.startsWith("FOREIGN-CCY", ignoreCase = true) -> DebugStatusFilter.FOREIGN
            statusCode.contains("DEDUP", ignoreCase = true) -> DebugStatusFilter.DEDUP
            else -> DebugStatusFilter.SKIPPED
        }

    val badgeLabel: String
        get() = when (bucket) {
            DebugStatusFilter.SAVED -> "SAVED"
            DebugStatusFilter.QR_PROMPT -> statusCode.removePrefix("QR-PROMPT:").ifBlank { "QR PROMPT" }
            DebugStatusFilter.FOREIGN -> {
                val ccy = statusCode.removePrefix("FOREIGN-CCY:").trim()
                if (ccy.isNotBlank()) "FOREIGN ($ccy)" else "FOREIGN CCY"
            }
            DebugStatusFilter.DEDUP -> "DEDUP SKIP"
            DebugStatusFilter.SKIPPED -> "SKIPPED"
            DebugStatusFilter.ALL -> statusCode
        }
}

private val MonitoredChannels = listOf(
    MonitoredChannelSpec(
        name = "Maybank / MAE",
        packages = setOf("com.maybank2u.life", "my.com.maybank2u"),
        sourceKeywords = listOf("Maybank", "MAE"),
        capabilities = "MAE Scan & Pay QR, Debit/Credit Card spends & DuitNow transfers",
        icon = SpendIcons.CreditCard,
        accentHex = "#D97706"
    ),
    MonitoredChannelSpec(
        name = "Samsung Wallet",
        packages = setOf("com.samsung.android.spay", "com.samsung.android.spayfw"),
        sourceKeywords = listOf("Samsung Pay", "Samsung Wallet"),
        capabilities = "NFC card taps & Blind-QR Quick-Reply amount prompts",
        icon = SpendIcons.Wallet,
        accentHex = "#2563EB"
    ),
    MonitoredChannelSpec(
        name = "Shopee & ShopeePay",
        packages = setOf("com.shopee.my", "com.shopeepay.my"),
        sourceKeywords = listOf("ShopeePay"),
        capabilities = "ShopeePay DuitNow QR scans & merchant payment alerts",
        icon = SpendIcons.Shopping,
        accentHex = "#EA580C"
    ),
    MonitoredChannelSpec(
        name = "Touch 'n Go eWallet",
        packages = setOf("my.com.tngdigital.ewallet"),
        sourceKeywords = listOf("TNG eWallet"),
        capabilities = "RFID toll deductions & retail QR merchant payments",
        icon = SpendIcons.Transport,
        accentHex = "#0284C7"
    ),
    MonitoredChannelSpec(
        name = "CIMB OCTO",
        packages = setOf("com.cimb.cimbocto"),
        sourceKeywords = listOf("CIMB OCTO"),
        capabilities = "DuitNow QR payments & instant account transfers",
        icon = SpendIcons.CreditCard,
        accentHex = "#E11D48"
    ),
    MonitoredChannelSpec(
        name = "JustGo Digital",
        packages = setOf("com.justgodigital"),
        sourceKeywords = listOf("JustGo"),
        capabilities = "Open-payment ANPR highway toll charges",
        icon = SpendIcons.Transport,
        accentHex = "#0D9488"
    ),
    MonitoredChannelSpec(
        name = "SMS Bill Receipts",
        packages = setOf("com.google.android.apps.messaging"),
        sourceKeywords = listOf("SMS Receipt"),
        capabilities = "RM0 telco & utility payment receipts (OTPs & chats ignored)",
        icon = SpendIcons.Bills,
        accentHex = "#5425B8"
    )
)

private fun checkNotificationListenerActive(context: Context): Boolean {
    val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: ""
    return enabled.contains(context.packageName)
}

private fun checkPostNotificationsGranted(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= 33) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    } else true
}

private fun classifyDetectionKind(expense: Expense): DetectionKind? {
    if (expense.isIncome) return null
    val rawPkg = expense.pkg.trim()
    return when {
        rawPkg.startsWith("paired:", ignoreCase = true) -> DetectionKind.PAIRED_QR_BANK
        rawPkg.equals("spay_qr_prompt", ignoreCase = true) -> DetectionKind.QR_QUICK_REPLY
        rawPkg in setOf("manual", "manual_restored") -> {
            val isManualForm = expense.source.equals("Manual Entry", ignoreCase = true) ||
                expense.source.startsWith("Manual (", ignoreCase = true)
            if (!isManualForm && expense.source.contains("QR", ignoreCase = true)) {
                DetectionKind.QR_QUICK_REPLY
            } else {
                null
            }
        }
        rawPkg.isNotBlank() -> DetectionKind.AUTO_CAPTURED
        else -> null
    }
}

private val DebugHeaderRegex = Regex("""^\[([^\]]+)]\[([^\]]+)]\s*(.+)$""")

private fun parseDebugLogEntry(raw: String): ParsedDebugEntry {
    val lines = raw.lines()
    val firstLine = lines.firstOrNull()?.trim().orEmpty()
    val match = DebugHeaderRegex.find(firstLine)
    val time = match?.groupValues?.get(1)?.trim().orEmpty().ifBlank { "--:--:--" }
    val status = match?.groupValues?.get(2)?.trim().orEmpty().ifBlank { "SKIP" }
    val pkg = match?.groupValues?.get(3)?.trim().orEmpty().ifBlank { "notification" }

    val titleLine = lines.firstOrNull { it.startsWith("Title:") }
    val title = titleLine?.removePrefix("Title:")?.trim().orEmpty()

    val textIdx = lines.indexOfFirst { it.startsWith("Text:") }
    val body = if (textIdx >= 0) {
        val firstBody = lines[textIdx].removePrefix("Text:").trim()
        val tail = if (textIdx + 1 < lines.size) {
            lines.subList(textIdx + 1, lines.size).joinToString("\n").trim()
        } else ""
        if (tail.isNotBlank()) "$firstBody\n$tail".trim() else firstBody
    } else {
        raw.trim()
    }

    return ParsedDebugEntry(
        raw = raw,
        time = time,
        statusCode = status,
        pkg = pkg,
        title = title,
        body = body
    )
}

private fun openSystemListenerSettings(context: Context) {
    runCatching {
        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }
}

private fun openAppNotificationSettings(context: Context) {
    runCatching {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}

/**
 * Full-screen dialog wrapper for Auto-Listener & Diagnostics.
 */
@Composable
fun AutoListenerDialog(
    db: ExpenseDb,
    allTransactions: List<Expense>,
    resumeTick: Int = 0,
    initialTab: ListenerTab = ListenerTab.OVERVIEW,
    onEditTransaction: ((Expense) -> Unit)? = null,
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
            AutoListenerScreen(
                db = db,
                allTransactions = allTransactions,
                resumeTick = resumeTick,
                initialTab = initialTab,
                onEditTransaction = onEditTransaction,
                onClose = onDismiss
            )
        }
    }
}

/**
 * Dedicated Auto-Listener Command Centre (Monitoring Status, Detected History & Debug Logs).
 */
@Composable
fun AutoListenerScreen(
    db: ExpenseDb,
    allTransactions: List<Expense>,
    resumeTick: Int = 0,
    initialTab: ListenerTab = ListenerTab.OVERVIEW,
    onEditTransaction: ((Expense) -> Unit)? = null,
    onClose: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val colors = SpendTheme.colors
    val spacing = SpendTheme.spacing
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val amountsHidden = ThemePreferences.hideAmounts

    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }
    var listenerOn by remember { mutableStateOf(checkNotificationListenerActive(context)) }
    var notifPermOn by remember { mutableStateOf(checkPostNotificationsGranted(context)) }

    var debugTick by remember { mutableStateOf(0) }
    var rawLogs by remember { mutableStateOf(NotificationDebugLog.getAll(context)) }
    var logAllApps by remember { mutableStateOf(NotificationDebugLog.isLogAllEnabled(context)) }

    var historyFilter by remember { mutableStateOf(DetectionHistoryFilter.ALL) }
    var debugFilter by remember { mutableStateOf(DebugStatusFilter.ALL) }
    var showClearLogsConfirm by remember { mutableStateOf(false) }
    var showParserSimulator by remember { mutableStateOf(false) }

    val tripsById = remember(LiveSync.revision) {
        db.getTrips().associateBy { it.id }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notifPermOn = granted
    }

    fun showToast(message: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    DisposableEffect(context) {
        val prefs = context.getSharedPreferences("spend_debug_prefs", Context.MODE_PRIVATE)
        val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            debugTick++
        }
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        onDispose {
            prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        }
    }

    LaunchedEffect(resumeTick, LiveSync.revision, debugTick) {
        listenerOn = checkNotificationListenerActive(context)
        notifPermOn = checkPostNotificationsGranted(context)
        rawLogs = NotificationDebugLog.getAll(context)
        logAllApps = NotificationDebugLog.isLogAllEnabled(context)
    }

    val detectedRecords = remember(allTransactions) {
        allTransactions.mapNotNull { exp ->
            classifyDetectionKind(exp)?.let { kind -> exp to kind }
        }
    }

    val filteredDetectedRecords = remember(detectedRecords, historyFilter) {
        when (historyFilter) {
            DetectionHistoryFilter.ALL -> detectedRecords
            DetectionHistoryFilter.AUTO_CAPTURED ->
                detectedRecords.filter { it.second == DetectionKind.AUTO_CAPTURED }
            DetectionHistoryFilter.PAIRED ->
                detectedRecords.filter { it.second == DetectionKind.PAIRED_QR_BANK }
            DetectionHistoryFilter.QR_REPLY ->
                detectedRecords.filter { it.second == DetectionKind.QR_QUICK_REPLY }
        }
    }

    val totalDetectedSpend = remember(detectedRecords) {
        detectedRecords.sumOf { it.first.amount }
    }

    val parsedDebugEntries = remember(rawLogs) {
        rawLogs.map { parseDebugLogEntry(it) }
    }

    val filteredDebugEntries = remember(parsedDebugEntries, debugFilter) {
        if (debugFilter == DebugStatusFilter.ALL) {
            parsedDebugEntries
        } else {
            parsedDebugEntries.filter { it.bucket == debugFilter }
        }
    }

    val savedDebugCount = remember(parsedDebugEntries) {
        parsedDebugEntries.count { it.bucket == DebugStatusFilter.SAVED }
    }
    val qrPromptDebugCount = remember(parsedDebugEntries) {
        parsedDebugEntries.count { it.bucket == DebugStatusFilter.QR_PROMPT }
    }
    val foreignDebugCount = remember(parsedDebugEntries) {
        parsedDebugEntries.count { it.bucket == DebugStatusFilter.FOREIGN }
    }
    val dedupDebugCount = remember(parsedDebugEntries) {
        parsedDebugEntries.count { it.bucket == DebugStatusFilter.DEDUP }
    }
    val skippedDebugCount = remember(parsedDebugEntries) {
        parsedDebugEntries.count { it.bucket == DebugStatusFilter.SKIPPED }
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
                            text = "Auto-Listener",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "${AppBrand.NAME} real-time bank & wallet capture",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                    }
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

                    Surface(
                        shape = CircleShape,
                        color = colors.surfaceCard,
                        border = BorderStroke(1.dp, colors.cardBorder),
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable { openSystemListenerSettings(context) }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = SpendIcons.Sliders,
                                contentDescription = "System Listener Settings",
                                tint = colors.brandPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = spacing.screenHorizontal,
                    end = spacing.screenHorizontal,
                    top = 4.dp,
                    bottom = 36.dp
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item(key = "listener_status_hero") {
                    ListenerStatusHeroCard(
                        listenerOn = listenerOn,
                        detectedCount = detectedRecords.size,
                        totalDetectedSpend = totalDetectedSpend,
                        latestDetectionTimestamp = detectedRecords.firstOrNull()?.first?.timestamp,
                        monitoredAppCount = TransactionParser.allowedPackages.size,
                        amountsHidden = amountsHidden,
                        onOpenListenerSettings = { openSystemListenerSettings(context) }
                    )
                }

                if (!notifPermOn && Build.VERSION.SDK_INT >= 33) {
                    item(key = "popup_perm_card") {
                        Surface(
                            shape = RoundedCornerShape(SpendRadius.card),
                            color = colors.warningContainer,
                            border = BorderStroke(1.dp, colors.warning.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(colors.warning.copy(alpha = 0.18f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = SpendIcons.Bell,
                                        contentDescription = null,
                                        tint = colors.warning,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Popup Notifications Disabled",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.textPrimary
                                    )
                                    Text(
                                        text = "Enable notifications so blind Samsung Wallet QR prompts and logged alerts can appear.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary
                                    )
                                }
                                Button(
                                    onClick = { permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.brandPrimary,
                                        contentColor = colors.onBrandPrimary
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = "Allow",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.onBrandPrimary
                                    )
                                }
                            }
                        }
                    }
                }

                item(key = "listener_tabs") {
                    ListenerSegmentedTabBar(
                        activeTab = activeTab,
                        detectedCount = detectedRecords.size,
                        debugCount = parsedDebugEntries.size,
                        onSelectTab = { activeTab = it }
                    )
                }

                when (activeTab) {
                    ListenerTab.OVERVIEW -> {
                        item(key = "pipeline_health_grid") {
                            PipelineHealthGrid(
                                listenerOn = listenerOn,
                                notifPermOn = notifPermOn,
                                onOpenListenerSettings = { openSystemListenerSettings(context) },
                                onOpenAppNotifSettings = {
                                    if (!notifPermOn && Build.VERSION.SDK_INT >= 33) {
                                        permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        openAppNotificationSettings(context)
                                    }
                                }
                            )
                        }

                        item(key = "monitored_channels_header") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Monitored Payment Channels",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = "${MonitoredChannels.size} ecosystems",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary
                                )
                            }
                        }

                        items(MonitoredChannels, key = { it.name }) { spec ->
                            val matchingTx = remember(detectedRecords, spec) {
                                detectedRecords.map { it.first }.filter { exp ->
                                    val cleanPkg = exp.pkg.removePrefix("paired:")
                                    cleanPkg in spec.packages ||
                                        spec.sourceKeywords.any { kw -> exp.source.contains(kw, ignoreCase = true) }
                                }
                            }
                            MonitoredChannelCard(
                                spec = spec,
                                listenerOn = listenerOn,
                                capturedCount = matchingTx.size,
                                lastCapturedAt = matchingTx.firstOrNull()?.timestamp
                            )
                        }
                    }

                    ListenerTab.HISTORY -> {
                        item(key = "history_filter_chips") {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(DetectionHistoryFilter.values().toList(), key = { it.name }) { filterOpt ->
                                    val selected = historyFilter == filterOpt
                                    Surface(
                                        shape = RoundedCornerShape(SpendRadius.pill),
                                        color = if (selected) colors.brandPrimary else colors.surfaceCard,
                                        border = BorderStroke(
                                            1.dp,
                                            if (selected) colors.brandPrimary else colors.cardBorder
                                        ),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(SpendRadius.pill))
                                            .clickable { historyFilter = filterOpt }
                                    ) {
                                        Text(
                                            text = filterOpt.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (selected) colors.onBrandPrimary else colors.textPrimary,
                                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
                                        )
                                    }
                                }
                            }
                        }

                        if (filteredDetectedRecords.isEmpty()) {
                            item(key = "empty_detected_history") {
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
                                                .size(50.dp)
                                                .clip(CircleShape)
                                                .background(colors.surfaceSubtle),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = SpendIcons.Radar,
                                                contentDescription = null,
                                                tint = colors.brandPrimary,
                                                modifier = Modifier.size(23.dp)
                                            )
                                        }
                                        Text(
                                            text = "No detected transactions in this view",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.textPrimary
                                        )
                                        Text(
                                            text = if (listenerOn) {
                                                "Auto-Listener is active. Make a card, QR, e-wallet, or toll payment to see automatic captures here."
                                            } else {
                                                "Enable Auto-Listener above to start capturing payment notifications automatically."
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textSecondary,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        } else {
                            items(filteredDetectedRecords, key = { it.first.id }) { (expense, kind) ->
                                val tripName = expense.tripId?.let { tripsById[it]?.name }
                                DetectedTransactionHistoryCard(
                                    expense = expense,
                                    kind = kind,
                                    tripName = tripName,
                                    amountsHidden = amountsHidden,
                                    onClick = if (onEditTransaction != null) {
                                        { onEditTransaction(expense) }
                                    } else null
                                )
                            }
                        }
                    }

                    ListenerTab.DEBUG -> {
                        item(key = "debug_summary_and_controls") {
                            DebugControlsCard(
                                savedCount = savedDebugCount,
                                qrPromptCount = qrPromptDebugCount,
                                foreignCount = foreignDebugCount,
                                dedupCount = dedupDebugCount,
                                skippedCount = skippedDebugCount,
                                logAllApps = logAllApps,
                                hasLogs = parsedDebugEntries.isNotEmpty(),
                                onToggleLogAll = { enabled ->
                                    logAllApps = enabled
                                    NotificationDebugLog.setLogAllEnabled(context, enabled)
                                    showToast(
                                        if (enabled) "Logging all non-SMS app notifications for testing"
                                        else "Logging monitored payment apps only"
                                    )
                                },
                                onOpenSimulator = { showParserSimulator = true },
                                onCopyAllLogs = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    val joined = rawLogs.joinToString("\n\n---\n\n")
                                    clipboard.setPrimaryClip(ClipData.newPlainText("${AppBrand.NAME} Debug Logs", joined))
                                    showToast("Copied ${rawLogs.size} debug entries to clipboard")
                                },
                                onClearLogs = { showClearLogsConfirm = true }
                            )
                        }

                        item(key = "debug_status_filter_row") {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                val tabs = listOf(
                                    DebugStatusFilter.ALL to parsedDebugEntries.size,
                                    DebugStatusFilter.SAVED to savedDebugCount,
                                    DebugStatusFilter.QR_PROMPT to qrPromptDebugCount,
                                    DebugStatusFilter.FOREIGN to foreignDebugCount,
                                    DebugStatusFilter.DEDUP to dedupDebugCount,
                                    DebugStatusFilter.SKIPPED to skippedDebugCount
                                )
                                items(tabs, key = { it.first.name }) { (filterOpt, count) ->
                                    val selected = debugFilter == filterOpt
                                    Surface(
                                        shape = RoundedCornerShape(SpendRadius.pill),
                                        color = if (selected) colors.brandPrimary else colors.surfaceCard,
                                        border = BorderStroke(
                                            1.dp,
                                            if (selected) colors.brandPrimary else colors.cardBorder
                                        ),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(SpendRadius.pill))
                                            .clickable { debugFilter = filterOpt }
                                    ) {
                                        Text(
                                            text = "${filterOpt.label} ($count)",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (selected) colors.onBrandPrimary else colors.textPrimary,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                        )
                                    }
                                }
                            }
                        }

                        if (filteredDebugEntries.isEmpty()) {
                            item(key = "empty_debug_logs") {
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
                                                .size(46.dp)
                                                .clip(CircleShape)
                                                .background(colors.surfaceSubtle),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = SpendIcons.Terminal,
                                                contentDescription = null,
                                                tint = colors.brandPrimary,
                                                modifier = Modifier.size(21.dp)
                                            )
                                        }
                                        Text(
                                            text = "No debug entries recorded",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.textPrimary
                                        )
                                        Text(
                                            text = "Incoming bank and wallet alerts appear here with SAVED, QR PROMPT, FOREIGN, DEDUP, or SKIPPED status. Private SMS OTPs are excluded.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textSecondary,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        } else {
                            items(
                                items = filteredDebugEntries,
                                key = { "${it.time}|${it.pkg}|${it.raw.hashCode()}" }
                            ) { entry ->
                                DebugLogEntryCard(
                                    entry = entry,
                                    onCopyEntry = {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        clipboard.setPrimaryClip(ClipData.newPlainText("Notification Log", entry.raw))
                                        showToast("Log entry copied")
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showClearLogsConfirm) {
        AlertDialog(
            onDismissRequest = { showClearLogsConfirm = false },
            containerColor = colors.surfaceCard,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text("Clear Debug Log?") },
            text = {
                Text("Remove the recent raw notification diagnostic entries? Your saved transactions are not affected.")
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.dangerSolid,
                        contentColor = colors.onDangerSolid
                    ),
                    onClick = {
                        NotificationDebugLog.clear(context)
                        rawLogs = emptyList()
                        showClearLogsConfirm = false
                        showToast("Debug log cleared")
                    }
                ) {
                    Text("Clear Logs", color = colors.onDangerSolid)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearLogsConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showParserSimulator) {
        ParserSimulatorSheet(onDismiss = { showParserSimulator = false })
    }
}

@Composable
private fun ListenerStatusHeroCard(
    listenerOn: Boolean,
    detectedCount: Int,
    totalDetectedSpend: Double,
    latestDetectionTimestamp: Long?,
    monitoredAppCount: Int,
    amountsHidden: Boolean,
    onOpenListenerSettings: () -> Unit
) {
    val colors = SpendTheme.colors
    val lastDetectedText = remember(latestDetectionTimestamp) {
        if (latestDetectionTimestamp == null) {
            "None yet"
        } else {
            SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(latestDetectionTimestamp))
        }
    }

    if (listenerOn) {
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
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF34D399))
                        )
                        Text(
                            text = "ACTIVE • MONITORING LIVE",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.onHeroPrimary
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF22B573).copy(alpha = 0.24f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = SpendIcons.Radar,
                        contentDescription = "Listener Active",
                        tint = Color(0xFF6EE7B7),
                        modifier = Modifier.size(21.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "Auto-Listener Connected",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = colors.onHeroPrimary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Watching $monitoredAppCount banking, wallet, toll & bill packages in the background.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onHeroSecondary
            )

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HeroStatBox(
                    modifier = Modifier.weight(0.85f),
                    label = "Detected",
                    value = "$detectedCount tx"
                )
                HeroStatBox(
                    modifier = Modifier.weight(1.25f),
                    label = "Captured Spend",
                    value = formatFintechMoney(totalDetectedSpend, masked = amountsHidden)
                )
                HeroStatBox(
                    modifier = Modifier.weight(1.05f),
                    label = "Last Capture",
                    value = lastDetectedText
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Surface(
                shape = RoundedCornerShape(SpendRadius.md),
                color = Color.White.copy(alpha = 0.16f),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(SpendRadius.md))
                    .clickable { onOpenListenerSettings() }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = SpendIcons.Sliders,
                        contentDescription = null,
                        tint = colors.onHeroPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Open Android Listener Settings",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onHeroPrimary
                    )
                }
            }
        }
    } else {
        Surface(
            shape = RoundedCornerShape(SpendRadius.hero),
            color = colors.surfaceCard,
            border = BorderStroke(1.5.dp, colors.danger.copy(alpha = 0.55f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(SpendRadius.pill),
                        color = colors.dangerContainer
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(colors.danger)
                            )
                            Text(
                                text = "INACTIVE • DETECTION PAUSED",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = colors.danger
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(colors.surfaceSubtle),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = SpendIcons.Radar,
                            contentDescription = "Listener Inactive",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = "Notification Access Required",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Automatic capture for MAE, Samsung Wallet, ShopeePay, TNG, CIMB, and tolls is currently paused.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary
                )

                Spacer(modifier = Modifier.height(12.dp))

                Surface(
                    shape = RoundedCornerShape(SpendRadius.md),
                    color = colors.surfaceSubtle,
                    border = BorderStroke(1.dp, colors.cardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Tip for Samsung / Android 13+: If the toggle appears greyed out, open Settings → Apps → ${AppBrand.NAME} → ⋮ → Allow restricted settings, then switch Notification Access on.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(12.dp)
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                Button(
                    onClick = onOpenListenerSettings,
                    shape = RoundedCornerShape(SpendRadius.md),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.brandPrimary,
                        contentColor = colors.onBrandPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Text(
                        text = "Enable Auto-Listener",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.onBrandPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroStatBox(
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
                color = colors.onHeroSecondary,
                maxLines = 1
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = colors.onHeroPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ListenerSegmentedTabBar(
    activeTab: ListenerTab,
    detectedCount: Int,
    debugCount: Int,
    onSelectTab: (ListenerTab) -> Unit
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
            ListenerTab.values().forEach { tab ->
                val selected = activeTab == tab
                val label = when (tab) {
                    ListenerTab.OVERVIEW -> tab.label
                    ListenerTab.HISTORY -> "${tab.label} ($detectedCount)"
                    ListenerTab.DEBUG -> "${tab.label} ($debugCount)"
                }
                Surface(
                    shape = RoundedCornerShape(SpendRadius.pill),
                    color = if (selected) colors.brandPrimary else Color.Transparent,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(SpendRadius.pill))
                        .clickable { onSelectTab(tab) }
                ) {
                    Text(
                        text = label,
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
}

@Composable
private fun PipelineHealthGrid(
    listenerOn: Boolean,
    notifPermOn: Boolean,
    onOpenListenerSettings: () -> Unit,
    onOpenAppNotifSettings: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            HealthTile(
                modifier = Modifier.weight(1f),
                title = "Listener Service",
                statusText = if (listenerOn) "Active" else "Inactive",
                detail = "Tap to manage access",
                isHealthy = listenerOn,
                icon = SpendIcons.Radar,
                onClick = onOpenListenerSettings
            )
            HealthTile(
                modifier = Modifier.weight(1f),
                title = "QR & Alert Popups",
                statusText = if (notifPermOn) "Enabled" else "Blocked",
                detail = "Quick-Reply & warnings",
                isHealthy = notifPermOn,
                icon = SpendIcons.Bell,
                onClick = onOpenAppNotifSettings
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            HealthTile(
                modifier = Modifier.weight(1f),
                title = "Dedup & FX Guard",
                statusText = "Protected",
                detail = "90s card • Foreign blocked",
                isHealthy = true,
                icon = SpendIcons.Shield
            )
            HealthTile(
                modifier = Modifier.weight(1f),
                title = "SMS Privacy",
                statusText = "Filtered",
                detail = "RM0 bills only • No OTPs",
                isHealthy = true,
                icon = SpendIcons.Check
            )
        }
    }
}

@Composable
private fun HealthTile(
    modifier: Modifier = Modifier,
    title: String,
    statusText: String,
    detail: String,
    isHealthy: Boolean,
    icon: ImageVector,
    onClick: (() -> Unit)? = null
) {
    val colors = SpendTheme.colors
    val dotColor = if (isHealthy) colors.success else colors.danger
    val badgeBg = if (isHealthy) colors.successContainer else colors.dangerContainer

    val tileMod = if (onClick != null) {
        modifier
            .clip(RoundedCornerShape(SpendRadius.card))
            .clickable { onClick() }
    } else {
        modifier
    }

    FintechSurfaceCard(
        modifier = tileMod,
        contentPadding = PaddingValues(13.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(badgeBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = dotColor,
                    modifier = Modifier.size(17.dp)
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = dotColor
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun MonitoredChannelCard(
    spec: MonitoredChannelSpec,
    listenerOn: Boolean,
    capturedCount: Int,
    lastCapturedAt: Long?
) {
    val colors = SpendTheme.colors
    val visual = CategoryPalette.visualForHex(spec.accentHex, colors.isDark)
        ?: CategoryVisual(colors.brandPrimary, colors.accentLavender)
    val sdf = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()) }

    FintechSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(visual.container),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = spec.icon,
                    contentDescription = spec.name,
                    tint = visual.tint,
                    modifier = Modifier.size(21.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = spec.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (listenerOn) colors.success else colors.textSecondary.copy(alpha = 0.5f))
                        )
                        Text(
                            text = if (listenerOn) "Watching" else "Paused",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (listenerOn) colors.success else colors.textSecondary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Text(
                    text = spec.capabilities,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = spec.packages.joinToString(", "),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = colors.textSecondary.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    Spacer(modifier = Modifier.width(8.dp))

                    Text(
                        text = if (lastCapturedAt != null) {
                            "$capturedCount captured • ${sdf.format(Date(lastCapturedAt))}"
                        } else {
                            "$capturedCount captured"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = colors.brandPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun DetectedTransactionHistoryCard(
    expense: Expense,
    kind: DetectionKind,
    tripName: String? = null,
    amountsHidden: Boolean,
    onClick: (() -> Unit)?
) {
    val colors = SpendTheme.colors
    val catVisual = CategoryPalette.resolve(expense.category, colors.isDark)
    val catIcon = SpendIcons.forCategory(expense.category)
    val sdf = remember { SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()) }

    val (statusTint, statusBg) = when (kind) {
        DetectionKind.AUTO_CAPTURED -> colors.success to colors.successContainer
        DetectionKind.PAIRED_QR_BANK -> colors.brandPrimary to colors.accentLavender
        DetectionKind.QR_QUICK_REPLY -> colors.warning to colors.warningContainer
    }

    val cardModifier = if (onClick != null) {
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(SpendRadius.card))
            .clickable { onClick() }
    } else {
        Modifier.fillMaxWidth()
    }

    FintechSurfaceCard(
        modifier = cardModifier,
        contentPadding = PaddingValues(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(catVisual.container),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = catIcon,
                    contentDescription = expense.category,
                    tint = catVisual.tint,
                    modifier = Modifier.size(21.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = expense.merchant,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = formatFintechMoney(expense.amount, masked = amountsHidden),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(SpendRadius.xs),
                        color = statusBg
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(statusTint)
                            )
                            Text(
                                text = kind.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = statusTint
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(SpendRadius.xs),
                        color = catVisual.container
                    ) {
                        Text(
                            text = expense.category,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = catVisual.tint,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }

                    if (!tripName.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(SpendRadius.xs),
                            color = colors.accentLavender
                        ) {
                            Text(
                                text = "✈ $tripName",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = colors.brandPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                Text(
                    text = "${expense.source} • ${sdf.format(Date(expense.timestamp))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun DebugControlsCard(
    savedCount: Int,
    qrPromptCount: Int,
    foreignCount: Int,
    dedupCount: Int,
    skippedCount: Int,
    logAllApps: Boolean,
    hasLogs: Boolean,
    onToggleLogAll: (Boolean) -> Unit,
    onOpenSimulator: () -> Unit,
    onCopyAllLogs: () -> Unit,
    onClearLogs: () -> Unit
) {
    val colors = SpendTheme.colors

    FintechSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "Detection Diagnostics",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = colors.textPrimary
        )
        Text(
            text = "Inspect recent raw notifications (up to 20 entries). Foreign-currency alerts log here without saving as RM.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary
        )

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            DebugMetricChip(
                modifier = Modifier.weight(1f),
                label = "Saved",
                count = savedCount,
                tint = colors.success,
                container = colors.successContainer
            )
            DebugMetricChip(
                modifier = Modifier.weight(1f),
                label = "QR",
                count = qrPromptCount,
                tint = colors.brandPrimary,
                container = colors.accentLavender
            )
            DebugMetricChip(
                modifier = Modifier.weight(1f),
                label = "Foreign",
                count = foreignCount,
                tint = colors.brandSecondary,
                container = colors.accentLavender
            )
            DebugMetricChip(
                modifier = Modifier.weight(1f),
                label = "Dedup",
                count = dedupCount,
                tint = colors.warning,
                container = colors.warningContainer
            )
            DebugMetricChip(
                modifier = Modifier.weight(1f),
                label = "Skip",
                count = skippedCount,
                tint = colors.textSecondary,
                container = colors.surfaceSubtle
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Surface(
            shape = RoundedCornerShape(SpendRadius.md),
            color = colors.surfaceSubtle,
            border = BorderStroke(1.dp, colors.cardBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Log ALL Apps (excl. SMS)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary
                    )
                    Text(
                        text = "Useful when testing a newly installed banking or wallet app",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                }
                Switch(
                    checked = logAllApps,
                    onCheckedChange = onToggleLogAll,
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

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onOpenSimulator,
                border = BorderStroke(1.dp, colors.cardBorder),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Icon(
                    imageVector = SpendIcons.Terminal,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Test Parser", style = MaterialTheme.typography.labelMedium)
            }

            if (hasLogs) {
                OutlinedButton(
                    onClick = onCopyAllLogs,
                    border = BorderStroke(1.dp, colors.cardBorder),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = SpendIcons.Copy,
                        contentDescription = "Copy all logs",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("Copy", style = MaterialTheme.typography.labelMedium)
                }

                OutlinedButton(
                    onClick = onClearLogs,
                    border = BorderStroke(1.dp, colors.danger.copy(alpha = 0.45f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.danger),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = SpendIcons.Trash,
                        contentDescription = "Clear logs",
                        tint = colors.danger,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun DebugMetricChip(
    modifier: Modifier = Modifier,
    label: String,
    count: Int,
    tint: Color,
    container: Color
) {
    Surface(
        shape = RoundedCornerShape(SpendRadius.sm),
        color = container,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = tint
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DebugLogEntryCard(
    entry: ParsedDebugEntry,
    onCopyEntry: () -> Unit
) {
    val colors = SpendTheme.colors
    val (badgeTint, badgeBg) = when (entry.bucket) {
        DebugStatusFilter.SAVED -> colors.success to colors.successContainer
        DebugStatusFilter.QR_PROMPT -> colors.brandPrimary to colors.accentLavender
        DebugStatusFilter.FOREIGN -> colors.brandSecondary to colors.accentLavender
        DebugStatusFilter.DEDUP -> colors.warning to colors.warningContainer
        else -> colors.textSecondary to colors.surfaceSubtle
    }

    FintechSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(13.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Surface(
                    shape = RoundedCornerShape(SpendRadius.xs),
                    color = badgeBg
                ) {
                    Text(
                        text = entry.badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = badgeTint,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }

                Text(
                    text = entry.time,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = colors.textSecondary
                )

                Text(
                    text = entry.pkg,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = onCopyEntry,
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    imageVector = SpendIcons.Copy,
                    contentDescription = "Copy log entry",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(15.dp)
                )
            }
        }

        if (entry.title.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = entry.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary
            )
        }

        if (entry.body.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Surface(
                shape = RoundedCornerShape(SpendRadius.sm),
                color = colors.surfaceSubtle,
                border = BorderStroke(1.dp, colors.cardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = entry.body,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }
    }
}

/**
 * Dry-Run Notification Parser Simulator (tests TransactionParser without modifying stored records)
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ParserSimulatorSheet(onDismiss: () -> Unit) {
    val colors = SpendTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val samplePackages = listOf(
        "com.maybank2u.life" to "MAE",
        "com.samsung.android.spay" to "Samsung Pay",
        "com.shopeepay.my" to "ShopeePay",
        "my.com.tngdigital.ewallet" to "TNG",
        "com.cimb.cimbocto" to "CIMB",
        "com.justgodigital" to "JustGo",
        "com.google.android.apps.messaging" to "SMS"
    )

    var selectedPkg by remember { mutableStateOf("com.maybank2u.life") }
    var sampleTitle by remember { mutableStateOf("Scan & Pay") }
    var sampleBody by remember {
        mutableStateOf("Successful payment of RM 18.50 to ZUS COFFEE. REF: QR123456.")
    }

    val detectedForeign = remember(selectedPkg, sampleTitle, sampleBody) {
        TransactionParser.detectForeignCurrency(selectedPkg, sampleTitle, sampleBody)
    }
    val blindProvider = remember(selectedPkg, sampleTitle, sampleBody) {
        TransactionParser.detectBlindQrProvider(selectedPkg, sampleTitle, sampleBody)
    }
    val parsedPreview = remember(selectedPkg, sampleTitle, sampleBody) {
        TransactionParser.parse(selectedPkg, sampleTitle, sampleBody, System.currentTimeMillis())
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
                text = "Dry-Run Parser Tester",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary
            )
            Text(
                text = "Preview how Auto-Listener parses a notification string. Nothing is saved to your database.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary
            )

            Text(
                text = "Source App Package",
                style = MaterialTheme.typography.labelLarge,
                color = colors.textPrimary
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                samplePackages.forEach { (pkg, shortName) ->
                    val selected = selectedPkg == pkg
                    Surface(
                        shape = RoundedCornerShape(SpendRadius.pill),
                        color = if (selected) colors.brandPrimary else colors.surfaceSubtle,
                        border = BorderStroke(
                            1.dp,
                            if (selected) colors.brandPrimary else colors.cardBorder
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(SpendRadius.pill))
                            .clickable { selectedPkg = pkg }
                    ) {
                        Text(
                            text = shortName,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) colors.onBrandPrimary else colors.textPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            OutlinedTextField(
                value = sampleTitle,
                onValueChange = { sampleTitle = it },
                label = { Text("Notification Title") },
                singleLine = true,
                shape = RoundedCornerShape(SpendRadius.md),
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = sampleBody,
                onValueChange = { sampleBody = it },
                label = { Text("Notification Body Text") },
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(SpendRadius.md),
                modifier = Modifier.fillMaxWidth()
            )

            val simVisual = when {
                detectedForeign != null -> SimulatorPreviewVisual(
                    container = colors.accentLavender,
                    tint = colors.brandSecondary,
                    heading = "Foreign Currency Guard ($detectedForeign)",
                    details = "Logged to Debug Log as [FOREIGN-CCY:$detectedForeign] only — not saved as RM and not routed to Blind-QR prompt."
                )
                blindProvider != null -> SimulatorPreviewVisual(
                    container = colors.accentLavender,
                    tint = colors.brandPrimary,
                    heading = "Triggers Blind-QR Quick-Reply ($blindProvider)",
                    details = "Wallet hid the RM amount — Auto-Listener prompts you to enter RM inline."
                )
                parsedPreview != null -> SimulatorPreviewVisual(
                    container = colors.successContainer,
                    tint = colors.success,
                    heading = "Parsed: ${formatFintechMoney(parsedPreview.amount, masked = false)} • ${parsedPreview.merchant}",
                    details = "Category: ${parsedPreview.category} • Channel: ${parsedPreview.source}"
                )
                else -> SimulatorPreviewVisual(
                    container = colors.surfaceSubtle,
                    tint = colors.textSecondary,
                    heading = "Ignored / Skipped",
                    details = "Does not match a completed RM payment rule (or filtered as promo / OTP / top-up)."
                )
            }

            Surface(
                shape = RoundedCornerShape(SpendRadius.card),
                color = simVisual.container,
                border = BorderStroke(1.dp, colors.cardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = simVisual.heading,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = simVisual.tint
                    )
                    Text(
                        text = simVisual.details,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textPrimary
                    )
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
                Text(
                    text = "Done",
                    color = colors.onBrandPrimary,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
