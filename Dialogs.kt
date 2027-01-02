package com.personal.spendtracker

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.YearMonth

@Composable
fun DeleteDialog(target: Expense, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val colors = SpendTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceCard,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        title = { Text("Delete Transaction?") },
        text = {
            Text(
                "Remove ${formatFintechMoney(target.amount, masked = false)} • ${target.merchant} (${target.category})?"
            )
        },
        confirmButton = {
            Button(
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.dangerSolid,
                    contentColor = colors.onDangerSolid
                ),
                onClick = onConfirm
            ) {
                Text("Delete", color = colors.onDangerSolid)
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
        containerColor = colors.surfaceCard,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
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
                        val visual = CategoryPalette.resolve(
                            categoryName = cat.name,
                            isDark = colors.isDark,
                            explicitHex = cat.colorHex
                        )
                        val iconVec = SpendIcons.forCategory(
                            categoryName = cat.name,
                            explicitKey = cat.iconKey
                        )
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isCurrent) colors.accentLavender else colors.surfaceSubtle,
                            border = BorderStroke(
                                1.dp,
                                if (isCurrent) colors.brandPrimary else colors.cardBorder
                            ),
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
                                        imageVector = iconVec,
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
                        shape = RoundedCornerShape(SpendRadius.md),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.brandPrimary,
                            contentColor = colors.onBrandPrimary
                        ),
                        onClick = {
                            if (quickNewCat.isNotBlank()) {
                                db.updateCategory(target.id, quickNewCat.trim())
                                onDismiss()
                            }
                        }
                    ) {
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
fun CategoriesDialog(
    db: ExpenseDb,
    categories: List<CategoryItem>,
    allTransactions: List<Expense> = emptyList(),
    referenceMonth: YearMonth = YearMonth.now(),
    initialShowAllTime: Boolean = false,
    onDismiss: () -> Unit
) {
    CategoriesManagementDialog(
        db = db,
        categories = categories,
        allTransactions = allTransactions,
        referenceMonth = referenceMonth,
        initialShowAllTime = initialShowAllTime,
        onDismiss = onDismiss
    )
}

@Composable
fun DebugDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val db = remember(context) { ExpenseDb.getInstance(context) }
    val allTransactions = remember(LiveSync.revision) { db.getAll() }
    AutoListenerDialog(
        db = db,
        allTransactions = allTransactions,
        initialTab = ListenerTab.DEBUG,
        onDismiss = onDismiss
    )
}
