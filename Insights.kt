package com.personal.spendtracker

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private fun rm(value: Double) = String.format(Locale.US, "RM %.2f", value)

@Composable
private fun Bar(fraction: Double, color: Color) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(10.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(5.dp))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(0.0, 1.0).toFloat())
                .fillMaxHeight()
                .background(color, RoundedCornerShape(5.dp))
        )
    }
}

@Composable
fun InsightsDialog(
    db: ExpenseDb,
    expenses: List<Expense>,
    categories: List<CategoryItem>,
    month: YearMonth,
    onDismiss: () -> Unit
) {
    var budgetTarget by remember { mutableStateOf<CategoryItem?>(null) }

    val spentByCategory = expenses
        .filter { monthOf(it.timestamp) == month }
        .groupBy { it.category.lowercase(Locale.US) }
        .mapValues { entry -> entry.value.sumOf { it.amount } }
    fun spent(category: CategoryItem) = spentByCategory[category.name.lowercase(Locale.US)] ?: 0.0
    val biggest = categories.maxOfOrNull { spent(it) } ?: 0.0

    val trend = (5 downTo 0).map { back ->
        val m = month.minusMonths(back.toLong())
        m to expenses.filter { monthOf(it.timestamp) == m }.sumOf { it.amount }
    }
    val highestMonth = trend.maxOf { it.second }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(month.format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.US))) },
        text = {
            LazyColumn(
                modifier = Modifier.heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Text("By category (tap to set monthly budget)", style = MaterialTheme.typography.labelMedium)
                }
                items(categories.sortedByDescending { spent(it) }, key = { it.id }) { cat ->
                    val used = spent(cat)
                    val hasBudget = cat.budget > 0
                    // With a budget the bar shows budget used, otherwise size against the biggest category
                    val fraction = when {
                        hasBudget -> used / cat.budget
                        biggest > 0 -> used / biggest
                        else -> 0.0
                    }
                    val color = when {
                        hasBudget && used > cat.budget + 0.005 -> Color(0xFFC62828)
                        hasBudget && used >= cat.budget * 0.8 -> Color(0xFFEF6C00)
                        else -> MaterialTheme.colorScheme.primary
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth().clickable { budgetTarget = cat },
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(cat.name, fontWeight = FontWeight.Medium)
                        Text(
                            if (hasBudget) "${rm(used)} of ${rm(cat.budget)}" else rm(used),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Bar(fraction, color)
                    }
                }
                item {
                    Text("Last 6 months", style = MaterialTheme.typography.labelMedium)
                }
                items(trend) { (m, total) ->
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            "${m.format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.US))}  ${rm(total)}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Bar(if (highestMonth > 0) total / highestMonth else 0.0, MaterialTheme.colorScheme.primary)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )

    budgetTarget?.let { cat ->
        var amountText by remember(cat.id) {
            mutableStateOf(if (cat.budget > 0) String.format(Locale.US, "%.2f", cat.budget) else "")
        }
        AlertDialog(
            onDismissRequest = { budgetTarget = null },
            title = { Text("${cat.name} budget") },
            text = {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Monthly RM (empty = none)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    val value = if (amountText.isBlank()) 0.0 else amountText.replace(",", ".").toDoubleOrNull()
                    if (value != null && value >= 0) {
                        db.setBudget(cat.id, value)
                        budgetTarget = null
                    }
                }) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { budgetTarget = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}
