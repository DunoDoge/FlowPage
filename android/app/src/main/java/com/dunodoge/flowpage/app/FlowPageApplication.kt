package com.dunodoge.flowpage.app

import android.app.Application

class FlowPageApplication : Application() {

    /** Composition root; single instance per process, built once at startup. */
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}