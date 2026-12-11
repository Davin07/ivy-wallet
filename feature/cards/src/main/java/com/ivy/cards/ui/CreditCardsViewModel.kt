package com.ivy.cards.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ivy.base.legacy.refreshWidget
import com.ivy.base.time.TimeProvider
import com.ivy.cards.engine.CardStatement
import com.ivy.cards.engine.CardStatementUseCase
import com.ivy.cards.engine.StatementCycle
import com.ivy.data.model.Account
import com.ivy.data.model.AccountId
import com.ivy.data.model.PositiveValue
import com.ivy.data.model.TransactionId
import com.ivy.data.model.TransactionMetadata
import com.ivy.data.model.Transfer
import com.ivy.data.model.primitive.NotBlankTrimmedString
import com.ivy.data.model.primitive.PositiveDouble
import com.ivy.data.repository.AccountRepository
import com.ivy.data.repository.TransactionRepository
import com.ivy.navigation.Navigation
import com.ivy.widget.balance.WalletBalanceWidgetReceiver
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class CardRow(
    val account: Account,
    val statement: CardStatement? = null,
)

data class CreditCardsUiState(
    val rows: List<CardRow> = emptyList(),
    val busy: Boolean = false,
)

@HiltViewModel
class CreditCardsViewModel @Inject constructor(
    private val accountRepository: AccountRepository,
    private val statementUseCase: CardStatementUseCase,
    private val transactionRepository: TransactionRepository,
    private val timeProvider: TimeProvider,
    private val navigation: Navigation,
) : ViewModel() {

    private val rows = MutableStateFlow<List<CardRow>>(emptyList())
    private val busy = MutableStateFlow(false)

    val state: StateFlow<CreditCardsUiState> = combine(rows, busy) { cards, isBusy ->
        CreditCardsUiState(rows = cards, busy = isBusy)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CreditCardsUiState(),
    )

    init {
        reload()
    }

    fun setCreditCard(accountId: UUID, enabled: Boolean) {
        updateAccount(accountId) { it.copy(isCreditCard = enabled) }
    }

    fun setStatementDay(accountId: UUID, day: Int) {
        updateAccount(accountId) { it.copy(statementDay = StatementCycle.clampDay(day)) }
    }

    fun payStatement(cardAccountId: UUID, fromAccountId: UUID) {
        val row = rows.value.firstOrNull { it.account.id.value == cardAccountId } ?: return
        val amount = row.statement?.billDue ?: return
        pay(cardAccountId, fromAccountId, amount)
    }

    fun payOutstanding(cardAccountId: UUID, fromAccountId: UUID) {
        val row = rows.value.firstOrNull { it.account.id.value == cardAccountId } ?: return
        val amount = row.statement?.outstanding ?: return
        pay(cardAccountId, fromAccountId, amount)
    }

    fun back() {
        navigation.back()
    }

    private fun pay(cardAccountId: UUID, fromAccountId: UUID, amount: Double) {
        if (amount <= 0.0) return
        viewModelScope.launch {
            busy.value = true
            runCatching {
                val card = accountRepository.findById(AccountId(cardAccountId))
                val bank = accountRepository.findById(AccountId(fromAccountId))
                if (card == null || bank == null || card.asset != bank.asset) return@runCatching

                val value = PositiveDouble.from(amount).getOrNull() ?: return@runCatching
                transactionRepository.save(
                    Transfer(
                        id = TransactionId(UUID.randomUUID()),
                        title = NotBlankTrimmedString.from(BILL_PAYMENT_TITLE).getOrNull(),
                        description = null,
                        category = null,
                        time = timeProvider.utcNow(),
                        settled = true,
                        metadata = TransactionMetadata(
                            recurringRuleId = null,
                            paidForDateTime = null,
                            loanId = null,
                            loanRecordId = null,
                        ),
                        tags = emptyList(),
                        fromAccount = bank.id,
                        fromValue = PositiveValue(value, bank.asset),
                        toAccount = card.id,
                        toValue = PositiveValue(value, card.asset),
                    )
                )
                refreshWidget(WalletBalanceWidgetReceiver::class.java)
            }
            reload()
            busy.value = false
        }
    }

    private fun updateAccount(accountId: UUID, update: (Account) -> Account) {
        viewModelScope.launch {
            val account = accountRepository.findById(AccountId(accountId)) ?: return@launch
            accountRepository.save(update(account))
            reload()
        }
    }

    private fun reload() {
        viewModelScope.launch {
            val accounts = accountRepository.findAll()
            rows.value = accounts.map { account ->
                CardRow(
                    account = account,
                    statement = if (account.isCreditCard) {
                        runCatching { statementUseCase.calculate(account) }.getOrNull()
                    } else {
                        null
                    },
                )
            }
        }
    }

    private companion object {
        const val BILL_PAYMENT_TITLE = "Card bill payment"
    }
}
