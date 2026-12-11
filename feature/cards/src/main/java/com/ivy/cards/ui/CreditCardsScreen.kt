package com.ivy.cards.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import com.ivy.cards.engine.CardStatement
import com.ivy.cards.engine.StatementCycle
import com.ivy.cards.engine.StatementWindow
import com.ivy.data.model.Account
import com.ivy.navigation.screenScopedViewModel
import com.ivy.ui.component.BackButton
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

@Composable
fun CreditCardsScreen() {
    val viewModel: CreditCardsViewModel = screenScopedViewModel()
    val state by viewModel.state.collectAsState()

    CreditCardsUi(
        state = state,
        onCreditCardChange = viewModel::setCreditCard,
        onStatementDayChange = viewModel::setStatementDay,
        onPayStatement = viewModel::payStatement,
        onPayOutstanding = viewModel::payOutstanding,
        onBack = viewModel::back,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreditCardsUi(
    state: CreditCardsUiState,
    onCreditCardChange: (UUID, Boolean) -> Unit,
    onStatementDayChange: (UUID, Int) -> Unit,
    onPayStatement: (cardId: UUID, fromId: UUID) -> Unit,
    onPayOutstanding: (cardId: UUID, fromId: UUID) -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { BackButton(onClick = onBack) },
                title = { Text("Credit cards") },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Text(
                    text = "Turn an account into a card to see its statement, cashback and bill.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.outline,
                )
            }

            if (state.rows.isEmpty()) {
                item {
                    Text(
                        text = "No accounts yet. Create one in Ivy first.",
                        modifier = Modifier.padding(vertical = 24.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }

            items(state.rows, key = { it.account.id.value }) { row ->
                AccountCard(
                    row = row,
                    allAccounts = state.rows.map { it.account },
                    busy = state.busy,
                    onCreditCardChange = onCreditCardChange,
                    onStatementDayChange = onStatementDayChange,
                    onPayStatement = onPayStatement,
                    onPayOutstanding = onPayOutstanding,
                )
            }
        }
    }
}

@Composable
private fun AccountCard(
    row: CardRow,
    allAccounts: List<Account>,
    busy: Boolean,
    onCreditCardChange: (UUID, Boolean) -> Unit,
    onStatementDayChange: (UUID, Int) -> Unit,
    onPayStatement: (cardId: UUID, fromId: UUID) -> Unit,
    onPayOutstanding: (cardId: UUID, fromId: UUID) -> Unit,
) {
    val account = row.account
    val accountId = account.id.value

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = account.name.value,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = "Credit card",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.outline,
                )
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = account.isCreditCard,
                    onCheckedChange = { onCreditCardChange(accountId, it) },
                )
            }

            if (!account.isCreditCard) return@Column

            StatementDayRow(
                day = account.statementDay,
                onChange = { onStatementDayChange(accountId, it) },
            )

            val statement = row.statement ?: return@Column

            Spacer(Modifier.height(16.dp))

            UpcomingStatement(account, statement)

            Spacer(Modifier.height(16.dp))

            LastStatement(account, statement)

            Spacer(Modifier.height(16.dp))
            CurrentCycle(account, statement)

            Spacer(Modifier.height(16.dp))
            MoneyRow("Outstanding", statement.outstanding, account, emphasis = true)

            Spacer(Modifier.height(24.dp))

            PaymentSection(
                account = account,
                statement = statement,
                payers = allAccounts.filter { it.id != account.id },
                busy = busy,
                onPayStatement = onPayStatement,
                onPayOutstanding = onPayOutstanding,
            )
        }
    }
}

@Composable
private fun StatementDayRow(day: Int, onChange: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Statement closes on day $day",
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.weight(1f))
        IconButton(
            enabled = day > StatementCycle.MIN_DAY,
            onClick = { onChange(day - 1) },
        ) {
            Icon(
                imageVector = Icons.Outlined.Remove,
                contentDescription = "Earlier statement day",
            )
        }
        IconButton(
            enabled = day < StatementCycle.MAX_DAY,
            onClick = { onChange(day + 1) },
        ) {
            Icon(
                imageVector = Icons.Outlined.Add,
                contentDescription = "Later statement day",
            )
        }
    }
}

