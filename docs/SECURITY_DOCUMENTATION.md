# Техническая документация и аудит безопасности Android-приложения TPUTracking

Документ систематизирует результаты анализа архитектуры, сетевой и локальной безопасности, реализованных механизмов защиты, тестовых сценариев и итоговой оценки защищённости мобильного приложения **TPUTracking** (`com.example.tputracking`, `minSdk = 24`, `targetSdk = 36`).

---

## 1. Архитектура приложения и модель угроз

### 1.1. Архитектура
Приложение построено по слоистой архитектуре (Clean Architecture + MVVM) с ручным контейнером зависимостей (`AppDataContainer`, `NetworkModule`):

- **`presentation`** (Jetpack Compose, ViewModel, Navigation Compose):
  - `SplashViewModel` — проверка валидности локальной сессии при запуске и отслеживание статуса `sessionActive`.
  - `LoginScreen` / `LoginViewModel` — валидация корпоративной почты `@tpu.ru`, ввод пароля, обработка ошибок входа и истёкшей сессии.
  - `HomeScreen` / `HomeViewModel` — отображение профиля студента, последних посещений, кнопка явного выхода (`logout`).
  - `QRScannerScreen` / `QRScannerViewModel` / `QrCodeAnalyzer` — CameraX + ML Kit для считывания QR-кода занятия.
  - `HistoryScreen` / `HistoryViewModel` — постраничная локальная история посещений (Paging 3 + Room).
- **`domain`**: модели (`User`, `Attendance`, `AuthResult`, `ScanResult`, `ScanErrorReason`, `ScanException`) и интерфейсы репозиториев (`AuthRepository`, `AttendanceRepository`).
- **`data`**:
  - **Сеть**: Retrofit 2 + OkHttp 4 + Gson (`AuthApiService`, `AttendanceApiService`, `AuthInterceptor`, `ApiErrors`).
  - **Локальное хранилище**: Jetpack DataStore (`UserPreferences` / `SessionStorage`) с шифрованием `CryptoManager` (AES-256-GCM + Android Keystore) и база данных Room (`AppDatabase`, `AttendanceDao`, `AttendanceEntity`).

### 1.2. Модель потенциальных угроз и меры противодействия

| № | Угроза | Вектор атаки | Реализованная мера защиты |
|---|--------|--------------|---------------------------|
| T1 | Перехват пароля или JWT в сети (MITM) | Незашифрованный HTTP, подменный пользовательский CA в открытом Wi-Fi | `cleartextTrafficPermitted="false"`, доверие только системным CA (`network_security_config.xml`), принудительный `ConnectionSpec.MODERN_TLS` в release (`NetworkModule.kt`) |
| T2 | Извлечение токена/профиля с устройства | Доступ к файлам приложения (root, физический дамп) | Шифрование профиля и JWT ключом из Android Keystore (`AES-256-GCM`, `CryptoManager.kt`), раздельное хранение токена и профиля |
| T3 | Утечка данных через резервные копии Android | Google Auto Backup / ADB backup / перенос устройства (D2D) | `android:allowBackup="false"`, полный запрет в `backup_rules.xml` и `data_extraction_rules.xml` |
| T4 | Просмотр чужих данных на общем устройстве | Смена пользователя без очистки кэша / явный выход | `logout()` удаляет DataStore и Room-историю; при входе другого `username` таблица `attendance` очищается (`AuthRepositoryImpl.kt`) |
| T5 | Утечка секретов в системные журналы (logcat) | Логирование HTTP-тел/заголовков, `toString()` data-классов, отладочные `Log.*` | `HttpLoggingInterceptor` отключён в release, в debug — `Level.BASIC` + `redactHeader`; `toString()` скрывает пароль в `LoginUiState` и `LoginRequest`; R8 вырезает `Log.v/d/i` |
| T6 | Перехват пароля экранной клавиатурой / в памяти | Словарь автодополнения IME, хранение пароля в ViewModel | `PasswordVisualTransformation`, `KeyboardType.Password`, `autoCorrectEnabled = false`, очистка пароля после входа и в `onCleared()` |
| T7 | Доступ неавторизованных ролей / просроченных сессий | Вход преподавателем в студенческий клиент, использование истёкшего JWT | Проверка `role == "student"` до сохранения сессии, проверка `exp` в `JwtExpiry`, сброс токена при HTTP 401 в `AuthInterceptor` |
| T8 | Исчерпание rate-limit сервера сканером | Многократная отправка устаревшего QR на каждом кадре камеры | Валидация формата QR до запроса (`^[A-Za-z0-9]{16}$`), дедупликация `lastRejectedCode` в `QRScannerViewModel`, обработка `429` и `Retry-After` |
| T9 | Обратная разработка (реверс-инжиниринг) APK | Декомпиляция release-сборки | R8 (`isMinifyEnabled = true`, `isShrinkResources = true`), скрытие имён исходников (`-renamesourcefileattribute SourceFile`) |

