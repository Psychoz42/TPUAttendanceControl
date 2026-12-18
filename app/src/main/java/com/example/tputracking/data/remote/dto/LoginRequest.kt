package com.example.tputracking.data.remote.dto

data class LoginRequest(
    val email: String,
    val password: String
) {
    // Маскируем пароль в toString(), чтобы он случайно не попал в логи или краш-репорты
    override fun toString(): String = "LoginRequest(email=$email, password=***)"
}