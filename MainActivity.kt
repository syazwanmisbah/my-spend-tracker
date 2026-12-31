package com.personal.spendtracker

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : ComponentActivity() {
    private var resumeTick by mutableStateOf(0)

    override fun onResume() {
        super.onResume()
        resumeTick++
    }

    private fun isListenerEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: ""
        return enabled.contains(packageName)
    }

    private fun hasPostNotifPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= 33) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val db = ExpenseDb(this)

        setContent {
            MaterialTheme {
                var expenses by remember { mutableStateOf(db.getAll()) }
                var listenerOn by remember { mutableStateOf(isListenerEnabled()) }
                var notifPermOn by remember { mutableStateOf(hasPostNotifPermission()) }
                var showAddDialog by remember { mutableStateOf(false) }
                var showDebugDialog by remember { mutableStateOf(false) }

                val permLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    notifPermOn = granted
                }

                LaunchedEffect(resumeTick, LiveSync.revision) {
                    expenses = db.getAll()
                    listenerOn = isListenerEnabled()
                    notifPermOn = hasPostNotifPermission()
                }

                val total = expenses.sumOf { it.amount }
                val sdf = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()) }

                Scaffold(
                    floatingActionButton = {
                        FloatingActionButton(onClick = { showAddDialog = true }) {
                            Text("+", style = MaterialTheme.typography.headlineSmall)
                        }
                    }
                ) { padding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .padding(16.dp)
                    ) {
                        Text(
                            text = String.format(Locale.US, "RM %.2f", total),
                            style = MaterialTheme.typography.headlineLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (listenerOn) {
                                "● Auto-Listener Active • ${expenses.size} transactions"
                            } else {
                                "○ Listener OFF — Enable below to capture payments"
                            },
                            color = if (listenerOn) Color(0xFF2E7D32) else Color(0xFFC62828),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!listenerOn) {
                                Button(onClick = {
                                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                }) {
                                    Text("Enable Listener")
                                }
                            } else {
                                OutlinedButton(onClick = {
                                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                }) {
                                    Text("Listener")
                                }
                            }

                            OutlinedButton(onClick = { showDebugDialog = true }) {
                                Text("Debug")
                            }

                            if (expenses.isNotEmpty()) {
                                OutlinedButton(onClick = {
                                    val share = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, "My Spend Tracker CSV")
                                        putExtra(Intent.EXTRA_TEXT, db.exportCsv())
                                    }
                                    startActivity(Intent.createChooser(share, "Export CSV"))
                                }) {
                                    Text("CSV")
                                }
                            }
                        }

                        if (!notifPermOn && Build.VERSION.SDK_INT >= 33) {
                            Spacer(modifier = Modifier.height(8.dp))
                            FilledTonalButton(onClick = {
                                permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }) {
                                Text("Allow QR Quick-Reply Popups")
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        if (expenses.isEmpty()) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "No expenses recorded yet.\nTap + to test or make a card/QR payment.",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        } else {
                            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(expenses, key = { it.id }) { item ->
                                    Card(modifier = Modifier.fillMaxWidth()) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(12.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(item.merchant, fontWeight = FontWeight.SemiBold)
                                                Text(
                                                    "${item.source} • ${sdf.format(Date(item.timestamp))}",
                                                    style = MaterialTheme.typography.bodySmall
                                                )
                                            }
                                            Column(horizontalAlignment = Alignment.End) {
                                                Text(
                                                    String.format(Locale.US, "RM %.2f", item.amount),
                                                    fontWeight = FontWeight.Bold
                                                )
                                                TextButton(
                                                    onClick = {
                                                        db.deleteById(item.id)
                                                        expenses = db.getAll()
                                                    },
                                                    contentPadding = PaddingValues(0.dp)
                                                ) {
                                                    Text("Delete", style = MaterialTheme.typography.labelSmall)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (showAddDialog) {
                    var merchant by remember { mutableStateOf("") }
                    var amountText by remember { mutableStateOf("") }
                    AlertDialog(
                        onDismissRequest = { showAddDialog = false },
                        title = { Text("Add Manual Expense") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = merchant,
                                    onValueChange = { merchant = it },
                                    label = { Text("Merchant (e.g. Nasi Kandar)") }
                                )
                                OutlinedTextField(
                                    value = amountText,
                                    onValueChange = { amountText = it },
                                    label = { Text("Amount (RM)") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                                )
                            }
                        },
                        confirmButton = {
                            Button(onClick = {
                                val amt = amountText.replace(",", ".").toDoubleOrNull()
                                if (amt != null && amt > 0) {
                                    db.insertIfNotDuplicate(
                                        Expense(
                                            amount = amt,
                                            merchant = merchant.trim().ifBlank { "Manual Expense" },
                                            source = "Manual Entry",
                                            pkg = "manual",
                                            timestamp = System.currentTimeMillis()
                                        ),
                                        bypassDedup = true
                                    )
                                    expenses = db.getAll()
                                    showAddDialog = false
                                }
                            }) {
                                Text("Save")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showAddDialog = false }) {
                                Text("Cancel")
                            }
                        }
                    )
                }

                if (showDebugDialog) {
                    var logs by remember { mutableStateOf(NotificationDebugLog.getAll(this@MainActivity)) }
                    AlertDialog(
                        onDismissRequest = { showDebugDialog = false },
                        title = { Text("Recent Bank Alerts") },
                        text = {
                            if (logs.isEmpty()) {
                                Text("No bank notifications captured yet.")
                            } else {
                                LazyColumn(
                                    modifier = Modifier.heightIn(max = 360.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(logs) { logText ->
                                        Card(modifier = Modifier.fillMaxWidth()) {
                                            Text(
                                                text = logText,
                                                style = MaterialTheme.typography.bodySmall,
                                                modifier = Modifier.padding(8.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { showDebugDialog = false }) {
                                Text("Close")
                            }
                        },
                        dismissButton = {
                            if (logs.isNotEmpty()) {
                                TextButton(onClick = {
                                    NotificationDebugLog.clear(this@MainActivity)
                                    logs = emptyList()
                                }) {
                                    Text("Clear")
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}
