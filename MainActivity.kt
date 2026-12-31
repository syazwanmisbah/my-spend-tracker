package com.personal.spendtracker

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private var resumeTick by mutableStateOf(0)

    override fun onResume() {
        super.onResume()
        resumeTick++
    }

    private fun isListenerEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: ""
        return enabled.contains(packageName)
    }

    private fun hasPostNotifPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= 33) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val db = ExpenseDb(this)
        val initialPickExpenseId = intent?.getLongExtra("pick_category_expense_id", -1L) ?: -1L
        intent?.removeExtra("pick_category_expense_id")

        setContent {
            MaterialTheme {
                val snackbarHostState = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()

                var expenses by remember { mutableStateOf(db.getAll()) }
                var categories by remember { mutableStateOf(db.getCategories()) }
                var selectedFilter by remember { mutableStateOf("All") }
                var listenerOn by remember { mutableStateOf(isListenerEnabled()) }
                var notifPermOn by remember { mutableStateOf(hasPostNotifPermission()) }

                var showAddDialog by remember { mutableStateOf(false) }
                var showCategoriesDialog by remember { mutableStateOf(false) }
                var showDebugDialog by remember { mutableStateOf(false) }
                var pendingDeleteExpense by remember { mutableStateOf<Expense?>(null) }
                var editingExpense by remember {
                    mutableStateOf(
                        if (initialPickExpenseId > 0) db.getExpenseById(initialPickExpenseId) else null
                    )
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

                val backupLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("application/json")
                ) { uri ->
                    if (uri != null) {
                        try {
                            val json = db.exportBackup()
                            contentResolver.openOutputStream(uri, "wt")!!.use {
                                it.write(json.toByteArray(Charsets.UTF_8))
                            }
                            showMessage("Backup saved")
                        } catch (_: Exception) {
                            showMessage("Backup failed. Please try again.")
                        }
                    }
                }

                val restoreLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) {
                        try {
                            val json = contentResolver.openInputStream(uri)!!.use {
                                it.readBytes().toString(Charsets.UTF_8)
                            }
                            val (added, skipped) = db.restoreBackup(json)
                            showMessage("Restored: $added added, $skipped skipped")
                        } catch (_: Exception) {
                            showMessage("Restore failed: not a valid backup file. Nothing changed.")
                        }
                    }
                }

                LaunchedEffect(Unit) {
                    if (!notifPermOn && Build.VERSION.SDK_INT >= 33) {
                        permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }

                LaunchedEffect(resumeTick, LiveSync.revision) {
                    expenses = db.getAll()
                    categories = db.getCategories()
                    if (selectedFilter != "All" && categories.none { it.name.equals(selectedFilter, true) }) {
                        selectedFilter = "All"
                    }
                    listenerOn = isListenerEnabled()
                    notifPermOn = hasPostNotifPermission()
                }

                val filteredExpenses = remember(expenses, selectedFilter) {
                    if (selectedFilter == "All") expenses
                    else expenses.filter { it.category.equals(selectedFilter, ignoreCase = true) }
                }
                val displayedTotal = filteredExpenses.sumOf { it.amount }
                val sdf = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()) }

                Scaffold(
                    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                    floatingActionButton = {
                        FloatingActionButton(onClick = { showAddDialog = true }) {
                            Text("+", style = MaterialTheme.typography.headlineSmall)
                        }
                    }
                ) { padding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .padding(16.dp)
                    ) {
                        Text(
                            text = String.format(Locale.US, "RM %.2f", displayedTotal),
                            style = MaterialTheme.typography.headlineLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (listenerOn) {
                                "● Auto-Listener Active • ${filteredExpenses.size} shown ($selectedFilter)"
                            } else {
                                "○ Listener OFF — Enable below to capture payments"
                            },
                            color = if (listenerOn) Color(0xFF2E7D32) else Color(0xFFC62828),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (!listenerOn) {
                                Button(onClick = {
                                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                }) {
                                    Text("Enable Listener")
                                }
                            } else {
                                OutlinedButton(
                                    onClick = { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text("Listener")
                                }
                            }

                            OutlinedButton(
                                onClick = { showCategoriesDialog = true },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text("Categories")
                            }

                            OutlinedButton(
                                onClick = { showDebugDialog = true },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text("Debug")
                            }

                            if (expenses.isNotEmpty()) {
                                OutlinedButton(
                                    onClick = {
                                        val share = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_SUBJECT, "My Spend Tracker CSV")
                                            putExtra(Intent.EXTRA_TEXT, db.exportCsv())
                                        }
                                        startActivity(Intent.createChooser(share, "Export CSV"))
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text("CSV")
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = {
                                    val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                                    backupLauncher.launch("spend-backup-$date.json")
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text("Backup")
                            }
                            OutlinedButton(
                                onClick = { restoreLauncher.launch(arrayOf("*/*")) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text("Restore")
                            }
                        }

                        if (!notifPermOn && Build.VERSION.SDK_INT >= 33) {
                            Spacer(modifier = Modifier.height(8.dp))
                            FilledTonalButton(onClick = {
                                permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }) {
                                Text("Allow Logged & QR Notification Popups")
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        // Category Filter Bar
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val filterNames = listOf("All") + categories.map { it.name }
                            items(filterNames) { catName ->
                                CategoryChip(
                                    label = catName,
                                    selected = selectedFilter.equals(catName, ignoreCase = true),
                                    onClick = { selectedFilter = catName }
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        if (filteredExpenses.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "No transactions in '$selectedFilter'.\nTap + to test or make a card/QR payment.",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        } else {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(filteredExpenses, key = { it.id }) { item ->
                                    Card(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { editingExpense = item }
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(12.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(item.merchant, fontWeight = FontWeight.SemiBold)
                                                Spacer(modifier = Modifier.height(4.dp))
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Surface(
                                                        shape = RoundedCornerShape(12.dp),
                                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                                        modifier = Modifier.clickable { editingExpense = item }
                                                    ) {
                                                        Text(
                                                            text = "${item.category} ▾",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                        )
                                                    }
                                                    Text(
                                                        "${item.source} • ${sdf.format(Date(item.timestamp))}",
                                                        style = MaterialTheme.typography.bodySmall
                                                    )
                                                }
                                            }
                                            Column(horizontalAlignment = Alignment.End) {
                                                Text(
                                                    String.format(Locale.US, "RM %.2f", item.amount),
                                                    fontWeight = FontWeight.Bold
                                                )
                                                TextButton(
                                                    onClick = { pendingDeleteExpense = item },
                                                    contentPadding = PaddingValues(0.dp)
                                                ) {
                                                    Text("Delete", style = MaterialTheme.typography.labelSmall)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 0. Confirm Delete Dialog + Undo Snackbar
                pendingDeleteExpense?.let { target ->
                    AlertDialog(
                        onDismissRequest = { pendingDeleteExpense = null },
                        title = { Text("Delete Transaction?") },
                        text = {
                            Text(
                                String.format(
                                    Locale.US,
                                    "Remove RM %.2f • %s (%s)?",
                                    target.amount,
                                    target.merchant,
                                    target.category
                                )
                            )
                        },
                        confirmButton = {
                            Button(
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error
                                ),
                                onClick = {
                                    val deletedCopy = target
                                    pendingDeleteExpense = null
                                    db.deleteById(deletedCopy.id)
                                    scope.launch {
                                        snackbarHostState.currentSnackbarData?.dismiss()
                                        val result = snackbarHostState.showSnackbar(
                                            message = String.format(
                                                Locale.US,
                                                "Deleted RM %.2f • %s",
                                                deletedCopy.amount,
                                                deletedCopy.merchant
                                            ),
                                            actionLabel = "Undo",
                                            duration = SnackbarDuration.Short
                                        )
                                        if (result == SnackbarResult.ActionPerformed) {
                                            val restorePkg = if (deletedCopy.pkg == "manual" &&
                                                deletedCopy.source.contains("QR", ignoreCase = true)
                                            ) {
                                                "manual_restored"
                                            } else {
                                                deletedCopy.pkg
                                            }
                                            db.insertIfNotDuplicate(
                                                deletedCopy.copy(id = 0, pkg = restorePkg),
                                                bypassDedup = true
                                            )
                                        }
                                    }
                                }
                            ) {
                                Text("Delete")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { pendingDeleteExpense = null }) {
                                Text("Cancel")
                            }
                        }
                    )
                }

                // 1. Choose / Change Category Dialog for any Expense
                editingExpense?.let { target ->
                    var quickNewCat by remember { mutableStateOf("") }
                    AlertDialog(
                        onDismissRequest = { editingExpense = null },
                        title = {
                            Text("Categorise ${String.format(Locale.US, "RM %.2f", target.amount)}")
                        },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(target.merchant, fontWeight = FontWeight.Medium)
                                LazyColumn(
                                    modifier = Modifier.heightIn(max = 240.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    items(categories, key = { it.id }) { cat ->
                                        val isCurrent = cat.name.equals(target.category, ignoreCase = true)
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (isCurrent) {
                                                MaterialTheme.colorScheme.primaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.surfaceVariant
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    db.updateCategory(target.id, cat.name)
                                                    editingExpense = null
                                                }
                                        ) {
                                            Text(
                                                text = if (isCurrent) "✓ ${cat.name}" else cat.name,
                                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                            )
                                        }
                                    }
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedTextField(
                                        value = quickNewCat,
                                        onValueChange = { quickNewCat = it },
                                        label = { Text("Or new category") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Button(onClick = {
                                        if (quickNewCat.isNotBlank()) {
                                            db.updateCategory(target.id, quickNewCat.trim())
                                            editingExpense = null
                                        }
                                    }) {
                                        Text("Set")
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { editingExpense = null }) {
                                Text("Close")
                            }
                        }
                    )
                }

                // 2. Manage Categories Dialog (Add, Pin ★ to Notification, Delete)
                if (showCategoriesDialog) {
                    var newCatName by remember { mutableStateOf("") }
                    AlertDialog(
                        onDismissRequest = { showCategoriesDialog = false },
                        title = { Text("Manage Categories") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    "Tap ★ to pin your top 2 categories as 1-tap notification buttons.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedTextField(
                                        value = newCatName,
                                        onValueChange = { newCatName = it },
                                        label = { Text("New category (e.g. Coffee)") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Button(onClick = {
                                        if (db.addCategory(newCatName)) {
                                            newCatName = ""
                                        }
                                    }) {
                                        Text("Add")
                                    }
                                }
                                LazyColumn(
                                    modifier = Modifier.heightIn(max = 280.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    items(categories, key = { it.id }) { cat ->
                                        Card(modifier = Modifier.fillMaxWidth()) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(cat.name, fontWeight = FontWeight.Medium)
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    TextButton(onClick = {
                                                        db.togglePinCategory(cat.id, cat.pinned)
                                                    }) {
                                                        Text(if (cat.pinned) "★ Pinned" else "☆ Pin")
                                                    }
                                                    if (!cat.name.equals("Other", ignoreCase = true)) {
                                                        TextButton(onClick = {
                                                            db.deleteCategory(cat.name)
                                                        }) {
                                                            Text("✕")
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { showCategoriesDialog = false }) {
                                Text("Done")
                            }
                        }
                    )
                }

                // 3. Add Manual Expense Dialog
                if (showAddDialog) {
                    var merchant by remember { mutableStateOf("") }
                    var amountText by remember { mutableStateOf("") }
                    var chosenCategory by remember {
                        mutableStateOf(
                            if (selectedFilter != "All") selectedFilter
                            else categories.firstOrNull()?.name ?: "Other"
                        )
                    }
                    AlertDialog(
                        onDismissRequest = { showAddDialog = false },
                        title = { Text("Add Manual Expense") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = merchant,
                                    onValueChange = { merchant = it },
                                    label = { Text("Merchant (e.g. Nasi Kandar)") },
                                    singleLine = true
                                )
                                OutlinedTextField(
                                    value = amountText,
                                    onValueChange = { amountText = it },
                                    label = { Text("Amount (RM)") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    singleLine = true
                                )
                                Text("Category:", style = MaterialTheme.typography.labelMedium)
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(categories, key = { it.id }) { cat ->
                                        CategoryChip(
                                            label = cat.name,
                                            selected = chosenCategory.equals(cat.name, ignoreCase = true),
                                            onClick = { chosenCategory = cat.name }
                                        )
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            Button(onClick = {
                                val amt = amountText.replace(",", ".").toDoubleOrNull()
                                if (amt != null && amt > 0) {
                                    val saved = db.insertIfNotDuplicate(
                                        Expense(
                                            amount = amt,
                                            merchant = merchant.trim().ifBlank { "Manual Expense" },
                                            source = "Manual Entry",
                                            pkg = "manual",
                                            timestamp = System.currentTimeMillis(),
                                            category = chosenCategory
                                        ),
                                        bypassDedup = true
                                    )
                                    if (saved != null) {
                                        QrPromptHelper.showExpenseLoggedNotification(this@MainActivity, saved)
                                    }
                                    showAddDialog = false
                                }
                            }) {
                                Text("Save")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showAddDialog = false }) {
                                Text("Cancel")
                            }
                        }
                    )
                }

                // 4. Debug Dialog
                if (showDebugDialog) {
                    var logs by remember { mutableStateOf(NotificationDebugLog.getAll(this@MainActivity)) }
                    var logAll by remember {
                        mutableStateOf(NotificationDebugLog.isLogAllEnabled(this@MainActivity))
                    }
                    AlertDialog(
                        onDismissRequest = { showDebugDialog = false },
                        title = { Text("Recent Wallet Alerts") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Log ALL apps (excl. SMS)", style = MaterialTheme.typography.bodySmall)
                                    Switch(
                                        checked = logAll,
                                        onCheckedChange = {
                                            logAll = it
                                            NotificationDebugLog.setLogAllEnabled(this@MainActivity, it)
                                        }
                                    )
                                }
                                if (logs.isEmpty()) {
                                    Text("No notifications captured yet.")
                                } else {
                                    LazyColumn(
                                        modifier = Modifier.heightIn(max = 320.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        items(logs) { logText ->
                                            Card(modifier = Modifier.fillMaxWidth()) {
                                                Text(
                                                    text = logText,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    modifier = Modifier.padding(8.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { showDebugDialog = false }) {
                                Text("Close")
                            }
                        },
                        dismissButton = {
                            if (logs.isNotEmpty()) {
                                TextButton(onClick = {
                                    NotificationDebugLog.clear(this@MainActivity)
                                    logs = emptyList()
                                }) {
                                    Text("Clear")
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun CategoryChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        modifier = Modifier.clickable { onClick() }
    ) {
        Text(
            text = label,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
        )
    }
}
