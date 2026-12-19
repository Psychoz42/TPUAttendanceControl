package com.example.tputracking.presentation.home

import androidx.paging.PagingData
import com.example.tputracking.domain.model.Attendance
import com.example.tputracking.domain.model.AuthResult
import com.example.tputracking.domain.model.ScanResult
import com.example.tputracking.domain.model.SessionState
import com.example.tputracking.domain.model.User
import com.example.tputracking.domain.repository.AttendanceRepository
import com.example.tputracking.domain.repository.AuthRepository
import com.example.tputracking.testutil.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun observesUserProfileWithoutOptionalGroupAndVisitedCountAndDelegatesLogout() = runTest {
        val sampleUser = User("acc-1", "ivanov", "Иванов Иван", canScan = true, group = null, email = null)
        var loggedOut = false

        val authRepo = object : AuthRepository {
            override val sessionState: StateFlow<SessionState> = MutableStateFlow(SessionState.Loading)
            override suspend fun startBrowserAuth(): Result<String> = Result.failure(UnsupportedOperationException())
            override suspend fun handleAuthCallback(rawCallbackUri: String) = Unit
            override suspend fun cancelPendingBrowserAuth() = Unit
            override suspend fun initializeSession() = Unit
            override suspend fun refreshProfile() = Unit
            override suspend fun login(email: String, password: String): AuthResult = AuthResult.Success
            override suspend fun logout() { loggedOut = true }
            override suspend fun isLoggedIn(): Boolean = true
            override fun sessionActive(): Flow<Boolean> = MutableStateFlow(true)
            override suspend fun getExpiredSessionEmail(): String? = null
            override fun getUser(): Flow<User?> = MutableStateFlow(sampleUser)
        }
        val attendanceRepo = object : AttendanceRepository {
            override suspend fun scanQrCode(qrCode: String): Result<ScanResult> =
                Result.failure(UnsupportedOperationException())
            override fun getAttendancePaging(): Flow<PagingData<Attendance>> = emptyFlow()
            override fun observeAttendanceCount(): Flow<Int> = MutableStateFlow(7)
        }

        val vm = HomeViewModel(authRepo, attendanceRepo)
        advanceUntilIdle()

        assertEquals(sampleUser, vm.uiState.value.user)
        assertEquals(7, vm.uiState.value.visitedCount)

        vm.logout()
        advanceUntilIdle()
        assertTrue(loggedOut)
    }
}