---

## 2. Реестр защищаемых пользовательских данных и требования безопасности

### 2.1. Перечень обрабатываемых данных

| Данные | Категория | Место обработки / хранения | Защита | Срок жизни |
|--------|-----------|----------------------------|--------|------------|
| Пароль (`password`) | Критичные учётные данные | Только RAM (`LoginUiState`, `LoginRequest`), HTTPS-запрос `/api/v1/auth/login` | Не сохраняется на диск, маскируется в UI и `toString()`, очищается после успешного входа и в `onCleared()` | Только на время выполнения запроса входа |
| JWT-токен (`token`) | Секрет сессии | DataStore (`token_encrypted`), заголовок `Authorization: Bearer` | Шифрование AES-256-GCM (Android Keystore), не попадает в UI-модель `User`, не логируется | До истечения `exp`, ответа `401` или явного `logout()` |
| Профиль (`username`, `fullName`, `email`, `group`, `role`) | Персональные данные (ПДн) | DataStore (`user_encrypted`), UI (`HomeUiState`) | Шифрование AES-256-GCM (Android Keystore), исключение из бэкапов | До явного `logout()` или переустановки |
| История посещений (`subject`, `dateTime`, `visited`) | Пользовательские данные | SQLite / Room (`attendance_database`) | Исключена из бэкапов, очищается при `logout()` и при смене `username` | До `logout()` или смены пользователя |
| QR-код занятия (`qrCode`) | Временный одноразовый код (~10 с) | RAM (`QrCodeAnalyzer` → `AttendanceRepositoryImpl`) | Клиентская проверка формата, передача по HTTPS с Bearer-токеном, не сохраняется на диск | Время одного сканирования |

### 2.2. Требования к хранению и передаче
1. Все сетевые обмены в release-сборке выполняются исключительно по **HTTPS (TLS 1.2 / TLS 1.3)** с проверкой сертификатов по системному хранилищу CA.
2. Пароль пользователя никогда не сохраняется на постоянном носителе и не записывается в журналы.
3. Токен и профиль пользователя хранятся в зашифрованном виде (`AES-256-GCM`) с ключом в `AndroidKeyStore`.
4. Данные приложения полностью исключены из облачного резервного копирования и переноса между устройствами.
5. Секретные заголовки (`Authorization`, `Cookie`, `Set-Cookie`), пароли и тела запросов не попадают в logcat.
6. При выходе из аккаунта или смене пользователя все локальные данные предыдущей сессии удаляются.

---

## 3. Сетевая безопасность

### 3.1. Сетевое взаимодействие с серверной частью
- Используются два эндпоинта API:
  - `POST /api/v1/auth/login` (`AuthApiService.kt`) — отправка `LoginRequest(email, password)`, получение профиля и JWT.
  - `POST /api/v1/attendance/scan` (`AttendanceApiService.kt`) — отправка `ScanQrRequest(qrCode)` с заголовком `Authorization: Bearer <token>`.
- `AuthInterceptor` (`data/remote/AuthInterceptor.kt`) добавляет `Authorization: Bearer` **строго** для путей `/api/v1/attendance/`. На `/api/v1/auth/login` и любые иные маршруты токен не отправляется.
- `BASE_URL` задаётся на этапе сборки через Gradle-свойства `-Ptpu.debugBaseUrl` / `-Ptpu.releaseBaseUrl` (`app/build.gradle.kts`) с использованием `String.valueOf(...)`, чтобы компилятор Kotlin не инлайнил устаревший URL при инкрементальных сборках.

### 3.2. Конфигурация HTTPS, TLS и проверка SSL-сертификатов
- **Release-политика (`app/src/main/res/xml/network_security_config.xml`)**:
  - `cleartextTrafficPermitted="false"` — запрет незашифрованного HTTP для всех доменов.
  - `<trust-anchors><certificates src="system" /></trust-anchors>` — приложение доверяет **только системным центрам сертификации (CA)**; пользовательские сертификаты (`user`) не принимаются, что блокирует типовые MITM-прокси на устройстве.
