package com.example.tputracking.data.remote.api

import com.example.tputracking.data.remote.dto.LoginRequest
import com.example.tputracking.data.remote.dto.LoginResponse
import com.example.tputracking.data.remote.dto.MobileExchangeRequest
import com.example.tputracking.data.remote.dto.MobileExchangeResponse
import com.example.tputracking.data.remote.dto.MobileProfileResponse
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST

interface AuthApiService {

    // Новые методы мобильного SSO (раздел 3 ТЗ)
    @POST("/api/v1/auth/mobile/exchange")
    suspend fun exchangeMobileCode(
        @Body request: MobileExchangeRequest
    ): Response<MobileExchangeResponse>

    @GET("/api/v1/auth/mobile/me")
    suspend fun getMobileProfile(): Response<MobileProfileResponse>

    @POST("/api/v1/auth/mobile/logout")
    suspend fun logoutMobile(): Response<Unit>

    // Временный legacy-вход (только для согласованного изолированного тестового режима)
    @POST("/api/v1/auth/login")
    suspend fun login(
        @Body request: LoginRequest
    ): Response<LoginResponse>
}
