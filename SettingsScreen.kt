package com.personal.spendtracker

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class CurrencyOption(
    val symbol: String,
    val name: String,
    val code: String
)

private val PresetCurrencies = listOf(
    CurrencyOption("RM", "Malaysian Ringgit (Default)", "MYR"),
    CurrencyOption("MYR", "Malaysian Ringgit (ISO Code)", "MYR"),
    CurrencyOption("S$", "Singapore Dollar", "SGD"),
    CurrencyOption("$", "US Dollar", "USD"),
    CurrencyOption("€", "Euro", "EUR"),
    CurrencyOption("£", "British Pound", "GBP"),
    CurrencyOption("Rp", "Indonesian Rupiah", "IDR"),
    CurrencyOption("฿", "Thai Baht", "THB"),
    CurrencyOption("¥", "Japanese Yen / Yuan", "JPY / CNY")
)

private val BackupReminderIntervals = listOf(3, 7, 14, 30)

private fun isSystemNotificationListenerEnabled(context: Context): Boolean {
    val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: ""
    return enabled.contains(context.packageName)
}

private fun isPostNotifGranted(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= 33) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    } else true
}

private fun launchNotificationListenerSettings(context: Context) {
    runCatching {
        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }
}

private fun launchAppNotificationChannelSettings(context: Context) {
    runCatching {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}

private fun readAppVersionSummary(context: Context): Pair<String, Long> {
    return runCatching {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val vName = info.versionName?.takeIf { it.isNotBlank() } ?: "1.0.0"
        val vCode = PackageInfoCompat.getLongVersionCode(info)
        vName to vCode
    }.getOrDefault("1.0.0" to 1L)
}

private fun formatShortDateTime(timestamp: Long, emptyText: String): String {
    if (timestamp <= 0L) return emptyText
    return SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US).format(Date(timestamp))
}

/**
 * Full-screen Settings dialog wrapper.
 */
@Composable
fun SettingsDialog(
    db: ExpenseDb,
    allTransactions: List<Expense>,
    categories: List<CategoryItem>,
    creditCards: List<CreditCardAccount>,
    resumeTick: Int = 0,
    onOpenListener: (ListenerTab) -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenBackupRestore: () -> Unit,
    onOpenCsvExport: () -> Unit,
    onOpenCategories: () -> Unit,
    onCardsChanged: () -> Unit = {},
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
            SettingsScreen(
                db = db,
                allTransactions = allTransactions,
                categories = categories,
                creditCards = creditCards,
                resumeTick = resumeTick,
                onOpenListener = onOpenListener,
                onOpenNotifications = onOpenNotifications,
                onOpenBackupRestore = onOpenBackupRestore,
                onOpenCsvExport = onOpenCsvExport,
                onOpenCategories = onOpenCategories,
                onCardsChanged = onCardsChanged,
                onClose = onDismiss
            )
        }
    }
}

/**
 * Organised Fintech Settings Screen.
 */