- **Debug-политика (`app/src/debug/res/xml/network_security_config.xml`)**:
  - Разрешает `cleartextTrafficPermitted="true"` только в debug-сборке для локального тестового сервера (`http://10.0.2.2:8080`), сохраняя доверие только системным CA.
- **Защита на уровне OkHttp (`di/NetworkModule.kt`)**:
  - В release-сборке дополнительно задаётся `connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))`, что принудительно ограничивает соединения современными версиями TLS (1.2 / 1.3) и современными наборами шифров, отклоняя cleartext HTTP даже при изменении XML-конфигурации.
  - Установлены ограниченные таймауты: `connect = 15 с`, `read = 20 с`, `write = 20 с`.

### 3.3. Обработка сетевых ошибок и offline-поведение
Реализовано в `ApiErrors.kt`, `AuthRepositoryImpl.kt` и `AttendanceRepositoryImpl.kt`:
- Отсутствие сети / обрыв соединения (`IOException`) → единое локализованное сообщение `«Нет соединения с сервером»` **без** раскрытия хостов, IP-адресов и стектрейсов.
- Некорректный ответ прокси (например, HTML-страница 502 Bad Gateway, `MalformedJsonException`, `JsonParseException`) → безопасный fallback по HTTP-коду (`401`, `403`, `429`) или общее сообщение о недоступности сервера.
- Ограничение частоты запросов (`HTTP 429` / `TOO_MANY_REQUESTS`) → чтение заголовка `Retry-After` (по умолчанию 60 с) и отображение времени ожидания.
- Коды ошибок бэкенда (`LOGIN_ERROR`, `INVALID_QR`, `UNKNOWN_USER`, `UNAUTHORIZED`, `FORBIDDEN`, `DB_ERROR`, `INTERNAL_ERROR`, `INVALID_DATA_FORMAT`) мапятся на понятные русскоязычные сообщения; английское поле `message` от сервера пользователю не показывается.

---

## 4. Локальная безопасность, криптография и управление сессией

### 4.1. Локальное хранение профиля и миграция (`UserPreferences.kt`)
- Профиль (`KEY_USER_ENCRYPTED`) и токен (`KEY_TOKEN_ENCRYPTED`) хранятся в Jetpack DataStore (`user_prefs`) раздельно и в зашифрованном виде.
- Разделение ключей гарантирует, что JWT-токен не попадает в UI-модель `User`, а при истечении сессии (`clearToken()`) профиль сохраняется для подстановки email и сохранения локальной истории до повторного входа того же пользователя.
- Реализована миграция `EncryptLegacyUserMigration`: при наличии старых открытых ключей (`username`, `full_name`, `email`, `group`) профиль шифруется, а открытые ключи удаляются.
- Запись профиля и токена при входе выполняется атомарно в одном вызове `dataStore.edit { ... }` (`saveSession`), что исключает состояние «половинной сессии».

### 4.2. Алгоритм AES-256-GCM и Android Keystore (`CryptoManager.kt`)
- **Алгоритм**: `AES/GCM/NoPadding`, длина ключа — **256 бит**, длина тега аутентификации — **128 бит** (16 байт), длина случайного вектора инициализации (IV) — **96 бит** (12 байт).
- **Формат хранения**: `Base64( IV [12 байт] || Шифротекст || GCM-тег [16 байт] )`.
- **Целостность**: при дешифровании проверяется минимальная длина декодированного массива (`>= 28 байт`), затем GCM автоматически верифицирует 128-битный тег; при повреждении или подмене хотя бы одного бита `decrypt()` безопасно возвращает `null`.
- **Android Keystore**:
  - Алиас ключа: `tputracking_user_data_key` в провайдере `AndroidKeyStore`.
  - Параметры `KeyGenParameterSpec`: `PURPOSE_ENCRYPT | PURPOSE_DECRYPT`, `BLOCK_MODE_GCM`, `ENCRYPTION_PADDING_NONE`, `keySize = 256`, `setRandomizedEncryptionRequired(true)`.
  - Метод `getOrCreateKey()` синхронизирован (`@Synchronized`), что исключает состояние гонки при одновременном чтении `user` и `token` на первом запуске.
  - Ключ не покидает аппаратный/системный Keystore, поэтому скопированный файл DataStore без устройства не поддаётся расшифровке.

