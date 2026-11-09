package com.prudnikweb.hypernova.data.web

/** Where a navigation goes. */
enum class LinkFate { StayHere, ToSystem, Refuse }

/** Schemes that never load in the view and never reach the system. */
internal val REFUSED_SCHEMES: Set<String> = setOf(
    "file", "content", "javascript", "data", "blob", "about", "intent", "android-app", "hypernova",
)

/** Rules 1, 10 and 11: web addresses stay, refused schemes go nowhere, anything else goes to the system. */
fun linkFateOf(url: String?): LinkFate {
    val scheme = schemeOf(url) ?: return LinkFate.Refuse
    return when (scheme) {
        "http", "https" -> LinkFate.StayHere
        in REFUSED_SCHEMES -> LinkFate.Refuse
        else -> LinkFate.ToSystem
    }
}

/** Rule 17: only http and https downloads are fetched. */
fun mayFetchDownload(url: String?): Boolean = isWebAddress(url)

/**
 * Rule 12: what "open outside the app" hands out. The current address when it's a web address,
 * else the first one; null when neither is. An address on the listener goes out by the server's
 * other address.
 */
fun outsideAddress(currentAddress: String?, firstAddress: String, listener: PinnedListener?): String? {
    val chosen = when {
        isWebAddress(currentAddress) -> currentAddress!!
        isWebAddress(firstAddress) -> firstAddress
        else -> return null
    }
    return if (listener != null && listener.isOnListener(chosen)) listener.addressOutside(chosen) else chosen
}
