package com.linusu.flutter_web_auth_2

import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log

class CallbackActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val url = intent?.data ?: fixAutoVerifyNotWorks(intent)
        val scheme = url?.scheme

        if (scheme != null) {
            val callback = FlutterWebAuth2Plugin.callbacks.remove(scheme)
            if (callback != null) {
                callback.success(url.toString())
            } else {
                // The app's process was killed during authentication, so the
                // `authenticate` call that awaited this result no longer exists.
                Log.w(LOG_TAG, "Keeping a callback that arrived after process death")
                PendingAuthResults.save(this, scheme, url.toString())
            }
        }
        returnToAuthTask(AuthenticationManagementActivity.createResponseHandlingIntent(this))
        finish()
    }

    private fun returnToAuthTask(intent: Intent) {
        val authTaskId = AuthenticationManagementActivity.authTaskId
        if (authTaskId != -1 && authTaskId != taskId) {
            val authTask = getSystemService(ActivityManager::class.java)?.appTasks?.firstOrNull {
                it.taskId() == authTaskId
            }
            if (authTask != null) {
                authTask.startActivity(this, intent, null)
                return
            }
        }
        startActivity(intent)
    }

    private fun ActivityManager.AppTask.taskId(): Int? {
        // `getTaskInfo()` is annotated `@Nullable` from the Android 17 (API 37)
        // SDK on, so an app compiling against it cannot read it unchecked. A
        // task without info is never the auth task.
        val info: ActivityManager.RecentTaskInfo? = taskInfo
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            info?.taskId
        } else {
            @Suppress("deprecation")
            info?.persistentId
        }
    }


    /** Fix sometimes android:autoVerify="true" cannot works when it can't access Google after installation.
     * See https://stackoverflow.com/questions/76383106/auto-verify-not-always-working-in-app-links-using-android
     *
     * must register in AndroidManifest.xml :
     * <intent-filter>
     *     <action android:name="android.intent.action.SEND" />
     *     <category android:name="android.intent.category.DEFAULT" />
     *     <data android:mimeType="text/plain" />
     *</intent-filter>
     */
    private fun fixAutoVerifyNotWorks(intent: Intent?): Uri? {
        if (intent?.action == Intent.ACTION_SEND && "text/plain" == intent.type) {
            return intent.getStringExtra(Intent.EXTRA_TEXT)?.let {
                try {
                    //scheme://host/path#id_token=xxx
                    return Uri.parse(it)
                } catch (e: Exception) {
                    return null
                }
            }
        }
        return null
    }

}