@Composable
fun SettingsScreen(
    db: ExpenseDb,
    allTransactions: List<Expense>,
    categories: List<CategoryItem>,
    creditCards: List<CreditCardAccount>,
    resumeTick: Int = 0,
    onOpenListener: (ListenerTab) -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenBackupRestore: () -> Unit,
    onOpenCsvExport: () -> Unit,
    onOpenCategories: () -> Unit,
    onCardsChanged: () -> Unit = {},
    onClose: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val colors = SpendTheme.colors
    val spacing = SpendTheme.spacing
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(context) {
        ThemePreferences.init(context)
        BackupPreferences.init(context)
        CsvExportPreferences.init(context)
        AppNotificationCenter.init(context)
    }

    var listenerOn by remember { mutableStateOf(isSystemNotificationListenerEnabled(context)) }
    var notifPermOn by remember { mutableStateOf(isPostNotifGranted(context)) }
    var logAllApps by remember { mutableStateOf(NotificationDebugLog.isLogAllEnabled(context)) }
    var debugLogCount by remember { mutableStateOf(NotificationDebugLog.getAll(context).size) }

    var showCurrencyDialog by remember { mutableStateOf(false) }
    var showReminderIntervalDialog by remember { mutableStateOf(false) }
    var showClearLogsDialog by remember { mutableStateOf(false) }
    var showLocalManageCards by remember { mutableStateOf(false) }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notifPermOn = granted
    }

    fun showToast(msg: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(resumeTick, LiveSync.revision, CardAccountsRegistry.revision) {
        listenerOn = isSystemNotificationListenerEnabled(context)
        notifPermOn = isPostNotifGranted(context)
        logAllApps = NotificationDebugLog.isLogAllEnabled(context)
        debugLogCount = NotificationDebugLog.getAll(context).size
    }

    val currentThemeMode = ThemePreferences.themeMode
    val currentCurrency = ThemePreferences.currencySymbol
    val amountsHidden = ThemePreferences.hideAmounts
    val unreadNotifications = AppNotificationCenter.unreadCount
    val (versionName, versionCode) = remember(context) { readAppVersionSummary(context) }

    val pinnedCount = remember(categories) { categories.count { it.pinned } }
    val currencyLabel = remember(currentCurrency) {
        val matched = PresetCurrencies.firstOrNull { it.symbol.equals(currentCurrency, ignoreCase = true) }
        if (matched != null) "${matched.code} (${matched.symbol})" else currentCurrency
    }

    fun syncNotificationsNow() {
        AppNotificationCenter.syncWithAppState(
            context = context,
            allTransactions = allTransactions,
            categories = categories,
            creditCards = creditCards,
            listenerOn = listenerOn,
            notifPermOn = notifPermOn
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
                            text = "Settings",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "Preferences, theme, listener & data vault",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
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
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item(key = "settings_hero") {
                    SettingsHeroOverviewCard(
                        listenerOn = listenerOn,
                        currencySymbol = currentCurrency,
                        themeMode = currentThemeMode,
                        txCount = allTransactions.size,
                        cardCount = creditCards.size
                    )
                }

                item(key = "section_appearance") {
                    SettingsSectionContainer(title = "Appearance") {
                        Text(
                            text = "Choose your preferred visual theme. Purple remains your primary brand accent across both themes.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        AppearanceModeSelectorRow(
                            selectedMode = currentThemeMode,
                            onSelectMode = { chosen ->
                                ThemePreferences.setMode(context, chosen)
                                val label = when (chosen) {
                                    AppThemeMode.LIGHT -> "Light mode active"
                                    AppThemeMode.DARK -> "Dark mode active"
                                    AppThemeMode.SYSTEM -> "Following Android system theme"
                                }
                                showToast(label)
                            }
                        )
                    }
                }

                item(key = "section_general") {
                    SettingsSectionContainer(title = "General Settings") {
                        SettingsActionRow(
                            icon = SpendIcons.Wallet,
                            iconTint = colors.brandPrimary,
                            iconContainer = colors.accentLavender,
                            title = "Display Currency",
                            subtitle = "Default MYR / RM • Formats totals, cards & charts",
                            trailingBadge = currencyLabel,
                            onClick = { showCurrencyDialog = true }
                        )

                        SettingsDivider()

                        SettingsToggleRow(
                            icon = if (amountsHidden) SpendIcons.EyeOff else SpendIcons.Eye,
                            iconTint = colors.brandSecondary,
                            iconContainer = colors.accentLavender,
                            title = "Hide Financial Amounts",
                            subtitle = "Mask currency totals and chart values ($currentCurrency ••••)",
                            checked = amountsHidden,
                            onCheckedChange = { desired ->
                                if (ThemePreferences.hideAmounts != desired) {
                                    ThemePreferences.toggleHideAmounts(context)
                                }
                            }
                        )

                        SettingsDivider()

                        SettingsActionRow(
                            icon = SpendIcons.CreditCard,
                            iconTint = colors.brandPrimary,
                            iconContainer = colors.surfaceSubtle,
                            title = "Credit Cards & Accounts",
                            subtitle = "${creditCards.size} ${if (creditCards.size == 1) "credit card" else "credit cards"} + ${CardAccountsRegistry.SAVINGS_QR_ACCOUNT}",
                            onClick = { showLocalManageCards = true }
                        )

                        SettingsDivider()

                        SettingsActionRow(
                            icon = SpendIcons.Grid,
                            iconTint = colors.brandSecondary,
                            iconContainer = colors.surfaceSubtle,
                            title = "Categories & Quick Pins",
                            subtitle = "${categories.size} categories • $pinnedCount pinned to payment alerts",
                            onClick = onOpenCategories
                        )
                    }
                }

                item(key = "section_auto_listener") {
                    SettingsSectionContainer(title = "Auto-Listener Settings") {
                        SettingsActionRow(
                            icon = SpendIcons.Radar,
                            iconTint = if (listenerOn) colors.success else colors.danger,
                            iconContainer = if (listenerOn) colors.successContainer else colors.dangerContainer,
                            title = "Auto-Listener Command Centre",
                            subtitle = if (listenerOn) {
                                "Active • Monitoring ${TransactionParser.allowedPackages.size} bank, wallet & bill apps"
                            } else {
                                "Inactive • Tap to inspect status and enable detection"
                            },
                            trailingBadge = if (listenerOn) "Active" else "Paused",
                            trailingBadgeColor = if (listenerOn) colors.success else colors.danger,
                            onClick = { onOpenListener(ListenerTab.OVERVIEW) }
                        )

                        SettingsDivider()

                        SettingsActionRow(
                            icon = SpendIcons.Sliders,
                            iconTint = colors.brandPrimary,
                            iconContainer = colors.surfaceSubtle,
                            title = "Android Notification Access",
                            subtitle = "Open system listener permission toggle",
                            onClick = { launchNotificationListenerSettings(context) }
                        )

                        SettingsDivider()

                        SettingsToggleRow(
                            icon = SpendIcons.Terminal,
                            iconTint = colors.brandSecondary,
                            iconContainer = colors.surfaceSubtle,
                            title = "Log All Non-SMS Apps",
                            subtitle = "Capture raw alerts from other apps for testing (SMS OTPs stay excluded)",
                            checked = logAllApps,
                            onCheckedChange = { enabled ->
                                logAllApps = enabled
                                NotificationDebugLog.setLogAllEnabled(context, enabled)
                                showToast(
                                    if (enabled) "Extended app diagnostic logging enabled"
                                    else "Logging monitored payment apps only"
                                )
                            }
                        )

                        SettingsDivider()

                        SettingsActionRow(
                            icon = SpendIcons.Notes,
                            iconTint = colors.brandPrimary,
                            iconContainer = colors.surfaceSubtle,
                            title = "Debug Log & Parser Simulator",
                            subtitle = "$debugLogCount recent diagnostic ${if (debugLogCount == 1) "entry" else "entries"}",
                            onClick = { onOpenListener(ListenerTab.DEBUG) }
                        )
                    }
                }

                item(key = "section_notifications") {
                    SettingsSectionContainer(title = "Notification Settings") {
                        SettingsActionRow(
                            icon = SpendIcons.Bell,
                            iconTint = colors.brandPrimary,
                            iconContainer = colors.accentLavender,
                            title = "Notification Centre",
                            subtitle = if (unreadNotifications > 0) {
                                "$unreadNotifications unread ${if (unreadNotifications == 1) "alert" else "alerts"} waiting"
                            } else {
                                "All alerts read • View recent detections & reminders"
                            },
                            trailingBadge = if (unreadNotifications > 0) unreadNotifications.toString() else null,
                            trailingBadgeColor = colors.danger,
                            onClick = onOpenNotifications
                        )

                        SettingsDivider()

                        SettingsActionRow(
                            icon = SpendIcons.Shield,
                            iconTint = if (notifPermOn) colors.success else colors.warning,
                            iconContainer = if (notifPermOn) colors.successContainer else colors.warningContainer,
                            title = "System Popup & Channel Settings",
                            subtitle = if (notifPermOn) {
                                "Allowed • Configure sound & popups for QR and logged alerts"
                            } else {
                                "Popups blocked • Tap to allow QR quick-reply & card prompts"
                            },
                            trailingBadge = if (notifPermOn) "Allowed" else "Allow",
                            trailingBadgeColor = if (notifPermOn) colors.success else colors.warning,
                            onClick = {
                                if (!notifPermOn && Build.VERSION.SDK_INT >= 33) {
                                    permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    launchAppNotificationChannelSettings(context)
                                }
                            }
                        )

                        SettingsDivider()

                        SettingsToggleRow(
                            icon = SpendIcons.Radar,
                            iconTint = colors.brandPrimary,
                            iconContainer = colors.surfaceSubtle,
                            title = "New Transaction Detected",
                            subtitle = "Record captured bank, card & QR payments in Notification Centre",
                            checked = AppNotificationCenter.transactionAlertsEnabled,
                            onCheckedChange = { enabled ->
                                AppNotificationCenter.setPreference(context, txAlerts = enabled)
                                syncNotificationsNow()
                            }
                        )

                        SettingsDivider()

                        SettingsToggleRow(
                            icon = SpendIcons.PieChart,
                            iconTint = colors.warning,
                            iconContainer = colors.warningContainer,
                            title = "Budget Threshold Alerts",
                            subtitle = "Warn when monthly category spending reaches 80% or 100%",
                            checked = AppNotificationCenter.budgetAlertsEnabled,
                            onCheckedChange = { enabled ->
                                AppNotificationCenter.setPreference(context, budgetAlerts = enabled)
                                syncNotificationsNow()
                            }
                        )

                        SettingsDivider()

                        SettingsToggleRow(
                            icon = SpendIcons.CloudUpload,
                            iconTint = colors.brandSecondary,
                            iconContainer = colors.surfaceSubtle,
                            title = "Backup Reminders",
                            subtitle = "Remind you when your local JSON backup becomes overdue",
                            checked = AppNotificationCenter.backupRemindersEnabled,
                            onCheckedChange = { enabled ->
                                AppNotificationCenter.setPreference(context, backupAlerts = enabled)
                                syncNotificationsNow()
                            }
                        )

                        if (AppNotificationCenter.backupRemindersEnabled) {
                            SettingsDivider()

                            SettingsActionRow(
                                icon = SpendIcons.Calendar,
                                iconTint = colors.brandPrimary,
                                iconContainer = colors.surfaceSubtle,
                                title = "Backup Reminder Frequency",
                                subtitle = "Prompt if no JSON backup is saved within this window",
                                trailingBadge = "Every ${AppNotificationCenter.backupReminderDays}d",
                                onClick = { showReminderIntervalDialog = true }
                            )
                        }

                        SettingsDivider()

                        SettingsToggleRow(
                            icon = SpendIcons.Info,
                            iconTint = colors.brandPrimary,
                            iconContainer = colors.surfaceSubtle,
                            title = "System Health Alerts",
                            subtitle = "Notify when Auto-Listener pauses or a card tap needs assignment",
                            checked = AppNotificationCenter.systemAlertsEnabled,
                            onCheckedChange = { enabled ->
                                AppNotificationCenter.setPreference(context, systemAlerts = enabled)
                                syncNotificationsNow()
                            }
                        )
                    }
                }

                item(key = "section_data_management") {
                    val lastBackupText = remember(
                        BackupPreferences.lastBackupAt,
                        BackupPreferences.lastBackupFileName
                    ) {
                        if (BackupPreferences.lastBackupAt <= 0L) {
                            "No backup exported yet • Tap to create JSON backup"
                        } else {
                            val dt = formatShortDateTime(BackupPreferences.lastBackupAt, "")
                            val file = BackupPreferences.lastBackupFileName.takeIf { it.isNotBlank() }
                            if (file != null) "Last: $dt ($file)" else "Last: $dt"
                        }
                    }

                    val lastCsvText = remember(
                        CsvExportPreferences.lastExportAt,
                        CsvExportPreferences.lastExportRowCount
                    ) {
                        if (CsvExportPreferences.lastExportAt <= 0L) {
                            "Filter by date, category & type and export .csv"
                        } else {
                            val dt = formatShortDateTime(CsvExportPreferences.lastExportAt, "")
                            "Last: $dt (${CsvExportPreferences.lastExportRowCount} rows)"
                        }
                    }

                    SettingsSectionContainer(title = "Data Management") {
                        SettingsActionRow(
                            icon = SpendIcons.CloudUpload,
                            iconTint = colors.brandPrimary,
                            iconContainer = colors.accentLavender,
                            title = "Backup & Restore",
                            subtitle = lastBackupText,
                            onClick = onOpenBackupRestore
                        )

                        SettingsDivider()

                        SettingsActionRow(
                            icon = SpendIcons.FileExport,
                            iconTint = colors.brandSecondary,
                            iconContainer = colors.surfaceSubtle,
                            title = "CSV Export",
                            subtitle = lastCsvText,
                            onClick = onOpenCsvExport
                        )

                        SettingsDivider()

                        SettingsActionRow(
                            icon = SpendIcons.Trash,
                            iconTint = if (debugLogCount > 0) colors.danger else colors.textSecondary,
                            iconContainer = if (debugLogCount > 0) colors.dangerContainer else colors.surfaceSubtle,
                            title = "Clear Diagnostic Debug Logs",
                            subtitle = if (debugLogCount > 0) {
                                "Remove $debugLogCount raw notification log ${if (debugLogCount == 1) "entry" else "entries"} (keeps all transactions)"
                            } else {
                                "Debug log is currently empty"
                            },
                            onClick = {
                                if (debugLogCount > 0) {
                                    showClearLogsDialog = true
                                } else {
                                    showToast("Debug log is already empty")
                                }
                            }
                        )
                    }
                }

                item(key = "section_about_app") {
                    AboutApplicationSectionCard(
                        versionName = versionName,
                        versionCode = versionCode
                    )
                }

                item(key = "settings_signature_footer") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "${AppBrand.NAME} • ${AppBrand.SINCE}",
                            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.4.sp),
                            fontWeight = FontWeight.Bold,
                            color = colors.brandPrimary,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = AppBrand.AUTHOR,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = colors.textSecondary,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }

    if (showCurrencyDialog) {
        CurrencySelectionDialog(
            currentSymbol = currentCurrency,
            onSelectCurrency = { chosenSymbol ->
                ThemePreferences.setCurrency(context, chosenSymbol)
                showCurrencyDialog = false
                showToast("Display currency set to $chosenSymbol")
            },
            onDismiss = { showCurrencyDialog = false }
        )
    }

    if (showReminderIntervalDialog) {
        AlertDialog(
            onDismissRequest = { showReminderIntervalDialog = false },
            containerColor = colors.surfaceCard,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text("Backup Reminder Interval") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Choose how often Notification Centre should remind you to save a fresh JSON backup:",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                    BackupReminderIntervals.forEach { days ->
                        val selected = AppNotificationCenter.backupReminderDays == days
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) colors.accentLavender else colors.surfaceSubtle,
                            border = BorderStroke(
                                1.dp,
                                if (selected) colors.brandPrimary else colors.cardBorder
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    AppNotificationCenter.setPreference(context, reminderDays = days)
                                    syncNotificationsNow()
                                    showReminderIntervalDialog = false
                                    showToast("Backup reminder set to every $days days")
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Every $days days",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) colors.brandPrimary else colors.textPrimary
                                )
                                if (selected) {
                                    Icon(
                                        imageVector = SpendIcons.Check,
                                        contentDescription = "Selected",
                                        tint = colors.brandPrimary,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showReminderIntervalDialog = false }) {
                    Text("Close")
                }
            }
        )
    }

    if (showClearLogsDialog) {
        AlertDialog(
            onDismissRequest = { showClearLogsDialog = false },
            containerColor = colors.surfaceCard,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text("Clear Diagnostic Logs?") },
            text = {
                Text(
                    "Remove $debugLogCount raw notification debug ${if (debugLogCount == 1) "entry" else "entries"}? Your saved transactions, categories, budgets, and credit cards are not affected."
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.dangerSolid,
                        contentColor = colors.onDangerSolid
                    ),
                    onClick = {
                        NotificationDebugLog.clear(context)
                        debugLogCount = 0
                        showClearLogsDialog = false
                        showToast("Diagnostic debug logs cleared")
                    }
                ) {
                    Text("Clear Logs", color = colors.onDangerSolid)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearLogsDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showLocalManageCards) {
        ManageCardsSheet(
            db = db,
            cards = creditCards,
            onCardsChanged = { msg ->
                onCardsChanged()
                showToast(msg)
            },
            onDismiss = { showLocalManageCards = false }
        )
    }
}

