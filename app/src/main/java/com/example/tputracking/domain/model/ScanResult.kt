package com.example.tputracking.domain.model

data class ScanResult(
    val success: Boolean,
    val subject: String,
    val time: String,
    val savedLocally: Boolean = true
)
