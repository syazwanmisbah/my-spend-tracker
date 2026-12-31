package com.personal.spendtracker

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private val MoneyGroupingFormat = DecimalFormat("#,##0.00", DecimalFormatSymbols(Locale.US))

fun formatFintechMoney(
    amount: Double,
    masked: Boolean = ThemePreferences.hideAmounts,
    currency: String = ThemePreferences.currencySymbol,
    showPlusForPositive: Boolean = false
): String {
    if (masked) return "$currency ••••"
    val absFormatted = MoneyGroupingFormat.format(abs(amount))
    return when {
        amount < -0.004 -> "-$currency $absFormatted"
        showPlusForPositive && amount > 0.004 -> "+$currency $absFormatted"
        else -> "$currency $absFormatted"
    }
}

data class QuickActionSpec(
    val label: String,
    val icon: ImageVector,
    val statusDotColor: Color? = null,
    val onClick: () -> Unit
)

/**
 * A. Top Bar + Purple Gradient Hero Dashboard Header
 */
@Composable
fun DashboardHeroHeader(
    month: YearMonth?,
    dateRangeOverrideLabel: String? = null,
    canGoForward: Boolean,
    heroSpending: Double,
    selectedCategory: String,
    transactionCount: Int,
    listenerOn: Boolean,
    amountsHidden: Boolean,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onToggleAllTime: () -> Unit,
    onToggleHideAmounts: () -> Unit,
    onOpenListenerSettings: () -> Unit
) {
    val colors = SpendTheme.colors

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "My Spend Tracker",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Text(
                    text = "Personal Finance",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FintechStatusPill(
                    label = if (listenerOn) "Auto-Listener" else "Listener Off",
                    active = listenerOn,
                    modifier = Modifier
                        .clip(RoundedCornerShape(SpendRadius.pill))
                        .clickable { onOpenListenerSettings() }
                )

                Surface(
                    shape = CircleShape,
                    color = colors.surfaceCard,
                    border = BorderStroke(1.dp, colors.cardBorder),
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable { onToggleHideAmounts() }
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
        }

        FintechHeroCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(SpendRadius.pill),
                    color = Color.White.copy(alpha = 0.14f)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        IconButton(
                            onClick = onPreviousMonth,
                            enabled = month != null,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = SpendIcons.ChevronLeft,
                                contentDescription = "Previous month",
                                tint = if (month != null) colors.onHeroPrimary else colors.onHeroSecondary.copy(alpha = 0.4f),
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        Text(
                            text = dateRangeOverrideLabel
                                ?: month?.format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.US))
                                ?: "All Time",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onHeroPrimary,
                            modifier = Modifier.padding(horizontal = 6.dp)
                        )

                        IconButton(
                            onClick = onNextMonth,
                            enabled = month != null && canGoForward,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = SpendIcons.ChevronRight,
                                contentDescription = "Next month",
                                tint = if (month != null && canGoForward) {
                                    colors.onHeroPrimary
                                } else {
                                    colors.onHeroSecondary.copy(alpha = 0.4f)
                                },
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(SpendRadius.pill),
                    color = if (month == null && dateRangeOverrideLabel == null) {
                        Color.White
                    } else {
                        Color.White.copy(alpha = 0.16f)
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(SpendRadius.pill))
                        .clickable { onToggleAllTime() }
                ) {
                    Text(
                        text = if (month == null && dateRangeOverrideLabel == null) "This Month" else "All Time",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (month == null && dateRangeOverrideLabel == null) {
                            BrandPalette.DeepPurple
                        } else {
                            colors.onHeroPrimary
                        },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            val spendLabel = if (selectedCategory.equals("All", ignoreCase = true)) {
                "TOTAL SPENDING"
            } else {
                "${selectedCategory.uppercase(Locale.US)} SPENDING"
            }

            Text(
                text = spendLabel,
                style = MaterialTheme.typography.labelMedium,
                color = colors.onHeroSecondary
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = formatFintechMoney(heroSpending, masked = amountsHidden),
                style = MaterialTheme.typography.displayLarge,
                color = colors.onHeroPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$transactionCount ${if (transactionCount == 1) "transaction" else "transactions"} shown",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onHeroSecondary
                )

                Text(
                    text = if (listenerOn) "● Monitoring payments" else "○ Tap status to enable",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onHeroSecondary,
                    modifier = Modifier.clickable { onOpenListenerSettings() }
                )
            }
        }
    }
}

