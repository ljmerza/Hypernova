package com.prudnikweb.hypernova.data.web

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The observable state of one page on screen, fed by the web view's callbacks. */
@Stable
class PageState(firstAddress: String) {
    var address: String by mutableStateOf(firstAddress)
        private set
    var progress: Float by mutableStateOf<Float>(0f)
        private set
    var trouble: PageTrouble? by mutableStateOf<PageTrouble?>(null)
        private set
    var ownTitle: String? by mutableStateOf<String?>(null)
        private set
    var canGoBack: Boolean by mutableStateOf(false)
        private set

    fun loadStarted(url: String?, canGoBack: Boolean) {
        trouble = null
        if (!url.isNullOrBlank()) address = url
        this.canGoBack = canGoBack
    }

    fun loadFinished(url: String?, title: String?, canGoBack: Boolean) {
        if (!url.isNullOrBlank()) address = url
        ownTitle = title
        this.canGoBack = canGoBack
    }

    fun titleReceived(title: String?) {
        ownTitle = title
    }

    fun progressChanged(percent: Int) {
        progress = percent.coerceIn(0, 100) / 100f
    }

    fun failed(trouble: PageTrouble) {
        this.trouble = trouble
    }

    fun clearTrouble() {
        trouble = null
    }
}