@Composable
private fun SettingsHeroOverviewCard(
    listenerOn: Boolean,
    currencySymbol: String,
    themeMode: AppThemeMode,
    txCount: Int,
    cardCount: Int
) {
    val colors = SpendTheme.colors
    val themeName = when (themeMode) {
        AppThemeMode.LIGHT -> "Light"
        AppThemeMode.DARK -> "Dark"
        AppThemeMode.SYSTEM -> "System"
    }

    FintechHeroCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            FintechStatusPill(
                label = if (listenerOn) "Auto-Listener Active" else "Listener Paused",
                active = listenerOn,
                onHeroBackground = true
            )

            KiraKiraLogoBadge(
                size = 44.dp,
                cornerRadius = 13.dp,
                borderOnHero = true
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = AppBrand.NAME,
                style = MaterialTheme.typography.headlineSmall.copy(letterSpacing = 1.4.sp),
                fontWeight = FontWeight.ExtraBold,
                color = colors.onHeroPrimary
            )
            Text(
                text = AppBrand.SINCE,
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.4.sp),
                color = colors.onHeroSecondary,
                modifier = Modifier.padding(bottom = 3.dp)
            )
        }

        Spacer(modifier = Modifier.height(3.dp))

        Text(
            text = "${AppBrand.AUTHOR} • Private On-Device Finance",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onHeroSecondary
        )

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SettingsHeroMiniPill(
                modifier = Modifier.weight(1f),
                label = "Currency",
                value = currencySymbol
            )
            SettingsHeroMiniPill(
                modifier = Modifier.weight(1f),
                label = "Theme",
                value = themeName
            )
            SettingsHeroMiniPill(
                modifier = Modifier.weight(1f),
                label = "Vault",
                value = "$txCount tx • $cardCount ${if (cardCount == 1) "card" else "cards"}"
            )
        }
    }
}

