package com.example.tputracking.data.remote

import com.example.tputracking.data.remote.dto.ApiErrorDto
import com.google.gson.Gson
import retrofit2.Response

/** Коды ошибок бэкенда, поле `code` в ответе `{"success": false, ...}`. */
object ApiErrorCode {
    const val INVALID_DATA_FORMAT = "INVALID_DATA_FORMAT"
    const val INVALID_GRANT = "INVALID_GRANT"
    const val LOGIN_ERROR = "LOGIN_ERROR"
    const val INVALID_QR = "INVALID_QR"
    const val UNKNOWN_USER = "UNKNOWN_USER"
    const val DB_ERROR = "DB_ERROR"
    const val INTERNAL_ERROR = "INTERNAL_ERROR"
    const val UNAUTHORIZED = "UNAUTHORIZED"
    const val FORBIDDEN = "FORBIDDEN"
    const val TOO_MANY_REQUESTS = "TOO_MANY_REQUESTS"
}

private val gson = Gson()
private val TIME_24H_REGEX = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")
const val DEFAULT_RETRY_AFTER_SECONDS = 60

fun isValidLessonTime(time: String?): Boolean =
    time != null && TIME_24H_REGEX.matches(time.trim())

/**
 * Код ошибки из ответа с HTTP-статусом не 2xx.
 * Тело может оказаться не JSON (например, HTML от прокси при 502), тогда код берётся из статуса.
 */
fun Response<*>.errorCode(): String? {
    val parsed = try {
        errorBody()?.string()?.let { gson.fromJson(it, ApiErrorDto::class.java) }
    } catch (_: Exception) {
        null
    }
    return parsed?.code ?: when (code()) {
        401 -> ApiErrorCode.UNAUTHORIZED
        403 -> ApiErrorCode.FORBIDDEN
        429 -> ApiErrorCode.TOO_MANY_REQUESTS
        else -> null
    }
}

/** Сколько секунд ждать после 429: заголовок Retry-After, без него минута. */
fun Response<*>.retryAfterSeconds(): Int =
    headers()["Retry-After"]?.trim()?.toIntOrNull()?.takeIf { it > 0 }
        ?: DEFAULT_RETRY_AFTER_SECONDS

/** Сообщения пользователю выбираются по коду. Текст `message` сервера английский и только для логов. */
object ApiErrorMessages {

    const val NO_CONNECTION = "Нет соединения с сервером"
    const val SCAN_UNCONFIRMED = "Отметка не подтверждена. Уточните у преподавателя"
    const val SCAN_SAVED_SERVER_ONLY = "Отметка подтверждена сервером, журнал не обновлён"
    const val PROFILE_TEMPORARY_ERROR = "Не удалось проверить профиль. Повторите попытку позже"
    const val AUTH_CANCELLED = "Вход через ТПУ был отменён. Вы можете попробовать снова"
    const val AUTH_PROVIDER_DENIED = "Доступ отклонён при входе через ТПУ"
    const val AUTH_EXPIRED = "Сессия истекла, войдите снова"
    const val LOGOUT_LOCAL_ONLY = "Вы вышли на этом устройстве, но серверный отзыв сессии временно недоступен"

    fun login(code: String?, retryAfterSeconds: Int): String = when (code) {
        ApiErrorCode.LOGIN_ERROR -> "Неправильная почта или пароль"
        ApiErrorCode.TOO_MANY_REQUESTS ->
            "Слишком много попыток входа. Подождите $retryAfterSeconds с"
        ApiErrorCode.INVALID_DATA_FORMAT -> "Не удалось отправить данные. Обновите приложение"
        else -> "Сервер временно недоступен. Попробуйте позже"
    }

    fun exchange(code: String?, retryAfterSeconds: Int): String = when (code) {
        ApiErrorCode.INVALID_GRANT -> "Код входа недействителен или истёк. Начните вход заново"
        ApiErrorCode.INVALID_DATA_FORMAT -> "Некорректный формат запроса входа. Попробуйте ещё раз"
        ApiErrorCode.TOO_MANY_REQUESTS ->
            "Слишком много попыток входа. Подождите $retryAfterSeconds с"
        else -> "Не удалось завершить вход через ТПУ. Попробуйте позже"
    }

    fun scan(code: String?, retryAfterSeconds: Int): String = when (code) {
        ApiErrorCode.INVALID_QR ->
            "QR-код устарел или занятие уже закрыто. Наведите камеру на актуальный код"
        ApiErrorCode.UNKNOWN_USER ->
            "Ваша учётная запись не распознана сервером. Обратитесь к преподавателю или в поддержку"
        ApiErrorCode.UNAUTHORIZED -> "Сессия истекла. Войдите снова"
        ApiErrorCode.FORBIDDEN ->
            "У вашей учётной записи нет допуска к отметке посещений"
        ApiErrorCode.TOO_MANY_REQUESTS ->
            "Слишком много попыток. Подождите $retryAfterSeconds с"
        ApiErrorCode.INVALID_DATA_FORMAT ->
            "Некорректный формат запроса сканирования. Попробуйте ещё раз"
        ApiErrorCode.DB_ERROR,
        ApiErrorCode.INTERNAL_ERROR -> SCAN_UNCONFIRMED
        else -> SCAN_UNCONFIRMED
    }
}
