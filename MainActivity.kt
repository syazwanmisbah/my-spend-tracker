package com.personal.spendtracker

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

class MainActivity : ComponentActivity() {
    private var resumeTick by mutableStateOf(0)
    private var pendingPickCategoryId by mutableStateOf(-1L)
    private var pendingPickCardId by mutableStateOf(-1L)

    override fun onResume() {
        super.onResume()
        resumeTick++
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractNotificationDeepLinks(intent)
    }

    private fun extractNotificationDeepLinks(sourceIntent: Intent?) {
        if (sourceIntent == null) return
        val catId = sourceIntent.getLongExtra("pick_category_expense_id", -1L)
        if (catId > 0L) {
            pendingPickCategoryId = catId
            sourceIntent.removeExtra("pick_category_expense_id")
        }
        val cardId = sourceIntent.getLongExtra("pick_card_expense_id", -1L)
        if (cardId > 0L) {
            pendingPickCardId = cardId
            sourceIntent.removeExtra("pick_card_expense_id")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemePreferences.init(this)
        val db = ExpenseDb.getInstance(this)
        extractNotificationDeepLinks(intent)

        setContent {
            SpendTrackerTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = SpendTheme.colors.background
                ) {
                    AppNavigationShell(
                        db = db,
                        resumeTick = resumeTick,
                        initialPickCategoryExpenseId = pendingPickCategoryId,
                        initialPickCardExpenseId = pendingPickCardId,
                        onConsumeDeepLinkIds = {
                            pendingPickCategoryId = -1L
                            pendingPickCardId = -1L
                        }
                    )
                }
            }
        }
    }
}
