package com.prudnikweb.hypernova.data

import android.app.Application

/**
 * The shared core on this phone: started once per process, with the application behind it. The app, its services and
 * its tests may each call [init]; only the first does anything.
 */
object AndroidCore {
    /** The application the core was started with; reading it before [init] fails. */
    lateinit var app: Application
        private set

    /** The core's notifications' service, as the phone's. */
    val notifier: AndroidNotifier
        get() = Kernel.alerts as AndroidNotifier

    /** Starts the core on the phone's platform with [a], the first time; every later call does nothing. */
    @Synchronized
    fun init(a: Application) {
        if (::app.isInitialized) return
        app = a
        Kernel.boot(AndroidPlatform(a))
    }
}
