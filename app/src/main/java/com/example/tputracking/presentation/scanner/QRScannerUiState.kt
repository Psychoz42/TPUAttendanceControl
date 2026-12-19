package com.example.tputracking.presentation.scanner

import com.example.tputracking.domain.model.ScanResult

/** Подсказка поверх камеры, не закрывающая диалогом: id нужен, чтобы повторный текст снова показывался. */
data class ScanHint(val id: Long, val message: String)

data class QRScannerUiState(
    val isLoading: Boolean = false,
    val isScanning: Boolean = true,
    val scanResult: ScanResult? = null,
    val errorMessage: String? = null,
    val isUnconfirmed: Boolean = false,
    val isAccessForbidden: Boolean = false,
    val rateLimitSecondsRemaining: Int = 0,
    val hint: ScanHint? = null
)
