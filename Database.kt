package com.personal.spendtracker

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.YearMonth
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

object LiveSync {
    var revision by mutableStateOf(0L)

    fun notifyDbChanged() {
        Handler(Looper.getMainLooper()).post {
            revision = System.currentTimeMillis()
        }
    }
}

enum class CategorySaveResult {
    SUCCESS,
    DUPLICATE_NAME,
    INVALID_NAME
}

data class CreditCardAccount(
    val id: String,
    val name: String,
    val keywords: List<String>
)

sealed class CardMatchResult {
    data class Unique(val card: CreditCardAccount) : CardMatchResult()
    data class Ambiguous(val candidates: List<CreditCardAccount>) : CardMatchResult()
    object None : CardMatchResult()
}

/**
 * Persists user-managed credit cards in SharedPreferences (no SQLite schema change)
 * and provides strict notification/source matching without guessing.
 */
object CardAccountsRegistry {
    const val SAVINGS_QR_ACCOUNT = "Savings (QR)"
    const val OTHER_NON_CARD_METHOD = "Other / Non-Card"

    private const val PREFS_NAME = "spend_card_accounts_prefs"
    private const val KEY_CARDS_JSON = "cards_json"
    private const val KEY_SEEDED_INITIAL = "seeded_initial_rhb"

    private val LOCK = Any()

    private val GenericCardWords = setOf(
        "credit", "card", "cards", "debit", "visa", "mastercard", "master",
        "amex", "american", "express", "bank", "berhad", "bhd", "islamic",
        "amanah", "platinum", "gold", "signature", "infinite", "world", "my"
    )

    private val RetailCobrandWords = setOf(
        "shell", "petronas", "petron", "aeon", "shopee", "grab", "lazada",
        "airasia", "watsons", "watson", "guardian", "ikea", "lotus", "giant"
    )

    private val KnownBankIssuersRegex = Regex(
        """\b(?:rhb|maybank|mbb|cimb|hsbc|uob|ocbc|citibank|citi|hong\s*leong|hlb|ambank|public\s*bank|pbb|standard\s*chartered|scb|affin|alliance|bank\s*islam|bsn)\b""",
        RegexOption.IGNORE_CASE
    )

    private val ExplicitCardBillRegex = Regex(
        """\b(?:(?:credit\s*card|cc)\s*(?:bill|payment|repayment|settlement|payoff)|pay(?:ment)?\s+(?:for\s+|to\s+)?(?:credit\s*card|cc)|card\s+(?:repayment|settlement))\b""",
        RegexOption.IGNORE_CASE
    )

    private val CreditCardPhraseRegex = Regex(
        """\bcredit\s*card\b""",
        RegexOption.IGNORE_CASE
    )

    private val CardBillIndicatorRegex = Regex(
        """\b(?:credit|card|cards|cc|visa|mastercard|amex|bill|repayment|settlement)\b""",
        RegexOption.IGNORE_CASE
    )

    @Volatile
    private var initialized = false

    @Volatile
    private var cachedCards: List<CreditCardAccount> = listOf(
        CreditCardAccount(
            id = "card_rhb_default",
            name = "RHB Credit Card",
            keywords = listOf("RHB")
        )
    )

    var revision by mutableStateOf(0L)
        private set

