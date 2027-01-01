package com.personal.spendtracker

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import java.time.YearMonth
import java.util.Locale

enum class AppTab(val label: String) {
    HOME("Home"),
    REPORTS("Reports"),
    NOTIFICATIONS("Notifications"),
    SETTINGS("Settings");

    fun icon(): ImageVector = when (this) {
        HOME -> SpendIcons.Home
        REPORTS -> SpendIcons.BarChart
        NOTIFICATIONS -> SpendIcons.Bell
        SETTINGS -> SpendIcons.Settings
    }
}

private fun isNotificationListenerActive(context: Context): Boolean {
    val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: ""
    return enabled.contains(context.packageName)
}

private fun isPostNotificationGranted(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= 33) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    } else true
}

/**
 * Modern 4-Tab Fintech Bottom Navigation Bar (Home, Reports, Notifications, Settings).
 */
@Composable
fun FintechBottomNavBar(
    selectedTab: AppTab,
    unreadNotifications: Int,
    onSelectTab: (AppTab) -> Unit
) {
    val colors = SpendTheme.colors

    Surface(
        color = colors.surfaceCard,
        shadowElevation = if (colors.isDark) 0.dp else 8.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(colors.cardBorder)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .height(66.dp)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AppTab.values().forEach { tab ->
                    val selected = selectedTab == tab
                    val pillColor by animateColorAsState(
                        targetValue = if (selected) colors.accentLavender else Color.Transparent,
                        animationSpec = tween(durationMillis = 180),
                        label = "nav_pill_bg"
                    )
                    val contentColor by animateColorAsState(
                        targetValue = if (selected) colors.brandPrimary else colors.textSecondary,
                        animationSpec = tween(durationMillis = 180),
                        label = "nav_content_tint"
                    )
                    val interactionSource = remember { MutableInteractionSource() }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(
                                interactionSource = interactionSource,
                                indication = null
                            ) { onSelectTab(tab) }
                            .padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(56.dp)
                                .height(30.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(SpendRadius.pill))
                                    .background(pillColor),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = tab.icon(),
                                    contentDescription = tab.label,
                                    tint = contentColor,
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            if (tab == AppTab.NOTIFICATIONS && unreadNotifications > 0) {
                                Surface(
                                    shape = RoundedCornerShape(SpendRadius.pill),
                                    color = colors.danger,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = (-2).dp, y = (-2).dp)
                                ) {
                                    Text(
                                        text = if (unreadNotifications > 9) {
                                            "9+"
                                        } else {
                                            unreadNotifications.toString()
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(3.dp))

                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/**
 * Root Application Shell hosting the 4 Bottom Navigation tabs, persistent (+) FAB,
 * and shared modal workflows.
 */
@Composable
fun AppNavigationShell(
    db: ExpenseDb,
    resumeTick: Int,
    initialPickCategoryExpenseId: Long = -1L,
    initialPickCardExpenseId: Long = -1L,
    onConsumeDeepLinkIds: () -> Unit = {}
) {
    val context = LocalContext.current
    val colors = SpendTheme.colors
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val homeListState = rememberLazyListState()

    LaunchedEffect(context) {
        BackupPreferences.init(context)
        CsvExportPreferences.init(context)
        AppNotificationCenter.init(context)
    }

    var selectedTab by remember { mutableStateOf(AppTab.HOME) }

    var expenses by remember { mutableStateOf(db.getAll()) }
    var categories by remember { mutableStateOf(db.getCategories()) }
    var creditCards by remember { mutableStateOf(CardAccountsRegistry.getCards(context)) }

    // Preserved Home Dashboard filter & period states across tab switches
    var selectedFilter by remember { mutableStateOf("All") }
    var filterState by remember { mutableStateOf(TransactionFilterState()) }
    var monthOffset by remember { mutableStateOf<Int?>(0) }

    var listenerOn by remember { mutableStateOf(isNotificationListenerActive(context)) }
    var notifPermOn by remember { mutableStateOf(isPostNotificationGranted(context)) }

    // Global modal & sheet states accessible from any tab
    var showAddTransaction by remember { mutableStateOf(false) }
    var showFilterSheet by remember { mutableStateOf(false) }
    var showCategoriesDialog by remember { mutableStateOf(false) }
    var showManageCardsSheet by remember { mutableStateOf(false) }
    var showBackupRestoreDialog by remember { mutableStateOf(false) }
    var showCsvExportDialog by remember { mutableStateOf(false) }
    var listenerDialogTab by remember { mutableStateOf<ListenerTab?>(null) }

    var fullEditExpense by remember { mutableStateOf<Expense?>(null) }
    var pendingDeleteExpense by remember { mutableStateOf<Expense?>(null) }
    var pickingCardExpense by remember { mutableStateOf<Expense?>(null) }
    var quickCategorizeExpense by remember { mutableStateOf<Expense?>(null) }

    // Return to Home tab on system Back when browsing Reports, Notifications, or Settings
    BackHandler(enabled = selectedTab != AppTab.HOME) {
        selectedTab = AppTab.HOME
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

    LaunchedEffect(Unit) {
        if (!notifPermOn && Build.VERSION.SDK_INT >= 33) {
            permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Handle system notification deep links ("Logged RM..." or "Which card did you use?")
    LaunchedEffect(initialPickCategoryExpenseId, initialPickCardExpenseId) {
        var consumed = false
        if (initialPickCardExpenseId > 0L) {
            pickingCardExpense = db.getExpenseById(initialPickCardExpenseId)
            consumed = true
        }
        if (initialPickCategoryExpenseId > 0L) {
            quickCategorizeExpense = db.getExpenseById(initialPickCategoryExpenseId)
            consumed = true
        }
        if (consumed) {
            onConsumeDeepLinkIds()
        }
    }

    LaunchedEffect(resumeTick, LiveSync.revision, CardAccountsRegistry.revision) {
        expenses = db.getAll()
        categories = db.getCategories()
        creditCards = CardAccountsRegistry.getCards(context)
        if (selectedFilter != "All" && categories.none { it.name.equals(selectedFilter, true) }) {
            selectedFilter = "All"
        }
        listenerOn = isNotificationListenerActive(context)
        notifPermOn = isPostNotificationGranted(context)
    }

    // Keep Notification Centre alerts synchronized across all tabs
    LaunchedEffect(
        expenses,
        categories,
        creditCards,
        listenerOn,
        notifPermOn,
        BackupPreferences.lastBackupAt
    ) {
        AppNotificationCenter.syncWithAppState(
            context = context,
            allTransactions = expenses,
            categories = categories,
            creditCards = creditCards,
            listenerOn = listenerOn,
            notifPermOn = notifPermOn
        )
    }

    val currentMonth = remember(resumeTick) { YearMonth.now() }
    val month = monthOffset?.let { currentMonth.plusMonths(it.toLong()) }
    val unreadNotifications = AppNotificationCenter.unreadCount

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

    val chartTransactions = remember(expenses, creditCards) {
        expenses.filter { it.isIncome || it.isSpendingRecord(creditCards) }
    }

    fun handleCardsListUpdated() {
        val updatedCards = CardAccountsRegistry.getCards(context)
        creditCards = updatedCards
        val activeMethod = filterState.paymentMethod
        if (!activeMethod.equals("All", ignoreCase = true) &&
            !activeMethod.equals(ACCOUNT_FILTER_TOTAL_CARD_AND_QR, ignoreCase = true) &&
            !activeMethod.equals(CardAccountsRegistry.SAVINGS_QR_ACCOUNT, ignoreCase = true) &&
            updatedCards.none { it.name.equals(activeMethod, ignoreCase = true) } &&
            expenses.none { it.resolvedPaymentMethod().equals(activeMethod, ignoreCase = true) }
        ) {
            filterState = filterState.copy(paymentMethod = "All")
        }
    }

    Scaffold(
        containerColor = colors.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            FintechBottomNavBar(
                selectedTab = selectedTab,
                unreadNotifications = unreadNotifications,
                onSelectTab = { tapped ->
                    if (tapped == selectedTab && tapped == AppTab.HOME) {
                        scope.launch { homeListState.animateScrollToItem(0) }
                    } else {
                        selectedTab = tapped
                    }
                }
            )
        },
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
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
        ) {
            Crossfade(
                targetState = selectedTab,
                animationSpec = tween(durationMillis = 180),
                label = "main_tab_crossfade"
            ) { tab ->
                when (tab) {
                    AppTab.HOME -> {
                        HomeTabContent(
                            expenses = expenses,
                            categories = categories,
                            creditCards = creditCards,
                            filterChipNames = filterChipNames,
                            selectedFilter = selectedFilter,
                            filterState = filterState,
                            month = month,
                            currentMonth = currentMonth,
                            monthOffset = monthOffset,
                            listenerOn = listenerOn,
                            notifPermOn = notifPermOn,
                            listState = homeListState,
                            onChangeMonthOffset = { nextOffset ->
                                filterState = filterState.copy(
                                    datePreset = DateRangePreset.SELECTED_PERIOD,
                                    customStartDate = null,
                                    customEndDate = null
                                )
                                monthOffset = nextOffset
                            },
                            onChangeCategoryFilter = { selectedFilter = it },
                            onChangeFilterState = { filterState = it },
                            onResetAllFilters = {
                                selectedFilter = "All"
                                filterState = TransactionFilterState()
                            },
                            onRequestNotifPermission = {
                                if (Build.VERSION.SDK_INT >= 33) {
                                    permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            onOpenFilterSheet = { showFilterSheet = true },
                            onOpenAddTransaction = { showAddTransaction = true },
                            onOpenQuickCategorize = { quickCategorizeExpense = it },
                            onOpenFullEdit = { fullEditExpense = it },
                            onOpenPickCard = { pickingCardExpense = it },
                            onOpenDelete = { pendingDeleteExpense = it },
                            onOpenManageCards = { showManageCardsSheet = true },
                            onOpenListener = { tabToOpen -> listenerDialogTab = tabToOpen },
                            onOpenCategories = { showCategoriesDialog = true },
                            onOpenReportsTab = { selectedTab = AppTab.REPORTS },
                            onOpenBackupRestore = { showBackupRestoreDialog = true },
                            onOpenCsvExport = { showCsvExportDialog = true }
                        )
                    }

                    AppTab.REPORTS -> {
                        BudgetAnalyticsScreen(
                            db = db,
                            allTransactions = chartTransactions,
                            categories = categories,
                            initialMonth = month ?: currentMonth,
                            onClose = null
                        )
                    }

                    AppTab.NOTIFICATIONS -> {
                        NotificationCentreScreen(
                            onOpenTransaction = { expenseId ->
                                fullEditExpense = db.getExpenseById(expenseId)
                            },
                            onPickCardForTransaction = { expenseId ->
                                pickingCardExpense = db.getExpenseById(expenseId)
                            },
                            onOpenBudgets = { selectedTab = AppTab.REPORTS },
                            onOpenBackup = { showBackupRestoreDialog = true },
                            onOpenListener = { listenerDialogTab = ListenerTab.OVERVIEW },
                            onClose = null
                        )
                    }

                    AppTab.SETTINGS -> {
                        SettingsScreen(
                            db = db,
                            allTransactions = expenses,
                            categories = categories,
                            creditCards = creditCards,
                            resumeTick = resumeTick,
                            onOpenListener = { tabToOpen -> listenerDialogTab = tabToOpen },
                            onOpenNotifications = { selectedTab = AppTab.NOTIFICATIONS },
                            onOpenBackupRestore = { showBackupRestoreDialog = true },
                            onOpenCsvExport = { showCsvExportDialog = true },
                            onOpenCategories = { showCategoriesDialog = true },
                            onCardsChanged = { handleCardsListUpdated() },
                            onClose = null
                        )
                    }
                }
            }
        }
    }

    // Shared Modal Workflows Accessible Across Tabs
    if (showAddTransaction) {
        val defaultCat = if (selectedTab == AppTab.HOME) selectedFilter else "Food"
        val defaultMethod = if (selectedTab == AppTab.HOME) {
            filterState.paymentMethod
        } else {
            CardAccountsRegistry.SAVINGS_QR_ACCOUNT
        }

        TransactionEditorDialog(
            db = db,
            categories = categories,
            allExpenses = expenses,
            existingTransaction = null,
            defaultCategory = defaultCat,
            defaultPaymentMethod = defaultMethod,
            onSaved = { saved ->
                val savedMonth = monthOf(saved.timestamp)
                if (monthOffset != null && month != savedMonth &&
                    filterState.datePreset == DateRangePreset.SELECTED_PERIOD
                ) {
                    val monthsDiff = (savedMonth.year - currentMonth.year) * 12 +
                        (savedMonth.monthValue - currentMonth.monthValue)
                    monthOffset = monthsDiff
                }
                if (!saved.isIncome) {
                    AppNotificationCenter.checkAndRecordBudgetAlert(context, db, saved.category)
                }
                showMessage(if (saved.isIncome) "Income saved" else "Expense saved")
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
            onSaved = { updated ->
                if (!updated.isIncome) {
                    AppNotificationCenter.checkAndRecordBudgetAlert(context, db, updated.category)
                }
                showMessage("Transaction updated")
            },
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
                        val restorePkg = if (target.pkg == "manual" &&
                            target.source.contains("QR", ignoreCase = true)
                        ) {
                            "manual_restored"
                        } else {
                            target.pkg
                        }
                        db.insertIfNotDuplicate(
                            target.copy(id = 0, pkg = restorePkg),
                            bypassDedup = true
                        )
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

    if (showManageCardsSheet) {
        ManageCardsSheet(
            db = db,
            cards = creditCards,
            onCardsChanged = { msg ->
                handleCardsListUpdated()
                showMessage(msg)
            },
            onDismiss = { showManageCardsSheet = false }
        )
    }

    if (showBackupRestoreDialog) {
        BackupRestoreDialog(
            db = db,
            allTransactions = expenses,
            categories = categories,
            creditCards = creditCards,
            onDataRestored = { _, _ ->
                expenses = db.getAll()
                categories = db.getCategories()
                creditCards = CardAccountsRegistry.getCards(context)
            },
            onDismiss = { showBackupRestoreDialog = false }
        )
    }

    if (showCsvExportDialog) {
        CsvExportDialog(
            allTransactions = expenses,
            categories = categories,
            initialMonth = month,
            onDismiss = { showCsvExportDialog = false }
        )
    }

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
