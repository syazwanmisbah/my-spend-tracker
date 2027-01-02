package com.personal.spendtracker

import org.json.JSONObject
import java.math.BigInteger
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToLong

enum class SplitMode(val label: String) {
    EQUAL("Equal"),
    PERCENTAGE("Percentage"),
    CUSTOM("Custom");

    companion object {
        fun fromDb(raw: String?): SplitMode =
            values().firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: EQUAL
    }
}

data class TripMember(
    val id: Long = 0,
    val uid: String = UUID.randomUUID().toString(),
    val tripId: Long,
    val name: String,
    val createdAt: Long = System.currentTimeMillis()
)

data class TripParticipant(
    val uid: String,
    val name: String,
    val isMe: Boolean
)

/**
 * Optional split attached to a "Me"-paid row in `expenses`.
 * If absent, the expense is implicitly "Paid by Me, 100% for Me".
 */
data class TripExpenseSplit(
    val expenseId: Long,
    val splitMode: SplitMode,
    val sharesCents: Map<String, Long>,
    val percentagesBps: Map<String, Int> = emptyMap()
)

/**
 * Trip expense paid by a friend. Stored in `trip_friend_expenses` (never in `expenses`)
 * so it never touches personal records, Card/QR totals, everyday budgets, or notification dedup.
 */
data class TripFriendExpense(
    val id: Long = 0,
    val uid: String = UUID.randomUUID().toString(),
    val tripId: Long,
    val paidByMemberUid: String,
    val description: String,
    val category: String = "Other",
    val amountCents: Long,
    val foreignAmount: Double = 0.0,
    val foreignCurrency: String = "",
    val exchangeRate: Double = 0.0,
    val splitMode: SplitMode = SplitMode.EQUAL,
    val sharesCents: Map<String, Long>,
    val timestamp: Long = System.currentTimeMillis(),
    val notes: String = "",
    val percentagesBps: Map<String, Int> = emptyMap()
) {
    val amountRm: Double
        get() = TripSplitEngine.centsToRm(amountCents)

    val hasForeignFx: Boolean
        get() = foreignAmount > 0.0 && foreignCurrency.isNotBlank() && exchangeRate > 0.0
}

/**
 * Recorded settlement transfer between two trip participants.
 * Stored in `trip_settlements` (never in `expenses`), so settling up is never treated as spending or income.
 */
data class TripSettlement(
    val id: Long = 0,
    val uid: String = UUID.randomUUID().toString(),
    val tripId: Long,
    val fromMemberUid: String,
    val toMemberUid: String,
    val amountCents: Long,
    val timestamp: Long = System.currentTimeMillis()
) {
    val amountRm: Double
        get() = TripSplitEngine.centsToRm(amountCents)
}

data class ParticipantTripBalance(
    val uid: String,
    val name: String,
    val isMe: Boolean,
    val paidExpensesCents: Long,
    val shareExpensesCents: Long,
    val settlementsSentCents: Long,
    val settlementsReceivedCents: Long,
    val netBalanceCents: Long
)

data class SuggestedSettlementTransfer(
    val fromUid: String,
    val fromName: String,
    val toUid: String,
    val toName: String,
    val amountCents: Long
)

data class TripSplitComputation(
    val participants: List<TripParticipant>,
    val totalGroupSpendCents: Long,
    val myPaidCents: Long,
    val myShareCents: Long,
    val balances: List<ParticipantTripBalance>,
    val suggestedTransfers: List<SuggestedSettlementTransfer>,
    val splitExpenseCount: Int,
    val friendExpenseCount: Int
) {
    val hasAnyGroupActivity: Boolean
        get() = participants.size > 1 || splitExpenseCount > 0 || friendExpenseCount > 0

    val isAllSettled: Boolean
        get() = balances.all { it.netBalanceCents == 0L }
}

sealed class FriendRemovalResult {
    object Removed : FriendRemovalResult()
    data class Blocked(val reason: String) : FriendRemovalResult()
}

object TripSplitEngine {
    const val ME_UID = "__ME__"
    const val ME_NAME = "Me"

    /** 100.00% expressed in integer basis points (1 bps = 0.01%). */
    const val TOTAL_PERCENT_BPS = 10_000

