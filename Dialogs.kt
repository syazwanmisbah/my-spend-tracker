package com.personal.spendtracker

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun DeleteDialog(target: Expense, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val colors = SpendTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete Transaction?") },
        text = {
            Text(
                "Remove ${formatFintechMoney(target.amount, masked = false)} • ${target.merchant} (${target.category})?"
            )
        },
        confirmButton = {
            Button(
                colors = ButtonDefaults.buttonColors(containerColor = colors.danger),
                onClick = onConfirm
            ) {
                Text("Delete", color = Color.White)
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
    val colors = SpendTheme.colors
    var quickNewCat by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { onDismiss() },
        title = {
            Text("Categorise ${formatFintechMoney(target.amount, masked = false)}")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = target.merchant,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary
                )
                LazyColumn(
                    modifier = Modifier.heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(categories, key = { it.id }) { cat ->
                        val isCurrent = cat.name.equals(target.category, ignoreCase = true)
                        val visual = CategoryPalette.resolve(cat.name, colors.isDark)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isCurrent) colors.accentLavender else colors.surfaceSubtle,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    db.updateCategory(target.id, cat.name)
                                    onDismiss()
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(visual.container),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = SpendIcons.forCategory(cat.name),
                                        contentDescription = null,
                                        tint = visual.tint,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Text(
                                    text = cat.name,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isCurrent) colors.brandPrimary else colors.textPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                if (isCurrent) {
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
                Text("Full Edit")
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
