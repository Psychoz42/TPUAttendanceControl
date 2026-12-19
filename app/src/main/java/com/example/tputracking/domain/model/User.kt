package com.example.tputracking.domain.model

data class User(
    val accountId: String,
    val username: String,
    val fullName: String,
    val canScan: Boolean = true,
    val canTeach: Boolean = false,
    val canModerateTeacherRequests: Boolean = false,
    val email: String? = null,
    val group: String? = null,
    val role: String = ""
) {
    companion object {
        const val ROLE_STUDENT = "student"
        const val ROLE_TEACHER = "teacher"
    }
}