    fun rmToCents(amountRm: Double): Long {
        if (amountRm.isNaN() || amountRm.isInfinite() || amountRm <= 0.0) return 0L
        return (amountRm * 100.0).roundToLong().coerceAtLeast(0L)
    }

    fun centsToRm(cents: Long): Double = cents / 100.0

    fun formatCentsRm(
        cents: Long,
        masked: Boolean = ThemePreferences.hideAmounts,
        currency: String = "RM",
        showPlusForPositive: Boolean = false
    ): String {
        return formatFintechMoney(
            amount = centsToRm(cents),
            masked = masked,
            currency = currency,
            showPlusForPositive = showPlusForPositive
        )
    }

    /**
     * Exact string-to-basis-points parser supporting up to 2 decimal places (e.g. "33.34" -> 3334,
     * "12.5" -> 1250, "50" -> 5000). Values above 100% are intentionally NOT clamped so callers
     * can display the exact overage and disable Save.
     */
    fun parsePercentInputToBps(raw: String): Int {
        val cleaned = raw.trim().replace(',', '.')
        if (cleaned.isBlank()) return 0
        val parts = cleaned.split('.', limit = 2)
        val whole = parts[0].filter { it.isDigit() }.toLongOrNull() ?: 0L
        val decDigits = parts.getOrNull(1)?.filter { it.isDigit() }.orEmpty()
        val frac = when (decDigits.length) {
            0 -> 0L
            1 -> (decDigits.toLongOrNull() ?: 0L) * 10L
            else -> decDigits.take(2).toLongOrNull() ?: 0L
        }
        return (whole * 100L + frac).coerceIn(0L, 1_000_000L).toInt()
    }

    /**
     * Formats basis points for editable percentage inputs (e.g. 5000 -> "50", 1250 -> "12.5",
     * 3334 -> "33.34", 0 -> "").
     */
    fun formatBpsPlainInput(bps: Int): String {
        if (bps <= 0) return ""
        val whole = bps / 100
        val frac = bps % 100
        return when {
            frac == 0 -> whole.toString()
            frac % 10 == 0 -> "$whole.${frac / 10}"
            else -> String.format(Locale.US, "%d.%02d", whole, frac)
        }
    }

    /**
     * Formats basis points with 2 decimal places for summary/status labels (e.g. 3334 -> "33.34%").
     */
    fun formatBpsLabel(bps: Int): String {
        val absBps = abs(bps.toLong())
        val prefix = if (bps < 0) "-" else ""
        return String.format(Locale.US, "%s%d.%02d%%", prefix, absBps / 100L, absBps % 100L)
    }

    fun buildParticipants(members: List<TripMember>): List<TripParticipant> {
        val list = mutableListOf(TripParticipant(uid = ME_UID, name = ME_NAME, isMe = true))
        members
            .sortedWith(compareBy<TripMember> { it.name.lowercase(Locale.US) }.thenBy { it.id })
            .forEach { member ->
                if (member.uid != ME_UID && list.none { it.uid == member.uid }) {
                    list.add(TripParticipant(uid = member.uid, name = member.name, isMe = false))
                }
            }
        return list
    }

    private fun orderUids(
        uids: Collection<String>,
        orderedParticipants: List<TripParticipant>? = null
    ): List<String> {
        val distinct = uids.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        return if (orderedParticipants != null) {
            val knownOrder = orderedParticipants.map { it.uid }
            distinct.sortedWith(
                compareBy<String> { uid ->
                    val idx = knownOrder.indexOf(uid)
                    if (idx >= 0) idx else Int.MAX_VALUE
                }.thenBy { it }
            )
        } else {
            distinct.sortedWith(
                compareBy<String> { if (it == ME_UID) 0 else 1 }.thenBy { it }
            )
        }
    }

    /**
     * Splits `totalCents` equally across `selectedUids` in exact integer sen so the sum of
     * returned shares ALWAYS equals `totalCents`. Remainder sen (+1 each) are assigned
     * deterministically in the order of `orderedParticipants` (Me first, then friends alphabetically).
     */
    fun computeEqualSharesCents(
        totalCents: Long,
        selectedUids: Collection<String>,
        orderedParticipants: List<TripParticipant>? = null
    ): Map<String, Long> {
        val cleanTotal = totalCents.coerceAtLeast(0L)
        val orderedUids = orderUids(selectedUids, orderedParticipants)
        if (orderedUids.isEmpty()) return emptyMap()

        val count = orderedUids.size
        val baseShare = cleanTotal / count
        val remainder = (cleanTotal % count).toInt()

        val out = LinkedHashMap<String, Long>(count)
        orderedUids.forEachIndexed { index, uid ->
            val share = baseShare + if (index < remainder) 1L else 0L
            if (share > 0L) {
                out[uid] = share
            }
        }
        return out
    }