/**
 * B. Financial Overview Summary Cards (Income, Expenses, Remaining Balance, Monthly Budget Usage)
 */
@Composable
fun FinancialOverviewGrid(
    totalIncome: Double,
    totalExpenses: Double,
    monthlyBudgetTotal: Double,
    monthlyBudgetSpent: Double,
    amountsHidden: Boolean,
    isAllTimeMode: Boolean,
    onOpenBudget: () -> Unit
) {
    val colors = SpendTheme.colors
    val spacing = SpendTheme.spacing
    val remainingBalance = totalIncome - totalExpenses

    val hasBudget = monthlyBudgetTotal > 0.0
    val budgetRatio = if (hasBudget) (monthlyBudgetSpent / monthlyBudgetTotal) else 0.0
    val budgetPercentText = when {
        !hasBudget -> "Not set"
        amountsHidden -> "••%"
        else -> String.format(Locale.US, "%.0f%%", budgetRatio * 100.0)
    }
    val budgetSubtext = when {
        !hasBudget -> "Tap to set monthly limit"
        amountsHidden -> "${ThemePreferences.currencySymbol} ••••"
        else -> "${formatFintechMoney(monthlyBudgetSpent, false)} / ${formatFintechMoney(monthlyBudgetTotal, false)}"
    }
    val budgetAccent = when {
        !hasBudget -> colors.brandSecondary
        budgetRatio > 1.005 -> colors.danger
        budgetRatio >= 0.8 -> colors.warning
        else -> colors.brandPrimary
    }
    val budgetContainer = when {
        !hasBudget -> colors.accentLavender
        budgetRatio > 1.005 -> colors.dangerContainer
        budgetRatio >= 0.8 -> colors.warningContainer
        else -> colors.accentLavender
    }

    val balancePositive = remainingBalance >= -0.004
    val balanceTint = when {
        totalIncome <= 0.0 && totalExpenses <= 0.0 -> colors.brandPrimary
        balancePositive -> colors.success
        else -> colors.danger
    }
    val balanceContainer = when {
        totalIncome <= 0.0 && totalExpenses <= 0.0 -> colors.accentLavender
        balancePositive -> colors.successContainer
        else -> colors.dangerContainer
    }

    if (spacing.isExpandedScreen) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OverviewMetricTile(
                modifier = Modifier.weight(1f),
                title = "Total Income",
                value = formatFintechMoney(totalIncome, masked = amountsHidden),
                subtitle = if (isAllTimeMode) "All-time inflow" else "Monthly inflow",
                icon = SpendIcons.TrendUp,
                iconTint = colors.success,
                iconContainer = colors.successContainer
            )
            OverviewMetricTile(
                modifier = Modifier.weight(1f),
                title = "Total Expenses",
                value = formatFintechMoney(totalExpenses, masked = amountsHidden),
                subtitle = if (isAllTimeMode) "All-time outflow" else "Monthly outflow",
                icon = SpendIcons.TrendDown,
                iconTint = colors.brandSecondary,
                iconContainer = colors.accentLavender
            )
            OverviewMetricTile(
                modifier = Modifier.weight(1f),
                title = "Remaining",
                value = formatFintechMoney(remainingBalance, masked = amountsHidden),
                subtitle = "Net cash flow",
                icon = SpendIcons.Wallet,
                iconTint = balanceTint,
                iconContainer = balanceContainer
            )
            OverviewMetricTile(
                modifier = Modifier.weight(1f),
                title = "Budget Usage",
                value = budgetPercentText,
                subtitle = budgetSubtext,
                icon = SpendIcons.PieChart,
                iconTint = budgetAccent,
                iconContainer = budgetContainer,
                progress = if (hasBudget) budgetRatio.coerceIn(0.0, 1.0).toFloat() else null,
                progressColor = budgetAccent,
                onClick = onOpenBudget
            )
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OverviewMetricTile(
                    modifier = Modifier.weight(1f),
                    title = "Total Income",
                    value = formatFintechMoney(totalIncome, masked = amountsHidden),
                    subtitle = if (isAllTimeMode) "All-time inflow" else "Monthly inflow",
                    icon = SpendIcons.TrendUp,
                    iconTint = colors.success,
                    iconContainer = colors.successContainer
                )
                OverviewMetricTile(
                    modifier = Modifier.weight(1f),
                    title = "Total Expenses",
                    value = formatFintechMoney(totalExpenses, masked = amountsHidden),
                    subtitle = if (isAllTimeMode) "All-time outflow" else "Monthly outflow",
                    icon = SpendIcons.TrendDown,
                    iconTint = colors.brandSecondary,
                    iconContainer = colors.accentLavender
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OverviewMetricTile(
                    modifier = Modifier.weight(1f),
                    title = "Remaining Balance",
                    value = formatFintechMoney(remainingBalance, masked = amountsHidden),
                    subtitle = "Net cash flow",
                    icon = SpendIcons.Wallet,
                    iconTint = balanceTint,
                    iconContainer = balanceContainer
                )
                OverviewMetricTile(
                    modifier = Modifier.weight(1f),
                    title = "Monthly Budget",
                    value = budgetPercentText,
                    subtitle = budgetSubtext,
                    icon = SpendIcons.PieChart,
                    iconTint = budgetAccent,
                    iconContainer = budgetContainer,
                    progress = if (hasBudget) budgetRatio.coerceIn(0.0, 1.0).toFloat() else null,
                    progressColor = budgetAccent,
                    onClick = onOpenBudget
                )
            }
        }
    }
}

