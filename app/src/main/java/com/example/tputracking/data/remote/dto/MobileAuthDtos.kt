package com.example.tputracking.data.remote.dto

import com.google.gson.annotations.SerializedName

// DTO для обмена одноразового кода SSO на сессию Attendance
data class MobileExchangeRequest(
    val platform: String = "android",
    val code: String,
    val state: String,
    @SerializedName("code_verifier")
    val codeVerifier: String
) {
    override fun toString(): String =
        "MobileExchangeRequest(platform=$platform, code=***, state=***, codeVerifier=***)"
}

data class MobileExchangeResponse(
    val token: String? = null,
    val expiresAt: String? = null,
    val success: Boolean? = null,
    val code: String? = null,
    val message: String? = null
) {
    override fun toString(): String =
        "MobileExchangeResponse(token=***, expiresAt=$expiresAt, success=$success, code=$code)"
}

data class MobileProfileResponse(
    val accountId: String? = null,
    val username: String? = null,
    val fullName: String? = null,
    val canTeach: Boolean? = null,
    val canScan: Boolean? = null,
    val canModerateTeacherRequests: Boolean? = null,
    val email: String? = null,
    val group: String? = null,
    val success: Boolean? = null,
    val code: String? = null,
    val message: String? = null
)