    /**
     * Splits 100.00% (`10_000` bps) equally across `selectedUids` so the sum ALWAYS equals
     * exact `10_000` bps (e.g. 3 people -> 33.34%, 33.33%, 33.33%).
     */
    fun computeEqualPercentagesBps(
        selectedUids: Collection<String>,
        orderedParticipants: List<TripParticipant>? = null
    ): Map<String, Int> {
        val orderedUids = orderUids(selectedUids, orderedParticipants)
        if (orderedUids.isEmpty()) return emptyMap()

        val count = orderedUids.size
        val baseBps = TOTAL_PERCENT_BPS / count
        val remainder = TOTAL_PERCENT_BPS % count

        val out = LinkedHashMap<String, Int>(count)
        orderedUids.forEachIndexed { index, uid ->
            val bps = baseBps + if (index < remainder) 1 else 0
            if (bps > 0) {
                out[uid] = bps
            }
        }
        return out
    }

    /**
     * Splits whatever percentage remains under 100.00% equally across `unfilledUids`,
     * leaving filled participants' entered percentages untouched.
     */
    fun splitRemainingPercentageEquallyBps(
        currentBps: Map<String, Int>,
        unfilledUids: Collection<String>,
        orderedParticipants: List<TripParticipant>? = null
    ): Map<String, Int> {
        val orderedUnfilled = orderUids(unfilledUids, orderedParticipants)
        if (orderedUnfilled.isEmpty()) return currentBps
        val unfilledSet = orderedUnfilled.toSet()

        val usedBps = currentBps.entries
            .filter { it.key !in unfilledSet && it.value > 0 }
            .sumOf { it.value }
        val remainingBps = (TOTAL_PERCENT_BPS - usedBps).coerceAtLeast(0)
        if (remainingBps <= 0) return currentBps

        val count = orderedUnfilled.size
        val baseBps = remainingBps / count
        val remainder = remainingBps % count

        val out = LinkedHashMap<String, Int>()
        for ((uid, bps) in currentBps) {
            if (uid !in unfilledSet && bps > 0) {
                out[uid] = bps
            }
        }
        orderedUnfilled.forEachIndexed { index, uid ->
            val assigned = baseBps + if (index < remainder) 1 else 0
            if (assigned > 0) {
                out[uid] = assigned
            }
        }
        return out
    }

    /**
     * Live HALF_UP RM-sen preview for a single participant while typing percentages
     * (shows exact `% of total` without scaling even when total is not yet 100%).
     */
    fun previewShareFromBpsCents(totalCents: Long, bps: Int): Long {
        if (totalCents <= 0L || bps <= 0) return 0L
        val num = BigInteger.valueOf(totalCents).multiply(BigInteger.valueOf(bps.toLong()))
        val half = BigInteger.valueOf((TOTAL_PERCENT_BPS / 2).toLong())
        val denom = BigInteger.valueOf(TOTAL_PERCENT_BPS.toLong())
        return num.add(half).divide(denom).toLong().coerceAtLeast(0L)
    }

