package com.example.tputracking.presentation.scanner

import androidx.paging.PagingData
import com.example.tputracking.domain.model.Attendance
import com.example.tputracking.domain.model.ScanErrorReason
import com.example.tputracking.domain.model.ScanException
import com.example.tputracking.domain.model.ScanResult
import com.example.tputracking.domain.repository.AttendanceRepository
import com.example.tputracking.testutil.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Проверка сценариев QR-сканера:
 * - защита от повторной отправки отклонённого кода (экономия rate-limit сервера);
 * - корректная реакция на 401 UNAUTHORIZED (остановка сканера без блокирующего диалога);
 * - обработка сетевой ошибки с возможностью повторного сканирования через resetScanner().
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
        // Повторный кадр с тем же устаревшим кодом не должен уходить на сервер
        vm.onQrCodeScanned("OLD_EXPIRED_CODE")
        advanceUntilIdle()

        assertEquals(listOf("OLD_EXPIRED_CODE"), repo.scannedCodes)
        assertTrue(vm.uiState.value.isScanning)
        assertEquals("QR-код устарел", vm.uiState.value.hint?.message)

        // Как только появляется новый код, сканер отправляет его и завершает скан
        vm.onQrCodeScanned("NEW_FRESH_CODE12")
        advanceUntilIdle()

        assertEquals(listOf("OLD_EXPIRED_CODE", "NEW_FRESH_CODE12"), repo.scannedCodes)
        assertFalse(vm.uiState.value.isScanning)
        assertEquals("Физика", vm.uiState.value.scanResult?.subject)
    }

    @Test
    fun unauthorizedScan_stopsScanningWithoutErrorDialog() = runTest {
        val repo = FakeAttendanceRepository {
            Result.failure(ScanException(ScanErrorReason.UNAUTHORIZED, "Сессия истекла"))
        }
        val vm = QRScannerViewModel(repo)

        vm.onQrCodeScanned("cUItAEaYzhUjwCpm")
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isScanning)
        assertNull(vm.uiState.value.errorMessage)
        assertNull(vm.uiState.value.scanResult)
    }

    @Test
    fun networkError_showsErrorDialogAndAllowsReset() = runTest {
        val repo = FakeAttendanceRepository {
            Result.failure(ScanException(ScanErrorReason.OTHER, "Нет соединения с сервером"))
        }
        val vm = QRScannerViewModel(repo)

        vm.onQrCodeScanned("cUItAEaYzhUjwCpm")
        advanceUntilIdle()

        assertFalse(vm.uiState.value.isScanning)
        assertEquals("Нет соединения с сервером", vm.uiState.value.errorMessage)

        vm.resetScanner()
        assertTrue(vm.uiState.value.isScanning)
        assertNull(vm.uiState.value.errorMessage)
        assertNotNull(repo.scannedCodes.singleOrNull())
    }
}