@Composable
private fun SettingsHeroMiniPill(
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
private fun SettingsSectionContainer(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = SpendTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title.uppercase(Locale.US),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = colors.textSecondary,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        FintechSurfaceCard(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            content = content
        )
    }
}

@Composable
private fun AppearanceModeSelectorRow(
    selectedMode: AppThemeMode,
    onSelectMode: (AppThemeMode) -> Unit
) {
    val colors = SpendTheme.colors
    val options = listOf(
        Triple(AppThemeMode.LIGHT, "Light Mode", SpendIcons.Sun),
        Triple(AppThemeMode.DARK, "Dark Mode", SpendIcons.Moon),
        Triple(AppThemeMode.SYSTEM, "System", SpendIcons.Sliders)
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { (mode, label, icon) ->
            val selected = selectedMode == mode
            val previewBg = when (mode) {
                AppThemeMode.LIGHT -> Color(0xFFF7F5FC)
                AppThemeMode.DARK -> Color(0xFF140F24)
                AppThemeMode.SYSTEM -> colors.surfaceCard
            }
            val previewBorder = when (mode) {
                AppThemeMode.LIGHT -> Color(0xFFE0D7F5)
                AppThemeMode.DARK -> Color(0xFF382C5A)
                AppThemeMode.SYSTEM -> colors.cardBorder
            }
            val previewIconTint = when (mode) {
                AppThemeMode.LIGHT -> BrandPalette.DeepPurple
                AppThemeMode.DARK -> Color(0xFFB392FF)
                AppThemeMode.SYSTEM -> colors.brandPrimary
            }

            Surface(
                shape = RoundedCornerShape(SpendRadius.md),
                color = if (selected) colors.accentLavender else colors.surfaceSubtle,
                border = BorderStroke(
                    width = if (selected) 1.6.dp else 1.dp,
                    color = if (selected) colors.brandPrimary else colors.cardBorder
                ),
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(SpendRadius.md))
                    .clickable { onSelectMode(mode) }
            ) {
                Column(
                    modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(previewBg)
                            .border(1.dp, previewBorder, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = label,
                            tint = previewIconTint,
                            modifier = Modifier.size(19.dp)
                        )
                    }

                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) colors.brandPrimary else colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsActionRow(
    icon: ImageVector,
    iconTint: Color,
    iconContainer: Color,
    title: String,
    subtitle: String,
    trailingBadge: String? = null,
    trailingBadgeColor: Color? = null,
    onClick: () -> Unit
) {
    val colors = SpendTheme.colors
    val resolvedBadgeColor = trailingBadgeColor ?: colors.brandPrimary
    val badgeBgAlpha = if (colors.isDark) 0.22f else 0.14f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(SpendRadius.sm))
            .clickable { onClick() }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(iconContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(19.dp)
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (trailingBadge != null) {
            Surface(
                shape = RoundedCornerShape(SpendRadius.pill),
                color = resolvedBadgeColor.copy(alpha = badgeBgAlpha)
            ) {
                Text(
                    text = trailingBadge,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = resolvedBadgeColor,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }
        }

        Icon(
            imageVector = SpendIcons.ChevronRight,
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier.size(17.dp)
        )
    }
}

@Composable
private fun SettingsToggleRow(
    icon: ImageVector,
    iconTint: Color,
    iconContainer: Color,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = SpendTheme.colors

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(SpendRadius.sm))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(iconContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(19.dp)
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.onBrandPrimary,
                checkedTrackColor = colors.brandPrimary,
                uncheckedThumbColor = colors.textSecondary,
                uncheckedTrackColor = colors.surfaceSubtle,
                uncheckedBorderColor = colors.cardBorder
            )
        )
    }
}