    /**
     * Converts integer basis-point percentages into exact integer sen shares using
     * exact BigInteger largest-remainder rounding so shares ALWAYS add up to `totalCents`.
     * Tie-breaking follows `orderedParticipants` (Me first, then friends alphabetically).
     */
    fun computeSharesFromPercentagesBps(
        totalCents: Long,
        percentagesBps: Map<String, Int>,
        orderedParticipants: List<TripParticipant>? = null
    ): Map<String, Long> {
        val cleanTotal = totalCents.coerceAtLeast(0L)
        if (cleanTotal == 0L) return emptyMap()

        val valid = percentagesBps.filter { it.key.isNotBlank() && it.value > 0 }
        if (valid.isEmpty()) return mapOf(ME_UID to cleanTotal)

        val orderedKeys = orderUids(valid.keys, orderedParticipants)
        val denomLong = valid.values.sumOf { it.toLong() }
        if (denomLong <= 0L) return mapOf(ME_UID to cleanTotal)

        val totalBig = BigInteger.valueOf(cleanTotal)
        val denomBig = BigInteger.valueOf(denomLong)

        data class PctAllocation(
            val uid: String,
            val orderIndex: Int,
            val floorCents: Long,
            val remainder: BigInteger
        )

        val allocations = orderedKeys.mapIndexed { idx, uid ->
            val bps = valid[uid] ?: 0
            val divRem = totalBig.multiply(BigInteger.valueOf(bps.toLong())).divideAndRemainder(denomBig)
            PctAllocation(
                uid = uid,
                orderIndex = idx,
                floorCents = divRem[0].toLong().coerceAtLeast(0L),
                remainder = divRem[1]
            )
        }

        val floorSum = allocations.sumOf { it.floorCents }
        var leftover = (cleanTotal - floorSum).coerceAtLeast(0L).toInt()

        val rankedForBonus = allocations.sortedWith(
            compareByDescending<PctAllocation> { it.remainder }
                .thenBy { it.orderIndex }
        )

        val bonusByUid = mutableMapOf<String, Long>()
        for (item in rankedForBonus) {
            if (leftover <= 0) break
            bonusByUid[item.uid] = (bonusByUid[item.uid] ?: 0L) + 1L
            leftover--
        }

        val out = LinkedHashMap<String, Long>()
        for (alloc in allocations) {
            val updated = alloc.floorCents + (bonusByUid[alloc.uid] ?: 0L)
            if (updated > 0L) {
                out[alloc.uid] = updated
            }
        }
        return out
    }

    /**
     * Derives exact `10_000`-bps percentages from existing cent shares via largest-remainder rounding
     * (used as a defensive fallback if a percentage split ever lacked stored `percentages_json`).
     */
    fun deriveFallbackPercentagesBps(
        sharesCents: Map<String, Long>,
        orderedParticipants: List<TripParticipant>? = null
    ): Map<String, Int> {
        val valid = sharesCents.filter { it.key.isNotBlank() && it.value > 0L }
        if (valid.isEmpty()) return emptyMap()

        val orderedKeys = orderUids(valid.keys, orderedParticipants)
        val totalCents = valid.values.sum()
        if (totalCents <= 0L) return emptyMap()

        val totalBpsBig = BigInteger.valueOf(TOTAL_PERCENT_BPS.toLong())
        val denomBig = BigInteger.valueOf(totalCents)

        data class BpsAllocation(
            val uid: String,
            val orderIndex: Int,
            val floorBps: Int,
            val remainder: BigInteger
        )

        val allocations = orderedKeys.mapIndexed { idx, uid ->
            val cents = valid[uid] ?: 0L
            val divRem = BigInteger.valueOf(cents).multiply(totalBpsBig).divideAndRemainder(denomBig)
            BpsAllocation(
                uid = uid,
                orderIndex = idx,
                floorBps = divRem[0].toInt().coerceAtLeast(0),
                remainder = divRem[1]
            )
        }

        val floorSum = allocations.sumOf { it.floorBps }
        var leftover = (TOTAL_PERCENT_BPS - floorSum).coerceAtLeast(0)

        val rankedForBonus = allocations.sortedWith(
            compareByDescending<BpsAllocation> { it.remainder }
                .thenBy { it.orderIndex }
        )

        val bonusByUid = mutableMapOf<String, Int>()
        for (item in rankedForBonus) {
            if (leftover <= 0) break
            bonusByUid[item.uid] = (bonusByUid[item.uid] ?: 0) + 1
            leftover--
        }

        val out = LinkedHashMap<String, Int>()
        for (alloc in allocations) {
            val updated = alloc.floorBps + (bonusByUid[alloc.uid] ?: 0)
            if (updated > 0) {
                out[alloc.uid] = updated
            }
        }
        return out
    }

