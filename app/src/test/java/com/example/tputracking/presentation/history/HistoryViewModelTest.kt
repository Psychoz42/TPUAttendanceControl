package com.example.tputracking.presentation.history

import androidx.paging.PagingData
import com.example.tputracking.domain.model.Attendance
import com.example.tputracking.domain.model.ScanResult
import com.example.tputracking.domain.repository.AttendanceRepository
import com.example.tputracking.testutil.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** Проверка поиска, фильтрации по дисциплинам и счётчика записей в архиве посещений. */
@OptIn(ExperimentalCoroutinesApi::class)
class HistoryViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class FakeAttendanceRepository(
        subjects: List<String> = emptyList(),
        count: Int = 0
    ) : AttendanceRepository {
        val subjectsFlow = MutableStateFlow(subjects)
        val countFlow = MutableStateFlow(count)

        override suspend fun scanQrCode(qrCode: String): Result<ScanResult> =
            Result.failure(UnsupportedOperationException())

        override fun getAttendancePaging(): Flow<PagingData<Attendance>> = emptyFlow()

        override fun getAttendancePaging(query: String): Flow<PagingData<Attendance>> = emptyFlow()

        override fun observeAttendanceCount(): Flow<Int> = countFlow

        override fun observeSubjects(): Flow<List<String>> = subjectsFlow
    }

    @Test
    fun observesSubjectsAndTotalCountFromRepository() = runTest {
        val repo = FakeAttendanceRepository(
            subjects = listOf("Алгоритмы", "Физика"),
            count = 5
        )
        val vm = HistoryViewModel(repo)
        advanceUntilIdle()

        assertEquals(listOf("Алгоритмы", "Физика"), vm.uiState.value.subjects)
        assertEquals(5, vm.uiState.value.totalCount)
        assertEquals("", vm.uiState.value.effectiveQuery)
    }

    @Test
    fun searchQueryAndSubjectChip_mutuallyResetAndComputeEffectiveQuery() = runTest {
        val repo = FakeAttendanceRepository(subjects = listOf("Математика", "Физика"), count = 3)
        val vm = HistoryViewModel(repo)
        advanceUntilIdle()

        vm.onSearchQueryChanged("  Физ  ")
        assertEquals("Физ", vm.uiState.value.effectiveQuery)
        assertNull(vm.uiState.value.selectedSubject)

        vm.onSubjectSelected("Математика")
        assertEquals("Математика", vm.uiState.value.selectedSubject)
        assertEquals("", vm.uiState.value.searchQuery)
        assertEquals("Математика", vm.uiState.value.effectiveQuery)

        // Повторный клик по активному чипу снимает фильтр
        vm.onSubjectSelected("Математика")
        assertNull(vm.uiState.value.selectedSubject)
        assertEquals("", vm.uiState.value.effectiveQuery)
    }

    @Test
    fun clearFilters_resetsBothSearchAndSubjectSelection() = runTest {
        val repo = FakeAttendanceRepository(subjects = listOf("Математика"), count = 1)
        val vm = HistoryViewModel(repo)
        advanceUntilIdle()

        vm.onSubjectSelected("Математика")
        vm.clearFilters()

        assertEquals("", vm.uiState.value.searchQuery)
        assertNull(vm.uiState.value.selectedSubject)
        assertEquals("", vm.uiState.value.effectiveQuery)
    }
}
