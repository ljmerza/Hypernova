// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova

import android.app.Application
import android.content.res.Resources
import com.prudnikweb.hypernova.data.AndroidCore
import com.prudnikweb.hypernova.ui.AndroidUiPlatform
import com.prudnikweb.hypernova.data.ComputerResources
import com.prudnikweb.hypernova.data.ComputerWords
import com.prudnikweb.hypernova.data.Core
import com.prudnikweb.hypernova.ui.theme.FontPref
import com.prudnikweb.hypernova.ui.share.LauncherShortcuts
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.data.storage

/** The app's Application: starts the long-lived core once per process. */
class HypernovaApp : Application() {
    /** Every text the app reads is worded for the kind of computer paired. */
    override fun getResources(): Resources = ComputerResources.wrap(super.getResources())

    override fun onCreate() {
        // Before anything at all can draw, even before super.onCreate().
        SharedUi.install(AndroidUiPlatform)
        FontPref.load(this)
        super.onCreate()
        Core.applicationStarted()
        ComputerWords.load(this.storage)
        AndroidCore.init(this)
        LauncherShortcuts.start(this)
    }
}