### 4.3. Исключение из резервного копирования Android
- `AndroidManifest.xml`: `android:allowBackup="false"`.
- `app/src/main/res/xml/backup_rules.xml` (Android 11 и ниже): `<exclude>` для `root`, `file`, `database`, `sharedpref`, `external`.
- `app/src/main/res/xml/data_extraction_rules.xml` (Android 12+): аналогичные `<exclude>` для секций `<cloud-backup>` и `<device-transfer>`.

### 4.4. Сессии, выход из аккаунта и локальная история
- **Первый запуск (`SplashViewModel` → `AuthRepositoryImpl.isLoggedIn`)**: проверяется наличие профиля и токена, а также срок `exp` через `JwtExpiry.isExpired()`. Если токен просрочен — вызывается `clearToken()`, пользователь направляется на экран входа с подстановкой его email.
- **Ответ HTTP 401 (`AuthInterceptor` → `AppNavGraph`)**: сбрасывается только токен, поток `sessionActive` переходит в `false`, и `AppNavGraph` автоматически возвращает пользователя на `Graph.AUTH` с полной очисткой back stack (`popUpTo(navController.graph.id) { inclusive = true }`).
- **Явный выход (`HomeScreen` → `HomeViewModel.logout()` → `AuthRepositoryImpl.logout()`)**: после подтверждения в диалоге вызываются `userPreferences.clear()` и `attendanceDao.clearAll()` — удаляются профиль, токен и вся локальная история посещений.
- **Смена пользователя на одном устройстве**: при успешном входе нового пользователя (`previousUser?.username != user.username`) таблица `attendance` очищается перед сохранением новой сессии.

### 4.5. Защита ввода пароля и взаимодействие с клавиатурой
- В `LoginScreen.kt` поле пароля использует `PasswordVisualTransformation()` и `KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false)` (на email также отключена автокоррекция), что запрещает клавиатуре запоминать вводимые символы и предлагать подсказки.
- В `LoginViewModel.kt` пароль очищается из `LoginUiState` сразу после успешного входа (`password = ""`) и при уничтожении ViewModel (`onCleared()`).
- В `LoginUiState.kt` и `LoginRequest.kt` переопределён `toString()` с заменой значения на `password=***`.

---

## 5. Журналирование, манифест и защита сборки

### 5.1. Системные журналы (logcat)
- В кодовой базе `app/src/main/java` отсутствуют вызовы `android.util.Log.*`, `println` и `printStackTrace()`.
- `HttpLoggingInterceptor` подключается **только** в debug-сборке с уровнем `Level.BASIC` (без тел запросов и ответов) и редактированием заголовков `Authorization`, `Cookie`, `Set-Cookie`.
- В `app/proguard-rules.pro` настроено удаление вызовов `Log.v`, `Log.d`, `Log.i` из release-байткода (`-assumenosideeffects`).

### 5.2. Анализ `AndroidManifest.xml`
- **Разрешения**: только минимально необходимые — `INTERNET` и `CAMERA` (с `<uses-feature android:name="android.hardware.camera" android:required="false" />`).
- **Экспортируемые компоненты**: единственная `MainActivity` с `android:exported="true"` исключительно для системного `MAIN/LAUNCHER` intent-фильтра. Сервисы, BroadcastReceiver и ContentProvider отсутствуют.
- **Защита сборки**: в `release` включены `isMinifyEnabled = true`, `isShrinkResources = true`, подпись из `keystore.properties` (исключён из Git в `.gitignore`).

---

## 6. Тестовые сценарии и результаты проверки

Из-за отсутствия развёрнутого live-бэкенда проверка сетевых, криптографических, авторизационных и UI-сценариев автоматизирована с использованием **JUnit 4**, **OkHttp MockWebServer** и **kotlinx-coroutines-test** (`app/src/test`), а интеграционные сценарии с живым сервером подготовлены в `app/src/androidTest/java/com/example/tputracking/BackendE2ETest.kt`.

