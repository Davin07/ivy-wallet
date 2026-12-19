package com.ivy.capture.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ivy.data.db.entity.CaptureRuleEntity
import com.ivy.data.model.Account
import com.ivy.navigation.screenScopedViewModel
import java.util.UUID

@Composable
fun CaptureRulesScreen() {
    val viewModel: CaptureRulesViewModel = screenScopedViewModel()
    val state by viewModel.state.collectAsState()

    CaptureRulesUi(
        state = state,
        onAutoApproveChange = viewModel::setAutoApprove,
        onReassign = viewModel::reassign,
        onDelete = viewModel::delete,
        onResetDiscards = viewModel::resetDiscards,
        onBack = viewModel::back,
    )
}

@Composable
private fun CaptureRulesUi(
    state: CaptureRulesUiState,
    onAutoApproveChange: (CaptureRuleEntity, Boolean) -> Unit,
    onReassign: (CaptureRuleEntity, UUID) -> Unit,
    onDelete: (CaptureRuleEntity) -> Unit,
    onResetDiscards: () -> Unit,
    onBack: () -> Unit,
) {
    var editingRule by remember { mutableStateOf<CaptureRuleEntity?>(null) }
    var deletingRule by remember { mutableStateOf<CaptureRuleEntity?>(null) }

    Scaffold(
        modifier =
            Modifier
                .fillMaxSize()
                .systemBarsPadding(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            CaptureTopAppBar(
                title = "SMS rules",
                onBack = onBack,
            )
        },
    ) { padding ->
        LazyColumn(
            modifier =
                Modifier
                    .padding(padding)
                    .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column {
                    Text(
                        text =
                            "Each rule books alerts from one bank sender to an account. " +
                                "Change the account, or turn auto-approve off, any time.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    TextButton(
                        onClick = onResetDiscards,
                        enabled = !state.busy,
                    ) {
                        Text("Unblock discarded templates")
                    }
                    Text(
                        text = "If real alerts stopped appearing after you discarded a similar message, " +
                            "this clears those learned discards. Approvals are kept.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }

            if (state.rows.isEmpty()) {
                item {
                    Text(
                        text = "No rules yet. Approving a bank alert creates one for its sender.",
                        modifier = Modifier.padding(vertical = 24.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }

            items(state.rows, key = { it.rule.id }) { row ->
                RuleCard(
                    row = row,
                    busy = state.busy,
                    onAutoApproveChange = { enabled ->
                        onAutoApproveChange(row.rule, enabled)
                    },
                    onChangeAccount = { editingRule = row.rule },
                    onDelete = { deletingRule = row.rule },
                )
            }
        }
    }

    editingRule?.let { rule ->
        AccountPickerDialog(
            accounts = state.accounts,
            selectedAccountId = rule.accountId,
            onSelect = { accountId ->
                onReassign(rule, accountId)
                editingRule = null
            },
            onDismiss = { editingRule = null },
        )
    }

    deletingRule?.let { rule ->
        AlertDialog(
            onDismissRequest = { deletingRule = null },
            title = { Text("Delete rule?") },
            text = {
                Text(
                    "Alerts from ${rule.senderKey} will be reviewed manually again. " +
                        "Nothing already booked is changed.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete(rule)
                        deletingRule = null
                    },
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingRule = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun RuleCard(
    row: RuleRow,
    busy: Boolean,
    onAutoApproveChange: (Boolean) -> Unit,
    onChangeAccount: () -> Unit,
    onDelete: () -> Unit,
) {
    val rule = row.rule

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = CaptureCardShape,
        colors = captureCardColors(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = rule.senderKey,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text =
                        if (rule.accountTail.isBlank()) {
                            "Any account"
                        } else {
                            "A/c ••${rule.accountTail}"
                        },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.outline,
                )
            }

            Spacer(Modifier.height(4.dp))

            Text(
                text = "Books to ${row.accountName ?: "a deleted account"}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.outline,
            )

            Spacer(Modifier.height(8.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Auto-approve",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text =
                            if (rule.approvedCount == 1) {
                                "Approved 1 time"
                            } else {
                                "Approved ${rule.approvedCount} times"
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
                Switch(
                    checked = rule.autoApprove,
                    onCheckedChange = onAutoApproveChange,
                    enabled = !busy,
                )
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onChangeAccount, enabled = !busy) {
                    Text("Change account")
                }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onDelete, enabled = !busy) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun AccountPickerDialog(
    accounts: List<Account>,
    selectedAccountId: UUID,
    onSelect: (UUID) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Book alerts to") },
        text = {
            Column {
                if (accounts.isEmpty()) {
                    Text("No accounts yet.")
                }
                accounts.forEach { account ->
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .selectable(
                                    selected = account.id.value == selectedAccountId,
                                    role = Role.RadioButton,
                                    onClick = { onSelect(account.id.value) },
                                ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = account.id.value == selectedAccountId,
                            onClick = null,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = account.name.value,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = account.asset.code,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
