package com.aistudio.sevenzipmobile.ui.progress

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aistudio.sevenzipmobile.domain.model.OperationProgress
import com.aistudio.sevenzipmobile.domain.repository.BackgroundArchiveScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class OperationProgressViewModel @Inject constructor(
    private val scheduler: BackgroundArchiveScheduler,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    val operationId: String = savedStateHandle.get<String>("operationId").orEmpty()
    val operationTitle: String = savedStateHandle.get<String>("operationTitle").orEmpty()

    val progress: StateFlow<OperationProgress> = scheduler
        .observeOperation(operationId)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = OperationProgress.Idle,
        )

    fun cancel() {
        if (operationId.isNotBlank()) {
            scheduler.cancelOperation(operationId)
        }
    }
}
