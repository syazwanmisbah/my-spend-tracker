package com.personal.spendtracker

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlin.math.abs

const val ACCOUNT_FILTER_TOTAL_CARD_AND_QR = "__TOTAL_CARD_AND_QR__"

fun accountFilterDisplayLabel(filterKey: String): String {
    return if (filterKey.equals(ACCOUNT_FILTER_TOTAL_CARD_AND_QR, ignoreCase = true)) {
        "Total Card + QR"
    } else {
        filterKey
    }
}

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

private data class AccountSummaryTileSpec(
    val filterKey: String,
    val label: String,
    val amount: Double,
    val isCombinedTotal: Boolean = false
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
    activeAccountFilterLabel: String? = null,
    transactionCount: Int,
    listenerOn: Boolean,
    amountsHidden: Boolean,
    unreadNotificationCount: Int = 0,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onToggleAllTime: () -> Unit,
    onToggleHideAmounts: () -> Unit,
    onOpenNotifications: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    onOpenListenerSettings: () -> Unit
) {
    val colors = SpendTheme.colors

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                KiraKiraLogoBadge(
                    size = 44.dp,
                    cornerRadius = 13.dp
                )

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = AppBrand.NAME,
                        style = MaterialTheme.typography.titleLarge.copy(letterSpacing = 1.2.sp),
                        fontWeight = FontWeight.ExtraBold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    FintechStatusPill(
                        label = if (listenerOn) "Auto-Listener Active" else "Listener Off",
                        active = listenerOn,
                        modifier = Modifier
                            .clip(RoundedCornerShape(SpendRadius.pill))
                            .clickable { onOpenListenerSettings() }
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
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

                if (onOpenNotifications != null) {
                    Box(modifier = Modifier.size(42.dp)) {
                        Surface(
                            shape = CircleShape,
                            color = colors.surfaceCard,
                            border = BorderStroke(1.dp, colors.cardBorder),
                            modifier = Modifier
                                .size(40.dp)
                                .align(Alignment.Center)
                                .clip(CircleShape)
                                .clickable { onOpenNotifications() }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = SpendIcons.Bell,
                                    contentDescription = "Notifications",
                                    tint = colors.brandPrimary,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }

                        if (unreadNotificationCount > 0) {
                            Surface(
                                shape = RoundedCornerShape(SpendRadius.pill),
                                color = colors.dangerSolid,
                                modifier = Modifier.align(Alignment.TopEnd)
                            ) {
                                Text(
                                    text = if (unreadNotificationCount > 9) "9+" else unreadNotificationCount.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.onDangerSolid,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                }

                if (onOpenSettings != null) {
                    Surface(
                        shape = CircleShape,
                        color = colors.surfaceCard,
                        border = BorderStroke(1.dp, colors.cardBorder),
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable { onOpenSettings() }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = SpendIcons.Settings,
                                contentDescription = "Settings",
                                tint = colors.brandPrimary,
                                modifier = Modifier.size(19.dp)
                            )
                        }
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

                val isAllTimeSelected = month == null && dateRangeOverrideLabel == null
                Surface(
                    shape = RoundedCornerShape(SpendRadius.pill),
                    color = if (isAllTimeSelected) Color.White else Color.White.copy(alpha = 0.16f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(SpendRadius.pill))
                        .clickable { onToggleAllTime() }
                ) {
                    Text(
                        text = if (isAllTimeSelected) "This Month" else "All Time",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isAllTimeSelected) BrandPalette.DeepPurple else colors.onHeroPrimary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            val spendLabel = when {
                activeAccountFilterLabel != null && !selectedCategory.equals("All", ignoreCase = true) ->
                    "${activeAccountFilterLabel.uppercase(Locale.US)} • ${selectedCategory.uppercase(Locale.US)}"
                activeAccountFilterLabel != null ->
                    "${activeAccountFilterLabel.uppercase(Locale.US)} SPENDING"
                selectedCategory.equals("All", ignoreCase = true) ->
                    "EVERYDAY SPENDING (ALL METHODS)"
                else ->
                    "${selectedCategory.uppercase(Locale.US)} SPENDING"
            }

            Text(
                text = spendLabel,
                style = MaterialTheme.typography.labelMedium,
                color = colors.onHeroSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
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
 * Compact Monthly Card & QR Accounts Strip:
 * Displays 1 figure per Credit Card, 1 for "Savings (QR)", and "Total Card + QR" (their exact sum).
 */
@Composable
fun CardAndQrSummaryStrip(
    monthLabel: String,
    cardTotals: List<Pair<CreditCardAccount, Double>>,
    savingsQrTotal: Double,
    combinedTotal: Double,
    activeAccountFilter: String,
    unassignedCardCount: Int,
    amountsHidden: Boolean,
    onSelectAccountFilter: (String) -> Unit,
    onManageCards: () -> Unit,
    onResolveUnassigned: () -> Unit
) {
    val colors = SpendTheme.colors
    val tiles = remember(cardTotals, savingsQrTotal, combinedTotal) {
        buildList {
            cardTotals.forEach { (card, total) ->
                add(AccountSummaryTileSpec(card.name, card.name, total, isCombinedTotal = false))
            }
            add(
                AccountSummaryTileSpec(
                    filterKey = CardAccountsRegistry.SAVINGS_QR_ACCOUNT,
                    label = CardAccountsRegistry.SAVINGS_QR_ACCOUNT,
                    amount = savingsQrTotal,
                    isCombinedTotal = false
                )
            )
            add(
                AccountSummaryTileSpec(
                    filterKey = ACCOUNT_FILTER_TOTAL_CARD_AND_QR,
                    label = "Total Card + QR",
                    amount = combinedTotal,
                    isCombinedTotal = true
                )
            )
        }
    }

    FintechSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Card & QR Accounts • $monthLabel",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            Spacer(modifier = Modifier.width(8.dp))

            Surface(
                shape = RoundedCornerShape(SpendRadius.pill),
                color = colors.surfaceSubtle,
                border = BorderStroke(1.dp, colors.cardBorder),
                modifier = Modifier
                    .clip(RoundedCornerShape(SpendRadius.pill))
                    .clickable { onManageCards() }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = SpendIcons.CreditCard,
                        contentDescription = "Manage Credit Cards",
                        tint = colors.brandPrimary,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "Cards (${cardTotals.size})",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.brandPrimary
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        if (tiles.size <= 3) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                tiles.forEach { tile ->
                    CompactAccountTile(
                        spec = tile,
                        selected = activeAccountFilter.equals(tile.filterKey, ignoreCase = true),
                        amountsHidden = amountsHidden,
                        onClick = { onSelectAccountFilter(tile.filterKey) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                items(tiles, key = { it.filterKey }) { tile ->
                    CompactAccountTile(
                        spec = tile,
                        selected = activeAccountFilter.equals(tile.filterKey, ignoreCase = true),
                        amountsHidden = amountsHidden,
                        onClick = { onSelectAccountFilter(tile.filterKey) },
                        modifier = Modifier.widthIn(min = 114.dp, max = 156.dp)
                    )
                }
            }
        }

        if (unassignedCardCount > 0) {
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(SpendRadius.xs),
                color = colors.warningContainer,
                border = BorderStroke(1.dp, colors.warning.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(SpendRadius.xs))
                    .clickable { onResolveUnassigned() }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "⚠ $unassignedCardCount card ${if (unassignedCardCount == 1) "payment needs" else "payments need"} card selection",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Pick Card",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.warning
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactAccountTile(
    spec: AccountSummaryTileSpec,
    selected: Boolean,
    amountsHidden: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = SpendTheme.colors
    val targetBg = when {
        selected -> colors.accentLavender
        spec.isCombinedTotal -> colors.surfaceSubtle
        else -> colors.background
    }
    val bgColor by animateColorAsState(targetValue = targetBg, animationSpec = tween(160))
    val borderColor = when {
        selected -> colors.brandPrimary
        spec.isCombinedTotal -> colors.brandSecondary.copy(alpha = 0.42f)
        else -> colors.cardBorder
    }
    val labelColor = when {
        selected -> colors.brandPrimary
        spec.isCombinedTotal -> colors.brandSecondary
        else -> colors.textSecondary
    }
    val amountColor = if (selected) colors.brandPrimary else colors.textPrimary

    Surface(
        shape = RoundedCornerShape(SpendRadius.sm),
        color = bgColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
        modifier = modifier
            .clip(RoundedCornerShape(SpendRadius.sm))
            .clickable { onClick() }
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = spec.label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected || spec.isCombinedTotal) FontWeight.Bold else FontWeight.Medium,
                color = labelColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = formatFintechMoney(spec.amount, masked = amountsHidden),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = amountColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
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
                subtitle = if (isAllTimeMode) "All-time everyday" else "Monthly everyday",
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
                    subtitle = if (isAllTimeMode) "All-time everyday" else "Monthly everyday",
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
    progressColor: Color? = null,
    onClick: (() -> Unit)? = null
) {
    val colors = SpendTheme.colors
    val resolvedProgressColor = progressColor ?: colors.brandPrimary
    val cardModifier = if (onClick != null) {
        modifier.clip(RoundedCornerShape(SpendRadius.card)).clickable { onClick() }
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
                    .background(colors.progressTrack)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progress)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(SpendRadius.pill))
                        .background(resolvedProgressColor)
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
                        .widthIn(min = 84.dp)
                        .clip(RoundedCornerShape(SpendRadius.md))
                        .clickable { action.onClick() }
                ) {
                    Column(
                        modifier = Modifier.padding(vertical = 12.dp, horizontal = 10.dp),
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
    val bgColor by animateColorAsState(
        targetValue = if (selected) colors.brandPrimary else colors.surfaceCard,
        animationSpec = tween(150)
    )
    val borderColor = if (selected) colors.brandPrimary else colors.cardBorder
    val textColor = if (selected) colors.onBrandPrimary else colors.textPrimary
    val iconTint = if (selected) colors.onBrandPrimary else catVisual.tint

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
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

/**
 * E. Fintech Transaction Card with Account/Pick-Card Status, FX Metadata, Move-to-Trip & Swipe-to-Delete
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpenseCard(
    item: Expense,
    showYear: Boolean = false,
    amountsHidden: Boolean = ThemePreferences.hideAmounts,
    onCategorize: () -> Unit,
    onEditDetails: () -> Unit = onCategorize,
    onPickCard: (() -> Unit)? = null,
    onMoveToTrip: (() -> Unit)? = null,
    onDelete: () -> Unit
) {
    val colors = SpendTheme.colors
    @Suppress("UNUSED_VARIABLE")
    val cardsRev = CardAccountsRegistry.revision
    val activeCards = CardAccountsRegistry.getCards()
    val needsCard = item.needsCardSelection(activeCards)
    val isCardBill = item.isCreditCardBillPayment(activeCards)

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
                    .background(colors.dangerSolid)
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
                        tint = colors.onDangerSolid,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Delete",
                        color = colors.onDangerSolid,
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
            border = BorderStroke(
                1.dp,
                if (needsCard) colors.warning.copy(alpha = 0.6f) else colors.cardBorder
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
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

                        if (needsCard && onPickCard != null) {
                            Surface(
                                shape = RoundedCornerShape(SpendRadius.xs),
                                color = colors.warningContainer,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(SpendRadius.xs))
                                    .clickable { onPickCard() }
                            ) {
                                Text(
                                    text = "Pick Card ▾",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.warning,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        } else if (isCardBill) {
                            Surface(
                                shape = RoundedCornerShape(SpendRadius.xs),
                                color = colors.surfaceSubtle,
                                border = BorderStroke(1.dp, colors.cardBorder)
                            ) {
                                Text(
                                    text = "Card Bill",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }

                        val methodSubtitle = if (needsCard) {
                            sdf.format(Date(item.timestamp))
                        } else {
                            "${item.resolvedPaymentMethod()} • ${sdf.format(Date(item.timestamp))}"
                        }

                        Text(
                            text = methodSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (item.hasForeignFx) {
                        Text(
                            text = "${formatForeignAmountText(item.foreignAmount, item.foreignCurrency, amountsHidden)} @ ${formatExchangeRateText(item.exchangeRate)}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.brandSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (item.notes.isNotBlank()) {
                        Text(
                            text = item.notes,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary.copy(alpha = 0.88f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    val signedValue = when {
                        item.isIncome -> item.amount
                        isCardBill -> item.amount
                        else -> -item.amount
                    }
                    val amountColor = when {
                        item.isIncome -> colors.success
                        isCardBill -> colors.textSecondary
                        else -> colors.textPrimary
                    }

                    Text(
                        text = formatFintechMoney(
                            amount = signedValue,
                            masked = amountsHidden,
                            showPlusForPositive = item.isIncome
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
                            if (onPickCard != null) {
                                DropdownMenuItem(
                                    text = { Text(if (needsCard) "Pick credit card" else "Change card / account") },
                                    leadingIcon = {
                                        Icon(SpendIcons.CreditCard, contentDescription = null, modifier = Modifier.size(18.dp))
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onPickCard()
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(if (item.hasForeignFx) "Edit / Correct RM amount" else "Edit transaction") },
                                leadingIcon = {
                                    Icon(SpendIcons.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                                },
                                onClick = {
                                    menuExpanded = false
                                    onEditDetails()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Change category") },
                                leadingIcon = {
                                    Icon(SpendIcons.Grid, contentDescription = null, modifier = Modifier.size(18.dp))
                                },
                                onClick = {
                                    menuExpanded = false
                                    onCategorize()
                                }
                            )
                            if (!item.isIncome && onMoveToTrip != null) {
                                DropdownMenuItem(
                                    text = { Text(if (item.isTripRecord) "Move trip / Everyday…" else "Move to trip…") },
                                    leadingIcon = {
                                        Icon(SpendIcons.Plane, contentDescription = null, modifier = Modifier.size(18.dp))
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onMoveToTrip()
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Delete", color = colors.danger) },
                                leadingIcon = {
                                    Icon(SpendIcons.Trash, contentDescription = null, tint = colors.danger, modifier = Modifier.size(18.dp))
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

/**
 * Dialog asking the user to pick the exact credit card when a notification is ambiguous or unrecognized.
 */
@Composable
fun PickCardDialog(
    target: Expense,
    cards: List<CreditCardAccount>,
    onAssignMethod: (String) -> Unit,
    onManageCards: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = SpendTheme.colors
    val match = remember(target.source, cards) {
        CardAccountsRegistry.classifyCardText(target.source, cards)
    }
    val ambiguousIds = remember(match) {
        (match as? CardMatchResult.Ambiguous)?.candidates?.map { it.id }?.toSet().orEmpty()
    }
    val currentResolved = target.resolvedPaymentMethod()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceCard,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        title = { Text("Select Card / Account") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "${target.merchant} • ${formatFintechMoney(target.amount, masked = false)}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Text(
                    text = "Source: ${target.source}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )

                LazyColumn(
                    modifier = Modifier.heightIn(max = 280.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(cards, key = { it.id }) { card ->
                        val isSelected = currentResolved.equals(card.name, ignoreCase = true)
                        val isCandidate = card.id in ambiguousIds
                        val borderCol = when {
                            isSelected -> colors.brandPrimary
                            isCandidate -> colors.brandSecondary
                            else -> colors.cardBorder
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) colors.accentLavender else colors.surfaceSubtle,
                            border = BorderStroke(1.dp, borderCol),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    onAssignMethod(card.name)
                                    onDismiss()
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = SpendIcons.CreditCard,
                                    contentDescription = null,
                                    tint = colors.brandPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = card.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) colors.brandPrimary else colors.textPrimary
                                    )
                                    if (isCandidate) {
                                        Text(
                                            text = "Matched notification keyword",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.brandSecondary
                                        )
                                    }
                                }
                                if (isSelected) {
                                    Icon(
                                        imageVector = SpendIcons.Check,
                                        contentDescription = null,
                                        tint = colors.brandPrimary,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }
                    }

                    item(key = "pick_savings_qr") {
                        val isSelected = currentResolved.equals(
                            CardAccountsRegistry.SAVINGS_QR_ACCOUNT,
                            ignoreCase = true
                        )
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) colors.accentLavender else colors.surfaceSubtle,
                            border = BorderStroke(
                                1.dp,
                                if (isSelected) colors.brandPrimary else colors.cardBorder
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    onAssignMethod(CardAccountsRegistry.SAVINGS_QR_ACCOUNT)
                                    onDismiss()
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = SpendIcons.Wallet,
                                    contentDescription = null,
                                    tint = colors.brandSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = CardAccountsRegistry.SAVINGS_QR_ACCOUNT,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) colors.brandPrimary else colors.textPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                if (isSelected) {
                                    Icon(
                                        imageVector = SpendIcons.Check,
                                        contentDescription = null,
                                        tint = colors.brandPrimary,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }
                    }

                    item(key = "pick_non_card") {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colors.surfaceSubtle,
                            border = BorderStroke(1.dp, colors.cardBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    onAssignMethod(CardAccountsRegistry.OTHER_NON_CARD_METHOD)
                                    onDismiss()
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = SpendIcons.Close,
                                    contentDescription = null,
                                    tint = colors.textSecondary,
                                    modifier = Modifier.size(17.dp)
                                )
                                Text(
                                    text = "Not a Credit Card (Exclude)",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.textSecondary
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
        dismissButton = {
            TextButton(onClick = {
                onDismiss()
                onManageCards()
            }) {
                Text("Manage Cards")
            }
        }
    )
}

/**
 * Add, Rename & Remove Credit Cards Sheet (stored in SharedPreferences & backed up to JSON;
 * removing a card leaves past records untouched).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManageCardsSheet(
    db: ExpenseDb,
    cards: List<CreditCardAccount>,
    onCardsChanged: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val colors = SpendTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var showEditorForCard by remember { mutableStateOf<CreditCardAccount?>(null) }
    var isAddingNew by remember { mutableStateOf(false) }
    var pendingRemoveCard by remember { mutableStateOf<CreditCardAccount?>(null) }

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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Credit Cards",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )

                FilledTonalButton(
                    onClick = { isAddingNew = true },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(SpendIcons.Plus, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("Add Card")
                }
            }

            Text(
                text = "Auto-Listener assigns a card only when a notification uniquely matches its keywords. Otherwise it asks you to pick. Removing a card leaves past records untouched.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary
            )

            if (cards.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(SpendRadius.md),
                    color = colors.surfaceSubtle,
                    border = BorderStroke(1.dp, colors.cardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No credit cards configured. Tap 'Add Card' above to track a card alongside Savings (QR).",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    cards.forEach { card ->
                        Surface(
                            shape = RoundedCornerShape(SpendRadius.md),
                            color = colors.surfaceSubtle,
                            border = BorderStroke(1.dp, colors.cardBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(colors.accentLavender),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = SpendIcons.CreditCard,
                                        contentDescription = null,
                                        tint = colors.brandPrimary,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = card.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.textPrimary
                                    )
                                    Text(
                                        text = if (card.keywords.isEmpty()) {
                                            "Manual selection only (no auto-match keywords)"
                                        } else {
                                            "Match keywords: ${card.keywords.joinToString(", ")}"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textSecondary
                                    )
                                }

                                IconButton(
                                    onClick = { showEditorForCard = card },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = SpendIcons.Edit,
                                        contentDescription = "Rename or edit keywords",
                                        tint = colors.textSecondary,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }

                                IconButton(
                                    onClick = { pendingRemoveCard = card },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = SpendIcons.Trash,
                                        contentDescription = "Remove card",
                                        tint = colors.danger,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }
                    }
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

    if (isAddingNew || showEditorForCard != null) {
        val editing = showEditorForCard
        var cardName by remember(editing) { mutableStateOf(editing?.name ?: "") }
        var keywordsText by remember(editing) {
            mutableStateOf(editing?.keywords?.joinToString(", ") ?: "")
        }
        var errorMsg by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = {
                isAddingNew = false
                showEditorForCard = null
            },
            containerColor = colors.surfaceCard,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text(if (editing != null) "Edit Credit Card" else "Add Credit Card") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = cardName,
                        onValueChange = {
                            cardName = it
                            errorMsg = null
                        },
                        label = { Text("Card name (e.g. RHB Credit Card)") },
                        singleLine = true,
                        shape = RoundedCornerShape(SpendRadius.md),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = keywordsText,
                        onValueChange = { keywordsText = it },
                        label = { Text("Notification keywords (comma-separated)") },
                        placeholder = { Text("e.g. RHB Shell, 4821") },
                        singleLine = true,
                        shape = RoundedCornerShape(SpendRadius.md),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "Tip: Use distinctive words from the notification title (e.g. 'RHB Shell' vs 'RHB World' if you carry two RHB cards).",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                    if (errorMsg != null) {
                        Text(
                            text = errorMsg!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.danger
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.brandPrimary,
                        contentColor = colors.onBrandPrimary
                    ),
                    onClick = {
                        val res = if (editing != null) {
                            CardAccountsRegistry.updateCard(context, db, editing.id, cardName, keywordsText)
                        } else {
                            CardAccountsRegistry.addCard(context, cardName, keywordsText)
                        }
                        when (res) {
                            CategorySaveResult.SUCCESS -> {
                                onCardsChanged(if (editing != null) "Card updated" else "Card added")
                                isAddingNew = false
                                showEditorForCard = null
                            }
                            CategorySaveResult.DUPLICATE_NAME -> {
                                errorMsg = "A card with this name already exists."
                            }
                            CategorySaveResult.INVALID_NAME -> {
                                errorMsg = "Enter a valid card name."
                            }
                        }
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    isAddingNew = false
                    showEditorForCard = null
                }) {
                    Text("Cancel")
                }
            }
        )
    }

    pendingRemoveCard?.let { card ->
        AlertDialog(
            onDismissRequest = { pendingRemoveCard = null },
            containerColor = colors.surfaceCard,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text("Remove '${card.name}'?") },
            text = {
                Text(
                    "Remove '${card.name}' from active card summaries? Existing transaction records remain unchanged."
                )
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.dangerSolid,
                        contentColor = colors.onDangerSolid
                    ),
                    onClick = {
                        CardAccountsRegistry.removeCard(context, card.id)
                        pendingRemoveCard = null
                        onCardsChanged("Removed '${card.name}'")
                    }
                ) {
                    Text("Remove Card", color = colors.onDangerSolid)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoveCard = null }) {
                    Text("Cancel")
                }
            }
        )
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
                    imageVector = if (hasActiveFilters) SpendIcons.Search else SpendIcons.forCategory(selectedFilter),
                    contentDescription = null,
                    tint = colors.brandPrimary,
                    modifier = Modifier.size(24.dp)
                )
            }

            Text(
                text = when {
                    hasActiveFilters -> "No matching everyday transactions"
                    selectedFilter.equals("All", ignoreCase = true) -> "No everyday transactions yet"
                    else -> "No '$selectedFilter' everyday transactions"
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary
            )

            Text(
                text = when {
                    hasActiveFilters -> "Try adjusting your account filter, search query, or date range."
                    isAllTime -> "Make a card or QR payment for Auto-Listener to log it, or add one manually."
                    else -> "Nothing recorded for everyday spending this month yet. Switch period or tap below to add one."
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
                    Icon(SpendIcons.Plus, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Add Transaction")
                }
            }
        }
    }
}
