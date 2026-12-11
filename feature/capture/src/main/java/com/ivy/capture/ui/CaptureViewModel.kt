package com.ivy.capture.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ivy.capture.engine.CaptureNotifier
import com.ivy.capture.engine.CaptureProcessor
import com.ivy.data.db.dao.read.CaptureDao
import com.ivy.data.db.entity.SmsCaptureEntity
import com.ivy.data.model.Account
import com.ivy.data.model.capture.CaptureStatus
import com.ivy.data.repository.AccountRepository
import com.ivy.navigation.CaptureRulesScreen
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

data class CaptureUiState(
    val captures: List<SmsCaptureEntity> = emptyList(),
    val accounts: List<Account> = emptyList(),
    val busy: Boolean = false,
)

@HiltViewModel
class CaptureViewModel @Inject constructor(
    private val captureDao: CaptureDao,
    private val accountRepository: AccountRepository,
    private val processor: CaptureProcessor,
    private val notifier: CaptureNotifier,
    private val navigation: Navigation,
) : ViewModel() {

    private val accounts = MutableStateFlow<List<Account>>(emptyList())
    private val busy = MutableStateFlow(false)

    val state: StateFlow<CaptureUiState> = combine(
        captureDao.observeByStatus(CaptureStatus.PENDING),
        accounts,
        busy,
    ) { pending, accountList, isBusy ->
        CaptureUiState(captures = pending, accounts = accountList, busy = isBusy)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CaptureUiState(),
    )

    init {
        viewModelScope.launch {
            accounts.value = accountRepository.findAll()
        }
    }

    fun approve(captureId: UUID, accountId: UUID, autoApproveSender: Boolean) {
        viewModelScope.launch {
            busy.value = true
            runCatching { processor.approve(captureId, accountId, autoApproveSender) }
            refreshNotification()
            busy.value = false
        }
    }

    fun discard(captureId: UUID) {
        viewModelScope.launch {
            busy.value = true
            runCatching { processor.discard(captureId) }
            refreshNotification()
            busy.value = false
        }
    }

    fun openRules() {
        navigation.navigateTo(CaptureRulesScreen)
    }

    fun back() {
        navigation.back()
    }

    /** Keeps the nag in sync with the queue instead of waiting for the next incoming SMS. */
    private suspend fun refreshNotification() {
        notifier.notifyPending(processor.countPending())
    }
}
