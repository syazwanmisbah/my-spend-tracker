package com.personal.spendtracker

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.text.SimpleDateFormat
import java.time.YearMonth
import java.time.ZoneId
import java.util.Date
import java.util.Locale

object LiveSync {
    var revision by mutableStateOf(0L)

    fun notifyDbChanged() {
        Handler(Looper.getMainLooper()).post {
            revision = System.currentTimeMillis()
        }
    }
}

data class Expense(
    val id: Long = 0,
    val amount: Double,
    val merchant: String,
    val source: String,
    val pkg: String,
    val timestamp: Long,
    val category: String = "Other"
)

data class CategoryItem(
    val id: Long,
    val name: String,
    val pinned: Boolean,
    val budget: Double = 0.0
)

class ExpenseDb(context: Context) : SQLiteOpenHelper(context, "expenses.db", null, 3) {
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
                category TEXT NOT NULL DEFAULT 'Other'
            )
            """.trimIndent()
        )
        createAndSeedCategories(db)
        addVersion3Tables(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE expenses ADD COLUMN category TEXT NOT NULL DEFAULT 'Other'")
            createAndSeedCategories(db)
            db.execSQL("UPDATE expenses SET category = 'Transport' WHERE merchant LIKE '%Toll%'")
            db.execSQL("UPDATE expenses SET category = 'Bills' WHERE merchant LIKE '%Bill%'")
        }
        if (oldVersion < 3) addVersion3Tables(db)
    }

    // Only adds a column and a table, so existing records are untouched
    private fun addVersion3Tables(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE categories ADD COLUMN budget REAL NOT NULL DEFAULT 0")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS merchant_categories " +
                "(merchant TEXT PRIMARY KEY COLLATE NOCASE, category TEXT NOT NULL)"
        )
    }

    // Placeholder names cover many different shops, so they are never remembered
    private fun isGenericMerchant(merchant: String): Boolean {
        return merchant.trim().lowercase(Locale.US) in setOf(
            "", "manual expense", "mae qr payment", "shopeepay payment", "samsung wallet",
            "samsung wallet qr", "maybank", "maybank qr", "shopeepay", "shopeepay qr"
        )
    }

    private fun learnedCategory(db: SQLiteDatabase, merchant: String): String? {
        db.rawQuery(
            "SELECT category FROM merchant_categories WHERE merchant = ? LIMIT 1",
            arrayOf(merchant.trim())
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

    fun updateExpense(expenseId: Long, amount: Double, merchant: String) {
        val cv = ContentValues().apply {
            put("amount", amount)
            put("merchant", merchant)
        }
        writableDatabase.update("expenses", cv, "id = ?", arrayOf(expenseId.toString()))
        LiveSync.notifyDbChanged()
    }

    fun setBudget(categoryId: Long, budget: Double) {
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
        val spent = readableDatabase.rawQuery(
            "SELECT COALESCE(SUM(amount), 0) FROM expenses " +
                "WHERE category = ? COLLATE NOCASE AND timestamp >= ? AND timestamp < ?",
            arrayOf(category, start.toString(), end.toString())
        ).use { c -> if (c.moveToFirst()) c.getDouble(0) else 0.0 }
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
        return expense.pkg == "spay_qr_prompt" ||
            (expense.pkg == "manual" &&
                !expense.source.equals("Manual Entry", ignoreCase = true) &&
                expense.source.contains("QR", ignoreCase = true))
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

    fun insertIfNotDuplicate(expense: Expense, bypassDedup: Boolean = false): Expense? {
        val db = writableDatabase
        val now = System.currentTimeMillis()
        val qrReplyEntry = isQrQuickReply(expense)

        // 1. Reverse case: Bank alert saved first while user was typing into the QR popup
        if (qrReplyEntry) {
            db.rawQuery(
                """
                SELECT id, merchant, pkg, category FROM expenses
                WHERE ABS(amount - ?) < 0.005
                  AND pkg NOT IN ('manual', 'manual_restored', 'spay_qr_prompt')
                  AND pkg NOT LIKE 'paired:%'
                  AND ABS(timestamp - ?) <= 300000
                ORDER BY timestamp DESC
                """.trimIndent(),
                arrayOf(expense.amount.toString(), expense.timestamp.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    val existingId = c.getLong(0)
                    val existingMerchant = c.getString(1)
                    val existingPkg = c.getString(2)
                    val existingCat = c.getString(3)
                    if (isCompatibleQrWallet(expense.source, existingPkg)) {
                        val userTypedNote = !isPlaceholderQrMerchant(expense.merchant, expense.source)
                        val existingIsGeneric = existingMerchant.contains("QR Payment", ignoreCase = true) ||
                            existingMerchant.equals("ShopeePay Payment", ignoreCase = true)
                        val cv = ContentValues().apply {
                            // Mark as used so a second purchase of the same amount is saved
                            put("pkg", "paired:$existingPkg")
                            if (userTypedNote && existingIsGeneric) {
                                put("merchant", expense.merchant)
                                if (existingCat.equals("Other", ignoreCase = true) &&
                                    !expense.category.equals("Other", ignoreCase = true)
                                ) {
                                    put("category", resolveExistingCategory(db, expense.category))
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
        if (!bypassDedup && !qrReplyEntry && expense.pkg != "manual" && expense.pkg != "manual_restored") {
            // 2a. User typed QR amount first, and delayed bank/ShopeePay alert arrived up to 5 min later
            db.rawQuery(
                """
                SELECT id, merchant, source, category FROM expenses
                WHERE ABS(amount - ?) < 0.005
                  AND (pkg = 'spay_qr_prompt' OR (pkg = 'manual' AND source LIKE '%QR%'))
                  AND (ABS(timestamp - ?) <= 300000 OR ABS(timestamp - ?) <= 300000)
                ORDER BY timestamp DESC
                """.trimIndent(),
                arrayOf(expense.amount.toString(), expense.timestamp.toString(), now.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    val qrRowId = c.getLong(0)
                    val qrMerchant = c.getString(1)
                    val qrSource = c.getString(2)
                    val qrCategory = c.getString(3)
                    if (isCompatibleQrWallet(qrSource, expense.pkg)) {
                        val cv = ContentValues().apply {
                            // Mark row with the bank's package so it is paired once and cannot block a second purchase
                            put("pkg", "paired:${expense.pkg}")
                            if (isPlaceholderQrMerchant(qrMerchant, qrSource) && expense.merchant.isNotBlank()) {
                                put("merchant", expense.merchant)
                            }
                            if (qrCategory.equals("Other", ignoreCase = true) &&
                                !expense.category.equals("Other", ignoreCase = true)
                            ) {
                                put("category", resolveExistingCategory(db, expense.category))
                            }
                        }
                        db.update("expenses", cv, "id = ?", arrayOf(qrRowId.toString()))
                        LiveSync.notifyDbChanged()
                        return null
                    }
                }
            }

            // 2b. Standard cross-app dedup (e.g. Samsung Pay NFC + Maybank Card within 90s) & 5s repost dedup
            val cursor = db.rawQuery(
                """
                SELECT id FROM expenses
                WHERE ABS(amount - ?) < 0.005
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

        // New captures and QR replies use the category you last chose for this shop.
        // Manual Entry and Undo keep the category they came with.
        val learned = if (!bypassDedup || qrReplyEntry) learnedCategory(db, expense.merchant) else null

        val finalCategory = if (learned != null) {
            ensureCategorySaved(db, learned)
        } else if (bypassDedup || expense.pkg == "manual") {
            ensureCategorySaved(db, expense.category)
        } else {
            resolveExistingCategory(db, expense.category)
        }

        val values = ContentValues().apply {
            put("amount", expense.amount)
            put("merchant", expense.merchant)
            put("source", expense.source)
            put("pkg", expense.pkg)
            put("timestamp", expense.timestamp)
            put("category", finalCategory)
        }
        val rowId = db.insert("expenses", null, values)
        if (rowId > 0) {
            LiveSync.notifyDbChanged()
            return expense.copy(id = rowId, category = finalCategory)
        }
        return null
    }

    fun updateCategory(expenseId: Long, newCategory: String) {
        val trimmed = newCategory.trim()
        if (trimmed.isBlank()) return
        val db = writableDatabase
        val canonical = ensureCategorySaved(db, trimmed)
        val cv = ContentValues().apply { put("category", canonical) }
        db.update("expenses", cv, "id = ?", arrayOf(expenseId.toString()))
        getExpenseById(expenseId)?.let { rememberCategory(db, it.merchant, canonical) }
        LiveSync.notifyDbChanged()
    }

    fun getExpenseById(id: Long): Expense? {
        readableDatabase.rawQuery(
            "SELECT id, amount, merchant, source, pkg, timestamp, category FROM expenses WHERE id = ? LIMIT 1",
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
                    category = c.getString(6)
                )
            }
        }
        return null
    }

    fun getAll(): List<Expense> {
        val list = mutableListOf<Expense>()
        readableDatabase.rawQuery(
            "SELECT id, amount, merchant, source, pkg, timestamp, category FROM expenses ORDER BY timestamp DESC",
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
                        category = c.getString(6)
                    )
                )
            }
        }
        return list
    }

    fun getCategories(): List<CategoryItem> {
        val list = mutableListOf<CategoryItem>()
        readableDatabase.rawQuery(
            "SELECT id, name, pinned, budget FROM categories ORDER BY pinned DESC, id ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    CategoryItem(
                        id = c.getLong(0),
                        name = c.getString(1),
                        pinned = c.getInt(2) == 1,
                        budget = c.getDouble(3)
                    )
                )
            }
        }
        return list
    }

    fun addCategory(rawName: String): Boolean {
        val clean = rawName.trim()
        if (clean.isBlank()) return false
        val cv = ContentValues().apply {
            put("name", clean)
            put("pinned", 0)
        }
        val row = writableDatabase.insertWithOnConflict("categories", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        if (row > 0) {
            LiveSync.notifyDbChanged()
            return true
        }
        return false
    }

    fun togglePinCategory(categoryId: Long, currentlyPinned: Boolean) {
        val cv = ContentValues().apply {
            put("pinned", if (currentlyPinned) 0 else 1)
        }
        writableDatabase.update("categories", cv, "id = ?", arrayOf(categoryId.toString()))
        LiveSync.notifyDbChanged()
    }

    fun deleteCategory(name: String) {
        if (name.equals("Other", ignoreCase = true)) return
        val db = writableDatabase
        val cv = ContentValues().apply { put("category", "Other") }
        db.update("expenses", cv, "category = ? COLLATE NOCASE", arrayOf(name))
        db.delete("categories", "name = ? COLLATE NOCASE", arrayOf(name))
        db.delete("merchant_categories", "category = ? COLLATE NOCASE", arrayOf(name))
        LiveSync.notifyDbChanged()
    }

    fun deleteById(id: Long) {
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
            )
        }
        val cats = JSONArray()
        for (c in getCategories()) {
            cats.put(JSONObject().put("name", c.name).put("pinned", c.pinned).put("budget", c.budget))
        }
        val shops = JSONArray()
        readableDatabase.rawQuery("SELECT merchant, category FROM merchant_categories", null).use { c ->
            while (c.moveToNext()) {
                shops.put(JSONObject().put("merchant", c.getString(0)).put("category", c.getString(1)))
            }
        }
        return JSONObject()
            .put("merchants", shops)
            .put("app", "my-spend-tracker")
            .put("version", 1)
            .put("categories", cats)
            .put("expenses", records)
            .toString(2)
    }

    /** Merges a backup into current data. Returns (added, skipped). Throws if the file is invalid. */
    fun restoreBackup(json: String): Pair<Int, Int> {
        val root = JSONObject(json)
        require(root.getString("app") == "my-spend-tracker" && root.getInt("version") == 1)

        // Read the whole file first, so a bad file changes nothing
        val catArray = root.getJSONArray("categories")
        val cats = (0 until catArray.length()).map { i ->
            val o = catArray.getJSONObject(i)
            Triple(o.getString("name"), o.getBoolean("pinned"), o.optDouble("budget", 0.0))
        }
        // Older backups have no shop list
        val shopArray = root.optJSONArray("merchants") ?: JSONArray()
        val shops = (0 until shopArray.length()).map { i ->
            val o = shopArray.getJSONObject(i)
            o.getString("merchant") to o.getString("category")
        }
        val expenseArray = root.getJSONArray("expenses")
        val records = (0 until expenseArray.length()).map { i ->
            val o = expenseArray.getJSONObject(i)
            Expense(
                amount = o.getDouble("amount"),
                merchant = o.getString("merchant"),
                source = o.getString("source"),
                pkg = o.getString("pkg"),
                timestamp = o.getLong("timestamp"),
                category = o.getString("category")
            )
        }

        // Amount and shop name can be edited, so they are not used to identify a record
        fun key(e: Expense) = "${e.timestamp}|${e.source}"

        val db = writableDatabase
        var added = 0
        var skipped = 0
        db.beginTransaction()
        try {
            for ((name, pinned, budget) in cats) {
                val saved = ensureCategorySaved(db, name)
                val cv = ContentValues().apply {
                    put("pinned", if (pinned) 1 else 0)
                    if (budget > 0) put("budget", budget)
                }
                db.update("categories", cv, "name = ? COLLATE NOCASE", arrayOf(saved))
            }
            for ((merchant, category) in shops) {
                val cv = ContentValues().apply {
                    put("merchant", merchant)
                    put("category", ensureCategorySaved(db, category))
                }
                db.insertWithOnConflict("merchant_categories", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            }
            // Compare only with records that existed before this restore
            val existing = getAll().map { key(it) }.toSet()
            for (e in records) {
                if (key(e) in existing) {
                    skipped++
                    continue
                }
                // Direct insert: restored records skip bank/QR duplicate matching
                val cv = ContentValues().apply {
                    put("amount", e.amount)
                    put("merchant", e.merchant)
                    put("source", e.source)
                    put("pkg", e.pkg)
                    put("timestamp", e.timestamp)
                    put("category", ensureCategorySaved(db, e.category))
                }
                db.insertOrThrow("expenses", null, cv)
                added++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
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
            val formattedAmt = String.format(Locale.US, "%.2f", e.amount)
            sb.append("${sdf.format(Date(e.timestamp))},$safeMerchant,$safeCat,$formattedAmt,$safeSource\n")
        }
        return sb.toString()
    }
}
