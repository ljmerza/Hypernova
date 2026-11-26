package com.prudnikweb.hypernova.data.phone

import com.prudnikweb.hypernova.data.Carrier

/**
 * What matters about a network's capabilities, read off Android's `NetworkCapabilities`.
 * Anything not here (signal strength, bandwidth estimates and the like) never matters.
 */
data class NetFacts(
    val wifi: Boolean = false,
    val ethernet: Boolean = false,
    val mobile: Boolean = false,
    val vpn: Boolean = false,
    val internet: Boolean = false,
    val validated: Boolean = false,
)

/** How the default network is judged and worded. `null` facts: there is no default network (or no capabilities for it). */
object NetRules {
    const val NO_NETWORK = "no network"

    /** With no `ConnectivityManager` at all ([managed] false) the phone is assumed online. */
    fun hasNetwork(facts: NetFacts?, managed: Boolean = true): Boolean =
        if (!managed) true else facts?.internet == true

    fun kind(facts: NetFacts?): Carrier = when {
        facts == null -> Carrier.Offline
        facts.wifi || facts.ethernet -> Carrier.Wireless
        // A VPN into the computer's own network reaches its local addresses, whatever it runs over.
        facts.vpn -> Carrier.Wireless
        facts.mobile -> Carrier.Cellular
        else -> Carrier.Offline
    }

    fun words(facts: NetFacts?): String {
        if (facts == null) return NO_NETWORK
        val transports = buildList {
            if (facts.wifi) add("Wi-Fi")
            if (facts.ethernet) add("Ethernet")
            if (facts.mobile) add("mobile data")
        }
        val over = if (transports.isEmpty()) "a network" else transports.joinToString(" and ")
        val vpn = if (facts.vpn) "a VPN over " else ""
        val validated = if (facts.validated) "" else ", not validated yet"
        return vpn + over + validated
    }
}

/**
 * One link watch's memory: whether a callback is news worth trying the link again on.
 * One instance per registered watch, so the default network's and the VPN's are kept apart.
 */
class LinkNews {
    private var last: Pair<Any?, NetFacts>? = null
    private var blocked = false

    /** Capabilities for [network]: news when the network or what matters about it differs from the last one (the first is news). */
    @Synchronized
    fun capabilities(network: Any?, facts: NetFacts): Boolean {
        val now = network to facts
        val news = now != last
        last = now
        return news
    }

    /** Blocked status: news only when it goes from blocked to not blocked. */
    @Synchronized
    fun blocked(blocked: Boolean): Boolean {
        val news = this.blocked && !blocked
        this.blocked = blocked
        return news
    }
}

/** The route watch's memory: what to tell the log, or null when a callback says nothing new. */
class RouteNews {
    private sealed class Said {
        data class Lost(val network: Any?) : Said()
        data class Caps(val network: Any?, val wifi: Boolean, val mobile: Boolean, val ethernet: Boolean, val vpn: Boolean, val validated: Boolean) : Said()
    }

    private var said: Said? = null
    private var addressesOf: Any? = null
    private var addresses: List<String>? = null

    @Synchronized
    fun lost(network: Any?): String? = say(Said.Lost(network), LOST)

    @Synchronized
    fun capabilities(network: Any?, facts: NetFacts): String? =
        say(Said.Caps(network, facts.wifi, facts.mobile, facts.ethernet, facts.vpn, facts.validated), CHANGED)

    /** Link properties: news only for a different set of addresses on the same network that already had some. */
    @Synchronized
    fun addresses(network: Any?, addresses: Collection<String>): String? {
        val now = addresses.toSortedSet().toList()
        val before = this.addresses
        val news = before != null && addressesOf == network && before.isNotEmpty() && before != now
        addressesOf = network
        this.addresses = now
        return if (news) ADDRESSES else null
    }

    private fun say(now: Said, words: String): String? {
        if (now == said) return null
        said = now
        return words
    }

    companion object {
        const val LOST = "network lost"
        const val CHANGED = "the network changed"
        const val ADDRESSES = "the phone's addresses changed"
    }
}
