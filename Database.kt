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
import java.text.SimpleDateFormat
import java.util.*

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
    val pinned: Boolean
)

class ExpenseDb(context: Context) : SQLiteOpenHelper(context, "expenses.db", null, 2) {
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
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE expenses ADD COLUMN category TEXT NOT NULL DEFAULT 'Other'")
            createAndSeedCategories(db)
            db.execSQL("UPDATE expenses SET category = 'Transport' WHERE merchant LIKE '%Toll%'")
            db.execSQL("UPDATE expenses SET category = 'Bills' WHERE merchant LIKE '%Bill%'")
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

    fun insertIfNotDuplicate(expense: Expense, bypassDedup: Boolean = false): Expense? {
        val db = writableDatabase
        if (!bypassDedup && expense.pkg != "manual") {
            val cursor = db.rawQuery(
                """
                SELECT id FROM expenses
                WHERE ABS(amount - ?) < 0.005
                  AND (
                    (pkg != ? AND pkg != 'manual' AND ABS(timestamp - ?) <= 90000)
                    OR (pkg = ? AND merchant = ? AND ABS(timestamp - ?) <= 5000)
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

        val finalCategory = if (expense.pkg == "manual") {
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
            "SELECT id, name, pinned FROM categories ORDER BY pinned DESC, id ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    CategoryItem(
                        id = c.getLong(0),
                        name = c.getString(1),
                        pinned = c.getInt(2) == 1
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
        LiveSync.notifyDbChanged()
    }

    fun deleteById(id: Long) {
        writableDatabase.delete("expenses", "id = ?", arrayOf(id.toString()))
        LiveSync.notifyDbChanged()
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