    private fun bumpRevision() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            revision = System.currentTimeMillis()
        } else {
            Handler(Looper.getMainLooper()).post {
                revision = System.currentTimeMillis()
            }
        }
        LiveSync.notifyDbChanged()
    }

    fun init(context: Context) {
        if (initialized) return
        synchronized(LOCK) {
            if (initialized) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val seeded = prefs.getBoolean(KEY_SEEDED_INITIAL, false)
            val rawJson = prefs.getString(KEY_CARDS_JSON, null)

            if (!seeded && rawJson == null) {
                val defaultCards = listOf(
                    CreditCardAccount(
                        id = "card_rhb_default",
                        name = "RHB Credit Card",
                        keywords = listOf("RHB")
                    )
                )
                cachedCards = defaultCards
                prefs.edit()
                    .putBoolean(KEY_SEEDED_INITIAL, true)
                    .putString(KEY_CARDS_JSON, serializeCards(defaultCards).toString())
                    .apply()
            } else if (rawJson != null) {
                cachedCards = runCatching { parseCardsArray(JSONArray(rawJson)) }
                    .getOrDefault(emptyList())
                if (!seeded) {
                    prefs.edit().putBoolean(KEY_SEEDED_INITIAL, true).apply()
                }
            } else {
                cachedCards = emptyList()
            }
            initialized = true
        }
    }

    fun getCards(context: Context? = null): List<CreditCardAccount> {
        if (context != null && !initialized) {
            init(context)
        }
        return cachedCards
    }

    fun parseKeywordsInput(rawKeywords: String, fallbackCardName: String): List<String> {
        val explicit = rawKeywords
            .split(',', ';', '\n')
            .map { it.trim().replace(Regex("""\s+"""), " ") }
            .filter { it.length >= 2 }
            .distinctBy { it.lowercase(Locale.US) }
        if (explicit.isNotEmpty()) return explicit

        // Derive non-generic identifier phrase from card name if left blank
        val strippedTokens = fallbackCardName
            .trim()
            .split(Regex("""[\s\-_/()]+"""))
            .map { it.trim() }
            .filter { token ->
                token.length >= 2 && token.lowercase(Locale.US) !in GenericCardWords
            }
        val phrase = strippedTokens.joinToString(" ").trim()
        return if (phrase.length >= 2) listOf(phrase) else emptyList()
    }

    fun addCard(
        context: Context,
        rawName: String,
        rawKeywords: String = ""
    ): CategorySaveResult {
        init(context)
        val cleanName = rawName.trim().replace(Regex("""\s+"""), " ")
        if (!isValidCardName(cleanName)) return CategorySaveResult.INVALID_NAME

        synchronized(LOCK) {
            if (cachedCards.any { it.name.equals(cleanName, ignoreCase = true) }) {
                return CategorySaveResult.DUPLICATE_NAME
            }
            val keywords = parseKeywordsInput(rawKeywords, cleanName)
            val newCard = CreditCardAccount(
                id = "card_${UUID.randomUUID().toString().replace("-", "").take(12)}",
                name = cleanName,
                keywords = keywords
            )
            val updated = cachedCards + newCard
            persistLocked(context, updated)
        }
        bumpRevision()
        return CategorySaveResult.SUCCESS
    }

    fun updateCard(
        context: Context,
        db: ExpenseDb,
        cardId: String,
        rawNewName: String,
        rawKeywords: String
    ): CategorySaveResult {
        init(context)
        val cleanNewName = rawNewName.trim().replace(Regex("""\s+"""), " ")
        if (!isValidCardName(cleanNewName)) return CategorySaveResult.INVALID_NAME

        var oldNameToCascade: String? = null
        synchronized(LOCK) {
            val target = cachedCards.firstOrNull { it.id == cardId }
                ?: return CategorySaveResult.INVALID_NAME
            val duplicate = cachedCards.any {
                it.id != cardId && it.name.equals(cleanNewName, ignoreCase = true)
            }
            if (duplicate) return CategorySaveResult.DUPLICATE_NAME

            val keywords = parseKeywordsInput(rawKeywords, cleanNewName)
            val updated = cachedCards.map { card ->
                if (card.id == cardId) {
                    card.copy(name = cleanNewName, keywords = keywords)
                } else {
                    card
                }
            }
            if (target.name != cleanNewName) {
                oldNameToCascade = target.name
            }
            persistLocked(context, updated)
        }

        oldNameToCascade?.let { previousName ->
            db.renamePaymentMethod(previousName, cleanNewName)
        }
        bumpRevision()
        return CategorySaveResult.SUCCESS
    }

    /**
     * Removes a card from active tracking without deleting or modifying any old records.
     */
    fun removeCard(context: Context, cardId: String) {
        init(context)
        var changed = false
        synchronized(LOCK) {
            val updated = cachedCards.filterNot { it.id == cardId }
            if (updated.size != cachedCards.size) {
                persistLocked(context, updated)
                changed = true
            }
        }
        if (changed) bumpRevision()
    }

    private fun isValidCardName(name: String): Boolean {
        if (name.isBlank()) return false
        val lower = name.lowercase(Locale.US)
        return lower != "all" &&
            lower != SAVINGS_QR_ACCOUNT.lowercase(Locale.US) &&
            lower != OTHER_NON_CARD_METHOD.lowercase(Locale.US) &&
            lower != "total card + qr"
    }

    private fun persistLocked(context: Context, cards: List<CreditCardAccount>) {
        cachedCards = cards
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SEEDED_INITIAL, true)
            .putString(KEY_CARDS_JSON, serializeCards(cards).toString())
            .apply()
    }

    fun exportJsonArray(context: Context? = null): JSONArray {
        val cards = getCards(context)
        return serializeCards(cards)
    }

    private fun serializeCards(cards: List<CreditCardAccount>): JSONArray {
        val arr = JSONArray()
        for (card in cards) {
            val kwArr = JSONArray()
            card.keywords.forEach { kwArr.put(it) }
            arr.put(
                JSONObject()
                    .put("id", card.id)
                    .put("name", card.name)
                    .put("keywords", kwArr)
            )
        }
        return arr
    }

    fun parseCardsArray(arr: JSONArray): List<CreditCardAccount> {
        val result = mutableListOf<CreditCardAccount>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val name = obj.getString("name").trim().replace(Regex("""\s+"""), " ")
            if (!isValidCardName(name)) continue
            if (result.any { it.name.equals(name, ignoreCase = true) }) continue
            val id = obj.optString("id", "").trim().ifBlank {
                "card_${UUID.randomUUID().toString().replace("-", "").take(12)}"
            }
            val kwArr = obj.optJSONArray("keywords")
            val keywords = if (kwArr != null) {
                (0 until kwArr.length())
                    .map { idx -> kwArr.optString(idx, "").trim().replace(Regex("""\s+"""), " ") }
                    .filter { it.length >= 2 }
                    .distinctBy { it.lowercase(Locale.US) }
            } else {
                parseKeywordsInput("", name)
            }
            result.add(CreditCardAccount(id = id, name = name, keywords = keywords))
        }
        return result
    }

    /**
     * Merges restored backup cards without deleting or overwriting existing cards.
     */
    fun mergeRestoredCards(context: Context, restored: List<CreditCardAccount>) {
        if (restored.isEmpty()) return
        init(context)
        var changed = false
        synchronized(LOCK) {
            val current = cachedCards.toMutableList()
            for (incoming in restored) {
                val exists = current.any { it.name.equals(incoming.name, ignoreCase = true) }
                if (!exists && isValidCardName(incoming.name)) {
                    val safeId = if (current.any { it.id == incoming.id }) {
                        "card_${UUID.randomUUID().toString().replace("-", "").take(12)}"
                    } else {
                        incoming.id
                    }
                    current.add(incoming.copy(id = safeId))
                    changed = true
                }
            }
            if (changed) {
                persistLocked(context, current)
            }
        }
        if (changed) bumpRevision()
    }

    /**
     * Matches text against configured credit cards. Returns Unique ONLY if exactly one card matches.
     */
    fun classifyCardText(
        text: String,
        cards: List<CreditCardAccount> = cachedCards
    ): CardMatchResult {
        val clean = text.trim()
        if (clean.isBlank() || cards.isEmpty()) return CardMatchResult.None

        val matches = cards.filter { card ->
            card.keywords.any { kw -> keywordMatches(clean, kw) }
        }
        return when (matches.size) {
            1 -> CardMatchResult.Unique(matches.first())
            0 -> CardMatchResult.None
            else -> CardMatchResult.Ambiguous(matches)
        }
    }

    private fun keywordMatches(haystack: String, keyword: String): Boolean {
        val cleanKw = keyword.trim()
        if (cleanKw.isBlank()) return false
        val pattern = cleanKw
            .split(Regex("""\s+"""))
            .joinToString("""\s+""") { Regex.escape(it) }
        val regex = Regex("""(?<![A-Za-z0-9])$pattern(?![A-Za-z0-9])""", RegexOption.IGNORE_CASE)
        return regex.containsMatchIn(haystack)
    }

    fun isExcludedWalletOrUtilitySource(source: String): Boolean {
        val s = source.trim()
        if (s.isBlank()) return true
        return s.contains("Shopee", ignoreCase = true) ||
            s.contains("TNG", ignoreCase = true) ||
            s.contains("Touch n Go", ignoreCase = true) ||
            s.contains("JustGo", ignoreCase = true) ||
            s.contains("SMS", ignoreCase = true) ||
            s.equals("Manual Entry", ignoreCase = true) ||
            s.startsWith("Manual (", ignoreCase = true)
    }

    fun isSavingsQrSource(source: String): Boolean {
        val s = source.trim()
        if (s.isBlank() || isExcludedWalletOrUtilitySource(s)) return false

        if (s.equals("MAE Scan & Pay", ignoreCase = true) ||
            s.equals("MAE QR / Transfer", ignoreCase = true) ||
            s.equals("CIMB OCTO QR", ignoreCase = true) ||
            s.equals("CIMB OCTO Transfer", ignoreCase = true) ||
            s.equals("Maybank QR", ignoreCase = true) ||
            s.equals("Samsung Wallet QR", ignoreCase = true)
        ) {
            return true
        }

        if (s.startsWith("Samsung Pay (", ignoreCase = true)) {
            val inner = s.removePrefix("Samsung Pay (").removeSuffix(")").trim()
            val hasCardWord = Regex(
                """\b(?:credit|debit|visa|mastercard|amex|card)\b""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(inner)
            if (inner.contains("QR", ignoreCase = true) ||
                inner.contains("DuitNow", ignoreCase = true) ||
                (!hasCardWord && (inner.equals("MAE", ignoreCase = true) || inner.equals("Maybank", ignoreCase = true)))
            ) {
                return true
            }
        }

        return false
    }

    fun isCardNotificationSource(source: String): Boolean {
        val s = source.trim()
        if (s.isBlank() || isExcludedWalletOrUtilitySource(s) || isSavingsQrSource(s)) return false
        if (s.startsWith("Samsung Pay (", ignoreCase = true)) {
            return !s.contains("Debit", ignoreCase = true)
        }
        if (s.equals("Maybank Card", ignoreCase = true)) {
            return true
        }
        return false
    }

    fun isCreditCardBillRepayment(
        expense: Expense,
        cards: List<CreditCardAccount> = cachedCards
    ): Boolean {
        if (expense.isIncome) return false
        val combinedText = "${expense.merchant} ${expense.notes}".trim()
        if (combinedText.isBlank()) return false

        if (ExplicitCardBillRegex.containsMatchIn(combinedText)) return true

        // NFC card tap purchases on a physical/wallet terminal are spending, not bill repayments
        val cleanPkg = expense.pkg.removePrefix("paired:")
        val isNfcWalletTap = (cleanPkg == "com.samsung.android.spay" || cleanPkg == "com.samsung.android.spayfw") &&
            !isSavingsQrSource(expense.source) &&
            !expense.paymentMethod.equals(SAVINGS_QR_ACCOUNT, ignoreCase = true)
        if (isNfcWalletTap) return false

        if (CreditCardPhraseRegex.containsMatchIn(combinedText)) return true

        if (!CardBillIndicatorRegex.containsMatchIn(combinedText)) return false

        if (KnownBankIssuersRegex.containsMatchIn(combinedText)) return true

        // Also check distinctive issuer tokens from user-added credit cards (excluding retail cobrands like Shell/AEON)
        val customIssuerTokens = cards
            .flatMap { it.keywords + it.name.split(Regex("""[\s\-_/()]+""")) }
            .map { it.trim() }
            .filter { token ->
                val lower = token.lowercase(Locale.US)
                token.length >= 3 &&
                    lower !in GenericCardWords &&
                    lower !in RetailCobrandWords &&
                    !token.all { ch -> ch.isDigit() }
            }
            .distinctBy { it.lowercase(Locale.US) }

        return customIssuerTokens.any { token -> keywordMatches(combinedText, token) }
    }
}

data class Expense(
    val id: Long = 0,
    val amount: Double,
    val merchant: String,
    val source: String,
    val pkg: String,
    val timestamp: Long,
    val category: String = "Other",
    val isIncome: Boolean = false,
    val paymentMethod: String = "",
    val notes: String = ""
) {
    /**
     * True when this record represents a repayment of a credit card bill rather than new spending.
     */
    fun isCreditCardBillPayment(
        cards: List<CreditCardAccount> = CardAccountsRegistry.getCards()
    ): Boolean {
        return CardAccountsRegistry.isCreditCardBillRepayment(this, cards)
    }

    /**
     * True only for genuine spending records (excludes income and credit card bill repayments).
     */
    fun isSpendingRecord(
        cards: List<CreditCardAccount> = CardAccountsRegistry.getCards()
    ): Boolean {
        return !isIncome && !isCreditCardBillPayment(cards)
    }

    /**
     * Resolves which tracked Home summary account this spending record belongs to:
     * one of the active credit card names, "Savings (QR)", or null if excluded/unassigned.
     */
    fun resolvedTrackedAccount(
        cards: List<CreditCardAccount> = CardAccountsRegistry.getCards()
    ): String? {
        if (!isSpendingRecord(cards)) return null
        return resolveAccountFromMethodOrSource(cards)
    }

    private fun resolveAccountFromMethodOrSource(
        cards: List<CreditCardAccount>
    ): String? {
        val explicit = paymentMethod.trim()
        if (explicit.isNotBlank()) {
            // Never overwrite or second-guess a non-blank payment_method
            if (explicit.equals(CardAccountsRegistry.SAVINGS_QR_ACCOUNT, ignoreCase = true)) {
                return CardAccountsRegistry.SAVINGS_QR_ACCOUNT
            }
            cards.firstOrNull { it.name.equals(explicit, ignoreCase = true) }?.let { card ->
                return card.name
            }
            return null
        }

        // Blank payment_method (older records or unresolved): infer strictly from source without guessing
        if (CardAccountsRegistry.isExcludedWalletOrUtilitySource(source)) return null
        if (CardAccountsRegistry.isSavingsQrSource(source)) {
            return CardAccountsRegistry.SAVINGS_QR_ACCOUNT
        }
        if (CardAccountsRegistry.isCardNotificationSource(source)) {
            return when (val match = CardAccountsRegistry.classifyCardText(source, cards)) {
                is CardMatchResult.Unique -> match.card.name
                else -> null
            }
        }
        return null
    }

    /**
     * True when a card notification could not be uniquely matched to a single configured card
     * and is waiting for the user to pick the card.
     */
    fun needsCardSelection(
        cards: List<CreditCardAccount> = CardAccountsRegistry.getCards()
    ): Boolean {
        if (isIncome || paymentMethod.isNotBlank() || cards.isEmpty()) return false
        if (isCreditCardBillPayment(cards)) return false
        if (!CardAccountsRegistry.isCardNotificationSource(source)) return false
        return CardAccountsRegistry.classifyCardText(source, cards) !is CardMatchResult.Unique
    }

    fun resolvedPaymentMethod(): String {
        val explicit = paymentMethod.trim()
        if (explicit.isNotBlank()) return explicit

        val cards = CardAccountsRegistry.getCards()
        resolveAccountFromMethodOrSource(cards)?.let { return it }

        return when {
            source.contains("Samsung Pay (ShopeePay)", ignoreCase = true) ||
                source.contains("ShopeePay", ignoreCase = true) -> "ShopeePay"
            CardAccountsRegistry.isSavingsQrSource(source) -> CardAccountsRegistry.SAVINGS_QR_ACCOUNT
            needsCardSelection(cards) -> "Pick Card"
            source.contains("Maybank Card", ignoreCase = true) -> "Maybank Card"
            source.contains("Samsung Pay", ignoreCase = true) ||
                source.contains("Samsung Wallet", ignoreCase = true) -> "Samsung Wallet"
            source.contains("TNG", ignoreCase = true) -> "TNG eWallet"
            source.contains("CIMB", ignoreCase = true) -> "CIMB OCTO"
            source.contains("JustGo", ignoreCase = true) -> "JustGo Toll"
            source.contains("SMS", ignoreCase = true) -> "SMS Receipt"
            source.contains("Manual", ignoreCase = true) -> "Manual"
            source.isNotBlank() -> source
            else -> "Wallet"
        }
    }
}

data class CategoryItem(
    val id: Long,
    val name: String,
    val pinned: Boolean,
    val budget: Double = 0.0,
    val iconKey: String = "",
    val colorHex: String = ""
)

class ExpenseDb(context: Context) : SQLiteOpenHelper(context.applicationContext, "expenses.db", null, 5) {

    private val appContext: Context = context.applicationContext

    init {
        CardAccountsRegistry.init(appContext)
    }

    companion object {
        private val DB_LOCK = Any()

        @Volatile
        private var INSTANCE: ExpenseDb? = null

        fun getInstance(context: Context): ExpenseDb {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: ExpenseDb(context.applicationContext).also { INSTANCE = it }
            }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE expenses (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                amount REAL NOT NULL,
                merchant TEXT NOT NULL,
                source TEXT NOT NULL,
                pkg TEXT NOT NULL,
                timestamp INTEGER NOT NULL,
                category TEXT NOT NULL DEFAULT 'Other',
                is_income INTEGER NOT NULL DEFAULT 0,
                payment_method TEXT NOT NULL DEFAULT '',
                notes TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        createAndSeedCategories(db)
        addVersion3Tables(db)
        seedExtendedCategories(db)
        addVersion5Schema(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE expenses ADD COLUMN category TEXT NOT NULL DEFAULT 'Other'")
            createAndSeedCategories(db)
            db.execSQL("UPDATE expenses SET category = 'Transport' WHERE merchant LIKE '%Toll%'")
            db.execSQL("UPDATE expenses SET category = 'Bills' WHERE merchant LIKE '%Bill%'")
        }
        if (oldVersion < 3) addVersion3Tables(db)
        if (oldVersion < 4) addVersion4Schema(db)
        if (oldVersion < 5) addVersion5Schema(db)
    }

    private fun addVersion3Tables(db: SQLiteDatabase) {
        runCatching {
            db.execSQL("ALTER TABLE categories ADD COLUMN budget REAL NOT NULL DEFAULT 0")
        }
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS merchant_categories " +
                "(merchant TEXT PRIMARY KEY COLLATE NOCASE, category TEXT NOT NULL)"
        )
    }

    private fun addVersion4Schema(db: SQLiteDatabase) {
        runCatching {
            db.execSQL("ALTER TABLE expenses ADD COLUMN is_income INTEGER NOT NULL DEFAULT 0")
        }
        runCatching {
            db.execSQL("ALTER TABLE expenses ADD COLUMN payment_method TEXT NOT NULL DEFAULT ''")
        }
        runCatching {
            db.execSQL("ALTER TABLE expenses ADD COLUMN notes TEXT NOT NULL DEFAULT ''")
        }
        seedExtendedCategories(db)
    }

    private fun addVersion5Schema(db: SQLiteDatabase) {
        runCatching {
            db.execSQL("ALTER TABLE categories ADD COLUMN icon_key TEXT NOT NULL DEFAULT ''")
        }
        runCatching {
            db.execSQL("ALTER TABLE categories ADD COLUMN color_hex TEXT NOT NULL DEFAULT ''")
        }
    }

    private fun seedExtendedCategories(db: SQLiteDatabase) {
        for (name in listOf("Entertainment", "Healthcare")) {
            val cv = ContentValues().apply {
                put("name", name)
                put("pinned", 0)
            }
            db.insertWithOnConflict("categories", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    private fun syncStyleRegistries(items: List<CategoryItem>) {
        val colorMap = mutableMapOf<String, String>()
        val iconMap = mutableMapOf<String, String>()
        for (item in items) {
            val key = item.name.trim().lowercase(Locale.US)
            if (item.colorHex.isNotBlank()) colorMap[key] = item.colorHex.trim()
            if (item.iconKey.isNotBlank()) iconMap[key] = item.iconKey.trim()
        }
        CategoryPalette.syncCustomColors(colorMap)
        SpendIcons.syncCustomIcons(iconMap)
    }

    private fun isGenericMerchant(merchant: String): Boolean {
        return merchant.trim().lowercase(Locale.US) in setOf(
            "", "income", "manual expense", "mae qr payment", "shopeepay payment",
            "samsung wallet", "samsung wallet qr", "maybank", "maybank qr",
            "shopeepay", "shopeepay qr"
        )
    }

    private fun learnedCategory(db: SQLiteDatabase, merchant: String): String? {
        val clean = merchant.trim()
        if (clean.isBlank() || isGenericMerchant(clean)) return null
        db.rawQuery(
            "SELECT category FROM merchant_categories WHERE merchant = ? COLLATE NOCASE LIMIT 1",
            arrayOf(clean)
        ).use { c -> return if (c.moveToFirst()) c.getString(0) else null }
    }

    private fun rememberCategory(db: SQLiteDatabase, merchant: String, category: String) {
        if (isGenericMerchant(merchant)) return
        val cv = ContentValues().apply {
            put("merchant", merchant.trim())
            put("category", category)
        }
        db.insertWithOnConflict("merchant_categories", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun updateExpense(expenseId: Long, amount: Double, merchant: String) = synchronized(DB_LOCK) {
        val cv = ContentValues().apply {
            put("amount", amount)
            put("merchant", merchant)
        }
        writableDatabase.update("expenses", cv, "id = ?", arrayOf(expenseId.toString()))
        LiveSync.notifyDbChanged()
    }

    fun assignPaymentMethod(expenseId: Long, paymentMethod: String) = synchronized(DB_LOCK) {
        if (expenseId <= 0L) return
        val cv = ContentValues().apply {
            put("payment_method", paymentMethod.trim())
        }
        writableDatabase.update("expenses", cv, "id = ?", arrayOf(expenseId.toString()))
        LiveSync.notifyDbChanged()
    }

    fun renamePaymentMethod(oldName: String, newName: String) = synchronized(DB_LOCK) {
        val cleanOld = oldName.trim()
        val cleanNew = newName.trim()
        if (cleanOld.isBlank() || cleanNew.isBlank()) return
        val cv = ContentValues().apply {
            put("payment_method", cleanNew)
        }
        writableDatabase.update(
            "expenses",
            cv,
            "payment_method = ? COLLATE NOCASE",
            arrayOf(cleanOld)
        )
        LiveSync.notifyDbChanged()
    }

    fun updateTransaction(
        expenseId: Long,
        amount: Double,
        merchant: String,
        category: String,
        isIncome: Boolean,
        paymentMethod: String,
        timestamp: Long,
        notes: String
    ): Expense? = synchronized(DB_LOCK) {
        if (expenseId <= 0L || amount <= 0.0) return null
        val existing = getExpenseById(expenseId) ?: return null
        val db = writableDatabase

        val cleanMerchant = merchant.trim().ifBlank {
            if (isIncome) "Income" else "Manual Expense"
        }
        val canonicalCategory = if (isIncome && category.trim().isBlank()) {
            "Income"
        } else {
            ensureCategorySaved(db, category)
        }
        val cleanMethod = paymentMethod.trim()
        val cleanNotes = notes.trim()

        val updatedSource = if (
            existing.pkg == "manual" &&
            (existing.source.equals("Manual Entry", ignoreCase = true) ||
                existing.source.startsWith("Manual (", ignoreCase = true)) &&
            cleanMethod.isNotBlank()
        ) {
            "Manual ($cleanMethod)"
        } else {
            existing.source
        }

        val cv = ContentValues().apply {
            put("amount", amount)
            put("merchant", cleanMerchant)
            put("source", updatedSource)
            put("category", canonicalCategory)
            put("is_income", if (isIncome) 1 else 0)
            put("payment_method", cleanMethod)
            put("timestamp", timestamp)
            put("notes", cleanNotes)
        }
        db.update("expenses", cv, "id = ?", arrayOf(expenseId.toString()))
        if (!isIncome) {
            rememberCategory(db, cleanMerchant, canonicalCategory)
        }
        LiveSync.notifyDbChanged()
        return getExpenseById(expenseId)
    }

    fun setBudget(categoryId: Long, budget: Double) = synchronized(DB_LOCK) {
        val cv = ContentValues().apply { put("budget", budget) }
        writableDatabase.update("categories", cv, "id = ?", arrayOf(categoryId.toString()))
        LiveSync.notifyDbChanged()
    }

    /** Warning text once this month's spending reaches 80% of the category budget, otherwise null. */
    fun budgetWarning(category: String): String? {
        val budget = getCategories().firstOrNull { it.name.equals(category, true) }?.budget ?: return null
        if (budget <= 0.0) return null
        val month = YearMonth.now()
        val zone = ZoneId.systemDefault()
        val start = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val cards = CardAccountsRegistry.getCards(appContext)
        val spent = getAll()
            .filter { exp ->
                exp.timestamp in start until end &&
                    exp.category.equals(category, ignoreCase = true) &&
                    exp.isSpendingRecord(cards)
            }
            .sumOf { it.amount }
        return when {
            spent > budget + 0.005 -> String.format(Locale.US, "⚠ %s over budget by RM %.2f", category, spent - budget)
            spent >= budget * 0.8 -> String.format(Locale.US, "⚠ %s at %.0f%% of budget", category, spent / budget * 100)
            else -> null
        }
    }

    private fun createAndSeedCategories(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS categories (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL UNIQUE COLLATE NOCASE,
                pinned INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        val defaults = listOf(
            "Food" to 1,
            "Transport" to 1,
            "Shopping" to 0,
            "Groceries" to 0,
            "Bills" to 0,
            "Entertainment" to 0,
            "Healthcare" to 0,
            "Other" to 0
        )
        for ((name, pinned) in defaults) {
            val cv = ContentValues().apply {
                put("name", name)
                put("pinned", pinned)
            }
            db.insertWithOnConflict("categories", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    private fun resolveExistingCategory(db: SQLiteDatabase, candidate: String): String {
        val trimmed = candidate.trim()
        if (trimmed.isBlank()) return "Other"
        db.rawQuery(
            "SELECT name FROM categories WHERE name = ? COLLATE NOCASE LIMIT 1",
            arrayOf(trimmed)
        ).use { c ->
            if (c.moveToFirst()) return c.getString(0)
        }
        return "Other"
    }

    private fun ensureCategorySaved(db: SQLiteDatabase, name: String): String {
        val clean = name.trim().ifBlank { "Other" }
        db.rawQuery(
            "SELECT name FROM categories WHERE name = ? COLLATE NOCASE LIMIT 1",
            arrayOf(clean)
        ).use { c ->
            if (c.moveToFirst()) return c.getString(0)
        }
        val cv = ContentValues().apply {
            put("name", clean)
            put("pinned", 0)
        }
        db.insertWithOnConflict("categories", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        return clean
    }

    private fun isQrQuickReply(expense: Expense): Boolean {
        return !expense.isIncome && (
            expense.pkg == "spay_qr_prompt" ||
                (expense.pkg == "manual" &&
                    !expense.source.equals("Manual Entry", ignoreCase = true) &&
                    !expense.source.startsWith("Manual (", ignoreCase = true) &&
                    expense.source.contains("QR", ignoreCase = true))
            )
    }

    private fun isPlaceholderQrMerchant(merchant: String, source: String): Boolean {
        return merchant.equals(source, ignoreCase = true) ||
            merchant.equals("Samsung Wallet QR", ignoreCase = true) ||
            merchant.equals("Maybank QR", ignoreCase = true) ||
            merchant.equals("ShopeePay QR", ignoreCase = true)
    }

    private fun isCompatibleQrWallet(qrSource: String, bankPkg: String): Boolean {
        val src = qrSource.lowercase(Locale.US)
        return when {
            src.contains("shopee") -> bankPkg in setOf(
                "com.shopee.my",
                "com.shopeepay.my",
                "com.samsung.android.spay",
                "com.samsung.android.spayfw"
            )
            src.contains("maybank") || src.contains("mae") -> bankPkg in setOf(
                "com.maybank2u.life",
                "my.com.maybank2u",
                "com.samsung.android.spay",
                "com.samsung.android.spayfw"
            )
            else -> bankPkg in setOf(
                "com.maybank2u.life",
                "my.com.maybank2u",
                "com.shopee.my",
                "com.shopeepay.my",
                "com.samsung.android.spay",
                "com.samsung.android.spayfw"
            )
        }
    }

    fun insertIfNotDuplicate(expense: Expense, bypassDedup: Boolean = false): Expense? = synchronized(DB_LOCK) {
        val db = writableDatabase
        val now = System.currentTimeMillis()
        val qrReplyEntry = isQrQuickReply(expense)

        // 1. Reverse case: Bank alert saved first while user was typing into the QR popup
        if (qrReplyEntry) {
            db.rawQuery(
                """
                SELECT id, merchant, pkg, category FROM expenses
                WHERE is_income = 0
                  AND ABS(amount - ?) < 0.005
                  AND pkg NOT IN ('manual', 'manual_restored', 'spay_qr_prompt')
                  AND pkg NOT LIKE 'paired:%'
                  AND ABS(timestamp - ?) <= 300000
                ORDER BY ABS(timestamp - ?) ASC
                """.trimIndent(),
                arrayOf(
                    expense.amount.toString(),
                    expense.timestamp.toString(),
                    expense.timestamp.toString()
                )
            ).use { c ->
                while (c.moveToNext()) {
                    val existingId = c.getLong(0)
                    val existingMerchant = c.getString(1)
                    val existingPkg = c.getString(2)
                    val existingCat = c.getString(3)
                    if (isCompatibleQrWallet(expense.source, existingPkg)) {
                        val userTypedNote = !isPlaceholderQrMerchant(expense.merchant, expense.source)
                        val existingIsGeneric = isGenericMerchant(existingMerchant)
                        val cv = ContentValues().apply {
                            put("pkg", "paired:$existingPkg")
                            if (userTypedNote && existingIsGeneric) {
                                put("merchant", expense.merchant)
                                if (existingCat.equals("Other", ignoreCase = true)) {
                                    val learned = learnedCategory(db, expense.merchant)
                                    when {
                                        learned != null -> put("category", ensureCategorySaved(db, learned))
                                        !expense.category.equals("Other", ignoreCase = true) ->
                                            put("category", resolveExistingCategory(db, expense.category))
                                    }
                                }
                            }
                        }
                        db.update("expenses", cv, "id = ?", arrayOf(existingId.toString()))
                        LiveSync.notifyDbChanged()
                        return null
                    }
                }
            }
        }

        // 2. Normal auto-captured bank / wallet alert: check against recent QR Quick-Reply & other apps
        if (!expense.isIncome && !bypassDedup && !qrReplyEntry && expense.pkg != "manual" && expense.pkg != "manual_restored") {
            db.rawQuery(
                """
                SELECT id, merchant, source, category FROM expenses
                WHERE is_income = 0
                  AND ABS(amount - ?) < 0.005
                  AND (pkg = 'spay_qr_prompt' OR (pkg = 'manual' AND source NOT LIKE 'Manual (%' AND source LIKE '%QR%'))
                  AND (ABS(timestamp - ?) <= 300000 OR ABS(timestamp - ?) <= 300000)
                ORDER BY ABS(timestamp - ?) ASC
                """.trimIndent(),
                arrayOf(
                    expense.amount.toString(),
                    expense.timestamp.toString(),
                    now.toString(),
                    expense.timestamp.toString()
                )
            ).use { c ->
                while (c.moveToNext()) {
                    val qrRowId = c.getLong(0)
                    val qrMerchant = c.getString(1)
                    val qrSource = c.getString(2)
                    val qrCategory = c.getString(3)
                    if (isCompatibleQrWallet(qrSource, expense.pkg)) {
                        val cv = ContentValues().apply {
                            put("pkg", "paired:${expense.pkg}")
                            if (isPlaceholderQrMerchant(qrMerchant, qrSource) && expense.merchant.isNotBlank()) {
                                put("merchant", expense.merchant)
                            }
                            if (qrCategory.equals("Other", ignoreCase = true)) {
                                val learned = learnedCategory(db, expense.merchant)
                                when {
                                    learned != null -> put("category", ensureCategorySaved(db, learned))
                                    !expense.category.equals("Other", ignoreCase = true) ->
                                        put("category", resolveExistingCategory(db, expense.category))
                                }
                            }
                        }
                        db.update("expenses", cv, "id = ?", arrayOf(qrRowId.toString()))
                        LiveSync.notifyDbChanged()
                        return null
                    }
                }
            }

            val cursor = db.rawQuery(
                """
                SELECT id FROM expenses
                WHERE is_income = 0
                  AND ABS(amount - ?) < 0.005
                  AND (
                    (REPLACE(pkg, 'paired:', '') != ? AND pkg NOT IN ('manual', 'manual_restored', 'spay_qr_prompt') AND ABS(timestamp - ?) <= 90000)
                    OR (REPLACE(pkg, 'paired:', '') = ? AND merchant = ? AND ABS(timestamp - ?) <= 5000)
                  )
                LIMIT 1
                """.trimIndent(),
                arrayOf(
                    expense.amount.toString(),
                    expense.pkg,
                    expense.timestamp.toString(),
                    expense.pkg,
                    expense.merchant,
                    expense.timestamp.toString()
                )
            )
            val isDuplicate = cursor.use { it.moveToFirst() }
            if (isDuplicate) return null
        }

        val learned = if (!expense.isIncome && (!bypassDedup || qrReplyEntry)) {
            learnedCategory(db, expense.merchant)
        } else null

        val finalCategory = if (learned != null) {
            ensureCategorySaved(db, learned)
        } else if (bypassDedup || expense.pkg == "manual" || expense.isIncome) {
            ensureCategorySaved(db, expense.category)
        } else {
            resolveExistingCategory(db, expense.category)
        }

        if (!expense.isIncome && expense.pkg == "manual" && !qrReplyEntry &&
            learnedCategory(db, expense.merchant) == null && !finalCategory.equals("Other", ignoreCase = true)
        ) {
            rememberCategory(db, expense.merchant, finalCategory)
        }

        val values = ContentValues().apply {
            put("amount", expense.amount)
            put("merchant", expense.merchant)
            put("source", expense.source)
            put("pkg", expense.pkg)
            put("timestamp", expense.timestamp)
            put("category", finalCategory)
            put("is_income", if (expense.isIncome) 1 else 0)
            put("payment_method", expense.paymentMethod)
            put("notes", expense.notes)
        }
        val rowId = db.insert("expenses", null, values)
        if (rowId > 0) {
            LiveSync.notifyDbChanged()
            return expense.copy(id = rowId, category = finalCategory)
        }
        return null
    }

    fun updateCategory(expenseId: Long, newCategory: String) = synchronized(DB_LOCK) {
        val trimmed = newCategory.trim()
        if (trimmed.isBlank()) return
        val db = writableDatabase
        val canonical = ensureCategorySaved(db, trimmed)
        val cv = ContentValues().apply { put("category", canonical) }
        db.update("expenses", cv, "id = ?", arrayOf(expenseId.toString()))
        getExpenseById(expenseId)?.let {
            if (!it.isIncome) rememberCategory(db, it.merchant, canonical)
        }
        LiveSync.notifyDbChanged()
    }

    fun getExpenseById(id: Long): Expense? {
        readableDatabase.rawQuery(
            """
            SELECT id, amount, merchant, source, pkg, timestamp, category, is_income, payment_method, notes
            FROM expenses WHERE id = ? LIMIT 1
            """.trimIndent(),
            arrayOf(id.toString())
        ).use { c ->
            if (c.moveToFirst()) {
                return Expense(
                    id = c.getLong(0),
                    amount = c.getDouble(1),
                    merchant = c.getString(2),
                    source = c.getString(3),
                    pkg = c.getString(4),
                    timestamp = c.getLong(5),
                    category = c.getString(6),
                    isIncome = c.getInt(7) == 1,
                    paymentMethod = c.getString(8) ?: "",
                    notes = c.getString(9) ?: ""
                )
            }
        }
        return null
    }

    fun getAll(): List<Expense> {
        val list = mutableListOf<Expense>()
        readableDatabase.rawQuery(
            """
            SELECT id, amount, merchant, source, pkg, timestamp, category, is_income, payment_method, notes
            FROM expenses ORDER BY timestamp DESC
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    Expense(
                        id = c.getLong(0),
                        amount = c.getDouble(1),
                        merchant = c.getString(2),
                        source = c.getString(3),
                        pkg = c.getString(4),
                        timestamp = c.getLong(5),
                        category = c.getString(6),
                        isIncome = c.getInt(7) == 1,
                        paymentMethod = c.getString(8) ?: "",
                        notes = c.getString(9) ?: ""
                    )
                )
            }
        }
        return list
    }

    fun getCategories(): List<CategoryItem> {
        val list = mutableListOf<CategoryItem>()
        readableDatabase.rawQuery(
            """
            SELECT id, name, pinned, budget, icon_key, color_hex
            FROM categories
            ORDER BY pinned DESC, CASE WHEN LOWER(name) = 'other' THEN 1 ELSE 0 END ASC, id ASC
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    CategoryItem(
                        id = c.getLong(0),
                        name = c.getString(1),
                        pinned = c.getInt(2) == 1,
                        budget = c.getDouble(3),
                        iconKey = c.getString(4) ?: "",
                        colorHex = c.getString(5) ?: ""
                    )
                )
            }
        }
        syncStyleRegistries(list)
        return list
    }

    fun addCategory(rawName: String): Boolean = synchronized(DB_LOCK) {
        return addCustomCategory(
            rawName = rawName,
            iconKey = "",
            colorHex = "",
            pinned = false
        ) == CategorySaveResult.SUCCESS
    }

    fun addCustomCategory(
        rawName: String,
        iconKey: String,
        colorHex: String,
        pinned: Boolean = false
    ): CategorySaveResult = synchronized(DB_LOCK) {
        val clean = rawName.trim().replace(Regex("""\s+"""), " ")
        if (clean.isBlank()) return CategorySaveResult.INVALID_NAME

        val db = writableDatabase
        val exists = db.rawQuery(
            "SELECT id FROM categories WHERE name = ? COLLATE NOCASE LIMIT 1",
            arrayOf(clean)
        ).use { it.moveToFirst() }
        if (exists) return CategorySaveResult.DUPLICATE_NAME

        val cv = ContentValues().apply {
            put("name", clean)
            put("pinned", if (pinned) 1 else 0)
            put("icon_key", iconKey.trim())
            put("color_hex", colorHex.trim().uppercase(Locale.US))
        }
        val row = db.insertWithOnConflict("categories", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        return if (row > 0) {
            getCategories()
            LiveSync.notifyDbChanged()
            CategorySaveResult.SUCCESS
        } else {
            CategorySaveResult.DUPLICATE_NAME
        }
    }

    fun updateCategoryDetails(
        categoryId: Long,
        rawNewName: String,
        iconKey: String,
        colorHex: String,
        pinned: Boolean
    ): CategorySaveResult = synchronized(DB_LOCK) {
        val db = writableDatabase
        val oldName = db.rawQuery(
            "SELECT name FROM categories WHERE id = ? LIMIT 1",
            arrayOf(categoryId.toString())
        ).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: return CategorySaveResult.INVALID_NAME

        val isSystemOther = oldName.equals("Other", ignoreCase = true)
        val cleanNewName = if (isSystemOther) {
            "Other"
        } else {
            rawNewName.trim().replace(Regex("""\s+"""), " ")
        }
        if (cleanNewName.isBlank() || cleanNewName.equals("All", ignoreCase = true)) {
            return CategorySaveResult.INVALID_NAME
        }

        val duplicate = db.rawQuery(
            "SELECT id FROM categories WHERE name = ? COLLATE NOCASE AND id != ? LIMIT 1",
            arrayOf(cleanNewName, categoryId.toString())
        ).use { it.moveToFirst() }
        if (duplicate) return CategorySaveResult.DUPLICATE_NAME

        db.beginTransaction()
        try {
            val catValues = ContentValues().apply {
                put("name", cleanNewName)
                put("pinned", if (pinned) 1 else 0)
                put("icon_key", iconKey.trim())
                put("color_hex", colorHex.trim().uppercase(Locale.US))
            }
            db.update("categories", catValues, "id = ?", arrayOf(categoryId.toString()))

            if (oldName != cleanNewName) {
                val cascadeCv = ContentValues().apply { put("category", cleanNewName) }
                db.update("expenses", cascadeCv, "category = ? COLLATE NOCASE", arrayOf(oldName))
                db.update("merchant_categories", cascadeCv, "category = ? COLLATE NOCASE", arrayOf(oldName))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        getCategories()
        LiveSync.notifyDbChanged()
        return CategorySaveResult.SUCCESS
    }

    fun togglePinCategory(categoryId: Long, currentlyPinned: Boolean) = synchronized(DB_LOCK) {
        val cv = ContentValues().apply {
            put("pinned", if (currentlyPinned) 0 else 1)
        }
        writableDatabase.update("categories", cv, "id = ?", arrayOf(categoryId.toString()))
        LiveSync.notifyDbChanged()
    }

    fun deleteCategory(name: String) = synchronized(DB_LOCK) {
        if (name.equals("Other", ignoreCase = true)) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            val cv = ContentValues().apply { put("category", "Other") }
            db.update("expenses", cv, "category = ? COLLATE NOCASE", arrayOf(name))
            db.delete("categories", "name = ? COLLATE NOCASE", arrayOf(name))
            db.delete("merchant_categories", "category = ? COLLATE NOCASE", arrayOf(name))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        getCategories()
        LiveSync.notifyDbChanged()
    }

    fun deleteUnusedCategories(candidateNames: List<String>): Int = synchronized(DB_LOCK) {
        val targets = candidateNames
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.equals("Other", ignoreCase = true) }
            .distinctBy { it.lowercase(Locale.US) }
        if (targets.isEmpty()) return 0

        val db = writableDatabase
        var removed = 0
        db.beginTransaction()
        try {
            for (name in targets) {
                val txCount = db.rawQuery(
                    "SELECT COUNT(*) FROM expenses WHERE category = ? COLLATE NOCASE",
                    arrayOf(name)
                ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
                if (txCount == 0) {
                    val rows = db.delete("categories", "name = ? COLLATE NOCASE", arrayOf(name))
                    db.delete("merchant_categories", "category = ? COLLATE NOCASE", arrayOf(name))
                    if (rows > 0) removed += rows
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (removed > 0) {
            getCategories()
            LiveSync.notifyDbChanged()
        }
        return removed
    }

    fun deleteById(id: Long) = synchronized(DB_LOCK) {
        writableDatabase.delete("expenses", "id = ?", arrayOf(id.toString()))
        LiveSync.notifyDbChanged()
    }

    fun exportBackup(): String {
        val records = JSONArray()
        for (e in getAll()) {
            records.put(
                JSONObject()
                    .put("amount", e.amount)
                    .put("merchant", e.merchant)
                    .put("source", e.source)
                    .put("pkg", e.pkg)
                    .put("timestamp", e.timestamp)
                    .put("category", e.category)
                    .put("is_income", e.isIncome)
                    .put("payment_method", e.paymentMethod)
                    .put("notes", e.notes)
            )
        }
        val cats = JSONArray()
        for (c in getCategories()) {
            cats.put(
                JSONObject()
                    .put("name", c.name)
                    .put("pinned", c.pinned)
                    .put("budget", c.budget)
                    .put("icon_key", c.iconKey)
                    .put("color_hex", c.colorHex)
            )
        }
        val shops = JSONArray()
        readableDatabase.rawQuery("SELECT merchant, category FROM merchant_categories", null).use { c ->
            while (c.moveToNext()) {
                shops.put(JSONObject().put("merchant", c.getString(0)).put("category", c.getString(1)))
            }
        }
        val creditCards = CardAccountsRegistry.exportJsonArray(appContext)
        return JSONObject()
            .put("merchants", shops)
            .put("credit_cards", creditCards)
            .put("app", "my-spend-tracker")
            .put("version", 1)
            .put("categories", cats)
            .put("expenses", records)
            .toString(2)
    }

    /** Merges a backup into current data without overwriting existing settings. Returns (added, skipped). */
    fun restoreBackup(json: String): Pair<Int, Int> = synchronized(DB_LOCK) {
        val root = JSONObject(json)
        require(root.getString("app") == "my-spend-tracker" && root.getInt("version") == 1)

        data class BackupCategorySpec(
            val name: String,
            val pinned: Boolean,
            val budget: Double,
            val iconKey: String,
            val colorHex: String
        )

        val catArray = root.getJSONArray("categories")
        val cats = (0 until catArray.length()).map { i ->
            val o = catArray.getJSONObject(i)
            BackupCategorySpec(
                name = o.getString("name"),
                pinned = o.getBoolean("pinned"),
                budget = o.optDouble("budget", 0.0),
                iconKey = o.optString("icon_key", ""),
                colorHex = o.optString("color_hex", "")
            )
        }
        val shopArray = root.optJSONArray("merchants") ?: JSONArray()
        val shops = (0 until shopArray.length()).map { i ->
            val o = shopArray.getJSONObject(i)
            o.getString("merchant") to o.getString("category")
        }
        val restoredCards = root.optJSONArray("credit_cards")
            ?.let { CardAccountsRegistry.parseCardsArray(it) }
            ?: emptyList()

        val expenseArray = root.getJSONArray("expenses")
        val records = (0 until expenseArray.length()).map { i ->
            val o = expenseArray.getJSONObject(i)
            Expense(
                amount = o.getDouble("amount"),
                merchant = o.getString("merchant"),
                source = o.getString("source"),
                pkg = o.getString("pkg"),
                timestamp = o.getLong("timestamp"),
                category = o.getString("category"),
                isIncome = o.optBoolean("is_income", false),
                paymentMethod = o.optString("payment_method", ""),
                notes = o.optString("notes", "")
            )
        }

        data class ExistingRow(
            val timestamp: Long,
            val source: String,
            val amount: Double,
            val merchant: String,
            var consumed: Boolean = false
        )

        val db = writableDatabase
        var added = 0
        var skipped = 0
        db.beginTransaction()
        try {
            for (spec in cats) {
                val cleanName = spec.name.trim()
                if (cleanName.isBlank()) continue
                val existingCat = db.rawQuery(
                    "SELECT id, budget, icon_key, color_hex FROM categories WHERE name = ? COLLATE NOCASE LIMIT 1",
                    arrayOf(cleanName)
                ).use { c ->
                    if (c.moveToFirst()) {
                        listOf(
                            c.getLong(0),
                            c.getDouble(1),
                            c.getString(2) ?: "",
                            c.getString(3) ?: ""
                        )
                    } else null
                }
                if (existingCat == null) {
                    val cv = ContentValues().apply {
                        put("name", cleanName)
                        put("pinned", if (spec.pinned) 1 else 0)
                        put("budget", if (spec.budget > 0.0) spec.budget else 0.0)
                        put("icon_key", spec.iconKey.trim())
                        put("color_hex", spec.colorHex.trim().uppercase(Locale.US))
                    }
                    db.insertWithOnConflict("categories", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
                } else {
                    val existingId = existingCat[0] as Long
                    val existingBudget = existingCat[1] as Double
                    val existingIcon = existingCat[2] as String
                    val existingColor = existingCat[3] as String
                    val patch = ContentValues()
                    if (existingBudget <= 0.0 && spec.budget > 0.0) patch.put("budget", spec.budget)
                    if (existingIcon.isBlank() && spec.iconKey.isNotBlank()) patch.put("icon_key", spec.iconKey.trim())
                    if (existingColor.isBlank() && spec.colorHex.isNotBlank()) {
                        patch.put("color_hex", spec.colorHex.trim().uppercase(Locale.US))
                    }
                    if (patch.size() > 0) {
                        db.update("categories", patch, "id = ?", arrayOf(existingId.toString()))
                    }
                }
            }

            for ((merchant, category) in shops) {
                val cleanShop = merchant.trim()
                if (cleanShop.isBlank() || isGenericMerchant(cleanShop)) continue
                val cv = ContentValues().apply {
                    put("merchant", cleanShop)
                    put("category", ensureCategorySaved(db, category))
                }
                db.insertWithOnConflict("merchant_categories", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            }

            val existingRows = mutableListOf<ExistingRow>()
            db.rawQuery("SELECT timestamp, source, amount, merchant FROM expenses", null).use { c ->
                while (c.moveToNext()) {
                    existingRows.add(
                        ExistingRow(
                            timestamp = c.getLong(0),
                            source = c.getString(1),
                            amount = c.getDouble(2),
                            merchant = c.getString(3)
                        )
                    )
                }
            }

            val matchedInBackup = BooleanArray(records.size)
            for (i in records.indices) {
                val e = records[i]
                val exact = existingRows.firstOrNull { row ->
                    !row.consumed &&
                        row.timestamp == e.timestamp &&
                        row.source == e.source &&
                        abs(row.amount - e.amount) < 0.005 &&
                        row.merchant == e.merchant
                }
                if (exact != null) {
                    exact.consumed = true
                    matchedInBackup[i] = true
                    skipped++
                }
            }

            for (i in records.indices) {
                if (matchedInBackup[i]) continue
                val e = records[i]
                val editedMatch = existingRows.firstOrNull { row ->
                    !row.consumed && row.timestamp == e.timestamp && row.source == e.source
                }
                if (editedMatch != null) {
                    editedMatch.consumed = true
                    skipped++
                    continue
                }

                val cv = ContentValues().apply {
                    put("amount", e.amount)
                    put("merchant", e.merchant)
                    put("source", e.source)
                    put("pkg", e.pkg)
                    put("timestamp", e.timestamp)
                    put("category", ensureCategorySaved(db, e.category))
                    put("is_income", if (e.isIncome) 1 else 0)
                    put("payment_method", e.paymentMethod)
                    put("notes", e.notes)
                }
                db.insertOrThrow("expenses", null, cv)
                added++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        CardAccountsRegistry.mergeRestoredCards(appContext, restoredCards)
        getCategories()
        LiveSync.notifyDbChanged()
        return added to skipped
    }

    fun exportCsv(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val sb = StringBuilder("Date,Merchant,Category,Amount_MYR,Source\n")
        for (e in getAll()) {
            val safeMerchant = "\"${e.merchant.replace("\"", "\"\"")}\""
            val safeCat = "\"${e.category.replace("\"", "\"\"")}\""
            val safeSource = "\"${e.source.replace("\"", "\"\"")}\""
            val formattedAmt = String.format(Locale.US, "%.2f", if (e.isIncome) -e.amount else e.amount)
            sb.append("${sdf.format(Date(e.timestamp))},$safeMerchant,$safeCat,$formattedAmt,$safeSource\n")
        }
        return sb.toString()
    }
}
