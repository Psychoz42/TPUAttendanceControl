import java.net.URI
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

fun normalizeOriginUrl(raw: String): String {
    val stripped = raw.trim()
        .removeSuffix("/api/v1/")
        .removeSuffix("/api/v1")
    return if (stripped.endsWith("/")) stripped else "$stripped/"
}

// Адрес сервера задаётся при сборке: -Ptpu.debugBaseUrl=... / -Ptpu.releaseBaseUrl=...
// Retrofit использует абсолютные пути /api/v1/..., поэтому передаём origin с завершающим /.
val debugBaseUrl = normalizeOriginUrl(
    providers.gradleProperty("tpu.debugBaseUrl")
        .getOrElse("https://attendance.red.tpu.ru/")
)
val releaseBaseUrl = normalizeOriginUrl(
    providers.gradleProperty("tpu.releaseBaseUrl")
        .getOrElse("https://attendance.red.tpu.ru/")
)
val debugLegacyLoginEnabled = providers.gradleProperty("tpu.legacyLoginEnabled")
    .map { it.toBoolean() }
    .getOrElse(true)
val releaseAuthHost = runCatching { URI(releaseBaseUrl).host }
    .getOrNull()
    .takeUnless { it.isNullOrBlank() }
    ?: "attendance.red.tpu.ru"

// Ключ подписи release читается из keystore.properties (в git не попадает).
// Без файла assembleRelease собирает неподписанный APK.
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}

android {
    namespace = "com.example.tputracking"
    compileSdk = 36

    defaultConfig {
        applicationId = "ru.tpu.attendance"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        manifestPlaceholders["authCallbackHost"] = releaseAuthHost
    }

    signingConfigs {
        if (keystorePropertiesFile.exists()) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        // String.valueOf делает поле не константой компиляции: иначе Kotlin встраивает адрес
        // в вызывающий код, и инкрементальная сборка после смены -P может оставить старый адрес
        debug {
            buildConfigField("String", "BASE_URL", "String.valueOf(\"$debugBaseUrl\")")
            buildConfigField("boolean", "LEGACY_LOGIN_ENABLED", "Boolean.parseBoolean(\"$debugLegacyLoginEnabled\")")
        }
        release {
            buildConfigField("String", "BASE_URL", "String.valueOf(\"$releaseBaseUrl\")")
            // В штатной release-сборке включён только браузерный вход ТПУ (без автоотката на legacy)
            buildConfigField("boolean", "LEGACY_LOGIN_ENABLED", "false")
            signingConfigs.findByName("release")?.let { signingConfig = it }
            // R8: обфускация и вырезание неиспользуемого кода усложняют реверс-инжиниринг APK
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.15"
    }
}

dependencies {
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.core.ktx)
    implementation(libs.material)

    testImplementation(libs.junit)
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")

    implementation("androidx.browser:browser:1.8.0")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.1")

    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.animation:animation:1.7.0")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.navigation:navigation-compose:2.7.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-gson:2.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")

    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    implementation("androidx.room:room-paging:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("androidx.paging:paging-runtime-ktx:3.3.2")
    implementation("androidx.paging:paging-compose:3.3.2")
}
