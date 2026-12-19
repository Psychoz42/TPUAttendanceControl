package com.example.tputracking.presentation.scanner

import androidx.paging.PagingData
import com.example.tputracking.domain.model.Attendance
import com.example.tputracking.domain.model.AuthResult
import com.example.tputracking.domain.model.ScanErrorReason
import com.example.tputracking.domain.model.ScanException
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
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Проверка сценариев QR-сканера (раздел A3 ТЗ):
 * - дедупликация отклонённого INVALID_QR;
 * - блокировка 429 с таймером (блокирует даже новые кадры после resetScanner до окончания паузы);
 * - 403 FORBIDDEN останавливает сканер и запускает обновление профиля;
 * - UNCONFIRMED переводит диалог в неподтверждённое состояние.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class QRScannerViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private class FakeAttendanceRepository(
        private val handler: suspend (String) -> Result<ScanResult>
    ) : AttendanceRepository {
        val scannedCodes = mutableListOf<String>()

        override suspend fun scanQrCode(qrCode: String): Result<ScanResult> {
            scannedCodes.add(qrCode)
            return handler(qrCode)
        }

        override fun getAttendancePaging(): Flow<PagingData<Attendance>> = emptyFlow()
    }

    private class StubAuthRepository : AuthRepository {
        var refreshCalls = 0
        override val sessionState: StateFlow<SessionState> = MutableStateFlow(SessionState.Loading)
        override suspend fun startBrowserAuth(): Result<String> = Result.failure(UnsupportedOperationException())
        override suspend fun handleAuthCallback(rawCallbackUri: String) = Unit
        override suspend fun cancelPendingBrowserAuth() = Unit
        override suspend fun initializeSession() = Unit
        override suspend fun refreshProfile() { refreshCalls++ }
        override suspend fun login(email: String, password: String): AuthResult = AuthResult.Success
        override suspend fun logout() = Unit
        override suspend fun isLoggedIn(): Boolean = true
        override fun sessionActive(): Flow<Boolean> = MutableStateFlow(true)
        override suspend fun getExpiredSessionEmail(): String? = null
        override fun getUser(): Flow<User?> = MutableStateFlow(null)
    }

    @Test
    fun rejectedInvalidQr_isDeduplicatedUntilNewCodeAppears() = runTest {
        val repo = FakeAttendanceRepository { code ->
            if (code == "OLD_EXPIRED_CODE") {
                Result.failure(ScanException(ScanErrorReason.INVALID_QR, "QR-код устарел"))
            } else {
                Result.success(ScanResult(true, "Физика", "10:25"))
            }
        }
        val vm = QRScannerViewModel(repo)

        vm.onQrCodeScanned("OLD_EXPIRED_CODE")
        advanceUntilIdle()
        vm.onQrCodeScanned("OLD_EXPIRED_CODE")
        advanceUntilIdle()

        assertEquals(listOf("OLD_EXPIRED_CODE"), repo.scannedCodes)
        assertTrue(vm.uiState.value.isScanning)
        assertEquals("QR-код устарел", vm.uiState.value.hint?.message)

        vm.onQrCodeScanned("NEW_FRESH_CODE12")
        advanceUntilIdle()

        assertEquals(listOf("OLD_EXPIRED_CODE", "NEW_FRESH_CODE12"), repo.scannedCodes)
        assertFalse(vm.uiState.value.isScanning)
        assertEquals("Физика", vm.uiState.value.scanResult?.subject)
    }

    @Test
    fun rateLimited429_enforcesCooldownTimerEvenAfterResetScanner() = runTest {
        var call = 0
        val repo = FakeAttendanceRepository {
            call++
            if (call == 1) {
                Result.failure(ScanException(ScanErrorReason.RATE_LIMITED, "Подождите 3 с", retryAfterSeconds = 3))
            } else {
                Result.success(ScanResult(true, "Физика", "10:25"))
            }
        }
        val vm = QRScannerViewModel(repo)

        vm.onQrCodeScanned("CODE_AAAAAAAAAAAA")
        runCurrent()

        assertEquals(3, vm.uiState.value.rateLimitSecondsRemaining)
        assertFalse(vm.uiState.value.isScanning)

        // Закрываем диалог, но пауза ещё не закончилась — новый кадр НЕ должен отправляться
        vm.resetScanner()
        vm.onQrCodeScanned("CODE_BBBBBBBBBBBB")
        runCurrent()
        assertEquals(1, repo.scannedCodes.size)

        // После истечения 3 секунд сканер снова разрешает отправку
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(0, vm.uiState.value.rateLimitSecondsRemaining)
        assertTrue(vm.uiState.value.isScanning)

        vm.onQrCodeScanned("CODE_CCCCCCCCCCCC")
        runCurrent()
        assertEquals(2, repo.scannedCodes.size)
        assertEquals("Физика", vm.uiState.value.scanResult?.subject)
    }

    @Test
    fun forbidden403_stopsScanningAndRefreshesProfile() = runTest {
        val auth = StubAuthRepository()
        val repo = FakeAttendanceRepository {
            Result.failure(ScanException(ScanErrorReason.FORBIDDEN, "Нет допуска"))
        }
        val vm = QRScannerViewModel(repo, auth)

        vm.onQrCodeScanned("cUItAEaYzhUjwCpm")
        advanceUntilIdle()

        assertTrue(vm.uiState.value.isAccessForbidden)
        assertFalse(vm.uiState.value.isScanning)
        assertEquals(1, auth.refreshCalls)
    }

    @Test
    fun unconfirmedError_setsFlagAndAllowsReset() = runTest {
        val repo = FakeAttendanceRepository {
            Result.failure(ScanException(ScanErrorReason.UNCONFIRMED, "Отметка не подтверждена. Уточните у преподавателя"))
        }
        val vm = QRScannerViewModel(repo)

        vm.onQrCodeScanned("cUItAEaYzhUjwCpm")
        advanceUntilIdle()

        assertTrue(vm.uiState.value.isUnconfirmed)
        assertFalse(vm.uiState.value.isScanning)

        vm.resetScanner()
        assertTrue(vm.uiState.value.isScanning)
        assertFalse(vm.uiState.value.isUnconfirmed)
        assertNull(vm.uiState.value.errorMessage)
    }
}
