package com.prudnikweb.hypernova.data.web

/** Why the main document of a page didn't open. */
sealed interface PageTrouble {
    data object NoAnswer : PageTrouble
    data object UnknownHost : PageTrouble
    data object TooSlow : PageTrouble
    data object SecureLinkFailed : PageTrouble
    data class DevServerStopped(val port: Int?) : PageTrouble
    data object Other : PageTrouble
}

/** Maps a `WebViewClient.ERROR_*` code (as a plain number) to a trouble. */
fun troubleOfLoadError(code: Int): PageTrouble = when (code) {
    -2 -> PageTrouble.UnknownHost       // ERROR_HOST_LOOKUP
    -6, -7 -> PageTrouble.NoAnswer      // ERROR_CONNECT, ERROR_IO
    -8 -> PageTrouble.TooSlow           // ERROR_TIMEOUT
    -11 -> PageTrouble.SecureLinkFailed // ERROR_FAILED_SSL_HANDSHAKE
    else -> PageTrouble.Other
}

/** Only 502, 503 and 504 count as failures; any other status leaves the page's own body on screen. */
fun troubleOfStatus(httpStatus: Int, port: Int?): PageTrouble? = when (httpStatus) {
    502, 503, 504 -> PageTrouble.DevServerStopped(port)
    else -> null
}
