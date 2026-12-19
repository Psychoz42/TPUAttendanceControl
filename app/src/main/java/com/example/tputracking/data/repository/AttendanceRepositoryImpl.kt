package com.example.tputracking.data.repository

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.map
import com.example.tputracking.data.local.SessionStorage
import com.example.tputracking.data.local.dao.AttendanceDao
import com.example.tputracking.data.local.entity.AttendanceEntity
import com.example.tputracking.data.mapper.toDomain
import com.example.tputracking.data.remote.ApiErrorCode
import com.example.tputracking.data.remote.ApiErrorMessages
import com.example.tputracking.data.remote.api.AttendanceApiService
import com.example.tputracking.data.remote.dto.ScanQrRequest
import com.example.tputracking.data.remote.errorCode
import com.example.tputracking.data.remote.isValidLessonTime
import com.example.tputracking.data.remote.retryAfterSeconds
import com.example.tputracking.domain.model.Attendance
import com.example.tputracking.domain.model.ScanErrorReason
import com.example.tputracking.domain.model.ScanException
import com.example.tputracking.domain.model.ScanResult
import com.example.tputracking.domain.repository.AttendanceRepository
import com.google.gson.JsonParseException
import com.google.gson.stream.MalformedJsonException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class AttendanceRepositoryImpl(
    private val api: AttendanceApiService,
    private val dao: AttendanceDao,
    private val sessionStorage: SessionStorage,
    // Сервер присылает только время занятия (HH:mm), дату берём с устройства
    private val currentDate: () -> String = {
        SimpleDateFormat("dd.MM.yyyy", Locale.forLanguageTag("ru")).format(Date())
    }
) : AttendanceRepository {

    companion object {
        // Сервер выдаёт коды из 16 символов a-z, A-Z, 0-9; в QR только сам код
        private val QR_CODE_FORMAT = Regex("^[A-Za-z0-9]{16}$")
    }

    override suspend fun scanQrCode(qrCode: String): Result<ScanResult> {
        if (!QR_CODE_FORMAT.matches(qrCode)) {
            return Result.failure(
                ScanException(
                    ScanErrorReason.INVALID_FORMAT,
                    "Неверный формат QR. Пожалуйста, попытайтесь снова"
                )
            )
        }

        // Фиксируем активную сессию и accountId ДО сетевого запроса
        val activeCred = sessionStorage.credential.first()
        val activeUser = sessionStorage.user.first()
        if (activeCred == null || activeUser == null || activeUser.accountId.isBlank()) {
            return Result.failure(
                ScanException(
                    ScanErrorReason.UNAUTHORIZED,
                    ApiErrorMessages.scan(ApiErrorCode.UNAUTHORIZED, 0)
                )
            )
        }
        val requestSessionId = activeCred.sessionId
        val requestAccountId = activeUser.accountId

        val response = try {
            api.scanQrCode(ScanQrRequest(qrCode = qrCode))
        } catch (e: CancellationException) {
            throw e
        } catch (_: MalformedJsonException) {
            return Result.failure(
                ScanException(ScanErrorReason.UNCONFIRMED, ApiErrorMessages.SCAN_UNCONFIRMED)
            )
        } catch (_: JsonParseException) {
            return Result.failure(
                ScanException(ScanErrorReason.UNCONFIRMED, ApiErrorMessages.SCAN_UNCONFIRMED)
            )
        } catch (_: IOException) {
            return Result.failure(
                ScanException(ScanErrorReason.UNCONFIRMED, ApiErrorMessages.SCAN_UNCONFIRMED)
            )
        } catch (_: Exception) {
            return Result.failure(
                ScanException(ScanErrorReason.UNCONFIRMED, ApiErrorMessages.SCAN_UNCONFIRMED)
            )
        }

        val body = if (response.isSuccessful) response.body() else null
        val subject = body?.subject?.trim()?.takeIf { it.isNotEmpty() }
        val time = body?.time?.trim()?.takeIf { isValidLessonTime(it) }

        // Успех только при 2xx, success == true, отсутствии кода ошибки, непустом subject и валидном HH:mm time
        if (response.isSuccessful &&
            body?.success == true &&
            body.code == null &&
            subject != null &&
            time != null
        ) {
            // Защита от гонки: если за время запроса пользователь вышел или сменил аккаунт,
            // не пишем отметку в локальный журнал нового пользователя.
            val stillSameSession = sessionStorage.credential.first()?.sessionId == requestSessionId &&
                sessionStorage.user.first()?.accountId == requestAccountId
            if (!stillSameSession) {
                return Result.failure(
                    ScanException(
                        ScanErrorReason.UNAUTHORIZED,
                        ApiErrorMessages.scan(ApiErrorCode.UNAUTHORIZED, 0)
                    )
                )
            }

            val dateTime = "${currentDate()}, $time"
            val savedLocally = try {
                dao.insertIgnore(
                    AttendanceEntity(
                        accountId = requestAccountId,
                        subject = subject,
                        teacher = "",
                        dateTime = dateTime,
                        visited = true
                    )
                )
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Сервер уже подтвердил отметку — не объявляем её неудачной
                false
            }

            return Result.success(
                ScanResult(
                    success = true,
                    subject = subject,
                    time = time,
                    savedLocally = savedLocally
                )
            )
        }

        val code = if (response.isSuccessful) body?.code else response.errorCode()
        val retryAfter = response.retryAfterSeconds()
        return Result.failure(scanException(code, retryAfter, response.code()))
    }

    private fun scanException(
        code: String?,
        retryAfterSeconds: Int,
        httpStatus: Int
    ): ScanException {
        val reason = when (code) {
            ApiErrorCode.INVALID_QR -> ScanErrorReason.INVALID_QR
            ApiErrorCode.UNAUTHORIZED -> ScanErrorReason.UNAUTHORIZED
            ApiErrorCode.FORBIDDEN -> ScanErrorReason.FORBIDDEN
            ApiErrorCode.TOO_MANY_REQUESTS -> ScanErrorReason.RATE_LIMITED
            ApiErrorCode.INVALID_DATA_FORMAT,
            ApiErrorCode.UNKNOWN_USER -> ScanErrorReason.OTHER
            ApiErrorCode.DB_ERROR,
            ApiErrorCode.INTERNAL_ERROR -> ScanErrorReason.UNCONFIRMED
            else -> if (httpStatus >= 500 || httpStatus in 200..299) {
                ScanErrorReason.UNCONFIRMED
            } else {
                ScanErrorReason.OTHER
            }
        }
        return ScanException(
            reason = reason,
            message = ApiErrorMessages.scan(code, retryAfterSeconds),
            retryAfterSeconds = if (reason == ScanErrorReason.RATE_LIMITED) retryAfterSeconds else null
        )
    }

    private fun activeAccountIdFlow(): Flow<String?> =
        sessionStorage.user
            .map { it?.accountId?.takeIf { id -> id.isNotBlank() } }
            .distinctUntilChanged()

    override fun getAttendancePaging(): Flow<PagingData<Attendance>> =
        getAttendancePaging("")

    override fun getAttendancePaging(query: String): Flow<PagingData<Attendance>> {
        val trimmed = query.trim()
        return activeAccountIdFlow().flatMapLatest { accountId ->
            if (accountId == null) {
                flowOf(PagingData.empty())
            } else {
                Pager(
                    config = PagingConfig(pageSize = 20, enablePlaceholders = false),
                    pagingSourceFactory = {
                        if (trimmed.isEmpty()) {
                            dao.getAttendancePaging(accountId)
                        } else {
                            dao.getAttendancePagingFiltered(accountId, trimmed)
                        }
                    }
                ).flow.map { pagingData -> pagingData.map { it.toDomain() } }
            }
        }
    }

    override fun observeAttendanceCount(): Flow<Int> =
        activeAccountIdFlow().flatMapLatest { accountId ->
            if (accountId == null) flowOf(0) else dao.observeCount(accountId)
        }

    override fun observeSubjects(): Flow<List<String>> =
        activeAccountIdFlow().flatMapLatest { accountId ->
            if (accountId == null) flowOf(emptyList()) else dao.observeSubjects(accountId)
        }
}
