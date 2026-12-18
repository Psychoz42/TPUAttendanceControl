package com.example.tputracking.presentation.history

data class HistoryUiState(
    val searchQuery: String = "",
    val selectedSubject: String? = null,
    val subjects: List<String> = emptyList(),
    val totalCount: Int = 0,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null
) {
    /** Итоговая строка фильтра для Room: выбранный чип приоритетнее, либо текст поиска. */
    val effectiveQuery: String
        get() = selectedSubject ?: searchQuery.trim()
}