@Composable
private fun SettingsDivider() {
    val colors = SpendTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .height(1.dp)
            .background(colors.divider)
    )
}

@Composable
private fun AboutApplicationSectionCard(
    versionName: String,
    versionCode: Long
) {
    val colors = SpendTheme.colors

    SettingsSectionContainer(title = "About Application") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            KiraKiraLogoBadge(
                size = 52.dp,
                cornerRadius = 15.dp
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Text(
                        text = AppBrand.NAME,
                        style = MaterialTheme.typography.titleMedium.copy(letterSpacing = 1.2.sp),
                        fontWeight = FontWeight.ExtraBold,
                        color = colors.textPrimary
                    )
                    Surface(
                        shape = RoundedCornerShape(SpendRadius.pill),
                        color = colors.accentLavender
                    ) {
                        Text(
                            text = AppBrand.SINCE,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.brandPrimary,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }

                Text(
                    text = AppBrand.AUTHOR,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.brandSecondary
                )

                Text(
                    text = "Version $versionName (Build $versionCode)",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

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
                AboutInfoRow("Created By", AppBrand.CREATOR_NAME)
                AboutInfoRow("Established", "Since 2027")
                AboutInfoRow("Package", "com.personal.spendtracker", monospace = true)
                AboutInfoRow("Database Schema", "SQLite Local Vault • v5")
                AboutInfoRow("Backup & CSV", "JSON Merge v1 • CSV Standard")
                AboutInfoRow("Privacy Model", "Offline On-Device • No Cloud or Ads")
                AboutInfoRow("SMS Protection", "RM0 Bills Only • OTPs Excluded")
            }
        }
    }
}

