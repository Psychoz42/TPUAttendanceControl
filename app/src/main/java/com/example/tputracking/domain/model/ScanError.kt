package com.example.tputracking.domain.model

enum class ScanErrorReason {
    INVALID_FORMAT,
    INVALID_QR,
    UNAUTHORIZED,
    FORBIDDEN,
    RATE_LIMITED,
    UNCONFIRMED,
    OTHER
}

class ScanException(
    val reason: ScanErrorReason,
    override val message: String,
    val retryAfterSeconds: Int? = null
) : Exception(message)
