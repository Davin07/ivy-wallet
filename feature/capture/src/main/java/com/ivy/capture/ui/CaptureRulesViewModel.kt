package com.ivy.capture.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ivy.capture.engine.ml.SmsPatternLearner
import com.ivy.data.db.dao.read.CaptureRuleDao
import com.ivy.data.db.dao.write.WriteCaptureRuleDao
import com.ivy.data.db.entity.CaptureRuleEntity
import com.ivy.data.model.Account
import com.ivy.data.repository.AccountRepository
import com.ivy.navigation.Navigation
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class RuleRow(
    val rule: CaptureRuleEntity,
    val accountName: String?,
)

data class CaptureRulesUiState(
    val rows: List<RuleRow> = emptyList(),
    val accounts: List<Account> = emptyList(),
    val busy: Boolean = false,
)

@HiltViewModel
class CaptureRulesViewModel
    @Inject
    constructor(
        private val ruleDao: CaptureRuleDao,
        private val writeRuleDao: WriteCaptureRuleDao,
        private val accountRepository: AccountRepository,
        private val learner: SmsPatternLearner,
        private val navigation: Navigation,
    ) : ViewModel() {
        private val accounts = MutableStateFlow<List<Account>>(emptyList())
        private val busy = MutableStateFlow(false)

        val state: StateFlow<CaptureRulesUiState> =
            combine(
                ruleDao.observeAll(),
                accounts,
                busy,
            ) { rules, accountList, isBusy ->
                val names = accountList.associate { it.id.value to it.name.value }
                CaptureRulesUiState(
                    rows = rules.map { RuleRow(it, names[it.accountId]) },
                    accounts = accountList,
                    busy = isBusy,
                )
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = CaptureRulesUiState(),
            )

        init {
            viewModelScope.launch {
                accounts.value = accountRepository.findAll()
            }
        }

        fun setAutoApprove(
            rule: CaptureRuleEntity,
            enabled: Boolean,
        ) {
            viewModelScope.launch {
                busy.value = true
                runCatching { writeRuleDao.save(rule.copy(autoApprove = enabled)) }
                busy.value = false
            }
        }

        /**
         * Moves a rule to another account and resets its trust: approvals earned for the old
         * account say nothing about the new one, so auto-approve starts over.
         */
        fun reassign(
            rule: CaptureRuleEntity,
            accountId: UUID,
        ) {
            viewModelScope.launch {
                busy.value = true
                runCatching {
                    writeRuleDao.save(
                        rule.copy(
                            accountId = accountId,
                            approvedCount = 0,
                            autoApprove = false,
                        ),
                    )
                }
                busy.value = false
            }
        }

        fun delete(rule: CaptureRuleEntity) {
            viewModelScope.launch {
                busy.value = true
                runCatching { writeRuleDao.deleteById(rule.id) }
                busy.value = false
            }
        }

        /** Lets previously discarded templates be reviewed again, without forgetting approvals. */
        fun resetDiscards() {
            viewModelScope.launch {
                busy.value = true
                runCatching { learner.clearDiscards() }
                busy.value = false
            }
        }

        fun back() {
            navigation.back()
        }
    }
