package com.personal.spendtracker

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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.util.Locale

@Composable
fun DeleteDialog(target: Expense, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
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
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                onClick = onConfirm
            ) {
                Text("Delete")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun CategorizeDialog(
    db: ExpenseDb,
    target: Expense,
    categories: List<CategoryItem>,
    onEditDetails: () -> Unit,
    onDismiss: () -> Unit
) {
    var quickNewCat by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { onDismiss() },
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
                                    onDismiss()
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
                            onDismiss()
                        }
                    }) {
                        Text("Set")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onDismiss() }) {
                Text("Close")
            }
        },
        dismissButton = {
            TextButton(onClick = onEditDetails) {
                Text("Edit amount / shop")
            }
        }
    )
}

@Composable
fun CategoriesDialog(db: ExpenseDb, categories: List<CategoryItem>, onDismiss: () -> Unit) {
    var newCatName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { onDismiss() },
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
            TextButton(onClick = { onDismiss() }) {
                Text("Done")
            }
        }
    )
}

@Composable
fun AddExpenseDialog(
    db: ExpenseDb,
    categories: List<CategoryItem>,
    selectedFilter: String,
    onDismiss: () -> Unit,
    onSaved: () -> Unit
) {
    val context = LocalContext.current
    var merchant by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("") }
    var chosenCategory by remember {
        mutableStateOf(
            if (selectedFilter != "All") selectedFilter
            else categories.firstOrNull()?.name ?: "Other"
        )
    }
    AlertDialog(
        onDismissRequest = { onDismiss() },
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
                        QrPromptHelper.showExpenseLoggedNotification(context, saved)
                        onSaved()
                    }
                    onDismiss()
                }
            }) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = { onDismiss() }) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun DebugDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var logs by remember { mutableStateOf(NotificationDebugLog.getAll(context)) }
    var logAll by remember {
        mutableStateOf(NotificationDebugLog.isLogAllEnabled(context))
    }
    AlertDialog(
        onDismissRequest = { onDismiss() },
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
                            NotificationDebugLog.setLogAllEnabled(context, it)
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
            TextButton(onClick = { onDismiss() }) {
                Text("Close")
            }
        },
        dismissButton = {
            if (logs.isNotEmpty()) {
                TextButton(onClick = {
                    NotificationDebugLog.clear(context)
                    logs = emptyList()
                }) {
                    Text("Clear")
                }
            }
        }
    )
}

@Composable
fun EditExpenseDialog(db: ExpenseDb, target: Expense, onDismiss: () -> Unit) {
    var merchant by remember { mutableStateOf(target.merchant) }
    var amountText by remember { mutableStateOf(String.format(Locale.US, "%.2f", target.amount)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Transaction") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = merchant,
                    onValueChange = { merchant = it },
                    label = { Text("Shop name") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Amount (RM)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                val amount = amountText.replace(",", ".").toDoubleOrNull()
                if (amount != null && amount > 0 && merchant.isNotBlank()) {
                    db.updateExpense(target.id, amount, merchant.trim())
                    onDismiss()
                }
            }) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
