package com.prudnikweb.hypernova.data.web

/** Every word this screen shows, in one place so it can be replaced later. Sentence case throughout. */
object WebWords {
    val refresh: String = "Refresh"
    val openOutside: String = "Open in another app"
    val troubleHeading: String = "This page didn't open"
    val tryAgain: String = "Load it again"

    val noAnswer: String =
        "Your server didn't answer. Make sure it's running and that this phone can reach its network."
    val unknownHost: String =
        "This phone doesn't know where your server is. It may need your server's Wi-Fi or VPN."
    val tooSlow: String = "Your server is slow to respond. Make sure it's running."
    val secureLinkFailed: String = "The secure link to this page couldn't be set up."
    val devServerStoppedNoPort: String =
        "The dev server behind this preview has stopped. Start it again on your server."
    val other: String = "Something stopped this page from opening."

    fun devServerStopped(port: Int): String =
        "Port $port isn't answering on your server. Start its dev server again."

    fun troubleBody(trouble: PageTrouble): String = when (trouble) {
        PageTrouble.NoAnswer -> noAnswer
        PageTrouble.UnknownHost -> unknownHost
        PageTrouble.TooSlow -> tooSlow
        PageTrouble.SecureLinkFailed -> secureLinkFailed
        is PageTrouble.DevServerStopped -> trouble.port?.let(::devServerStopped) ?: devServerStoppedNoPort
        PageTrouble.Other -> other
    }
}
