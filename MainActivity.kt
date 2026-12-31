package com.personal.spendtracker

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

class MainActivity : ComponentActivity() {
    private var resumeTick by mutableStateOf(0)

    override fun onResume() {
        super.onResume()
        resumeTick++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val db = ExpenseDb.getInstance(this)
        val initialPickExpenseId = intent?.getLongExtra("pick_category_expense_id", -1L) ?: -1L
        intent?.removeExtra("pick_category_expense_id")

        setContent {
            MaterialTheme {
                HomeScreen(db, resumeTick, initialPickExpenseId)
            }
        }
    }
}
