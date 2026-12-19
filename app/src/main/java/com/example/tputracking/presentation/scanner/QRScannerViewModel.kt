package com.example.tputracking.presentation.scanner

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.tputracking.data.remote.DEFAULT_RETRY_AFTER_SECONDS
import com.example.tputracking.domain.model.ScanErrorReason
import com.example.tputracking.domain.model.ScanException
import com.example.tputracking.domain.repository.AttendanceRepository
import com.example.tputracking.domain.repository.AuthRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class QRScannerViewModel(
    private val repository: AttendanceRepository,
    private val authRepository: AuthRepository? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(QRScannerUiState())
    val uiState: StateFlow<QRScannerUiState> = _uiState.asStateFlow()

    private var isProcessing = false
    private var lastRejectedCode: String? = null
    private var hintCounter = 0L
    private var scanJob: Job? = null
    private var cooldownJob: Job? = null

    fun onQrCodeScanned(qrCode: String) {
        if (isProcessing || qrCode == lastRejectedCode) return
        // При 429 блокируем любые новые кадры до окончания паузы Retry-After
        if (_uiState.value.rateLimitSecondsRemaining > 0) return
        if (_uiState.value.isAccessForbidden) return

        isProcessing = true

        scanJob = viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isLoading = true,
                errorMessage = null,
                isUnconfirmed = false
            )

            val result = repository.scanQrCode(qrCode)

            result.onSuccess { data ->
                isProcessing = false
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    isScanning = false,
                    scanResult = data,
                    hint = null
                )
            }

            result.onFailure { error ->
                val scanError = error as? ScanException
                val message = error.message ?: "Произошла неизвестная ошибка"

                when (scanError?.reason) {
                    ScanErrorReason.INVALID_QR,
                    ScanErrorReason.INVALID_FORMAT -> {
                        lastRejectedCode = qrCode
                        isProcessing = false
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            hint = ScanHint(++hintCounter, message)
                        )
                    }

                    ScanErrorReason.UNAUTHORIZED -> {
                        isProcessing = false
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            isScanning = false
                        )
                    }

                    ScanErrorReason.FORBIDDEN -> {
                        isProcessing = false
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            isScanning = false,
                            isAccessForbidden = true,
                            errorMessage = message
                        )
                        // Обновляем профиль с сервера, чтобы отобразить актуальное отсутствие допуска
                        authRepository?.refreshProfile()
                    }

                    ScanErrorReason.RATE_LIMITED -> {
                        isProcessing = false
                        val seconds = scanError.retryAfterSeconds ?: DEFAULT_RETRY_AFTER_SECONDS
                        startRateLimitCooldown(seconds)
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            isScanning = false,
                            errorMessage = message
                        )
                    }

                    ScanErrorReason.UNCONFIRMED -> {
                        isProcessing = false
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            isScanning = false,
                            isUnconfirmed = true,
                            errorMessage = message
                        )
                    }

                    else -> {
                        isProcessing = false
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            isScanning = false,
                            errorMessage = message
                        )
                    }
                }
            }
        }
    }

    private fun startRateLimitCooldown(seconds: Int) {
        cooldownJob?.cancel()
        _uiState.value = _uiState.value.copy(rateLimitSecondsRemaining = seconds)
        cooldownJob = viewModelScope.launch {
            var remaining = seconds
            while (remaining > 0) {
                delay(1_000L)
                remaining--
                _uiState.value = _uiState.value.copy(
                    rateLimitSecondsRemaining = remaining,
                    isScanning = if (remaining == 0 && _uiState.value.errorMessage == null && _uiState.value.scanResult == null) {
                        true
                    } else {
                        _uiState.value.isScanning
                    }
                )
            }
        }
    }

    fun resetScanner() {
        isProcessing = false
        val coolingDown = _uiState.value.rateLimitSecondsRemaining > 0
        val forbidden = _uiState.value.isAccessForbidden
        _uiState.value = _uiState.value.copy(
            isScanning = !coolingDown && !forbidden,
            scanResult = null,
            errorMessage = null,
            isUnconfirmed = false
        )
    }

    fun cancelActiveScan() {
        scanJob?.cancel()
        scanJob = null
        isProcessing = false
    }

    override fun onCleared() {
        cancelActiveScan()
        cooldownJob?.cancel()
        super.onCleared()
    }
}
