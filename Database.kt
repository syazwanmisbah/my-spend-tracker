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

enum class TripType(val label: String, val defaultCurrency: String) {
    LOCAL("Local", "RM"),
    OVERSEAS("Overseas", "JPY");

    companion object {
        fun fromDb(raw: String?): TripType =
            values().firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: LOCAL
    }
}

data class Trip(
    val id: Long = 0,
    val uid: String = UUID.randomUUID().toString(),
    val name: String,
    val type: TripType = TripType.LOCAL,
    val startDate: Long,
    val endDate: Long,
    val budgetRm: Double = 0.0,
    val currency: String = "RM",
    val defaultRate: Double = 1.0,
    val isActive: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
) {
    val isOverseas: Boolean
        get() = type == TripType.OVERSEAS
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

        val cleanPkg = expense.pkg.removePrefix("paired:")
        val isNfcWalletTap = (cleanPkg == "com.samsung.android.spay" || cleanPkg == "com.samsung.android.spayfw") &&
            !isSavingsQrSource(expense.source) &&
            !expense.paymentMethod.equals(SAVINGS_QR_ACCOUNT, ignoreCase = true)
        if (isNfcWalletTap) return false

        if (CreditCardPhraseRegex.containsMatchIn(combinedText)) return true

        if (!CardBillIndicatorRegex.containsMatchIn(combinedText)) return false

        if (KnownBankIssuersRegex.containsMatchIn(combinedText)) return true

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
    val notes: String = "",
    val tripId: Long? = null,
    val foreignAmount: Double = 0.0,
    val foreignCurrency: String = "",
    val exchangeRate: Double = 0.0
) {
    val isTripRecord: Boolean
        get() = tripId != null && tripId > 0L

    val hasForeignFx: Boolean
        get() = foreignAmount > 0.0 && foreignCurrency.isNotBlank() && exchangeRate > 0.0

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
     * True only for everyday spending records (excludes trip records, income, and credit card bill repayments).
     */
    fun isEverydaySpendingRecord(
        cards: List<CreditCardAccount> = CardAccountsRegistry.getCards()
    ): Boolean {
        return !isTripRecord && isSpendingRecord(cards)
    }

    /**
     * Resolves which tracked summary account this spending record belongs to:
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
            if (explicit.equals(CardAccountsRegistry.SAVINGS_QR_ACCOUNT, ignoreCase = true)) {
                return CardAccountsRegistry.SAVINGS_QR_ACCOUNT
            }
            cards.firstOrNull { it.name.equals(explicit, ignoreCase = true) }?.let { card ->
                return card.name
            }
            return null
        }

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

class ExpenseDb(context: Context) : SQLiteOpenHelper(context.applicationContext, "expenses.db", null, 8) {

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
                notes TEXT NOT NULL DEFAULT '',
                trip_id INTEGER DEFAULT NULL,
                foreign_amount REAL NOT NULL DEFAULT 0,
                foreign_currency TEXT NOT NULL DEFAULT '',
                exchange_rate REAL NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        createAndSeedCategories(db)
        addVersion3Tables(db)
        seedExtendedCategories(db)
        addVersion5Schema(db)
        addVersion6Schema(db)
        addVersion7Schema(db)
        addVersion8Schema(db)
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
        if (oldVersion < 6) addVersion6Schema(db)
        if (oldVersion < 7) addVersion7Schema(db)
        if (oldVersion < 8) addVersion8Schema(db)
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

    private fun addVersion6Schema(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS trips (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                uid TEXT NOT NULL UNIQUE,
                name TEXT NOT NULL,
                trip_type TEXT NOT NULL DEFAULT 'LOCAL',
                start_date INTEGER NOT NULL,
                end_date INTEGER NOT NULL,
                budget_rm REAL NOT NULL DEFAULT 0,
                currency TEXT NOT NULL DEFAULT 'RM',
                default_rate REAL NOT NULL DEFAULT 1,
                is_active INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        runCatching {
            db.execSQL("ALTER TABLE expenses ADD COLUMN trip_id INTEGER DEFAULT NULL")
        }
        runCatching {
            db.execSQL("ALTER TABLE expenses ADD COLUMN foreign_amount REAL NOT NULL DEFAULT 0")
        }
        runCatching {
            db.execSQL("ALTER TABLE expenses ADD COLUMN foreign_currency TEXT NOT NULL DEFAULT ''")
        }
        runCatching {
            db.execSQL("ALTER TABLE expenses ADD COLUMN exchange_rate REAL NOT NULL DEFAULT 0")
        }
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_expenses_trip_id ON expenses(trip_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_trips_active ON trips(is_active)")
    }

    private fun addVersion7Schema(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS trip_members (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                uid TEXT NOT NULL UNIQUE,
                trip_id INTEGER NOT NULL,
                name TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS trip_expense_splits (
                expense_id INTEGER PRIMARY KEY,
                split_mode TEXT NOT NULL DEFAULT 'EQUAL',
                shares_json TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS trip_friend_expenses (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                uid TEXT NOT NULL UNIQUE,
                trip_id INTEGER NOT NULL,
                paid_by_member_uid TEXT NOT NULL,
                description TEXT NOT NULL,
                category TEXT NOT NULL DEFAULT 'Other',
                amount_cents INTEGER NOT NULL,
                foreign_amount REAL NOT NULL DEFAULT 0,
                foreign_currency TEXT NOT NULL DEFAULT '',
                exchange_rate REAL NOT NULL DEFAULT 0,
                split_mode TEXT NOT NULL DEFAULT 'EQUAL',
                shares_json TEXT NOT NULL,
                timestamp INTEGER NOT NULL,
                notes TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS trip_settlements (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                uid TEXT NOT NULL UNIQUE,
                trip_id INTEGER NOT NULL,
                from_member_uid TEXT NOT NULL,
                to_member_uid TEXT NOT NULL,
                amount_cents INTEGER NOT NULL,
                timestamp INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_trip_members_trip_id ON trip_members(trip_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_trip_friend_expenses_trip_id ON trip_friend_expenses(trip_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_trip_settlements_trip_id ON trip_settlements(trip_id)")
    }

    private fun addVersion8Schema(db: SQLiteDatabase) {
        runCatching {
            db.execSQL("ALTER TABLE trip_expense_splits ADD COLUMN percentages_json TEXT NOT NULL DEFAULT ''")
        }
        runCatching {
            db.execSQL("ALTER TABLE trip_friend_expenses ADD COLUMN percentages_json TEXT NOT NULL DEFAULT ''")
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

    private fun loadOrderedParticipantsLocked(db: SQLiteDatabase, tripId: Long): List<TripParticipant> {
        if (tripId <= 0L) {
            return listOf(TripParticipant(TripSplitEngine.ME_UID, TripSplitEngine.ME_NAME, isMe = true))
        }
        val members = mutableListOf<TripMember>()
        db.rawQuery(
            """
            SELECT id, uid, trip_id, name, created_at
            FROM trip_members
            WHERE trip_id = ?
            ORDER BY LOWER(name) ASC, id ASC
            """.trimIndent(),
            arrayOf(tripId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                members.add(
                    TripMember(
                        id = c.getLong(0),
                        uid = c.getString(1),
                        tripId = c.getLong(2),
                        name = c.getString(3),
                        createdAt = c.getLong(4)
                    )
                )
            }
        }
        return TripSplitEngine.buildParticipants(members)
    }

    // -------------------------------------------------------------------------
    // Travel Mode CRUD, Single-Active-Trip Enforcement & Record Moves
    // -------------------------------------------------------------------------

    fun getTrips(): List<Trip> {
        val list = mutableListOf<Trip>()
        readableDatabase.rawQuery(
            """
            SELECT id, uid, name, trip_type, start_date, end_date, budget_rm,
                   currency, default_rate, is_active, created_at
            FROM trips
            ORDER BY is_active DESC, start_date DESC, id DESC
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    Trip(
                        id = c.getLong(0),
                        uid = c.getString(1) ?: UUID.randomUUID().toString(),
                        name = c.getString(2),
                        type = TripType.fromDb(c.getString(3)),
                        startDate = c.getLong(4),
                        endDate = c.getLong(5),
                        budgetRm = c.getDouble(6),
                        currency = c.getString(7) ?: "RM",
                        defaultRate = c.getDouble(8).takeIf { it > 0.0 } ?: 1.0,
                        isActive = c.getInt(9) == 1,
                        createdAt = c.getLong(10)
                    )
                )
            }
        }
        return list
    }

    fun getTripById(tripId: Long): Trip? {
        if (tripId <= 0L) return null
        readableDatabase.rawQuery(
            """
            SELECT id, uid, name, trip_type, start_date, end_date, budget_rm,
                   currency, default_rate, is_active, created_at
            FROM trips
            WHERE id = ? LIMIT 1
            """.trimIndent(),
            arrayOf(tripId.toString())
        ).use { c ->
            if (c.moveToFirst()) {
                return Trip(
                    id = c.getLong(0),
                    uid = c.getString(1) ?: UUID.randomUUID().toString(),
                    name = c.getString(2),
                    type = TripType.fromDb(c.getString(3)),
                    startDate = c.getLong(4),
                    endDate = c.getLong(5),
                    budgetRm = c.getDouble(6),
                    currency = c.getString(7) ?: "RM",
                    defaultRate = c.getDouble(8).takeIf { it > 0.0 } ?: 1.0,
                    isActive = c.getInt(9) == 1,
                    createdAt = c.getLong(10)
                )
            }
        }
        return null
    }

    fun getActiveTrip(): Trip? {
        readableDatabase.rawQuery(
            """
            SELECT id, uid, name, trip_type, start_date, end_date, budget_rm,
                   currency, default_rate, is_active, created_at
            FROM trips
            WHERE is_active = 1
            ORDER BY id DESC LIMIT 1
            """.trimIndent(),
            null
        ).use { c ->
            if (c.moveToFirst()) {
                return Trip(
                    id = c.getLong(0),
                    uid = c.getString(1) ?: UUID.randomUUID().toString(),
                    name = c.getString(2),
                    type = TripType.fromDb(c.getString(3)),
                    startDate = c.getLong(4),
                    endDate = c.getLong(5),
                    budgetRm = c.getDouble(6),
                    currency = c.getString(7) ?: "RM",
                    defaultRate = c.getDouble(8).takeIf { it > 0.0 } ?: 1.0,
                    isActive = c.getInt(9) == 1,
                    createdAt = c.getLong(10)
                )
            }
        }
        return null
    }

    fun createTrip(
        name: String,
        type: TripType,
        startDate: Long,
        endDate: Long,
        budgetRm: Double,
        currency: String,
        defaultRate: Double,
        activateImmediately: Boolean = false
    ): Trip? = synchronized(DB_LOCK) {
        val cleanName = name.trim().replace(Regex("""\s+"""), " ")
        if (cleanName.isBlank()) return null

        val cleanCurrency = if (type == TripType.LOCAL) {
            "RM"
        } else {
            currency.trim().uppercase(Locale.US).ifBlank { type.defaultCurrency }
        }
        val cleanRate = if (type == TripType.LOCAL) 1.0 else defaultRate.coerceAtLeast(0.000001)
        val cleanBudget = budgetRm.coerceAtLeast(0.0)
        val (sDate, eDate) = if (startDate <= endDate) startDate to endDate else endDate to startDate
        val uid = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()

        val db = writableDatabase
        var createdId = -1L
        db.beginTransaction()
        try {
            if (activateImmediately) {
                db.execSQL("UPDATE trips SET is_active = 0")
            }
            val cv = ContentValues().apply {
                put("uid", uid)
                put("name", cleanName)
                put("trip_type", type.name)
                put("start_date", sDate)
                put("end_date", eDate)
                put("budget_rm", cleanBudget)
                put("currency", cleanCurrency)
                put("default_rate", cleanRate)
                put("is_active", if (activateImmediately) 1 else 0)
                put("created_at", now)
            }
            createdId = db.insert("trips", null, cv)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (createdId <= 0L) return null
        LiveSync.notifyDbChanged()
        return getTripById(createdId)
    }

    fun updateTrip(
        tripId: Long,
        name: String,
        type: TripType,
        startDate: Long,
        endDate: Long,
        budgetRm: Double,
        currency: String,
        defaultRate: Double
    ): Trip? = synchronized(DB_LOCK) {
        if (tripId <= 0L) return null
        val cleanName = name.trim().replace(Regex("""\s+"""), " ")
        if (cleanName.isBlank()) return null

        val cleanCurrency = if (type == TripType.LOCAL) {
            "RM"
        } else {
            currency.trim().uppercase(Locale.US).ifBlank { type.defaultCurrency }
        }
        val cleanRate = if (type == TripType.LOCAL) 1.0 else defaultRate.coerceAtLeast(0.000001)
        val cleanBudget = budgetRm.coerceAtLeast(0.0)
        val (sDate, eDate) = if (startDate <= endDate) startDate to endDate else endDate to startDate

        val cv = ContentValues().apply {
            put("name", cleanName)
            put("trip_type", type.name)
            put("start_date", sDate)
            put("end_date", eDate)
            put("budget_rm", cleanBudget)
            put("currency", cleanCurrency)
            put("default_rate", cleanRate)
        }
        val rows = writableDatabase.update("trips", cv, "id = ?", arrayOf(tripId.toString()))
        if (rows <= 0) return null
        LiveSync.notifyDbChanged()
        return getTripById(tripId)
    }

    fun setActiveTrip(tripId: Long, active: Boolean) = synchronized(DB_LOCK) {
        if (tripId <= 0L) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (active) {
                db.execSQL("UPDATE trips SET is_active = 0")
                db.execSQL("UPDATE trips SET is_active = 1 WHERE id = ?", arrayOf(tripId))
            } else {
                db.execSQL("UPDATE trips SET is_active = 0 WHERE id = ?", arrayOf(tripId))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        LiveSync.notifyDbChanged()
    }

    fun stopAllTrips() = synchronized(DB_LOCK) {
        writableDatabase.execSQL("UPDATE trips SET is_active = 0")
        LiveSync.notifyDbChanged()
    }

    /**
     * Deletes a trip without deleting your personal ("Me"-paid) records:
     * moves all linked personal records to Everyday Spending while removing trip-only group
     * tables (members, split overrides, friend-paid entries, and settlements) so friend-paid
     * expenses never leak into personal everyday records.
     */
    fun deleteTripAndDetachRecords(tripId: Long): Int = synchronized(DB_LOCK) {
        if (tripId <= 0L) return 0
        val db = writableDatabase
        var movedCount = 0
        db.beginTransaction()
        try {
            db.execSQL(
                "DELETE FROM trip_expense_splits WHERE expense_id IN (SELECT id FROM expenses WHERE trip_id = ?)",
                arrayOf(tripId)
            )
            val detachCv = ContentValues().apply { putNull("trip_id") }
            movedCount = db.update("expenses", detachCv, "trip_id = ?", arrayOf(tripId.toString()))
            db.delete("trip_friend_expenses", "trip_id = ?", arrayOf(tripId.toString()))
            db.delete("trip_settlements", "trip_id = ?", arrayOf(tripId.toString()))
            db.delete("trip_members", "trip_id = ?", arrayOf(tripId.toString()))
            db.delete("trips", "id = ?", arrayOf(tripId.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        LiveSync.notifyDbChanged()
        return movedCount
    }

    /**
     * Moves a personal transaction into a trip (`tripId > 0`) or out to Everyday Spending (`tripId == null`).
     * Clears any group split tied to the old trip so stale friend references never carry across trips or Everyday.
     */
    fun assignExpenseTrip(expenseId: Long, tripId: Long?) = synchronized(DB_LOCK) {
        if (expenseId <= 0L) return
        val existing = getExpenseById(expenseId)
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (existing?.tripId != tripId) {
                db.delete("trip_expense_splits", "expense_id = ?", arrayOf(expenseId.toString()))
            }
            val cv = ContentValues()
            if (tripId != null && tripId > 0L) {
                cv.put("trip_id", tripId)
            } else {
                cv.putNull("trip_id")
            }
            db.update("expenses", cv, "id = ?", arrayOf(expenseId.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        LiveSync.notifyDbChanged()
    }

    // -------------------------------------------------------------------------
    // Travel Mode Group Splitting: Friends, Me-Splits, Friend-Paid & Settlements
    // -------------------------------------------------------------------------

    fun getAllTripMembers(): List<TripMember> {
        val list = mutableListOf<TripMember>()
        readableDatabase.rawQuery(
            """
            SELECT id, uid, trip_id, name, created_at
            FROM trip_members
            ORDER BY LOWER(name) ASC, id ASC
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    TripMember(
                        id = c.getLong(0),
                        uid = c.getString(1),
                        tripId = c.getLong(2),
                        name = c.getString(3),
                        createdAt = c.getLong(4)
                    )
                )
            }
        }
        return list
    }

    fun getTripMembers(tripId: Long): List<TripMember> {
        if (tripId <= 0L) return emptyList()
        val list = mutableListOf<TripMember>()
        readableDatabase.rawQuery(
            """
            SELECT id, uid, trip_id, name, created_at
            FROM trip_members
            WHERE trip_id = ?
            ORDER BY LOWER(name) ASC, id ASC
            """.trimIndent(),
            arrayOf(tripId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    TripMember(
                        id = c.getLong(0),
                        uid = c.getString(1),
                        tripId = c.getLong(2),
                        name = c.getString(3),
                        createdAt = c.getLong(4)
                    )
                )
            }
        }
        return list
    }

    fun addTripMember(tripId: Long, rawName: String): Pair<CategorySaveResult, TripMember?> = synchronized(DB_LOCK) {
        if (tripId <= 0L) return CategorySaveResult.INVALID_NAME to null
        val cleanName = rawName.trim().replace(Regex("""\s+"""), " ")
        if (cleanName.isBlank()) return CategorySaveResult.INVALID_NAME to null
        if (cleanName.equals(TripSplitEngine.ME_NAME, ignoreCase = true) ||
            cleanName.equals(TripSplitEngine.ME_UID, ignoreCase = true)
        ) {
            return CategorySaveResult.DUPLICATE_NAME to null
        }

        val db = writableDatabase
        val exists = db.rawQuery(
            "SELECT id FROM trip_members WHERE trip_id = ? AND name = ? COLLATE NOCASE LIMIT 1",
            arrayOf(tripId.toString(), cleanName)
        ).use { it.moveToFirst() }
        if (exists) return CategorySaveResult.DUPLICATE_NAME to null

        val uid = "mbr_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("uid", uid)
            put("trip_id", tripId)
            put("name", cleanName)
            put("created_at", now)
        }
        val rowId = db.insert("trip_members", null, cv)
        return if (rowId > 0L) {
            LiveSync.notifyDbChanged()
            CategorySaveResult.SUCCESS to TripMember(
                id = rowId,
                uid = uid,
                tripId = tripId,
                name = cleanName,
                createdAt = now
            )
        } else {
            CategorySaveResult.DUPLICATE_NAME to null
        }
    }

    /**
     * Removes a friend from a trip ONLY when they have zero expenses, zero split shares,
     * zero settlements, and zero net balance on the trip; otherwise blocks with a clear message.
     */
    fun removeTripMemberIfUnused(tripId: Long, memberUid: String): FriendRemovalResult = synchronized(DB_LOCK) {
        val cleanUid = memberUid.trim()
        if (tripId <= 0L || cleanUid.isBlank() || cleanUid == TripSplitEngine.ME_UID) {
            return FriendRemovalResult.Blocked("'Me' is always included on every trip.")
        }

        val member = getTripMembers(tripId).firstOrNull { it.uid == cleanUid }
            ?: return FriendRemovalResult.Removed

        val friendExpenses = getTripFriendExpenses(tripId)
        val paidFriendCount = friendExpenses.count { it.paidByMemberUid == cleanUid }
        val sharedInFriendCount = friendExpenses.count {
            (it.sharesCents[cleanUid] ?: 0L) > 0L || (it.percentagesBps[cleanUid] ?: 0) > 0
        }

        val meTripExpenses = getAll().filter { it.tripId == tripId && !it.isIncome }
        val meSplits = getTripExpenseSplitsForTrip(tripId)
        val sharedInMeCount = meTripExpenses.count { exp ->
            val split = meSplits[exp.id] ?: return@count false
            (split.sharesCents[cleanUid] ?: 0L) > 0L || (split.percentagesBps[cleanUid] ?: 0) > 0
        }

        val settlements = getTripSettlements(tripId)
        val settlementCount = settlements.count {
            it.fromMemberUid == cleanUid || it.toMemberUid == cleanUid
        }

        val summary = TripSplitEngine.computeTripSummary(
            members = getTripMembers(tripId),
            meSpendingExpenses = meTripExpenses.filter { it.isSpendingRecord() },
            meExpenseSplits = meSplits,
            friendExpenses = friendExpenses,
            settlements = settlements
        )
        val netBalanceCents = summary.balances.firstOrNull { it.uid == cleanUid }?.netBalanceCents ?: 0L

        val reasons = mutableListOf<String>()
        if (paidFriendCount > 0) {
            reasons.add("paid for $paidFriendCount ${if (paidFriendCount == 1) "expense" else "expenses"}")
        }
        val totalSharedCount = sharedInMeCount + sharedInFriendCount
        if (totalSharedCount > 0) {
            reasons.add("shares $totalSharedCount split ${if (totalSharedCount == 1) "expense" else "expenses"}")
        }
        if (settlementCount > 0) {
            reasons.add("has $settlementCount recorded ${if (settlementCount == 1) "settlement" else "settlements"}")
        }
        if (netBalanceCents != 0L && reasons.isEmpty()) {
            reasons.add("has an unsettled balance of ${TripSplitEngine.formatCentsRm(abs(netBalanceCents), masked = false)}")
        }

        if (reasons.isNotEmpty()) {
            return FriendRemovalResult.Blocked(
                "Cannot remove ${member.name} because ${member.name} ${reasons.joinToString(", ")}. Remove or reassign those splits/settlements first."
            )
        }

        writableDatabase.delete(
            "trip_members",
            "trip_id = ? AND uid = ?",
            arrayOf(tripId.toString(), cleanUid)
        )
        LiveSync.notifyDbChanged()
        return FriendRemovalResult.Removed
    }

    fun getAllTripExpenseSplits(): Map<Long, TripExpenseSplit> {
        val map = mutableMapOf<Long, TripExpenseSplit>()
        readableDatabase.rawQuery(
            "SELECT expense_id, split_mode, shares_json, percentages_json FROM trip_expense_splits",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val expId = c.getLong(0)
                val mode = SplitMode.fromDb(c.getString(1))
                val shares = TripSplitEngine.parseSharesJson(c.getString(2))
                val percentages = TripSplitEngine.parsePercentagesJson(c.getString(3))
                if (shares.isNotEmpty() || percentages.isNotEmpty()) {
                    map[expId] = TripExpenseSplit(
                        expenseId = expId,
                        splitMode = mode,
                        sharesCents = shares,
                        percentagesBps = percentages
                    )
                }
            }
        }
        return map
    }

    fun getTripExpenseSplitsForTrip(tripId: Long): Map<Long, TripExpenseSplit> {
        if (tripId <= 0L) return emptyMap()
        val map = mutableMapOf<Long, TripExpenseSplit>()
        readableDatabase.rawQuery(
            """
            SELECT s.expense_id, s.split_mode, s.shares_json, s.percentages_json
            FROM trip_expense_splits s
            INNER JOIN expenses e ON e.id = s.expense_id
            WHERE e.trip_id = ?
            """.trimIndent(),
            arrayOf(tripId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val expId = c.getLong(0)
                val mode = SplitMode.fromDb(c.getString(1))
                val shares = TripSplitEngine.parseSharesJson(c.getString(2))
                val percentages = TripSplitEngine.parsePercentagesJson(c.getString(3))
                if (shares.isNotEmpty() || percentages.isNotEmpty()) {
                    map[expId] = TripExpenseSplit(
                        expenseId = expId,
                        splitMode = mode,
                        sharesCents = shares,
                        percentagesBps = percentages
                    )
                }
            }
        }
        return map
    }

    /**
     * Saves or clears the split override on a "Me"-paid expense.
     * If `sharesCents` (or `percentagesBps` in Percentage mode) is 100% Me-only or empty,
     * removes the override row so the record returns to the clean default ("Paid by Me, for Me only").
     */
    fun saveMeExpenseSplit(
        expenseId: Long,
        splitMode: SplitMode,
        sharesCents: Map<String, Long>,
        percentagesBps: Map<String, Int> = emptyMap()
    ) = synchronized(DB_LOCK) {
        if (expenseId <= 0L) return
        val existing = getExpenseById(expenseId) ?: return
        val tripId = existing.tripId ?: return
        if (!existing.isTripRecord || existing.isIncome) return

        val db = writableDatabase
        val totalCents = TripSplitEngine.rmToCents(existing.amount)
        val orderedParticipants = loadOrderedParticipantsLocked(db, tripId)

        val cleanBps = if (splitMode == SplitMode.PERCENTAGE) {
            percentagesBps.filter { it.key.isNotBlank() && it.value > 0 }
        } else {
            emptyMap()
        }
        val usePercentages = splitMode == SplitMode.PERCENTAGE && cleanBps.isNotEmpty()

        val cleanShares = sharesCents.filter { it.key.isNotBlank() && it.value > 0L }
        val isMeOnly = if (usePercentages) {
            cleanBps.size == 1 && cleanBps.containsKey(TripSplitEngine.ME_UID)
        } else {
            cleanShares.isEmpty() || TripSplitEngine.isMeOnlyShareMap(cleanShares, totalCents)
        }

        if (isMeOnly) {
            db.delete("trip_expense_splits", "expense_id = ?", arrayOf(expenseId.toString()))
        } else {
            val normalized = when {
                usePercentages ->
                    TripSplitEngine.computeSharesFromPercentagesBps(totalCents, cleanBps, orderedParticipants)
                cleanShares.values.sum() == totalCents -> cleanShares
                else ->
                    TripSplitEngine.rescaleSharesToTotalCents(cleanShares, splitMode, totalCents, orderedParticipants)
            }
            val cv = ContentValues().apply {
                put("expense_id", expenseId)
                put("split_mode", splitMode.name)
                put("shares_json", TripSplitEngine.serializeSharesJson(normalized))
                put(
                    "percentages_json",
                    if (usePercentages) TripSplitEngine.serializePercentagesJson(cleanBps) else ""
                )
            }
            db.insertWithOnConflict("trip_expense_splits", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        }
        LiveSync.notifyDbChanged()
    }

    fun clearMeExpenseSplit(expenseId: Long) = synchronized(DB_LOCK) {
        if (expenseId <= 0L) return
        writableDatabase.delete("trip_expense_splits", "expense_id = ?", arrayOf(expenseId.toString()))
        LiveSync.notifyDbChanged()
    }

    fun getAllTripFriendExpenses(): List<TripFriendExpense> {
        val list = mutableListOf<TripFriendExpense>()
        readableDatabase.rawQuery(
            """
            SELECT id, uid, trip_id, paid_by_member_uid, description, category, amount_cents,
                   foreign_amount, foreign_currency, exchange_rate, split_mode, shares_json,
                   timestamp, notes, percentages_json
            FROM trip_friend_expenses
            ORDER BY timestamp DESC, id DESC
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(readFriendExpenseRow(c))
            }
        }
        return list
    }

    fun getTripFriendExpenses(tripId: Long): List<TripFriendExpense> {
        if (tripId <= 0L) return emptyList()
        val list = mutableListOf<TripFriendExpense>()
        readableDatabase.rawQuery(
            """
            SELECT id, uid, trip_id, paid_by_member_uid, description, category, amount_cents,
                   foreign_amount, foreign_currency, exchange_rate, split_mode, shares_json,
                   timestamp, notes, percentages_json
            FROM trip_friend_expenses
            WHERE trip_id = ?
            ORDER BY timestamp DESC, id DESC
            """.trimIndent(),
            arrayOf(tripId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                list.add(readFriendExpenseRow(c))
            }
        }
        return list
    }

    private fun readFriendExpenseRow(c: android.database.Cursor): TripFriendExpense {
        return TripFriendExpense(
            id = c.getLong(0),
            uid = c.getString(1),
            tripId = c.getLong(2),
            paidByMemberUid = c.getString(3),
            description = c.getString(4),
            category = c.getString(5) ?: "Other",
            amountCents = c.getLong(6),
            foreignAmount = c.getDouble(7),
            foreignCurrency = c.getString(8) ?: "",
            exchangeRate = c.getDouble(9),
            splitMode = SplitMode.fromDb(c.getString(10)),
            sharesCents = TripSplitEngine.parseSharesJson(c.getString(11)),
            timestamp = c.getLong(12),
            notes = c.getString(13) ?: "",
            percentagesBps = TripSplitEngine.parsePercentagesJson(c.getString(14))
        )
    }

    fun saveTripFriendExpense(
        existingId: Long = 0L,
        tripId: Long,
        paidByMemberUid: String,
        description: String,
        category: String,
        amountCents: Long,
        foreignAmount: Double = 0.0,
        foreignCurrency: String = "",
        exchangeRate: Double = 0.0,
        splitMode: SplitMode,
        sharesCents: Map<String, Long>,
        timestamp: Long,
        notes: String = "",
        percentagesBps: Map<String, Int> = emptyMap()
    ): TripFriendExpense? = synchronized(DB_LOCK) {
        val cleanPayer = paidByMemberUid.trim()
        if (tripId <= 0L || amountCents <= 0L || cleanPayer.isBlank() || cleanPayer == TripSplitEngine.ME_UID) {
            return null
        }

        val db = writableDatabase
        val orderedParticipants = loadOrderedParticipantsLocked(db, tripId)
        val cleanDesc = description.trim().ifBlank { "Group Expense" }
        val canonicalCat = ensureCategorySaved(db, category)
        val cleanNotes = notes.trim()

        val hasCompleteFx = foreignAmount > 0.0 && foreignCurrency.trim().isNotBlank() && exchangeRate > 0.0
        val cleanFxAmt = if (hasCompleteFx) foreignAmount else 0.0
        val cleanFxCcy = if (hasCompleteFx) foreignCurrency.trim().uppercase(Locale.US) else ""
        val cleanFxRate = if (hasCompleteFx) exchangeRate else 0.0

        val cleanBps = if (splitMode == SplitMode.PERCENTAGE) {
            percentagesBps.filter { it.key.isNotBlank() && it.value > 0 }
        } else {
            emptyMap()
        }
        val usePercentages = splitMode == SplitMode.PERCENTAGE && cleanBps.isNotEmpty()

        val validShares = sharesCents.filter { it.key.isNotBlank() && it.value > 0L }
        val normalizedShares = when {
            usePercentages ->
                TripSplitEngine.computeSharesFromPercentagesBps(amountCents, cleanBps, orderedParticipants)
            validShares.isEmpty() -> mapOf(cleanPayer to amountCents)
            validShares.values.sum() == amountCents -> validShares
            else ->
                TripSplitEngine.rescaleSharesToTotalCents(validShares, splitMode, amountCents, orderedParticipants)
        }

        val cv = ContentValues().apply {
            put("trip_id", tripId)
            put("paid_by_member_uid", cleanPayer)
            put("description", cleanDesc)
            put("category", canonicalCat)
            put("amount_cents", amountCents)
            put("foreign_amount", cleanFxAmt)
            put("foreign_currency", cleanFxCcy)
            put("exchange_rate", cleanFxRate)
            put("split_mode", splitMode.name)
            put("shares_json", TripSplitEngine.serializeSharesJson(normalizedShares))
            put(
                "percentages_json",
                if (usePercentages) TripSplitEngine.serializePercentagesJson(cleanBps) else ""
            )
            put("timestamp", timestamp)
            put("notes", cleanNotes)
        }

        val savedId = if (existingId > 0L) {
            db.update("trip_friend_expenses", cv, "id = ?", arrayOf(existingId.toString()))
            existingId
        } else {
            val uid = "fexp_${UUID.randomUUID().toString().replace("-", "").take(16)}"
            cv.put("uid", uid)
            db.insert("trip_friend_expenses", null, cv)
        }

        if (savedId <= 0L) return null
        LiveSync.notifyDbChanged()
        return getTripFriendExpenses(tripId).firstOrNull { it.id == savedId }
    }

    fun deleteTripFriendExpense(friendExpenseId: Long) = synchronized(DB_LOCK) {
        if (friendExpenseId <= 0L) return
        writableDatabase.delete("trip_friend_expenses", "id = ?", arrayOf(friendExpenseId.toString()))
        LiveSync.notifyDbChanged()
    }

    /**
     * Atomically converts an existing "Me"-paid trip expense into a Friend-paid expense,
     * removing it from `expenses` so it no longer counts in personal records, Card/QR totals, or dedup.
     */
    fun convertMeExpenseToFriendPaid(
        expenseId: Long,
        paidByMemberUid: String,
        splitMode: SplitMode,
        sharesCents: Map<String, Long>,
        percentagesBps: Map<String, Int> = emptyMap()
    ): TripFriendExpense? = synchronized(DB_LOCK) {
        val cleanPayer = paidByMemberUid.trim()
        if (expenseId <= 0L || cleanPayer.isBlank() || cleanPayer == TripSplitEngine.ME_UID) return null
        val existing = getExpenseById(expenseId) ?: return null
        val tripId = existing.tripId ?: return null
        val totalCents = TripSplitEngine.rmToCents(existing.amount)
        if (totalCents <= 0L) return null

        val db = writableDatabase
        val orderedParticipants = loadOrderedParticipantsLocked(db, tripId)

        val cleanBps = if (splitMode == SplitMode.PERCENTAGE) {
            percentagesBps.filter { it.key.isNotBlank() && it.value > 0 }
        } else {
            emptyMap()
        }
        val usePercentages = splitMode == SplitMode.PERCENTAGE && cleanBps.isNotEmpty()

        val validShares = sharesCents.filter { it.key.isNotBlank() && it.value > 0L }
        val normalizedShares = when {
            usePercentages ->
                TripSplitEngine.computeSharesFromPercentagesBps(totalCents, cleanBps, orderedParticipants)
            validShares.isEmpty() -> mapOf(cleanPayer to totalCents)
            validShares.values.sum() == totalCents -> validShares
            else ->
                TripSplitEngine.rescaleSharesToTotalCents(validShares, splitMode, totalCents, orderedParticipants)
        }

        val uid = "fexp_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        var newFriendExpId = -1L
        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("uid", uid)
                put("trip_id", tripId)
                put("paid_by_member_uid", cleanPayer)
                put("description", existing.merchant)
                put("category", ensureCategorySaved(db, existing.category))
                put("amount_cents", totalCents)
                put("foreign_amount", existing.foreignAmount)
                put("foreign_currency", existing.foreignCurrency)
                put("exchange_rate", existing.exchangeRate)
                put("split_mode", splitMode.name)
                put("shares_json", TripSplitEngine.serializeSharesJson(normalizedShares))
                put(
                    "percentages_json",
                    if (usePercentages) TripSplitEngine.serializePercentagesJson(cleanBps) else ""
                )
                put("timestamp", existing.timestamp)
                put("notes", existing.notes)
            }
            newFriendExpId = db.insert("trip_friend_expenses", null, cv)
            if (newFriendExpId > 0L) {
                db.delete("trip_expense_splits", "expense_id = ?", arrayOf(expenseId.toString()))
                db.delete("expenses", "id = ?", arrayOf(expenseId.toString()))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (newFriendExpId <= 0L) return null
        LiveSync.notifyDbChanged()
        return getTripFriendExpenses(tripId).firstOrNull { it.id == newFriendExpId }
    }

    /**
     * Atomically converts an existing Friend-paid trip expense to "Paid by Me",
     * inserting it into `expenses` under `trip_id` and attaching any multi-person split.
     */
    fun convertFriendExpenseToMePaid(
        friendExpenseId: Long,
        paymentMethod: String,
        splitMode: SplitMode,
        sharesCents: Map<String, Long>,
        percentagesBps: Map<String, Int> = emptyMap()
    ): Expense? = synchronized(DB_LOCK) {
        if (friendExpenseId <= 0L) return null
        val fExp = getAllTripFriendExpenses().firstOrNull { it.id == friendExpenseId } ?: return null
        val totalCents = fExp.amountCents
        if (totalCents <= 0L) return null

        val db = writableDatabase
        val orderedParticipants = loadOrderedParticipantsLocked(db, fExp.tripId)
        val cleanMethod = paymentMethod.trim().ifBlank { "Manual" }
        val amountRm = TripSplitEngine.centsToRm(totalCents)

        val cleanBps = if (splitMode == SplitMode.PERCENTAGE) {
            percentagesBps.filter { it.key.isNotBlank() && it.value > 0 }
        } else {
            emptyMap()
        }
        val usePercentages = splitMode == SplitMode.PERCENTAGE && cleanBps.isNotEmpty()

        val validShares = sharesCents.filter { it.key.isNotBlank() && it.value > 0L }
        val normalizedShares = when {
            usePercentages ->
                TripSplitEngine.computeSharesFromPercentagesBps(totalCents, cleanBps, orderedParticipants)
            validShares.isEmpty() -> mapOf(TripSplitEngine.ME_UID to totalCents)
            validShares.values.sum() == totalCents -> validShares
            else ->
                TripSplitEngine.rescaleSharesToTotalCents(validShares, splitMode, totalCents, orderedParticipants)
        }

        val isMeOnly = if (usePercentages) {
            cleanBps.size == 1 && cleanBps.containsKey(TripSplitEngine.ME_UID)
        } else {
            TripSplitEngine.isMeOnlyShareMap(normalizedShares, totalCents)
        }

        var createdExpId = -1L
        db.beginTransaction()
        try {
            val canonicalCat = ensureCategorySaved(db, fExp.category)
            val expCv = ContentValues().apply {
                put("amount", amountRm)
                put("merchant", fExp.description)
                put("source", "Manual ($cleanMethod)")
                put("pkg", "manual")
                put("timestamp", fExp.timestamp)
                put("category", canonicalCat)
                put("is_income", 0)
                put("payment_method", cleanMethod)
                put("notes", fExp.notes)
                put("trip_id", fExp.tripId)
                put("foreign_amount", fExp.foreignAmount)
                put("foreign_currency", fExp.foreignCurrency)
                put("exchange_rate", fExp.exchangeRate)
            }
            createdExpId = db.insert("expenses", null, expCv)
            if (createdExpId > 0L) {
                if (!isMeOnly) {
                    val splitCv = ContentValues().apply {
                        put("expense_id", createdExpId)
                        put("split_mode", splitMode.name)
                        put("shares_json", TripSplitEngine.serializeSharesJson(normalizedShares))
                        put(
                            "percentages_json",
                            if (usePercentages) TripSplitEngine.serializePercentagesJson(cleanBps) else ""
                        )
                    }
                    db.insertWithOnConflict("trip_expense_splits", null, splitCv, SQLiteDatabase.CONFLICT_REPLACE)
                }
                db.delete("trip_friend_expenses", "id = ?", arrayOf(friendExpenseId.toString()))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        if (createdExpId <= 0L) return null
        LiveSync.notifyDbChanged()
        return getExpenseById(createdExpId)
    }

    fun getAllTripSettlements(): List<TripSettlement> {
        val list = mutableListOf<TripSettlement>()
        readableDatabase.rawQuery(
            """
            SELECT id, uid, trip_id, from_member_uid, to_member_uid, amount_cents, timestamp
            FROM trip_settlements
            ORDER BY timestamp DESC, id DESC
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    TripSettlement(
                        id = c.getLong(0),
                        uid = c.getString(1),
                        tripId = c.getLong(2),
                        fromMemberUid = c.getString(3),
                        toMemberUid = c.getString(4),
                        amountCents = c.getLong(5),
                        timestamp = c.getLong(6)
                    )
                )
            }
        }
        return list
    }

    fun getTripSettlements(tripId: Long): List<TripSettlement> {
        if (tripId <= 0L) return emptyList()
        val list = mutableListOf<TripSettlement>()
        readableDatabase.rawQuery(
            """
            SELECT id, uid, trip_id, from_member_uid, to_member_uid, amount_cents, timestamp
            FROM trip_settlements
            WHERE trip_id = ?
            ORDER BY timestamp DESC, id DESC
            """.trimIndent(),
            arrayOf(tripId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    TripSettlement(
                        id = c.getLong(0),
                        uid = c.getString(1),
                        tripId = c.getLong(2),
                        fromMemberUid = c.getString(3),
                        toMemberUid = c.getString(4),
                        amountCents = c.getLong(5),
                        timestamp = c.getLong(6)
                    )
                )
            }
        }
        return list
    }

    fun recordTripSettlement(
        tripId: Long,
        fromMemberUid: String,
        toMemberUid: String,
        amountCents: Long,
        timestamp: Long = System.currentTimeMillis()
    ): TripSettlement? = synchronized(DB_LOCK) {
        val cleanFrom = fromMemberUid.trim()
        val cleanTo = toMemberUid.trim()
        if (tripId <= 0L || amountCents <= 0L || cleanFrom.isBlank() || cleanTo.isBlank() || cleanFrom == cleanTo) {
            return null
        }

        val uid = "stl_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val cv = ContentValues().apply {
            put("uid", uid)
            put("trip_id", tripId)
            put("from_member_uid", cleanFrom)
            put("to_member_uid", cleanTo)
            put("amount_cents", amountCents)
            put("timestamp", timestamp)
        }
        val rowId = writableDatabase.insert("trip_settlements", null, cv)
        if (rowId <= 0L) return null
        LiveSync.notifyDbChanged()
        return TripSettlement(
            id = rowId,
            uid = uid,
            tripId = tripId,
            fromMemberUid = cleanFrom,
            toMemberUid = cleanTo,
            amountCents = amountCents,
            timestamp = timestamp
        )
    }

    fun deleteTripSettlement(settlementId: Long) = synchronized(DB_LOCK) {
        if (settlementId <= 0L) return
        writableDatabase.delete("trip_settlements", "id = ?", arrayOf(settlementId.toString()))
        LiveSync.notifyDbChanged()
    }

    // -------------------------------------------------------------------------
    // Transactions & Categories
    // -------------------------------------------------------------------------

    fun updateExpense(expenseId: Long, amount: Double, merchant: String) = synchronized(DB_LOCK) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("amount", amount)
                put("merchant", merchant)
            }
            db.update("expenses", cv, "id = ?", arrayOf(expenseId.toString()))
            rescaleExistingSplitLocked(db, expenseId, amount)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        LiveSync.notifyDbChanged()
    }

    private fun rescaleExistingSplitLocked(db: SQLiteDatabase, expenseId: Long, newAmountRm: Double) {
        val existingSplit = db.rawQuery(
            """
            SELECT s.split_mode, s.shares_json, s.percentages_json, e.trip_id
            FROM trip_expense_splits s
            INNER JOIN expenses e ON e.id = s.expense_id
            WHERE s.expense_id = ?
            LIMIT 1
            """.trimIndent(),
            arrayOf(expenseId.toString())
        ).use { c ->
            if (c.moveToFirst()) {
                val mode = SplitMode.fromDb(c.getString(0))
                val shares = TripSplitEngine.parseSharesJson(c.getString(1))
                val percentages = TripSplitEngine.parsePercentagesJson(c.getString(2))
                val tripId = if (c.isNull(3)) -1L else c.getLong(3)
                Triple(mode, shares to percentages, tripId)
            } else null
        } ?: return

        val (mode, maps, tripId) = existingSplit
        val (oldShares, oldPercentages) = maps
        val newTotalCents = TripSplitEngine.rmToCents(newAmountRm)
        val orderedParticipants = loadOrderedParticipantsLocked(db, tripId)

        val usePercentages = mode == SplitMode.PERCENTAGE && oldPercentages.isNotEmpty()
        val rescaled = if (usePercentages) {
            TripSplitEngine.computeSharesFromPercentagesBps(newTotalCents, oldPercentages, orderedParticipants)
        } else {
            TripSplitEngine.rescaleSharesToTotalCents(oldShares, mode, newTotalCents, orderedParticipants)
        }

        val isMeOnly = if (usePercentages) {
            oldPercentages.size == 1 && oldPercentages.containsKey(TripSplitEngine.ME_UID)
        } else {
            TripSplitEngine.isMeOnlyShareMap(rescaled, newTotalCents)
        }

        if (isMeOnly) {
            db.delete("trip_expense_splits", "expense_id = ?", arrayOf(expenseId.toString()))
        } else {
            val cv = ContentValues().apply {
                put("split_mode", mode.name)
                put("shares_json", TripSplitEngine.serializeSharesJson(rescaled))
                put(
                    "percentages_json",
                    if (usePercentages) TripSplitEngine.serializePercentagesJson(oldPercentages) else ""
                )
            }
            db.update("trip_expense_splits", cv, "expense_id = ?", arrayOf(expenseId.toString()))
        }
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
        notes: String,
        tripId: Long? = null,
        foreignAmount: Double = 0.0,
        foreignCurrency: String = "",
        exchangeRate: Double = 0.0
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
        val cleanTripId = if (isIncome) null else tripId?.takeIf { it > 0L }

        val hasCompleteFx = !isIncome &&
            foreignAmount > 0.0 &&
            foreignCurrency.trim().isNotBlank() &&
            exchangeRate > 0.0
        val cleanFxAmount = if (hasCompleteFx) foreignAmount else 0.0
        val cleanFxCurrency = if (hasCompleteFx) foreignCurrency.trim().uppercase(Locale.US) else ""
        val cleanFxRate = if (hasCompleteFx) exchangeRate else 0.0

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

        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("amount", amount)
                put("merchant", cleanMerchant)
                put("source", updatedSource)
                put("category", canonicalCategory)
                put("is_income", if (isIncome) 1 else 0)
                put("payment_method", cleanMethod)
                put("timestamp", timestamp)
                put("notes", cleanNotes)
                if (cleanTripId != null) {
                    put("trip_id", cleanTripId)
                } else {
                    putNull("trip_id")
                }
                put("foreign_amount", cleanFxAmount)
                put("foreign_currency", cleanFxCurrency)
                put("exchange_rate", cleanFxRate)
            }
            db.update("expenses", cv, "id = ?", arrayOf(expenseId.toString()))

            if (cleanTripId == null || existing.tripId != cleanTripId || isIncome) {
                db.delete("trip_expense_splits", "expense_id = ?", arrayOf(expenseId.toString()))
            } else {
                rescaleExistingSplitLocked(db, expenseId, amount)
            }

            if (!isIncome) {
                rememberCategory(db, cleanMerchant, canonicalCategory)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        LiveSync.notifyDbChanged()
        return getExpenseById(expenseId)
    }

    fun setBudget(categoryId: Long, budget: Double) = synchronized(DB_LOCK) {
        val cv = ContentValues().apply { put("budget", budget) }
        writableDatabase.update("categories", cv, "id = ?", arrayOf(categoryId.toString()))
        LiveSync.notifyDbChanged()
    }

    /** Warning text once this month's everyday spending reaches 80% of the category budget, otherwise null. */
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
                    exp.isEverydaySpendingRecord(cards)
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

    fun insertIfNotDuplicate(
        expense: Expense,
        bypassDedup: Boolean = false,
        explicitEveryday: Boolean = false
    ): Expense? = synchronized(DB_LOCK) {
        val db = writableDatabase
        val now = System.currentTimeMillis()
        val qrReplyEntry = isQrQuickReply(expense)

        val effectiveTripId = when {
            expense.isIncome -> null
            explicitEveryday -> null
            expense.tripId != null && expense.tripId > 0L -> expense.tripId
            expense.pkg == "manual_restored" -> null
            else -> getActiveTrip()?.id
        }

        // 1. Reverse case: Bank alert saved first while user was typing into the QR popup
        if (qrReplyEntry) {
            db.rawQuery(
                """
                SELECT id, merchant, pkg, category, trip_id FROM expenses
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
                    val existingHasTrip = !c.isNull(4) && c.getLong(4) > 0L
                    if (isCompatibleQrWallet(expense.source, existingPkg)) {
                        val userTypedNote = !isPlaceholderQrMerchant(expense.merchant, expense.source)
                        val existingIsGeneric = isGenericMerchant(existingMerchant)
                        val cv = ContentValues().apply {
                            put("pkg", "paired:$existingPkg")
                            if (!existingHasTrip && effectiveTripId != null) {
                                put("trip_id", effectiveTripId)
                            }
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
                SELECT id, merchant, source, category, trip_id FROM expenses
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
                    val qrHasTrip = !c.isNull(4) && c.getLong(4) > 0L
                    if (isCompatibleQrWallet(qrSource, expense.pkg)) {
                        val cv = ContentValues().apply {
                            put("pkg", "paired:${expense.pkg}")
                            if (!qrHasTrip && effectiveTripId != null) {
                                put("trip_id", effectiveTripId)
                            }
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

        val hasCompleteFx = !expense.isIncome &&
            expense.foreignAmount > 0.0 &&
            expense.foreignCurrency.trim().isNotBlank() &&
            expense.exchangeRate > 0.0
        val cleanFxAmount = if (hasCompleteFx) expense.foreignAmount else 0.0
        val cleanFxCurrency = if (hasCompleteFx) expense.foreignCurrency.trim().uppercase(Locale.US) else ""
        val cleanFxRate = if (hasCompleteFx) expense.exchangeRate else 0.0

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
            if (effectiveTripId != null) {
                put("trip_id", effectiveTripId)
            } else {
                putNull("trip_id")
            }
            put("foreign_amount", cleanFxAmount)
            put("foreign_currency", cleanFxCurrency)
            put("exchange_rate", cleanFxRate)
        }
        val rowId = db.insert("expenses", null, values)
        if (rowId > 0) {
            LiveSync.notifyDbChanged()
            return expense.copy(
                id = rowId,
                category = finalCategory,
                tripId = effectiveTripId,
                foreignAmount = cleanFxAmount,
                foreignCurrency = cleanFxCurrency,
                exchangeRate = cleanFxRate
            )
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
            SELECT id, amount, merchant, source, pkg, timestamp, category, is_income,
                   payment_method, notes, trip_id, foreign_amount, foreign_currency, exchange_rate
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
                    notes = c.getString(9) ?: "",
                    tripId = if (c.isNull(10)) null else c.getLong(10),
                    foreignAmount = c.getDouble(11),
                    foreignCurrency = c.getString(12) ?: "",
                    exchangeRate = c.getDouble(13)
                )
            }
        }
        return null
    }

    fun getAll(): List<Expense> {
        val list = mutableListOf<Expense>()
        readableDatabase.rawQuery(
            """
            SELECT id, amount, merchant, source, pkg, timestamp, category, is_income,
                   payment_method, notes, trip_id, foreign_amount, foreign_currency, exchange_rate
            FROM expenses ORDER BY timestamp DESC, id DESC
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
                        notes = c.getString(9) ?: "",
                        tripId = if (c.isNull(10)) null else c.getLong(10),
                        foreignAmount = c.getDouble(11),
                        foreignCurrency = c.getString(12) ?: "",
                        exchangeRate = c.getDouble(13)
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
                db.update("trip_friend_expenses", cascadeCv, "category = ? COLLATE NOCASE", arrayOf(oldName))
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
            db.update("trip_friend_expenses", cv, "category = ? COLLATE NOCASE", arrayOf(name))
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
                val friendTxCount = db.rawQuery(
                    "SELECT COUNT(*) FROM trip_friend_expenses WHERE category = ? COLLATE NOCASE",
                    arrayOf(name)
                ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
                if (txCount == 0 && friendTxCount == 0) {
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
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("trip_expense_splits", "expense_id = ?", arrayOf(id.toString()))
            db.delete("expenses", "id = ?", arrayOf(id.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        LiveSync.notifyDbChanged()
    }

    fun exportBackup(): String {
        val tripsList = getTrips()
        val tripUidById = tripsList.associate { it.id to it.uid }

        val tripsJson = JSONArray()
        for (t in tripsList) {
            tripsJson.put(
                JSONObject()
                    .put("uid", t.uid)
                    .put("name", t.name)
                    .put("trip_type", t.type.name)
                    .put("start_date", t.startDate)
                    .put("end_date", t.endDate)
                    .put("budget_rm", t.budgetRm)
                    .put("currency", t.currency)
                    .put("default_rate", t.defaultRate)
                    .put("is_active", t.isActive)
                    .put("created_at", t.createdAt)
            )
        }

        val membersJson = JSONArray()
        for (m in getAllTripMembers()) {
            val tripUid = tripUidById[m.tripId] ?: continue
            membersJson.put(
                JSONObject()
                    .put("uid", m.uid)
                    .put("trip_uid", tripUid)
                    .put("name", m.name)
                    .put("created_at", m.createdAt)
            )
        }

        val meSplitsByExpenseId = getAllTripExpenseSplits()
        val records = JSONArray()
        for (e in getAll()) {
            val obj = JSONObject()
                .put("amount", e.amount)
                .put("merchant", e.merchant)
                .put("source", e.source)
                .put("pkg", e.pkg)
                .put("timestamp", e.timestamp)
                .put("category", e.category)
                .put("is_income", e.isIncome)
                .put("payment_method", e.paymentMethod)
                .put("notes", e.notes)
                .put("foreign_amount", e.foreignAmount)
                .put("foreign_currency", e.foreignCurrency)
                .put("exchange_rate", e.exchangeRate)
            val tripUid = e.tripId?.let { tripUidById[it] }
            if (!tripUid.isNullOrBlank()) {
                obj.put("trip_uid", tripUid)
                meSplitsByExpenseId[e.id]?.let { split ->
                    val splitJson = JSONObject()
                        .put("split_mode", split.splitMode.name)
                        .put("shares", JSONObject(TripSplitEngine.serializeSharesJson(split.sharesCents)))
                    if (split.percentagesBps.isNotEmpty()) {
                        splitJson.put(
                            "percentages",
                            JSONObject(TripSplitEngine.serializePercentagesJson(split.percentagesBps))
                        )
                    }
                    obj.put("expense_split", splitJson)
                }
            }
            records.put(obj)
        }

        val friendExpensesJson = JSONArray()
        for (fe in getAllTripFriendExpenses()) {
            val tripUid = tripUidById[fe.tripId] ?: continue
            val feJson = JSONObject()
                .put("uid", fe.uid)
                .put("trip_uid", tripUid)
                .put("paid_by_member_uid", fe.paidByMemberUid)
                .put("description", fe.description)
                .put("category", fe.category)
                .put("amount_cents", fe.amountCents)
                .put("foreign_amount", fe.foreignAmount)
                .put("foreign_currency", fe.foreignCurrency)
                .put("exchange_rate", fe.exchangeRate)
                .put("split_mode", fe.splitMode.name)
                .put("shares", JSONObject(TripSplitEngine.serializeSharesJson(fe.sharesCents)))
                .put("timestamp", fe.timestamp)
                .put("notes", fe.notes)
            if (fe.percentagesBps.isNotEmpty()) {
                feJson.put(
                    "percentages",
                    JSONObject(TripSplitEngine.serializePercentagesJson(fe.percentagesBps))
                )
            }
            friendExpensesJson.put(feJson)
        }

        val settlementsJson = JSONArray()
        for (st in getAllTripSettlements()) {
            val tripUid = tripUidById[st.tripId] ?: continue
            settlementsJson.put(
                JSONObject()
                    .put("uid", st.uid)
                    .put("trip_uid", tripUid)
                    .put("from_member_uid", st.fromMemberUid)
                    .put("to_member_uid", st.toMemberUid)
                    .put("amount_cents", st.amountCents)
                    .put("timestamp", st.timestamp)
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
            .put("trips", tripsJson)
            .put("trip_members", membersJson)
            .put("trip_friend_expenses", friendExpensesJson)
            .put("trip_settlements", settlementsJson)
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

        data class BackupSplitSpec(
            val splitMode: SplitMode,
            val sharesCents: Map<String, Long>,
            val percentagesBps: Map<String, Int>
        )

        data class BackupExpenseSpec(
            val expense: Expense,
            val tripUid: String,
            val splitSpec: BackupSplitSpec?
        )

        data class BackupMemberSpec(
            val uid: String,
            val tripUid: String,
            val name: String,
            val createdAt: Long
        )

        data class BackupFriendExpenseSpec(
            val uid: String,
            val tripUid: String,
            val paidByMemberUid: String,
            val description: String,
            val category: String,
            val amountCents: Long,
            val foreignAmount: Double,
            val foreignCurrency: String,
            val exchangeRate: Double,
            val splitMode: SplitMode,
            val sharesCents: Map<String, Long>,
            val percentagesBps: Map<String, Int>,
            val timestamp: Long,
            val notes: String
        )

        data class BackupSettlementSpec(
            val uid: String,
            val tripUid: String,
            val fromMemberUid: String,
            val toMemberUid: String,
            val amountCents: Long,
            val timestamp: Long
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

        val tripArray = root.optJSONArray("trips") ?: JSONArray()
        val backupTrips = (0 until tripArray.length()).mapNotNull { i ->
            val o = tripArray.optJSONObject(i) ?: return@mapNotNull null
            val rawName = o.optString("name", "").trim().replace(Regex("""\s+"""), " ")
            if (rawName.isBlank()) return@mapNotNull null
            val parsedType = TripType.fromDb(o.optString("trip_type", "LOCAL"))
            val sDate = o.optLong("start_date", 0L)
            val eDate = o.optLong("end_date", sDate).let { if (it < sDate) sDate else it }
            val rawCcy = if (parsedType == TripType.LOCAL) {
                "RM"
            } else {
                o.optString("currency", parsedType.defaultCurrency)
                    .trim()
                    .uppercase(Locale.US)
                    .ifBlank { parsedType.defaultCurrency }
            }
            val rawRate = if (parsedType == TripType.LOCAL) {
                1.0
            } else {
                o.optDouble("default_rate", 1.0).takeIf { !it.isNaN() && !it.isInfinite() && it > 0.0 } ?: 1.0
            }
            Trip(
                uid = o.optString("uid", "").trim().ifBlank { UUID.randomUUID().toString() },
                name = rawName,
                type = parsedType,
                startDate = sDate,
                endDate = eDate,
                budgetRm = o.optDouble("budget_rm", 0.0).takeIf { !it.isNaN() && !it.isInfinite() && it >= 0.0 } ?: 0.0,
                currency = rawCcy,
                defaultRate = rawRate,
                isActive = o.optBoolean("is_active", false),
                createdAt = o.optLong("created_at", System.currentTimeMillis())
            )
        }

        val memberArray = root.optJSONArray("trip_members") ?: JSONArray()
        val backupMembers = (0 until memberArray.length()).mapNotNull { i ->
            val o = memberArray.optJSONObject(i) ?: return@mapNotNull null
            val mUid = o.optString("uid", "").trim()
            val tUid = o.optString("trip_uid", "").trim()
            val mName = o.optString("name", "").trim().replace(Regex("""\s+"""), " ")
            if (mUid.isBlank() || tUid.isBlank() || mName.isBlank() ||
                mName.equals(TripSplitEngine.ME_NAME, ignoreCase = true) ||
                mUid == TripSplitEngine.ME_UID
            ) {
                null
            } else {
                BackupMemberSpec(
                    uid = mUid,
                    tripUid = tUid,
                    name = mName,
                    createdAt = o.optLong("created_at", System.currentTimeMillis())
                )
            }
        }

        val expenseArray = root.getJSONArray("expenses")
        val records = (0 until expenseArray.length()).map { i ->
            val o = expenseArray.getJSONObject(i)
            val fxAmt = o.optDouble("foreign_amount", 0.0).takeIf { !it.isNaN() && !it.isInfinite() && it > 0.0 } ?: 0.0
            val fxCcy = o.optString("foreign_currency", "").trim().uppercase(Locale.US)
            val fxRate = o.optDouble("exchange_rate", 0.0).takeIf { !it.isNaN() && !it.isInfinite() && it > 0.0 } ?: 0.0
            val hasCompleteFx = fxAmt > 0.0 && fxCcy.isNotBlank() && fxRate > 0.0

            val splitObj = o.optJSONObject("expense_split")
            val parsedSplit = if (splitObj != null) {
                val mode = SplitMode.fromDb(splitObj.optString("split_mode", "EQUAL"))
                val sharesRaw = splitObj.optJSONObject("shares")?.toString()
                    ?: splitObj.optString("shares_json", "")
                val pctRaw = splitObj.optJSONObject("percentages")?.toString()
                    ?: splitObj.optString("percentages_json", "")
                val shares = TripSplitEngine.parseSharesJson(sharesRaw)
                val pctBps = TripSplitEngine.parsePercentagesJson(pctRaw)
                if (shares.isNotEmpty() || pctBps.isNotEmpty()) {
                    BackupSplitSpec(mode, shares, pctBps)
                } else null
            } else null

            BackupExpenseSpec(
                expense = Expense(
                    amount = o.getDouble("amount"),
                    merchant = o.getString("merchant"),
                    source = o.getString("source"),
                    pkg = o.getString("pkg"),
                    timestamp = o.getLong("timestamp"),
                    category = o.getString("category"),
                    isIncome = o.optBoolean("is_income", false),
                    paymentMethod = o.optString("payment_method", ""),
                    notes = o.optString("notes", ""),
                    foreignAmount = if (hasCompleteFx) fxAmt else 0.0,
                    foreignCurrency = if (hasCompleteFx) fxCcy else "",
                    exchangeRate = if (hasCompleteFx) fxRate else 0.0
                ),
                tripUid = o.optString("trip_uid", "").trim(),
                splitSpec = parsedSplit
            )
        }

        val friendExpenseArray = root.optJSONArray("trip_friend_expenses") ?: JSONArray()
        val backupFriendExpenses = (0 until friendExpenseArray.length()).mapNotNull { i ->
            val o = friendExpenseArray.optJSONObject(i) ?: return@mapNotNull null
            val fUid = o.optString("uid", "").trim().ifBlank { "fexp_${UUID.randomUUID().toString().replace("-", "").take(16)}" }
            val tUid = o.optString("trip_uid", "").trim()
            val payerUid = o.optString("paid_by_member_uid", "").trim()
            val cents = o.optLong("amount_cents", 0L)
            if (tUid.isBlank() || payerUid.isBlank() || payerUid == TripSplitEngine.ME_UID || cents <= 0L) {
                return@mapNotNull null
            }
            val sharesRaw = o.optJSONObject("shares")?.toString()
                ?: o.optString("shares_json", "")
            val pctRaw = o.optJSONObject("percentages")?.toString()
                ?: o.optString("percentages_json", "")
            val fxAmt = o.optDouble("foreign_amount", 0.0).takeIf { !it.isNaN() && !it.isInfinite() && it > 0.0 } ?: 0.0
            val fxCcy = o.optString("foreign_currency", "").trim().uppercase(Locale.US)
            val fxRate = o.optDouble("exchange_rate", 0.0).takeIf { !it.isNaN() && !it.isInfinite() && it > 0.0 } ?: 0.0
            val hasCompleteFx = fxAmt > 0.0 && fxCcy.isNotBlank() && fxRate > 0.0

            BackupFriendExpenseSpec(
                uid = fUid,
                tripUid = tUid,
                paidByMemberUid = payerUid,
                description = o.optString("description", "Group Expense").trim().ifBlank { "Group Expense" },
                category = o.optString("category", "Other"),
                amountCents = cents,
                foreignAmount = if (hasCompleteFx) fxAmt else 0.0,
                foreignCurrency = if (hasCompleteFx) fxCcy else "",
                exchangeRate = if (hasCompleteFx) fxRate else 0.0,
                splitMode = SplitMode.fromDb(o.optString("split_mode", "EQUAL")),
                sharesCents = TripSplitEngine.parseSharesJson(sharesRaw),
                percentagesBps = TripSplitEngine.parsePercentagesJson(pctRaw),
                timestamp = o.optLong("timestamp", System.currentTimeMillis()),
                notes = o.optString("notes", "")
            )
        }

        val settlementArray = root.optJSONArray("trip_settlements") ?: JSONArray()
        val backupSettlements = (0 until settlementArray.length()).mapNotNull { i ->
            val o = settlementArray.optJSONObject(i) ?: return@mapNotNull null
            val sUid = o.optString("uid", "").trim().ifBlank { "stl_${UUID.randomUUID().toString().replace("-", "").take(16)}" }
            val tUid = o.optString("trip_uid", "").trim()
            val fromUid = o.optString("from_member_uid", "").trim()
            val toUid = o.optString("to_member_uid", "").trim()
            val cents = o.optLong("amount_cents", 0L)
            if (tUid.isBlank() || fromUid.isBlank() || toUid.isBlank() || fromUid == toUid || cents <= 0L) {
                return@mapNotNull null
            }
            BackupSettlementSpec(
                uid = sUid,
                tripUid = tUid,
                fromMemberUid = fromUid,
                toMemberUid = toUid,
                amountCents = cents,
                timestamp = o.optLong("timestamp", System.currentTimeMillis())
            )
        }

        data class ExistingRow(
            val id: Long,
            val timestamp: Long,
            val source: String,
            val amount: Double,
            val merchant: String,
            val tripId: Long?,
            var consumed: Boolean = false
        )

        val db = writableDatabase
        var added = 0
        var skipped = 0
        db.beginTransaction()
        try {
            // 1. Merge trips
            val tripIdByUid = mutableMapOf<String, Long>()
            db.rawQuery("SELECT id, uid FROM trips", null).use { c ->
                while (c.moveToNext()) {
                    tripIdByUid[c.getString(1)] = c.getLong(0)
                }
            }
            val hasActiveLocalTrip = db.rawQuery("SELECT COUNT(*) FROM trips WHERE is_active = 1", null)
                .use { c -> if (c.moveToFirst()) c.getInt(0) > 0 else false }
            var assignedActiveInRestore = hasActiveLocalTrip

            for (t in backupTrips) {
                val existingId = tripIdByUid[t.uid] ?: db.rawQuery(
                    "SELECT id FROM trips WHERE name = ? COLLATE NOCASE AND trip_type = ? AND start_date = ? LIMIT 1",
                    arrayOf(t.name, t.type.name, t.startDate.toString())
                ).use { c ->
                    if (c.moveToFirst()) c.getLong(0) else null
                }

                if (existingId != null) {
                    tripIdByUid[t.uid] = existingId
                } else {
                    val shouldActivate = t.isActive && !assignedActiveInRestore
                    if (shouldActivate) assignedActiveInRestore = true
                    val safeUid = if (tripIdByUid.containsKey(t.uid)) UUID.randomUUID().toString() else t.uid
                    val tCv = ContentValues().apply {
                        put("uid", safeUid)
                        put("name", t.name)
                        put("trip_type", t.type.name)
                        put("start_date", t.startDate)
                        put("end_date", t.endDate)
                        put("budget_rm", t.budgetRm)
                        put("currency", t.currency)
                        put("default_rate", t.defaultRate)
                        put("is_active", if (shouldActivate) 1 else 0)
                        put("created_at", t.createdAt)
                    }
                    val newTripId = db.insert("trips", null, tCv)
                    if (newTripId > 0L) {
                        tripIdByUid[t.uid] = newTripId
                        tripIdByUid[safeUid] = newTripId
                    }
                }
            }

            // 2. Merge trip members (friends) & build member UID mapping (in case a friend with same name already existed locally)
            val memberUidMap = mutableMapOf<String, String>(
                TripSplitEngine.ME_UID to TripSplitEngine.ME_UID
            )
            val existingMemberUids = mutableSetOf<String>()
            db.rawQuery("SELECT uid FROM trip_members", null).use { c ->
                while (c.moveToNext()) existingMemberUids.add(c.getString(0))
            }

            for (m in backupMembers) {
                val mappedTripId = tripIdByUid[m.tripUid] ?: continue
                val existingUidForTrip = db.rawQuery(
                    "SELECT uid FROM trip_members WHERE trip_id = ? AND (uid = ? OR name = ? COLLATE NOCASE) LIMIT 1",
                    arrayOf(mappedTripId.toString(), m.uid, m.name)
                ).use { c -> if (c.moveToFirst()) c.getString(0) else null }

                if (existingUidForTrip != null) {
                    memberUidMap[m.uid] = existingUidForTrip
                } else {
                    val safeMemberUid = if (m.uid in existingMemberUids) {
                        "mbr_${UUID.randomUUID().toString().replace("-", "").take(16)}"
                    } else {
                        m.uid
                    }
                    val mCv = ContentValues().apply {
                        put("uid", safeMemberUid)
                        put("trip_id", mappedTripId)
                        put("name", m.name)
                        put("created_at", m.createdAt)
                    }
                    val rowId = db.insert("trip_members", null, mCv)
                    if (rowId > 0L) {
                        existingMemberUids.add(safeMemberUid)
                        memberUidMap[m.uid] = safeMemberUid
                    }
                }
            }

            fun remapSharesMap(raw: Map<String, Long>): Map<String, Long> {
                val out = LinkedHashMap<String, Long>()
                for ((uid, cents) in raw) {
                    if (cents <= 0L) continue
                    val targetUid = memberUidMap[uid] ?: uid
                    out[targetUid] = (out[targetUid] ?: 0L) + cents
                }
                return out
            }

            fun remapPercentagesMap(raw: Map<String, Int>): Map<String, Int> {
                val out = LinkedHashMap<String, Int>()
                for ((uid, bps) in raw) {
                    if (bps <= 0) continue
                    val targetUid = memberUidMap[uid] ?: uid
                    out[targetUid] = (out[targetUid] ?: 0) + bps
                }
                return out
            }

            // 3. Merge categories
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

            // 4. Merge learned shops
            for ((merchant, category) in shops) {
                val cleanShop = merchant.trim()
                if (cleanShop.isBlank() || isGenericMerchant(cleanShop)) continue
                val cv = ContentValues().apply {
                    put("merchant", cleanShop)
                    put("category", ensureCategorySaved(db, category))
                }
                db.insertWithOnConflict("merchant_categories", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            }

            // 5. Merge personal expenses & their attached trip splits
            val existingRows = mutableListOf<ExistingRow>()
            db.rawQuery("SELECT id, timestamp, source, amount, merchant, trip_id FROM expenses", null).use { c ->
                while (c.moveToNext()) {
                    existingRows.add(
                        ExistingRow(
                            id = c.getLong(0),
                            timestamp = c.getLong(1),
                            source = c.getString(2),
                            amount = c.getDouble(3),
                            merchant = c.getString(4),
                            tripId = if (c.isNull(5)) null else c.getLong(5)
                        )
                    )
                }
            }

            fun insertSplitIfMissing(expenseId: Long, tripId: Long, amountRm: Double, splitSpec: BackupSplitSpec?) {
                if (splitSpec == null) return
                val hasSplitAlready = db.rawQuery(
                    "SELECT expense_id FROM trip_expense_splits WHERE expense_id = ? LIMIT 1",
                    arrayOf(expenseId.toString())
                ).use { it.moveToFirst() }
                if (hasSplitAlready) return

                val totalCents = TripSplitEngine.rmToCents(amountRm)
                val orderedParticipants = loadOrderedParticipantsLocked(db, tripId)
                val remappedShares = remapSharesMap(splitSpec.sharesCents)
                val remappedPct = if (splitSpec.splitMode == SplitMode.PERCENTAGE) {
                    remapPercentagesMap(splitSpec.percentagesBps)
                } else {
                    emptyMap()
                }
                val usePercentages = splitSpec.splitMode == SplitMode.PERCENTAGE && remappedPct.isNotEmpty()

                if (usePercentages) {
                    if (remappedPct.size == 1 && remappedPct.containsKey(TripSplitEngine.ME_UID)) return
                    val normalized = TripSplitEngine.computeSharesFromPercentagesBps(
                        totalCents,
                        remappedPct,
                        orderedParticipants
                    )
                    val sCv = ContentValues().apply {
                        put("expense_id", expenseId)
                        put("split_mode", SplitMode.PERCENTAGE.name)
                        put("shares_json", TripSplitEngine.serializeSharesJson(normalized))
                        put("percentages_json", TripSplitEngine.serializePercentagesJson(remappedPct))
                    }
                    db.insertWithOnConflict("trip_expense_splits", null, sCv, SQLiteDatabase.CONFLICT_IGNORE)
                } else {
                    if (remappedShares.isEmpty() || TripSplitEngine.isMeOnlyShareMap(remappedShares, totalCents)) return
                    val normalized = if (remappedShares.values.sum() == totalCents) {
                        remappedShares
                    } else {
                        TripSplitEngine.rescaleSharesToTotalCents(
                            remappedShares,
                            splitSpec.splitMode,
                            totalCents,
                            orderedParticipants
                        )
                    }
                    val sCv = ContentValues().apply {
                        put("expense_id", expenseId)
                        put("split_mode", splitSpec.splitMode.name)
                        put("shares_json", TripSplitEngine.serializeSharesJson(normalized))
                        put("percentages_json", "")
                    }
                    db.insertWithOnConflict("trip_expense_splits", null, sCv, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }

            val matchedInBackup = BooleanArray(records.size)
            for (i in records.indices) {
                val spec = records[i]
                val e = spec.expense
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
                    exact.tripId?.let { tid ->
                        insertSplitIfMissing(exact.id, tid, exact.amount, spec.splitSpec)
                    }
                }
            }

            for (i in records.indices) {
                if (matchedInBackup[i]) continue
                val spec = records[i]
                val e = spec.expense
                val editedMatch = existingRows.firstOrNull { row ->
                    !row.consumed && row.timestamp == e.timestamp && row.source == e.source
                }
                if (editedMatch != null) {
                    editedMatch.consumed = true
                    skipped++
                    continue
                }

                val mappedTripId = if (!e.isIncome && spec.tripUid.isNotBlank()) {
                    tripIdByUid[spec.tripUid]
                } else {
                    null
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
                    if (mappedTripId != null) {
                        put("trip_id", mappedTripId)
                    } else {
                        putNull("trip_id")
                    }
                    put("foreign_amount", if (!e.isIncome) e.foreignAmount else 0.0)
                    put("foreign_currency", if (!e.isIncome) e.foreignCurrency else "")
                    put("exchange_rate", if (!e.isIncome) e.exchangeRate else 0.0)
                }
                val newExpId = db.insertOrThrow("expenses", null, cv)
                if (newExpId > 0L && mappedTripId != null) {
                    insertSplitIfMissing(newExpId, mappedTripId, e.amount, spec.splitSpec)
                }
                added++
            }

            // 6. Merge friend-paid trip expenses (isolated from `expenses`)
            val existingFriendUids = mutableSetOf<String>()
            db.rawQuery("SELECT uid FROM trip_friend_expenses", null).use { c ->
                while (c.moveToNext()) existingFriendUids.add(c.getString(0))
            }

            for (fe in backupFriendExpenses) {
                val mappedTripId = tripIdByUid[fe.tripUid] ?: continue
                val mappedPayerUid = memberUidMap[fe.paidByMemberUid] ?: continue
                if (mappedPayerUid == TripSplitEngine.ME_UID) continue

                val duplicateFriendExp = fe.uid in existingFriendUids || db.rawQuery(
                    """
                    SELECT id FROM trip_friend_expenses
                    WHERE trip_id = ? AND paid_by_member_uid = ? AND amount_cents = ?
                      AND timestamp = ? AND description = ?
                    LIMIT 1
                    """.trimIndent(),
                    arrayOf(
                        mappedTripId.toString(),
                        mappedPayerUid,
                        fe.amountCents.toString(),
                        fe.timestamp.toString(),
                        fe.description
                    )
                ).use { it.moveToFirst() }

                if (duplicateFriendExp) continue

                val orderedParticipants = loadOrderedParticipantsLocked(db, mappedTripId)
                val remappedShares = remapSharesMap(fe.sharesCents)
                val remappedPct = if (fe.splitMode == SplitMode.PERCENTAGE) {
                    remapPercentagesMap(fe.percentagesBps)
                } else {
                    emptyMap()
                }
                val usePercentages = fe.splitMode == SplitMode.PERCENTAGE && remappedPct.isNotEmpty()

                val normalizedShares = when {
                    usePercentages ->
                        TripSplitEngine.computeSharesFromPercentagesBps(fe.amountCents, remappedPct, orderedParticipants)
                    remappedShares.isEmpty() -> mapOf(mappedPayerUid to fe.amountCents)
                    remappedShares.values.sum() == fe.amountCents -> remappedShares
                    else ->
                        TripSplitEngine.rescaleSharesToTotalCents(
                            remappedShares,
                            fe.splitMode,
                            fe.amountCents,
                            orderedParticipants
                        )
                }
                val safeUid = if (fe.uid in existingFriendUids) {
                    "fexp_${UUID.randomUUID().toString().replace("-", "").take(16)}"
                } else {
                    fe.uid
                }
                val feCv = ContentValues().apply {
                    put("uid", safeUid)
                    put("trip_id", mappedTripId)
                    put("paid_by_member_uid", mappedPayerUid)
                    put("description", fe.description)
                    put("category", ensureCategorySaved(db, fe.category))
                    put("amount_cents", fe.amountCents)
                    put("foreign_amount", fe.foreignAmount)
                    put("foreign_currency", fe.foreignCurrency)
                    put("exchange_rate", fe.exchangeRate)
                    put("split_mode", fe.splitMode.name)
                    put("shares_json", TripSplitEngine.serializeSharesJson(normalizedShares))
                    put(
                        "percentages_json",
                        if (usePercentages) TripSplitEngine.serializePercentagesJson(remappedPct) else ""
                    )
                    put("timestamp", fe.timestamp)
                    put("notes", fe.notes)
                }
                if (db.insert("trip_friend_expenses", null, feCv) > 0L) {
                    existingFriendUids.add(safeUid)
                }
            }

            // 7. Merge trip settlements (isolated from `expenses`)
            val existingSettlementUids = mutableSetOf<String>()
            db.rawQuery("SELECT uid FROM trip_settlements", null).use { c ->
                while (c.moveToNext()) existingSettlementUids.add(c.getString(0))
            }

            for (st in backupSettlements) {
                val mappedTripId = tripIdByUid[st.tripUid] ?: continue
                val mappedFrom = memberUidMap[st.fromMemberUid] ?: continue
                val mappedTo = memberUidMap[st.toMemberUid] ?: continue
                if (mappedFrom == mappedTo) continue

                val duplicateSettlement = st.uid in existingSettlementUids || db.rawQuery(
                    """
                    SELECT id FROM trip_settlements
                    WHERE trip_id = ? AND from_member_uid = ? AND to_member_uid = ?
                      AND amount_cents = ? AND timestamp = ?
                    LIMIT 1
                    """.trimIndent(),
                    arrayOf(
                        mappedTripId.toString(),
                        mappedFrom,
                        mappedTo,
                        st.amountCents.toString(),
                        st.timestamp.toString()
                    )
                ).use { it.moveToFirst() }

                if (duplicateSettlement) continue

                val safeUid = if (st.uid in existingSettlementUids) {
                    "stl_${UUID.randomUUID().toString().replace("-", "").take(16)}"
                } else {
                    st.uid
                }
                val stCv = ContentValues().apply {
                    put("uid", safeUid)
                    put("trip_id", mappedTripId)
                    put("from_member_uid", mappedFrom)
                    put("to_member_uid", mappedTo)
                    put("amount_cents", st.amountCents)
                    put("timestamp", st.timestamp)
                }
                if (db.insert("trip_settlements", null, stCv) > 0L) {
                    existingSettlementUids.add(safeUid)
                }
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
        val tripsById = getTrips().associateBy { it.id }
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val sb = StringBuilder(
            "Date,Merchant,Category,Amount_MYR,Source,Trip,Trip_Type,Foreign_Amount,Foreign_Currency,Exchange_Rate\n"
        )
        for (e in getAll()) {
            val safeMerchant = "\"${e.merchant.replace("\"", "\"\"")}\""
            val safeCat = "\"${e.category.replace("\"", "\"\"")}\""
            val safeSource = "\"${e.source.replace("\"", "\"\"")}\""
            val formattedAmt = String.format(Locale.US, "%.2f", if (e.isIncome) -e.amount else e.amount)
            val trip = e.tripId?.let { tripsById[it] }
            val safeTrip = "\"${(trip?.name ?: "Everyday").replace("\"", "\"\"")}\""
            val safeTripType = "\"${(trip?.type?.label ?: "Everyday").replace("\"", "\"\"")}\""
            val fxAmt = if (e.foreignAmount > 0.0) String.format(Locale.US, "%.2f", e.foreignAmount) else ""
            val safeFxCcy = "\"${e.foreignCurrency.replace("\"", "\"\"")}\""
            val fxRate = if (e.exchangeRate > 0.0) String.format(Locale.US, "%.6f", e.exchangeRate) else ""
            sb.append(
                "${sdf.format(Date(e.timestamp))},$safeMerchant,$safeCat,$formattedAmt,$safeSource,$safeTrip,$safeTripType,$fxAmt,$safeFxCcy,$fxRate\n"
            )
        }
        return sb.toString()
    }
}