| Набор тестов | Файл | Проверяемые механизмы |
|--------------|------|-----------------------|
| Криптография AES-256-GCM | `CryptoManagerTest.kt` | Шифрование/дешифрование UTF-8 и кириллицы, уникальность случайного 12-байтового IV, обнаружение подмены шифротекста по GCM-тегу, отказ при неверном ключе, защита от усечённого/битого Base64 |
| Срок жизни JWT | `JwtExpiryTest.kt` | Валидный будущий `exp`, истёкший `exp`, граничное время `exp == now`, отсутствие `exp` и некорректный формат JWT |
| Авторизационный перехватчик | `AuthInterceptorTest.kt` | Подстановка `Bearer` только на `/api/v1/attendance/...`, отсутствие утечки токена на `/api/v1/auth/login` и другие пути, сброс токена при 401 с сохранением профиля, сохранение токена при 500 |
| Сетевая безопасность и логи | `NetworkSecurityTest.kt` | `ConnectionSpec.MODERN_TLS` и блокировка HTTP в release-клиенте, отсутствие `HttpLoggingInterceptor` в release, отсутствие пароля/JWT/Cookie в debug-логах, проверка таймаутов |
| Авторизация, сессии и выход | `AuthRepositoryImplTest.kt` | Успешный вход студента, блокировка роли `teacher`, обработка `LOGIN_ERROR` / `429 Retry-After` / `502 HTML` / `IOException`, неполные данные, `logout()` с очисткой Room, истечение JWT, очистка чужой истории при смене аккаунта |
| Сканирование QR и ошибки API | `AttendanceRepositoryImplTest.kt` | Успешное сохранение занятия, дедупликация повторного скана, валидация 16-символьного формата QR, обработка `INVALID_QR`, `401`, `403`, `429`, `502`, сетевых сбоев |
| Экран входа | `LoginViewModelTest.kt` | Валидация `@tpu.ru` и пароля, сохранение пробелов в пароле, очистка пароля после входа, подстановка email истёкшей сессии, маскировка `password=***` в `toString()` |
| QR-сканер | `QRScannerViewModelTest.kt` | Дедупликация отклонённого `INVALID_QR` (защита от исчерпания rate-limit), реакция на `UNAUTHORIZED`, обработка сетевой ошибки и `resetScanner()` |

**Результат автоматического прогона (`./gradlew testDebugUnitTest compileDebugAndroidTestKotlin assembleDebug`)**:
- Пройдено **47 из 47** модульных тестов (`0` падений, `0` ошибок): `CryptoManagerTest` (6), `JwtExpiryTest` (4), `AuthInterceptorTest` (5), `NetworkSecurityTest` (3), `AttendanceRepositoryImplTest` (11), `AuthRepositoryImplTest` (10), `LoginViewModelTest` (4), `QRScannerViewModelTest` (3), `ExampleUnitTest` (1).
- `assembleDebug` и компиляция `androidTest` (`BackendE2ETest.kt`) завершились успешно (`BUILD SUCCESSFUL`).

---

## 7. Итоговая оценка состояния безопасности

### 7.1. Систематизация результатов
- **Сетевой контур — высокий уровень защиты**: запрет cleartext HTTP и пользовательских CA в release, принудительный `ConnectionSpec.MODERN_TLS`, строгая область передачи Bearer-токена, безопасная обработка ошибок без утечки технических деталей.
- **Локальный контур — высокий уровень защиты**: AES-256-GCM с ключами в Android Keystore, атомарное сохранение и раздельное хранение токена/профиля, полный запрет Android Backup / Device Transfer, корректная очистка при выходе и смене пользователя.
- **UI, логирование и сборка — высокий уровень защиты**: защита ввода пароля и клавиатуры, очистка пароля из памяти, маскировка секретов в `toString()` и логах, R8-обфускация, минимальные разрешения манифеста.

### 7.2. Остаточные риски и рекомендации перед промышленным запуском
1. **Боевой домен (обязательно перед релизом)**: в `app/build.gradle.kts` для `release` по умолчанию указана заглушка `https://REPLACE-ME.invalid`. При релизной сборке необходимо передавать реальный HTTPS-адрес через `-Ptpu.releaseBaseUrl=https://<domain>`.
2. **Финальный E2E-прогон с живым сервером**: после развёртывания бэкенда выполнить инструментальный набор `BackendE2ETest.kt` на эмуляторе/устройстве.
3. **Серверный отзыв JWT при выходе**: текущий контракт бэкенда не содержит endpoint `logout`/blacklist, поэтому после выхода токен удаляется локально, но формально остаётся валидным до истечения `exp`. Рекомендуется ограничить TTL токена на сервере или добавить отзыв токенов.
4. **Шифрование Room-базы (низкий риск)**: таблица `attendance` содержит только названия предметов и даты (без паролей, токенов и ФИО), исключена из бэкапов и очищается при выходе/смене аккаунта. При ужесточении требований к ПДн возможно подключение SQLCipher.
5. **Опциональное усиление**: после фиксации боевого домена и удостоверяющего центра рассмотреть добавление `pin-set` (Certificate Pinning) с резервным пином и `WindowManager.LayoutParams.FLAG_SECURE` на экране входа (если не требуется снятие скриншотов).
