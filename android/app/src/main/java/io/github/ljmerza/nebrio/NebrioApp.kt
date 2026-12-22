package io.github.ljmerza.nebrio

import android.app.Application
import android.content.res.Resources
import io.github.ljmerza.nebrio.data.AndroidCore
import io.github.ljmerza.nebrio.ui.AndroidUiPlatform
import io.github.ljmerza.nebrio.data.ComputerResources
import io.github.ljmerza.nebrio.data.HostWords
import io.github.ljmerza.nebrio.data.Kernel
import io.github.ljmerza.nebrio.ui.theme.FontPref
import io.github.ljmerza.nebrio.ui.share.HomeShortcuts
import io.github.ljmerza.nebrio.ui.platform.SharedUi
import io.github.ljmerza.nebrio.data.storage

/** The app's Application: starts the long-lived core once per process. */
class NebrioApp : Application() {
    /** Every text the app reads is worded for the kind of computer paired. */
    override fun getResources(): Resources = ComputerResources.wrap(super.getResources())

    override fun onCreate() {
        // Before anything at all can draw, even before super.onCreate().
        SharedUi.install(AndroidUiPlatform)
        FontPref.load(this)
        super.onCreate()
        Kernel.applicationStarted()
        HostWords.recall(this.storage)
        AndroidCore.init(this)
        HomeShortcuts.watch(this)
    }
}