@Composable
private fun AboutInfoRow(
    label: String,
    value: String,
    monospace: Boolean = false
) {
    val colors = SpendTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.SansSerif,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun CurrencySelectionDialog(
    currentSymbol: String,
    onSelectCurrency: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = SpendTheme.colors
    var customInput by remember(currentSymbol) {
        val isPreset = PresetCurrencies.any { it.symbol.equals(currentSymbol, ignoreCase = true) }
        mutableStateOf(if (isPreset) "" else currentSymbol)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceCard,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        title = { Text("Currency Settings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Default is Malaysian Ringgit (RM). Auto-Listener continues capturing RM / MYR bank and wallet alerts automatically.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )

                LazyColumn(
                    modifier = Modifier.heightIn(max = 250.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(PresetCurrencies, key = { it.symbol }) { opt ->
                        val selected = currentSymbol.equals(opt.symbol, ignoreCase = true)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) colors.accentLavender else colors.surfaceSubtle,
                            border = BorderStroke(
                                1.dp,
                                if (selected) colors.brandPrimary else colors.cardBorder
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectCurrency(opt.symbol) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${opt.name} (${opt.symbol})",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) colors.brandPrimary else colors.textPrimary
                                    )
                                    Text(
                                        text = opt.code,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textSecondary
                                    )
                                }
                                if (selected) {
                                    Icon(
                                        imageVector = SpendIcons.Check,
                                        contentDescription = "Selected",
                                        tint = colors.brandPrimary,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = customInput,
                        onValueChange = { if (it.length <= 6) customInput = it },
                        label = { Text("Custom symbol (e.g. AUD)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        enabled = customInput.trim().isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.brandPrimary,
                            contentColor = colors.onBrandPrimary
                        ),
                        onClick = { onSelectCurrency(customInput.trim()) }
                    ) {
                        Text("Apply")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
        dismissButton = {
            if (!currentSymbol.equals("RM", ignoreCase = true)) {
                TextButton(onClick = { onSelectCurrency("RM") }) {
                    Text("Reset to RM")
                }
            }
        }
    )
}
