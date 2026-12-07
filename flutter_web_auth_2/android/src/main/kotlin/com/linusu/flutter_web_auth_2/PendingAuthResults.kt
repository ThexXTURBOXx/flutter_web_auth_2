package com.linusu.flutter_web_auth_2

import android.content.Context
import android.os.SystemClock

/**
 * Keeps a callback URL that arrived after Android killed the app's process
 * mid-authentication, when no `authenticate` call is left to receive it, until
 * the app takes it with `takePendingResult`.
 */
object PendingAuthResults {
    private const val MAX_AGE_MS = 5 * 60 * 1000L
    private const val PREFERENCES_NAME = "flutter_web_auth_2_pending_results"
    private const val SAVED_AT_SUFFIX = ".savedAt"
    private const val URL_SUFFIX = ".url"

    fun save(context: Context, callbackScheme: String, url: String) {
        context.preferences().edit()
            .putString(callbackScheme + URL_SUFFIX, url)
            .putLong(callbackScheme + SAVED_AT_SUFFIX, SystemClock.elapsedRealtime())
            .commit()
    }

    fun take(context: Context, callbackScheme: String): String? {
        val preferences = context.preferences()
        val url = preferences.getString(callbackScheme + URL_SUFFIX, null) ?: return null
        val age = SystemClock.elapsedRealtime() - preferences.getLong(callbackScheme + SAVED_AT_SUFFIX, 0)
        preferences.edit()
            .remove(callbackScheme + URL_SUFFIX)
            .remove(callbackScheme + SAVED_AT_SUFFIX)
            .commit()
        return url.takeIf { age in 0..MAX_AGE_MS }
    }

    private fun Context.preferences() =
        applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
}
