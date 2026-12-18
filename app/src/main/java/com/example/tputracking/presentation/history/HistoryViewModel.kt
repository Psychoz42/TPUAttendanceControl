package com.example.tputracking.presentation.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.example.tputracking.domain.model.Attendance
import com.example.tputracking.domain.repository.AttendanceRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryViewModel(
    private val repository: AttendanceRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(HistoryUiState())
    val uiState: StateFlow<HistoryUiState> = _uiState.asStateFlow()

    val attendancePaging: Flow<PagingData<Attendance>> =
        _uiState
            .map { it.effectiveQuery }
            .distinctUntilChanged()
            .flatMapLatest { query -> repository.getAttendancePaging(query) }
            .cachedIn(viewModelScope)

    init {
        viewModelScope.launch {
            repository.observeSubjects().collectLatest { subjects ->
                val selected = _uiState.value.selectedSubject
                _uiState.value = _uiState.value.copy(
                    subjects = subjects,
                    selectedSubject = selected?.takeIf { it in subjects }
                )
            }
        }
        viewModelScope.launch {
            repository.observeAttendanceCount().collectLatest { count ->
                _uiState.value = _uiState.value.copy(totalCount = count)
            }
        }
    }

    fun onSearchQueryChanged(query: String) {
        _uiState.value = _uiState.value.copy(
            searchQuery = query,
            selectedSubject = null
        )
    }

    fun onSubjectSelected(subject: String?) {
        val next = if (_uiState.value.selectedSubject == subject) null else subject
        _uiState.value = _uiState.value.copy(
            selectedSubject = next,
            searchQuery = ""
        )
    }

    fun clearFilters() {
        _uiState.value = _uiState.value.copy(
            searchQuery = "",
            selectedSubject = null
        )
    }
}