@Composable
private fun UpcomingStatement(account: Account, statement: CardStatement) {
    val days = statement.daysToCutoff
    Text(
        text = when {
            days == 0L -> "Statement closed today"
            days == 1L -> "Next statement closes tomorrow"
            else -> "Next statement closes in $days days"
        },
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Bold,
    )
    if (statement.expectedBill > 0.0) {
        MoneyRow("Expected bill", statement.expectedBill, account)
    }
}

@Composable
private fun LastStatement(account: Account, statement: CardStatement) {
    Text(
        text = "Last statement · ${formatWindow(statement.lastWindow)}",
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Bold,
    )
    MoneyRow("Spend", statement.lastSpend, account)
    MoneyRow("Cashback & credits", statement.lastCredits, account)
    MoneyRow("Bill", statement.lastNet, account, emphasis = true)

    if (statement.paidAfterStatement > 0.0) {
        MoneyRow("Paid since statement", statement.paidAfterStatement, account)
        MoneyRow("Bill due", statement.billDue, account, emphasis = true)
    }
}

@Composable
private fun CurrentCycle(account: Account, statement: CardStatement) {
    Text(
        text = "Current cycle · since ${formatDate(statement.currentWindow.start)}",
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Bold,
    )
    MoneyRow("Spend", statement.currentSpend, account)
    MoneyRow("Credits", statement.currentCredits, account)
}

@Composable
private fun MoneyRow(
    label: String,
    amount: Double,
    account: Account,
    emphasis: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 28.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (emphasis) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.outline
            },
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = formatMoney(amount, account),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (emphasis) FontWeight.Bold else FontWeight.Normal,
        )
    }
}

@Composable
private fun PaymentSection(
    account: Account,
    statement: CardStatement,
    payers: List<Account>,
    busy: Boolean,
    onPayStatement: (cardId: UUID, fromId: UUID) -> Unit,
    onPayOutstanding: (cardId: UUID, fromId: UUID) -> Unit,
) {
    val payable = payers.filter { it.asset == account.asset }
    var selectedPayer by remember(account.id, payable) {
        mutableStateOf(payable.firstOrNull()?.id?.value)
    }

    if (payers.isEmpty()) {
        Text(
            text = "Add a bank account to record the bill payment as a transfer.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.outline,
        )
        return
    }

    if (payable.isEmpty()) {
        Text(
            text = "The card and your bank accounts use different currencies, so the payment " +
                "cannot be recorded as a transfer here.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
        return
    }

    Text(
        text = "Pay from",
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Bold,
    )
    payable.forEach { payer ->
        PayerOption(
            account = payer,
            selected = selectedPayer == payer.id.value,
            onSelect = { selectedPayer = payer.id.value },
        )
    }

    Spacer(Modifier.height(16.dp))
    Button(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp),
        enabled = !busy && statement.billDue > 0.0,
        onClick = { selectedPayer?.let { onPayStatement(account.id.value, it) } },
    ) {
        Text(
            if (statement.billDue > 0.0) {
                "Pay bill · ${formatMoney(statement.billDue, account)}"
            } else {
                "Statement settled"
            }
        )
    }

    if (statement.outstanding > 0.0) {
        TextButton(
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy,
            onClick = { selectedPayer?.let { onPayOutstanding(account.id.value, it) } },
        ) {
            Text("Pay full outstanding · ${formatMoney(statement.outstanding, account)}")
        }
    }
}

@Composable
private fun PayerOption(
    account: Account,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onSelect,
            )
            .defaultMinSize(minHeight = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = account.name.value,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

private fun formatMoney(amount: Double, account: Account): String =
    "${account.asset.code} " + String.format(Locale.US, "%.2f", amount)

private fun formatWindow(window: StatementWindow): String =
    "${formatDate(window.start)} → ${formatDate(window.lastDay)}"

private fun formatDate(date: LocalDate): String = DATE_FORMAT.format(date)

private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.US)
