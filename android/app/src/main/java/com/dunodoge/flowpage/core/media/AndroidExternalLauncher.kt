package com.dunodoge.flowpage.core.media

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri

/**
 * Android [ExternalLauncher] (task 8.2 / R22 / R24).
 *
 * Custom Tabs are attempted first by targeting an installed Custom Tabs service package; when none is
 * installed (or the launch fails) delivery falls back to the plain system web handler. Nothing here
 * touches a bookmark: opening is a delivery concern only, and failures are reported to the caller as a
 * boolean so the navigator can return an honest outcome.
 */
class AndroidExternalLauncher(private val context: Context) : ExternalLauncher {

    // The matching <queries><intent> for CustomTabsService is declared in AndroidManifest; this lint check
    // does not recognise a non-standard action, so it is suppressed here rather than left as noise.
    @SuppressLint("QueryPermissionsNeeded")
    override fun launchCustomTab(url: String): Boolean {
        val service = runCatching {
            context.packageManager.queryIntentServices(Intent(CUSTOM_TABS_SERVICE), 0).firstOrNull()
        }.getOrNull() ?: return false
        val intent = Intent(Intent.ACTION_VIEW, url.toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .setPackage(service.serviceInfo.packageName)
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    override fun launchSystemWeb(url: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    private companion object {
        const val CUSTOM_TABS_SERVICE = "android.support.customtabs.action.CustomTabsService"
    }
}