    /**
     * Proportionally rescales an existing share map in exact integer sen when an expense's RM amount
     * is edited later (for example, correcting a foreign card transaction once the statement settles).
     * When `mode == SplitMode.PERCENTAGE` and `percentagesBps` is present, recomputes directly from
     * the saved percentages so exact basis points are preserved.
     */
    fun rescaleSharesToTotalCents(
        existingShares: Map<String, Long>,
        mode: SplitMode,
        newTotalCents: Long,
        orderedParticipants: List<TripParticipant>? = null,
        percentagesBps: Map<String, Int> = emptyMap()
    ): Map<String, Long> {
        val cleanNewTotal = newTotalCents.coerceAtLeast(0L)
        if (mode == SplitMode.PERCENTAGE && percentagesBps.values.any { it > 0 }) {
            return computeSharesFromPercentagesBps(cleanNewTotal, percentagesBps, orderedParticipants)
        }

        val positiveEntries = existingShares.filter { it.key.isNotBlank() && it.value > 0L }
        if (positiveEntries.isEmpty()) {
            return mapOf(ME_UID to cleanNewTotal)
        }
        if (mode == SplitMode.EQUAL) {
            return computeEqualSharesCents(cleanNewTotal, positiveEntries.keys, orderedParticipants)
        }

        val oldSum = positiveEntries.values.sum()
        if (oldSum <= 0L) {
            return computeEqualSharesCents(cleanNewTotal, positiveEntries.keys, orderedParticipants)
        }
        if (oldSum == cleanNewTotal) return positiveEntries

        data class FractionalAllocation(
            val uid: String,
            val floorCents: Long,
            val remainderFraction: Double
        )

        val allocations = positiveEntries.entries.map { (uid, oldCents) ->
            val exact = (oldCents.toDouble() * cleanNewTotal.toDouble()) / oldSum.toDouble()
            val floored = exact.toLong().coerceAtLeast(0L)
            FractionalAllocation(
                uid = uid,
                floorCents = floored,
                remainderFraction = exact - floored.toDouble()
            )
        }

        val floorSum = allocations.sumOf { it.floorCents }
        var leftover = (cleanNewTotal - floorSum).coerceAtLeast(0L).toInt()

        val sortedByFraction = allocations.sortedWith(
            compareByDescending<FractionalAllocation> { it.remainderFraction }
                .thenBy { if (it.uid == ME_UID) 0 else 1 }
                .thenBy { it.uid }
        )

        val bonusByUid = mutableMapOf<String, Long>()
        for (item in sortedByFraction) {
            if (leftover <= 0) break
            bonusByUid[item.uid] = (bonusByUid[item.uid] ?: 0L) + 1L
            leftover--
        }

        val result = LinkedHashMap<String, Long>()
        for ((uid, _) in positiveEntries) {
            val alloc = allocations.first { it.uid == uid }
            val updated = alloc.floorCents + (bonusByUid[uid] ?: 0L)
            if (updated > 0L) {
                result[uid] = updated
            }
        }
        return result
    }

    fun serializeSharesJson(sharesCents: Map<String, Long>): String {
        val obj = JSONObject()
        for ((uid, cents) in sharesCents) {
            val cleanUid = uid.trim()
            if (cleanUid.isNotBlank() && cents > 0L) {
                obj.put(cleanUid, cents)
            }
        }
        return obj.toString()
    }

