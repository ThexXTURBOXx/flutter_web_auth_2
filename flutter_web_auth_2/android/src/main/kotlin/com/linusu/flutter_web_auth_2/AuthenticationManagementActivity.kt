package com.linusu.flutter_web_auth_2

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.browser.auth.AuthTabIntent
import androidx.browser.auth.AuthTabIntent.AuthResult
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent

@SuppressLint("UnsafeOptInUsageError", "UnsafeOptInUsageWarning")
class AuthenticationManagementActivity : ComponentActivity() {
    companion object {
        const val KEY_AUTH_STARTED: String = "authStarted"
        const val KEY_AUTH_URI: String = "authUri"
        const val KEY_AUTH_OPTION_INTENT_FLAGS: String = "authOptionsIntentFlags"
        const val KEY_AUTH_OPTION_TARGET_PACKAGE: String = "authOptionsTargetPackage"
        const val KEY_AUTH_OPTION_PREFER_EPHEMERAL: String = "authOptionsPreferEphemeral"
        const val KEY_AUTH_OPTION_PREFER_AUTH_TABS: String = "authOptionsPreferAuthTabs"
        const val KEY_AUTH_OPTION_AUTH_TABS_TIMEOUT: String = "authOptionsAuthTabsTimeout"
        const val KEY_AUTH_CALLBACK_SCHEME: String = "authCallbackScheme"
        const val KEY_AUTH_CALLBACK_HOST: String = "authCallbackHost"
        const val KEY_AUTH_CALLBACK_PATH: String = "authCallbackPath"
        const val KEY_AUTH_FALLBACK_STARTED: String = "authFallbackStarted"
        const val KEY_AUTH_LAUNCHED_AT: String = "authLaunchedAt"

        @Volatile
        var authTaskId: Int = -1

        fun createResponseHandlingIntent(context: Context): Intent {
            val intent = Intent(context, AuthenticationManagementActivity::class.java)
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            return intent
        }
    }

    private var authStarted: Boolean = false
    private var hasValidState: Boolean = false
    private lateinit var authenticationUri: Uri
    private var intentFlags: Int = 0
    private var targetPackage: String? = null
    private var preferEphemeral: Boolean = false
    private var preferAuthTabs: Boolean = true
    private lateinit var callbackScheme: String
    private var callbackHost: String? = null
    private var callbackPath: String? = null
    private var fallbackStarted: Boolean = false
    private var launchedAt: Long = 0
    private var authTabsTimeout: Int = 1000

    private lateinit var authLauncher: ActivityResultLauncher<Intent>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Register the activity result launcher
        authLauncher = AuthTabIntent.registerActivityResultLauncher(this, this::handleAuthResult)

