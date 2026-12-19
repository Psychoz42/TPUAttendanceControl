package com.example.tputracking.presentation.login

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent

object BrowserAuthLauncher {

    const val PRIVACY_POLICY_URL = "https://attendance.red.tpu.ru/privacy"
    const val WEB_PORTAL_URL = "https://attendance.red.tpu.ru/"

    /**
     * Открывает HTTPS URL через AndroidX Custom Tabs, при отсутствии совместимого браузера —
     * через системный ACTION_VIEW. WebView не используется (RFC 8252).
     */
    fun openHttpsUrl(context: Context, url: String): Boolean {
        val uri = Uri.parse(url)
        if (!uri.scheme.equals("https", ignoreCase = true)) return false

        return try {
            val customTabsIntent = CustomTabsIntent.Builder()
                .setShowTitle(true)
                .build()
            customTabsIntent.launchUrl(context, uri)
            true
        } catch (_: Exception) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                true
            } catch (_: Exception) {
                false
            }
        }
    }
}