    fun parseSharesJson(rawJson: String?): Map<String, Long> {
        if (rawJson.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(rawJson)
            val map = LinkedHashMap<String, Long>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next().trim()
                val v = obj.optLong(k, 0L)
                if (k.isNotBlank() && v > 0L) {
                    map[k] = v
                }
            }
            map
        }.getOrDefault(emptyMap())
    }

    fun serializePercentagesJson(percentagesBps: Map<String, Int>): String {
        val obj = JSONObject()
        for ((uid, bps) in percentagesBps) {
            val cleanUid = uid.trim()
            if (cleanUid.isNotBlank() && bps > 0) {
                obj.put(cleanUid, bps)
            }
        }
        return obj.toString()
    }

    fun parsePercentagesJson(rawJson: String?): Map<String, Int> {
        if (rawJson.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(rawJson)
            val map = LinkedHashMap<String, Int>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next().trim()
                val v = obj.optInt(k, 0)
                if (k.isNotBlank() && v > 0) {
                    map[k] = v
                }
            }
            map
        }.getOrDefault(emptyMap())
    }

    /**
     * True when a split map represents the default unsplit personal state ("Paid by Me, 100% for Me").
     */
    fun isMeOnlyShareMap(sharesCents: Map<String, Long>, totalCents: Long): Boolean {
        val nonZero = sharesCents.filterValues { it > 0L }
        return nonZero.size == 1 && nonZero[ME_UID] == totalCents
    }

    /**
     * Resolves "My share" in integer sen for a Me-paid expense.
     * Unsplit records return 100% of the expense amount.
     */
    fun myShareForMeExpenseCents(
        expense: Expense,
        split: TripExpenseSplit?
    ): Long {
        val totalCents = rmToCents(expense.amount)
        if (split == null || (split.sharesCents.isEmpty() && split.percentagesBps.isEmpty())) {
            return totalCents
        }
        val normalized = normalizeSharesAgainstTotal(
            rawShares = split.sharesCents,
            mode = split.splitMode,
            expectedTotalCents = totalCents,
            percentagesBps = split.percentagesBps
        )
        return normalized[ME_UID] ?: 0L
    }

    private fun normalizeSharesAgainstTotal(
        rawShares: Map<String, Long>,
        mode: SplitMode,
        expectedTotalCents: Long,
        percentagesBps: Map<String, Int> = emptyMap()
    ): Map<String, Long> {
        val valid = rawShares.filter { it.key.isNotBlank() && it.value > 0L }
        if (valid.isEmpty()) {
            return if (mode == SplitMode.PERCENTAGE && percentagesBps.values.any { it > 0 }) {
                computeSharesFromPercentagesBps(expectedTotalCents, percentagesBps)
            } else {
                mapOf(ME_UID to expectedTotalCents)
            }
        }
        val sum = valid.values.sum()
        return if (sum == expectedTotalCents) {
            valid
        } else {
            rescaleSharesToTotalCents(valid, mode, expectedTotalCents, percentagesBps = percentagesBps)
        }
    }

    /**
     * Master trip split & settle-up solver (all arithmetic in integer sen).
     */
    fun computeTripSummary(
        members: List<TripMember>,
        meSpendingExpenses: List<Expense>,
        meExpenseSplits: Map<Long, TripExpenseSplit>,
        friendExpenses: List<TripFriendExpense>,
        settlements: List<TripSettlement>
    ): TripSplitComputation {
        val baseParticipants = buildParticipants(members).toMutableList()
        val participantMap = LinkedHashMap<String, TripParticipant>()
        baseParticipants.forEach { participantMap[it.uid] = it }

        fun ensureParticipant(uid: String) {
            val clean = uid.trim()
            if (clean.isNotBlank() && !participantMap.containsKey(clean)) {
                val fallbackName = if (clean == ME_UID) ME_NAME else "Friend"
                participantMap[clean] = TripParticipant(uid = clean, name = fallbackName, isMe = (clean == ME_UID))
            }
        }

        val paidByUid = mutableMapOf<String, Long>()
        val shareByUid = mutableMapOf<String, Long>()
        val settledSentByUid = mutableMapOf<String, Long>()
        val settledRecvByUid = mutableMapOf<String, Long>()

        var activeSplitMeCount = 0

        // 1. Expenses paid by Me (from `expenses` table)
        for (exp in meSpendingExpenses) {
            val totalCents = rmToCents(exp.amount)
            if (totalCents <= 0L) continue

            paidByUid[ME_UID] = (paidByUid[ME_UID] ?: 0L) + totalCents

            val split = meExpenseSplits[exp.id]
            if (split == null || (split.sharesCents.isEmpty() && split.percentagesBps.isEmpty())) {
                shareByUid[ME_UID] = (shareByUid[ME_UID] ?: 0L) + totalCents
            } else {
                val normalized = normalizeSharesAgainstTotal(
                    rawShares = split.sharesCents,
                    mode = split.splitMode,
                    expectedTotalCents = totalCents,
                    percentagesBps = split.percentagesBps
                )
                if (!isMeOnlyShareMap(normalized, totalCents)) {
                    activeSplitMeCount++
                }
                for ((uid, shareCents) in normalized) {
                    if (shareCents <= 0L) continue
                    ensureParticipant(uid)
                    shareByUid[uid] = (shareByUid[uid] ?: 0L) + shareCents
                }
            }
        }

        // 2. Expenses paid by Friends (from `trip_friend_expenses` table)
        for (fExp in friendExpenses) {
            val totalCents = fExp.amountCents.coerceAtLeast(0L)
            if (totalCents <= 0L) continue

            ensureParticipant(fExp.paidByMemberUid)
            paidByUid[fExp.paidByMemberUid] = (paidByUid[fExp.paidByMemberUid] ?: 0L) + totalCents

            val normalized = if (fExp.sharesCents.isEmpty() && fExp.percentagesBps.isEmpty()) {
                mapOf(fExp.paidByMemberUid to totalCents)
            } else {
                normalizeSharesAgainstTotal(
                    rawShares = fExp.sharesCents,
                    mode = fExp.splitMode,
                    expectedTotalCents = totalCents,
                    percentagesBps = fExp.percentagesBps
                )
            }

            for ((uid, shareCents) in normalized) {
                if (shareCents <= 0L) continue
                ensureParticipant(uid)
                shareByUid[uid] = (shareByUid[uid] ?: 0L) + shareCents
            }
        }

        // 3. Settlements paid between participants (from `trip_settlements` table)
        for (st in settlements) {
            val cents = st.amountCents.coerceAtLeast(0L)
            if (cents <= 0L || st.fromMemberUid == st.toMemberUid) continue
            ensureParticipant(st.fromMemberUid)
            ensureParticipant(st.toMemberUid)
            settledSentByUid[st.fromMemberUid] = (settledSentByUid[st.fromMemberUid] ?: 0L) + cents
            settledRecvByUid[st.toMemberUid] = (settledRecvByUid[st.toMemberUid] ?: 0L) + cents
        }

        val orderedParticipants = participantMap.values.toList()
        val balances = orderedParticipants.map { p ->
            val paid = paidByUid[p.uid] ?: 0L
            val share = shareByUid[p.uid] ?: 0L
            val sent = settledSentByUid[p.uid] ?: 0L
            val recv = settledRecvByUid[p.uid] ?: 0L
            // Positive netBalance = person is owed money back; Negative = person owes money.
            val net = (paid - share) + sent - recv
            ParticipantTripBalance(
                uid = p.uid,
                name = p.name,
                isMe = p.isMe,
                paidExpensesCents = paid,
                shareExpensesCents = share,
                settlementsSentCents = sent,
                settlementsReceivedCents = recv,
                netBalanceCents = net
            )
        }

        val suggestedTransfers = simplifyDebtsFewestPayments(balances)
        val totalGroupCents = balances.sumOf { it.paidExpensesCents }
        val myBalance = balances.firstOrNull { it.uid == ME_UID }

        return TripSplitComputation(
            participants = orderedParticipants,
            totalGroupSpendCents = totalGroupCents,
            myPaidCents = myBalance?.paidExpensesCents ?: 0L,
            myShareCents = myBalance?.shareExpensesCents ?: 0L,
            balances = balances,
            suggestedTransfers = suggestedTransfers,
            splitExpenseCount = activeSplitMeCount,
            friendExpenseCount = friendExpenses.size
        )
    }

    /**
     * Greedy largest-debtor to largest-creditor solver with exact-amount pair matching first,
     * producing the fewest simple transfers needed to settle everyone to 0 sen.
     */
    fun simplifyDebtsFewestPayments(
        balances: List<ParticipantTripBalance>
    ): List<SuggestedSettlementTransfer> {
        data class OpenNode(
            val uid: String,
            val name: String,
            var cents: Long
        )

        val debtors = balances
            .filter { it.netBalanceCents < 0L }
            .map { OpenNode(it.uid, it.name, -it.netBalanceCents) }
            .toMutableList()

        val creditors = balances
            .filter { it.netBalanceCents > 0L }
            .map { OpenNode(it.uid, it.name, it.netBalanceCents) }
            .toMutableList()

        val transfers = mutableListOf<SuggestedSettlementTransfer>()

        // Pass 1: Clear any exact 1-to-1 matching debtor/creditor pairs first (reduces transfer count)
        val debtorIter = debtors.iterator()
        while (debtorIter.hasNext()) {
            val d = debtorIter.next()
            val exactCreditorIdx = creditors.indexOfFirst { it.cents == d.cents }
            if (exactCreditorIdx >= 0) {
                val c = creditors.removeAt(exactCreditorIdx)
                transfers.add(
                    SuggestedSettlementTransfer(
                        fromUid = d.uid,
                        fromName = d.name,
                        toUid = c.uid,
                        toName = c.name,
                        amountCents = d.cents
                    )
                )
                debtorIter.remove()
            }
        }

        // Pass 2: Match largest remaining debtor against largest remaining creditor
        while (debtors.isNotEmpty() && creditors.isNotEmpty()) {
            debtors.sortWith(compareByDescending<OpenNode> { it.cents }.thenBy { it.name.lowercase(Locale.US) })
            creditors.sortWith(compareByDescending<OpenNode> { it.cents }.thenBy { it.name.lowercase(Locale.US) })

            val d = debtors.first()
            val c = creditors.first()
            val transferCents = minOf(d.cents, c.cents)

            if (transferCents > 0L) {
                transfers.add(
                    SuggestedSettlementTransfer(
                        fromUid = d.uid,
                        fromName = d.name,
                        toUid = c.uid,
                        toName = c.name,
                        amountCents = transferCents
                    )
                )
            }

            d.cents -= transferCents
            c.cents -= transferCents

            if (d.cents <= 0L) debtors.removeAt(0)
            if (c.cents <= 0L) creditors.removeAt(0)
        }

        return transfers
    }

    /**
     * Formats a clean, plain-text group trip summary ready to paste or share directly to WhatsApp.
     */
    fun buildWhatsAppShareSummary(
        trip: Trip,
        summary: TripSplitComputation,
        settlements: List<TripSettlement>,
        zone: ZoneId = ZoneId.systemDefault()
    ): String {
        val dateFmt = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.US)
        val startStr = Instant.ofEpochMilli(trip.startDate).atZone(zone).toLocalDate().format(dateFmt)
        val endStr = Instant.ofEpochMilli(trip.endDate).atZone(zone).toLocalDate().format(dateFmt)
        val nameByUid = summary.participants.associate { it.uid to it.name }

        val sb = StringBuilder()
        sb.append("✈️ *").append(trip.name).append("* — Trip Split Summary\n")
        sb.append(startStr).append(" – ").append(endStr).append("\n\n")

        sb.append("💰 *Total Group Spend:* ")
            .append(formatCentsRm(summary.totalGroupSpendCents, masked = false))
            .append("\n")

        for (b in summary.balances) {
            sb.append("• ")
                .append(b.name)
                .append(": Paid ")
                .append(formatCentsRm(b.paidExpensesCents, masked = false))
                .append(" | Share ")
                .append(formatCentsRm(b.shareExpensesCents, masked = false))
                .append("\n")
        }

        if (settlements.isNotEmpty()) {
            sb.append("\n💸 *Settled Already:*\n")
            for (st in settlements.sortedBy { it.timestamp }) {
                val fromName = nameByUid[st.fromMemberUid] ?: "Friend"
                val toName = nameByUid[st.toMemberUid] ?: "Friend"
                sb.append("• ")
                    .append(fromName)
                    .append(" paid ")
                    .append(toName)
                    .append(": ")
                    .append(formatCentsRm(st.amountCents, masked = false))
                    .append("\n")
            }
        }

        sb.append("\n📊 *Net Balances:*\n")
        for (b in summary.balances) {
            val statusText = when {
                b.netBalanceCents > 0L ->
                    "+${formatCentsRm(b.netBalanceCents, masked = false)} (gets back)"
                b.netBalanceCents < 0L ->
                    "-${formatCentsRm(abs(b.netBalanceCents), masked = false)} (owes)"
                else -> "RM 0.00 (settled)"
            }
            sb.append("• ").append(b.name).append(": ").append(statusText).append("\n")
        }

        sb.append("\n✅ *Settle Up (Fewest Payments):*\n")
        if (summary.suggestedTransfers.isEmpty()) {
            sb.append("Everyone is settled up! 🎉")
        } else {
            summary.suggestedTransfers.forEachIndexed { idx, tr ->
                sb.append("• ")
                    .append(tr.fromName)
                    .append(" ➔ ")
                    .append(tr.toName)
                    .append(": ")
                    .append(formatCentsRm(tr.amountCents, masked = false))
                if (idx < summary.suggestedTransfers.lastIndex) sb.append("\n")
            }
        }

        return sb.toString()
    }
}