        if (savedInstanceState == null) {
            extractState(intent.extras)
        } else {
            extractState(savedInstanceState)
        }
    }

    private fun handleAuthResult(result: AuthResult) {
        val callback = FlutterWebAuth2Plugin.callbacks[callbackScheme]
        if (callback == null) {
            // The app's process was killed during authentication, so the
            // `authenticate` call that awaited this result no longer exists.
            val uri = result.resultUri
            if (result.resultCode == AuthTabIntent.RESULT_OK && uri != null) {
                Log.w(LOG_TAG, "Keeping an Auth Tab result that arrived after process death")
                PendingAuthResults.save(this, callbackScheme, uri.toString())
            }
            finish()
            return
        }

        val elapsedSinceLaunch = SystemClock.elapsedRealtime() - launchedAt
        val authTabRefused = when (result.resultCode) {
            AuthTabIntent.RESULT_VERIFICATION_FAILED,
            AuthTabIntent.RESULT_VERIFICATION_TIMED_OUT,
            AuthTabIntent.RESULT_UNKNOWN_CODE -> true

            // Some Auth Tab implementations report verification failures as
            // an immediate cancellation instead of a dedicated result code.
            AuthTabIntent.RESULT_CANCELED -> elapsedSinceLaunch < authTabsTimeout

            else -> false
        }
        if (authTabRefused && !fallbackStarted) {
            Log.w(
                LOG_TAG,
                "Auth Tab returned code ${result.resultCode} " +
                    "${elapsedSinceLaunch}ms after launch; retrying with a regular Custom Tab"
            )
            fallbackStarted = true
            authStarted = false
            return
        }

        when (result.resultCode) {
            AuthTabIntent.RESULT_OK -> {
                val uri = result.resultUri
                if (uri != null) {
                    callback.success(uri.toString())
                } else {
                    callback.error("FAILED", "Authentication returned no URI", null)
                }
            }

            AuthTabIntent.RESULT_CANCELED -> {
                callback.error("CANCELED", "User canceled authentication", null)
            }

            AuthTabIntent.RESULT_VERIFICATION_FAILED -> {
                callback.error("AUTH_TAB_VERIFICATION_FAILED", "Auth Tab redirect verification failed", null)
            }

            AuthTabIntent.RESULT_VERIFICATION_TIMED_OUT -> {
                callback.error("AUTH_TAB_VERIFICATION_TIMED_OUT", "Auth Tab redirect verification timed out", null)
            }

            AuthTabIntent.RESULT_UNKNOWN_CODE -> {
                callback.error("AUTH_TAB_FAILED", "Auth Tab returned an unknown result", null)
            }

            else -> {
                callback.error("FAILED", "Authentication failed with code: ${result.resultCode}", null)
            }
        }

        FlutterWebAuth2Plugin.callbacks.remove(callbackScheme)
        finish()
    }

    override fun onResume() {
        super.onResume()

        // If we couldn't restore a valid authentication state (e.g. the app process was
        // killed while the user was completing authentication in an external browser),
        // extractState() has already finished this activity. Bail out here instead of
        // touching the not-yet-initialized fields below.
        if (!hasValidState) {
            return
        }

        if (!authStarted) {

            val useAuthTabs = !fallbackStarted && shouldUseAuthTabs()
            val intentBuilder = if (useAuthTabs) {
                Log.d(LOG_TAG, "Using AuthTabIntent")
                AuthTabBuilderWrapper(AuthTabIntent.Builder())
            } else {
                Log.d(LOG_TAG, "Using CustomTabsIntent")
                CtBuilderWrapper(CustomTabsIntent.Builder())
            }

            // Set ephemeral browsing if requested and supported
            if (preferEphemeral) {
                try {
                    intentBuilder.setEphemeralBrowsingEnabled(true)
                    Log.d(LOG_TAG, "Ephemeral browsing enabled")
                } catch (e: Exception) {
                    Log.w(LOG_TAG, "Failed to enable ephemeral browsing: ${e.message}")
                }
            }

            val intent = intentBuilder.build()

            intent.intent.addFlags(intentFlags)
            if (targetPackage != null) {
                intent.intent.setPackage(targetPackage)
            }

            if (useAuthTabs) {
                launchedAt = SystemClock.elapsedRealtime()
            }
            authTaskId = taskId

            try {
                if (callbackScheme == "https" && callbackHost != null && callbackPath != null) {
                    Log.d(LOG_TAG, "Using https host and path: $callbackHost, $callbackPath")
                    intent.launch(this, authLauncher, authenticationUri, callbackHost!!, callbackPath!!)
                } else {
                    Log.d(LOG_TAG, "Using custom scheme: $callbackScheme")
                    intent.launch(this, authLauncher, authenticationUri, callbackScheme)
                }
            } catch (e: android.content.ActivityNotFoundException){
                Log.e(LOG_TAG, "Failed to start authentication. No browser available (Activity not found)")
                val callback = FlutterWebAuth2Plugin.callbacks[callbackScheme]
                callback?.error("NO_BROWSER", "No valid browser available for authentication.", e.message)
                FlutterWebAuth2Plugin.callbacks.remove(callbackScheme)
                finish()
            } catch (e: SecurityException) {
                // Some apps register themselves as browsers but do not export their
                // intent-handling activity; launching the tab then throws instead of
                // ActivityNotFoundException. Fail the attempt like the no-browser case
                // rather than crashing the host app.
                Log.e(LOG_TAG, "Failed to start authentication. Most likely, the selected browser activity is not exported (SecurityException)")
                val callback = FlutterWebAuth2Plugin.callbacks[callbackScheme]
                callback?.error("SECURITY_EXCEPTION", "Selected browser cannot be accessed for authentication.", e.message)
                FlutterWebAuth2Plugin.callbacks.remove(callbackScheme)
                finish()
            }

            authStarted = true
            return
        }
        /* If the authentication was already started and we've returned here, the user either
         * completed or cancelled authentication.
         * Either way we want to return to our original flutter activity, so just finish here
         */
        finish()
    }

    fun shouldUseAuthTabs(): Boolean {
        if (!preferAuthTabs) {
            Log.d(LOG_TAG, "Auth Tabs disabled by caller; using CustomTabsIntent")
            return false
        }
        val provider = targetPackage ?: return false
        if (!CustomTabsClient.isAuthTabSupported(this, provider)) {
            Log.d(LOG_TAG, "Auth Tabs unsupported by $provider; using CustomTabsIntent")
            return false
        }

        if (!preferEphemeral) return true
        val packageMajorVersion = getInstalledVersion(provider)?.substringBefore(".")?.toIntOrNull() ?: 0
        Log.d(LOG_TAG, "Chosen package: $provider with version: $packageMajorVersion")

        val chromePackages = setOf(
            PackageNames.CHROME_STABLE,
            PackageNames.CHROME_BETA,
            PackageNames.CHROME_DEV,
        )

        if (chromePackages.contains(provider)) {
            return packageMajorVersion >= 141
        } else if (provider == PackageNames.MICROSOFT_EDGE) {
            return packageMajorVersion >= 141
        } else if (provider == PackageNames.SAMSUNG_INTERNET) {
            return packageMajorVersion >= 28
        } else if (provider == PackageNames.FIREFOX) {
            return packageMajorVersion >= 143
        }

        return true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_AUTH_STARTED, authStarted)
        outState.putParcelable(KEY_AUTH_URI, authenticationUri)
        outState.putInt(KEY_AUTH_OPTION_INTENT_FLAGS, intentFlags)
        outState.putString(KEY_AUTH_OPTION_TARGET_PACKAGE, targetPackage)
        outState.putBoolean(KEY_AUTH_OPTION_PREFER_EPHEMERAL, preferEphemeral)
        outState.putBoolean(KEY_AUTH_OPTION_PREFER_AUTH_TABS, preferAuthTabs)
        outState.putInt(KEY_AUTH_OPTION_AUTH_TABS_TIMEOUT, authTabsTimeout)
        outState.putString(KEY_AUTH_CALLBACK_SCHEME, callbackScheme)
        outState.putString(KEY_AUTH_CALLBACK_HOST, callbackHost)
        outState.putString(KEY_AUTH_CALLBACK_PATH, callbackPath)
        outState.putBoolean(KEY_AUTH_FALLBACK_STARTED, fallbackStarted)
        outState.putLong(KEY_AUTH_LAUNCHED_AT, launchedAt)
    }

    private fun extractState(state: Bundle?) {
        if (state == null) {
            finish()
            return
        }

        val scheme = state.getString(KEY_AUTH_CALLBACK_SCHEME)
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            state.getParcelable(KEY_AUTH_URI, Uri::class.java)
        } else {
            @Suppress("deprecation")
            state.getParcelable(KEY_AUTH_URI)
        }

        if (uri == null || scheme == null) {
            // This can happen when Android recreates this activity from an incomplete
            // saved-state Bundle after the app's process was killed (e.g. low memory)
            // while the user was completing authentication in an external browser.
            // Finish gracefully instead of crashing the host app, and resolve any
            // still-pending callback with an error so callers don't hang forever.
            Log.e(
                LOG_TAG,
                "Unable to restore authentication state (missing authUri and/or " +
                    "callbackScheme), likely due to process death. Finishing gracefully"
            )
            if (scheme != null) {
                FlutterWebAuth2Plugin.callbacks[scheme]?.error(
                    "CANNOT_RESTORE",
                    "Authentication session was lost, likely because the app was killed in the background. Please try again.",
                    null
                )
                FlutterWebAuth2Plugin.callbacks.remove(scheme)
            }
            finish()
            return
        }

        authStarted = state.getBoolean(KEY_AUTH_STARTED, false)
        authenticationUri = uri
        intentFlags = state.getInt(KEY_AUTH_OPTION_INTENT_FLAGS, 0)
        targetPackage = state.getString(KEY_AUTH_OPTION_TARGET_PACKAGE)
        preferEphemeral = state.getBoolean(KEY_AUTH_OPTION_PREFER_EPHEMERAL, false)
        preferAuthTabs = state.getBoolean(KEY_AUTH_OPTION_PREFER_AUTH_TABS, true)
        authTabsTimeout = state.getInt(KEY_AUTH_OPTION_AUTH_TABS_TIMEOUT, 1000)
        callbackScheme = scheme
        callbackHost = state.getString(KEY_AUTH_CALLBACK_HOST)
        callbackPath = state.getString(KEY_AUTH_CALLBACK_PATH)
        fallbackStarted = state.getBoolean(KEY_AUTH_FALLBACK_STARTED, false)
        launchedAt = state.getLong(KEY_AUTH_LAUNCHED_AT, 0)
        hasValidState = true
    }
}
