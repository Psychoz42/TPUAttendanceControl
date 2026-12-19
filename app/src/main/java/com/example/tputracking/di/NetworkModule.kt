package com.example.tputracking.di

import android.content.Context
import com.example.tputracking.BuildConfig
import com.example.tputracking.data.local.SessionStorage
import com.example.tputracking.data.local.UserPreferences
import com.example.tputracking.data.remote.AuthInterceptor
import com.example.tputracking.data.remote.api.AttendanceApiService
import com.example.tputracking.data.remote.api.AuthApiService
import okhttp3.ConnectionSpec
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

object NetworkModule {

    val BASE_URL: String
        get() = normalizeBaseUrl(BuildConfig.BASE_URL)

    fun normalizeBaseUrl(raw: String): String {
        val stripped = raw.trim()
            .removeSuffix("/api/v1/")
            .removeSuffix("/api/v1")
        return if (stripped.endsWith("/")) stripped else "$stripped/"
    }

    /** Убирает query-строку из логов debug BASIC, чтобы code/state не попали в logcat. */
    internal fun sanitizeLogMessage(message: String): String =
        message.replace(Regex("https?://[^\\s?]+\\?[^\\s]+")) { match ->
            match.value.substringBefore('?') + "?<redacted>"
        }

    fun provideUserPreferences(context: Context): UserPreferences =
        UserPreferences(context)

    fun provideOkHttp(
        sessionStorage: SessionStorage,
        baseUrl: String = BASE_URL,
        isDebug: Boolean = BuildConfig.DEBUG,
        logger: HttpLoggingInterceptor.Logger = HttpLoggingInterceptor.Logger.DEFAULT,
        onSessionInvalidated: (() -> Unit)? = null
    ): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            // Запрещаем редиректы и браузерные cookies на нативном API-клиенте (раздел A2 ТЗ)
            .followRedirects(false)
            .followSslRedirects(false)
            .cookieJar(CookieJar.NO_COOKIES)
            .addInterceptor(
                AuthInterceptor(
                    sessionStorage = sessionStorage,
                    configuredBaseUrl = normalizeBaseUrl(baseUrl),
                    onSessionInvalidated = onSessionInvalidated
                )
            )

        if (isDebug) {
            // Логируем только в debug-сборке, без тел запросов и без query-параметров.
            val logging = HttpLoggingInterceptor { msg ->
                logger.log(sanitizeLogMessage(msg))
            }.apply {
                level = HttpLoggingInterceptor.Level.BASIC
                redactHeader("Authorization")
                redactHeader("Cookie")
                redactHeader("Set-Cookie")
            }
            builder.addInterceptor(logging)
        } else {
            // В release-сборке дополнительно на уровне OkHttp разрешаем только современный TLS 1.2/1.3.
            builder.connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
        }

        return builder.build()
    }

    fun provideRetrofit(
        okHttpClient: OkHttpClient,
        baseUrl: String = BASE_URL
    ): Retrofit {
        return Retrofit.Builder()
            .baseUrl(normalizeBaseUrl(baseUrl))
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
    }

    fun provideAuthApi(retrofit: Retrofit): AuthApiService =
        retrofit.create(AuthApiService::class.java)

    fun provideAttendanceApi(retrofit: Retrofit): AttendanceApiService =
        retrofit.create(AttendanceApiService::class.java)
}
