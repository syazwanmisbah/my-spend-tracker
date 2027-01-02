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
import androidx.compose.foundation.shape.CircleShape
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
    TRAVEL("Travel"),
    REPORTS("Reports"),
    NOTIFICATIONS("Alerts"),
    SETTINGS("Settings");

    fun icon(): ImageVector = when (this) {
        HOME -> SpendIcons.Home
        TRAVEL -> SpendIcons.Plane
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
 * Adaptive Fintech Bottom Navigation Bar:
 * Shows 4 tabs (Home, Reports, Alerts, Settings) normally, and shows the Travel tab
 * in the bottom bar only while a trip is active.
 */
@Composable
fun FintechBottomNavBar(
    selectedTab: AppTab,
    unreadNotifications: Int,
    hasActiveTrip: Boolean,
    onSelectTab: (AppTab) -> Unit
) {
    val colors = SpendTheme.colors
    val visibleTabs = remember(hasActiveTrip) {
        if (hasActiveTrip) {
            AppTab.values().toList()
        } else {
            AppTab.values().filter { it != AppTab.TRAVEL }
        }
    }
    val pillWidth = if (visibleTabs.size <= 4) 56.dp else 48.dp
    val rowPadding = if (visibleTabs.size <= 4) 6.dp else 4.dp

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
                    .padding(horizontal = rowPadding),
                verticalAlignment = Alignment.CenterVertically
            ) {
                visibleTabs.forEach { tab ->
                    val selected = selectedTab == tab
                    val pillColor by animateColorAsState(
                        targetValue = if (selected) colors.accentLavender else Color.Transparent,
                        animationSpec = tween(durationMillis = 180)
                    )
                    val contentColor by animateColorAsState(
                        targetValue = if (selected) colors.brandPrimary else colors.textSecondary,
                        animationSpec = tween(durationMillis = 180)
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
                                .width(pillWidth)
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

                            if (tab == AppTab.TRAVEL && hasActiveTrip) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .align(Alignment.TopEnd)
                                        .offset(x = (-3).dp, y = (-1).dp)
                                        .clip(CircleShape)
                                        .background(colors.surfaceCard)
                                        .padding(1.5.dp)
                                        .clip(CircleShape)
                                        .background(colors.success)
                                )
                            }

                            if (tab == AppTab.NOTIFICATIONS && unreadNotifications > 0) {
                                Surface(
                                    shape = RoundedCornerShape(SpendRadius.pill),
                                    color = colors.dangerSolid,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = (-1).dp, y = (-2).dp)
                                ) {
                                    Text(
                                        text = if (unreadNotifications > 9) {
                                            "9+"
                                        } else {
                                            unreadNotifications.toString()
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.onDangerSolid,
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
 * Root Application Shell hosting the Bottom Navigation tabs, persistent (+) FAB,
 * Travel Mode & Group Split state, and shared modal workflows.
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
    var trips by remember { mutableStateOf(db.getTrips()) }
    var tripMembers by remember { mutableStateOf(db.getAllTripMembers()) }
    var meExpenseSplits by remember { mutableStateOf(db.getAllTripExpenseSplits()) }
    var friendExpenses by remember { mutableStateOf(db.getAllTripFriendExpenses()) }
    var tripSettlements by remember { mutableStateOf(db.getAllTripSettlements()) }
    var categories by remember { mutableStateOf(db.getCategories()) }
    var creditCards by remember { mutableStateOf(CardAccountsRegistry.getCards(context)) }

    var selectedFilter by remember { mutableStateOf("All") }
    var filterState by remember { mutableStateOf(TransactionFilterState()) }
    var monthOffset by remember { mutableStateOf<Int?>(0) }

    var listenerOn by remember { mutableStateOf(isNotificationListenerActive(context)) }
    var notifPermOn by remember { mutableStateOf(isPostNotificationGranted(context)) }

    var showAddTransaction by remember { mutableStateOf(false) }
    var addTransactionDefaultTripId by remember { mutableStateOf<Long?>(null) }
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
    var movingTripExpense by remember { mutableStateOf<Expense?>(null) }

    // Phone Back button returns from Travel (or any non-Home tab) directly to Home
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

    fun reloadAllDbState() {
        expenses = db.getAll()
        trips = db.getTrips()
        tripMembers = db.getAllTripMembers()
        meExpenseSplits = db.getAllTripExpenseSplits()
        friendExpenses = db.getAllTripFriendExpenses()
        tripSettlements = db.getAllTripSettlements()
        categories = db.getCategories()
        creditCards = CardAccountsRegistry.getCards(context)
    }

    LaunchedEffect(Unit) {
        if (!notifPermOn && Build.VERSION.SDK_INT >= 33) {
            permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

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
        reloadAllDbState()
        if (selectedFilter != "All" && categories.none { it.name.equals(selectedFilter, true) }) {
            selectedFilter = "All"
        }
        listenerOn = isNotificationListenerActive(context)
        notifPermOn = isPostNotificationGranted(context)
    }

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

    val activeTrip = remember(trips) { trips.firstOrNull { it.isActive } }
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
        expenses.filter { !it.isTripRecord }.forEach { exp ->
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

    // Everyday-only transactions for Reports & Monthly Category Budgets
    val chartTransactions = remember(expenses, creditCards) {
        expenses.filter { !it.isTripRecord && (it.isIncome || it.isEverydaySpendingRecord(creditCards)) }
    }

    fun handleCardsListUpdated() {
        val updatedCards = CardAccountsRegistry.getCards(context)
        creditCards = updatedCards
        val activeMethod = filterState.paymentMethod
        if (!activeMethod.equals("All", ignoreCase = true) &&
            !activeMethod.equals(ACCOUNT_FILTER_TOTAL_CARD_AND_QR, ignoreCase = true) &&
            !activeMethod.equals(CardAccountsRegistry.SAVINGS_QR_ACCOUNT, ignoreCase = true) &&
            updatedCards.none { it.name.equals(activeMethod, ignoreCase = true) } &&
            expenses.none { !it.isTripRecord && it.resolvedPaymentMethod().equals(activeMethod, ignoreCase = true) }
        ) {
            filterState = filterState.copy(paymentMethod = "All")
        }
    }

    Scaffold(
        containerColor = colors.background,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    shape = RoundedCornerShape(SpendRadius.md),
                    containerColor = if (colors.isDark) Color(0xFF2A2145) else BrandPalette.LightTextPrimary,
                    contentColor = Color.White,
                    actionColor = if (colors.isDark) colors.brandPrimary else BrandPalette.Lavender
                )
            }
        },
        bottomBar = {
            FintechBottomNavBar(
                selectedTab = selectedTab,
                unreadNotifications = unreadNotifications,
                hasActiveTrip = activeTrip != null,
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
                onClick = {
                    addTransactionDefaultTripId = null
                    showAddTransaction = true
                },
                shape = RoundedCornerShape(18.dp),
                containerColor = colors.brandPrimary,
                contentColor = colors.onBrandPrimary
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
        ) {
            Crossfade(
                targetState = selectedTab,
                animationSpec = tween(durationMillis = 180)
            ) { tab ->
                when (tab) {
                    AppTab.HOME -> {
                        HomeTabContent(
                            expenses = expenses,
                            categories = categories,
                            creditCards = creditCards,
                            activeTrip = activeTrip,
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
                            onOpenAddTransaction = {
                                addTransactionDefaultTripId = null
                                showAddTransaction = true
                            },
                            onOpenQuickCategorize = { quickCategorizeExpense = it },
                            onOpenFullEdit = { fullEditExpense = it },
                            onOpenPickCard = { pickingCardExpense = it },
                            onOpenMoveToTrip = { movingTripExpense = it },
                            onOpenDelete = { pendingDeleteExpense = it },
                            onOpenManageCards = { showManageCardsSheet = true },
                            onOpenTravelTab = { selectedTab = AppTab.TRAVEL },
                            onStopActiveTrip = {
                                if (activeTrip != null) {
                                    db.setActiveTrip(activeTrip.id, active = false)
                                    showMessage("Travel Mode stopped for '${activeTrip.name}'")
                                }
                            },
                            onOpenListener = { tabToOpen -> listenerDialogTab = tabToOpen },
                            onOpenCategories = { showCategoriesDialog = true },
                            onOpenReportsTab = { selectedTab = AppTab.REPORTS },
                            onOpenBackupRestore = { showBackupRestoreDialog = true },
                            onOpenCsvExport = { showCsvExportDialog = true }
                        )
                    }

                    AppTab.TRAVEL -> {
                        TravelScreen(
                            db = db,
                            trips = trips,
                            allTransactions = expenses,
                            creditCards = creditCards,
                            categories = categories,
                            allTripMembers = tripMembers,
                            allMeSplits = meExpenseSplits,
                            allFriendExpenses = friendExpenses,
                            allTripSettlements = tripSettlements,
                            onBackToHome = if (activeTrip == null) {
                                { selectedTab = AppTab.HOME }
                            } else {
                                null
                            },
                            onOpenAddForTrip = { targetTrip ->
                                addTransactionDefaultTripId = targetTrip.id
                                showAddTransaction = true
                            },
                            onOpenEditTransaction = { fullEditExpense = it },
                            onOpenQuickCategorize = { quickCategorizeExpense = it },
                            onOpenPickCard = { pickingCardExpense = it },
                            onOpenMoveTransaction = { movingTripExpense = it },
                            onOpenDeleteTransaction = { pendingDeleteExpense = it },
                            onOpenManageCards = { showManageCardsSheet = true },
                            onShowMessage = { showMessage(it) }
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
            trips = trips,
            existingTransaction = null,
            defaultCategory = defaultCat,
            defaultPaymentMethod = defaultMethod,
            defaultTripId = addTransactionDefaultTripId,
            onSaved = { saved ->
                if (!saved.isTripRecord) {
                    val savedMonth = monthOf(saved.timestamp)
                    if (monthOffset != null && month != savedMonth &&
                        filterState.datePreset == DateRangePreset.SELECTED_PERIOD
                    ) {
                        val monthsDiff = (savedMonth.year - currentMonth.year) * 12 +
                            (savedMonth.monthValue - currentMonth.monthValue)
                        monthOffset = monthsDiff
                    }
                }
                if (!saved.isIncome && !saved.isTripRecord) {
                    AppNotificationCenter.checkAndRecordBudgetAlert(context, db, saved.category)
                }
                val tripDest = saved.tripId?.let { tid -> trips.firstOrNull { it.id == tid }?.name }
                showMessage(
                    when {
                        saved.isIncome -> "Income saved"
                        tripDest != null -> "Saved to '$tripDest'"
                        else -> "Expense saved"
                    }
                )
            },
            onDismiss = {
                showAddTransaction = false
                addTransactionDefaultTripId = null
            }
        )
    }

    fullEditExpense?.let { target ->
        TransactionEditorDialog(
            db = db,
            categories = categories,
            allExpenses = expenses,
            trips = trips,
            existingTransaction = target,
            onRequestDelete = { itemToDelete -> pendingDeleteExpense = itemToDelete },
            onSaved = { updated ->
                if (!updated.isIncome && !updated.isTripRecord) {
                    AppNotificationCenter.checkAndRecordBudgetAlert(context, db, updated.category)
                }
                showMessage("Transaction updated")
            },
            onDismiss = { fullEditExpense = null }
        )
    }

    movingTripExpense?.let { target ->
        MoveToTripDialog(
            target = target,
            trips = trips,
            onSelectTrip = { chosenTripId ->
                db.assignExpenseTrip(target.id, chosenTripId)
                if (chosenTripId == null) {
                    AppNotificationCenter.checkAndRecordBudgetAlert(context, db, target.category)
                    showMessage("Moved '${target.merchant}' to Everyday Spending")
                } else {
                    val tripName = trips.firstOrNull { it.id == chosenTripId }?.name ?: "Trip"
                    showMessage("Moved '${target.merchant}' to '$tripName'")
                }
            },
            onCreateNewTrip = { selectedTab = AppTab.TRAVEL },
            onDismiss = { movingTripExpense = null }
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
        val savedSplitBeforeDelete = remember(target.id) { meExpenseSplits[target.id] }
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
                        val restored = db.insertIfNotDuplicate(
                            expense = target.copy(id = 0, pkg = restorePkg),
                            bypassDedup = true,
                            explicitEveryday = (target.tripId == null)
                        )
                        if (restored != null && savedSplitBeforeDelete != null && restored.isTripRecord) {
                            db.saveMeExpenseSplit(
                                expenseId = restored.id,
                                splitMode = savedSplitBeforeDelete.splitMode,
                                sharesCents = savedSplitBeforeDelete.sharesCents,
                                percentagesBps = savedSplitBeforeDelete.percentagesBps
                            )
                        }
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
                reloadAllDbState()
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