@Composable
private fun OverviewMetricTile(
    modifier: Modifier = Modifier,
    title: String,
    value: String,
    subtitle: String,
    icon: ImageVector,
    iconTint: Color,
    iconContainer: Color,
    progress: Float? = null,
    progressColor: Color = SpendTheme.colors.brandPrimary,
    onClick: (() -> Unit)? = null
) {
    val colors = SpendTheme.colors
    val cardModifier = if (onClick != null) {
        modifier
            .clip(RoundedCornerShape(SpendRadius.card))
            .clickable { onClick() }
    } else {
        modifier
    }

    FintechSurfaceCard(
        modifier = cardModifier,
        contentPadding = PaddingValues(14.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(iconContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = iconTint,
                    modifier = Modifier.size(17.dp)
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(4.dp))

        if (progress != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(SpendRadius.pill))
                    .background(colors.divider)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(SpendRadius.pill))
                        .background(progressColor)
                )
            }
            Spacer(modifier = Modifier.height(5.dp))
        }

        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * C. Horizontal Quick Actions Strip
 */
@Composable
fun QuickActionsRow(actions: List<QuickActionSpec>) {
    val colors = SpendTheme.colors

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "Quick Actions",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary
        )

        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(actions, key = { it.label }) { action ->
                Surface(
                    shape = RoundedCornerShape(SpendRadius.md),
                    color = colors.surfaceCard,
                    border = BorderStroke(1.dp, colors.cardBorder),
                    modifier = Modifier
                        .width(84.dp)
                        .clip(RoundedCornerShape(SpendRadius.md))
                        .clickable { action.onClick() }
                ) {
                    Column(
                        modifier = Modifier.padding(vertical = 12.dp, horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Box(modifier = Modifier.size(40.dp)) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.surfaceSubtle),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = action.icon,
                                    contentDescription = action.label,
                                    tint = colors.brandPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            if (action.statusDotColor != null) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .align(Alignment.TopEnd)
                                        .clip(CircleShape)
                                        .background(colors.surfaceCard)
                                        .padding(1.5.dp)
                                        .clip(CircleShape)
                                        .background(action.statusDotColor)
                                )
                            }
                        }

                        Text(
                            text = action.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = colors.textPrimary,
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
 * D. Category Filter Chip (retains 3-arg signature)
 */
@Composable
fun CategoryChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = SpendTheme.colors
    val catVisual = CategoryPalette.resolve(label, colors.isDark)
    val bgColor = if (selected) colors.brandPrimary else colors.surfaceCard
    val borderColor = if (selected) colors.brandPrimary else colors.cardBorder
    val textColor = if (selected) {
        if (colors.isDark) Color(0xFF1A0942) else Color.White
    } else {
        colors.textPrimary
    }
    val iconTint = if (selected) textColor else catVisual.tint

    Surface(
        shape = RoundedCornerShape(SpendRadius.pill),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .clip(RoundedCornerShape(SpendRadius.pill))
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = SpendIcons.forCategory(label),
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = label,
                color = textColor,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

/**
 * E. Fintech Transaction Card with Note Preview, Swipe-to-Delete & Accessible Menu
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpenseCard(
    item: Expense,
    showYear: Boolean = false,
    amountsHidden: Boolean = ThemePreferences.hideAmounts,
    onCategorize: () -> Unit,
    onEditDetails: () -> Unit = onCategorize,
    onDelete: () -> Unit
) {
    val colors = SpendTheme.colors
    val catVisual = CategoryPalette.resolve(
        categoryName = if (item.isIncome) "Income" else item.category,
        isDark = colors.isDark
    )
    val sdf = remember(showYear) {
        val pattern = if (showYear) "dd MMM yyyy, HH:mm" else "dd MMM, HH:mm"
        SimpleDateFormat(pattern, Locale.getDefault())
    }
    var menuExpanded by remember { mutableStateOf(false) }

    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { targetValue ->
            if (targetValue == SwipeToDismissBoxValue.EndToStart) {
                onDelete()
                false
            } else {
                false
            }
        }
    )

    LaunchedEffect(dismissState.currentValue) {
        if (dismissState.currentValue != SwipeToDismissBoxValue.Settled) {
            dismissState.reset()
        }
    }

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = true,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 4.dp, vertical = 2.dp)
                    .clip(RoundedCornerShape(SpendRadius.card))
                    .background(colors.danger)
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterEnd
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = SpendIcons.Trash,
                        contentDescription = "Delete",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Delete",
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(SpendRadius.card))
                .clickable { onEditDetails() },
            shape = RoundedCornerShape(SpendRadius.card),
            color = colors.surfaceCard,
            border = BorderStroke(1.dp, colors.cardBorder)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Tapping icon badge opens quick 1-tap category picker
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(catVisual.container)
                        .clickable { onCategorize() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = SpendIcons.forCategory(item.category, isIncome = item.isIncome),
                        contentDescription = item.category,
                        tint = catVisual.tint,
                        modifier = Modifier.size(21.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = item.merchant,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(SpendRadius.xs),
                            color = catVisual.container,
                            modifier = Modifier
                                .clip(RoundedCornerShape(SpendRadius.xs))
                                .clickable { onCategorize() }
                        ) {
                            Text(
                                text = item.category,
                                style = MaterialTheme.typography.labelSmall,
                                color = catVisual.tint,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }

                        Text(
                            text = "${item.resolvedPaymentMethod()} • ${sdf.format(Date(item.timestamp))}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (item.notes.isNotBlank()) {
                        Text(
                            text = item.notes,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    val signedValue = if (item.isIncome) item.amount else -item.amount
                    val amountColor = if (item.isIncome) colors.success else colors.textPrimary

                    Text(
                        text = formatFintechMoney(
                            amount = signedValue,
                            masked = amountsHidden,
                            showPlusForPositive = true
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = amountColor,
                        maxLines = 1
                    )

                    Box {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = SpendIcons.MoreVert,
                                contentDescription = "Transaction options",
                                tint = colors.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Edit transaction") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = SpendIcons.Edit,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onEditDetails()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Change category") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = SpendIcons.Grid,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onCategorize()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Delete", color = colors.danger) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = SpendIcons.Trash,
                                        contentDescription = null,
                                        tint = colors.danger,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onDelete()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun EmptyTransactionsCard(
    selectedFilter: String,
    isAllTime: Boolean,
    hasActiveFilters: Boolean = false,
    onResetFilters: (() -> Unit)? = null,
    onAddClick: () -> Unit
) {
    val colors = SpendTheme.colors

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
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceSubtle),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (hasActiveFilters) {
                        SpendIcons.Search
                    } else {
                        SpendIcons.forCategory(selectedFilter)
                    },
                    contentDescription = null,
                    tint = colors.brandPrimary,
                    modifier = Modifier.size(24.dp)
                )
            }

            Text(
                text = when {
                    hasActiveFilters -> "No matching transactions"
                    selectedFilter.equals("All", ignoreCase = true) -> "No transactions yet"
                    else -> "No '$selectedFilter' transactions"
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary
            )

            Text(
                text = when {
                    hasActiveFilters -> "Try adjusting your search query, payment method, or date range."
                    isAllTime -> "Make a card or QR payment for Auto-Listener to log it, or add one manually."
                    else -> "Nothing recorded for this month yet. Switch period or tap below to add one."
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary
            )

            Spacer(modifier = Modifier.height(4.dp))

            if (hasActiveFilters && onResetFilters != null) {
                FilledTonalButton(onClick = onResetFilters) {
                    Text("Clear Search & Filters")
                }
            } else {
                FilledTonalButton(onClick = onAddClick) {
                    Icon(
                        imageVector = SpendIcons.Plus,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Add Transaction")
                }
            }
        }
    }
}
