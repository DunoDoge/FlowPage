package com.dunodoge.flowpage.feature.sync

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Bundle
import com.dunodoge.flowpage.core.contracts.SyncEngine
import com.dunodoge.flowpage.core.contracts.SyncTrigger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Foreground sync triggers (design D13). A round is requested only when the app is in the foreground:
 * on the first `ON_START` of a visible activity and on network restore while foreground. Background
 * callbacks update state only and never start an automatic round; [`SyncEngine`] single-flight
 * collapses duplicate callbacks into one round.
 */
class SyncTriggers(
    private val engine: SyncEngine,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    private var startedActivities = 0
    private var online = true

    @SuppressLint("MissingPermission")
    fun start(application: Application) {
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities += 1
                if (startedActivities == 1) trigger()
            }

            override fun onActivityStopped(activity: Activity) {
                if (startedActivities > 0) startedActivities -= 1
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

            override fun onActivityResumed(activity: Activity) = Unit

            override fun onActivityPaused(activity: Activity) = Unit

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        runCatching {
            val manager = application.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            manager?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val wasOffline = !online
                    online = true
                    if (wasOffline && startedActivities > 0) trigger()
                }

                override fun onLost(network: Network) {
                    online = false
                }
            })
        }
    }

    private fun trigger() {
        scope.launch { engine.requestSync(SyncTrigger.FOREGROUND_AUTO) }
    }
}