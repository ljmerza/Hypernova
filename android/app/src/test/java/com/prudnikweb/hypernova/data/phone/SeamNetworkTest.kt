package com.prudnikweb.hypernova.data.phone

import com.prudnikweb.hypernova.data.Carrier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SeamNetKindTest {
    @Test fun noCapabilitiesIsNone() = assertEquals(Carrier.Offline, NetRules.kind(null))
    @Test fun wifiIsWifi() = assertEquals(Carrier.Wireless, NetRules.kind(NetFacts(wifi = true)))
    @Test fun ethernetAloneIsWifi() = assertEquals(Carrier.Wireless, NetRules.kind(NetFacts(ethernet = true)))
    @Test fun wifiAndMobileIsWifi() = assertEquals(Carrier.Wireless, NetRules.kind(NetFacts(wifi = true, mobile = true)))
    @Test fun vpnOverMobileIsWifi() = assertEquals(Carrier.Wireless, NetRules.kind(NetFacts(vpn = true, mobile = true)))
    @Test fun vpnAloneIsWifi() = assertEquals(Carrier.Wireless, NetRules.kind(NetFacts(vpn = true)))
    @Test fun mobileIsMobile() = assertEquals(Carrier.Cellular, NetRules.kind(NetFacts(mobile = true, internet = true, validated = true)))
    @Test fun nothingKnownIsNone() = assertEquals(Carrier.Offline, NetRules.kind(NetFacts(internet = true, validated = true)))

    @Test fun hasNetworkFollowsInternet() {
        assertFalse(NetRules.hasNetwork(null))
        assertFalse(NetRules.hasNetwork(NetFacts(wifi = true)))
        assertTrue(NetRules.hasNetwork(NetFacts(wifi = true, internet = true)))
    }

    @Test fun withoutManagerThereIsNetwork() {
        assertTrue(NetRules.hasNetwork(null, managed = false))
        assertEquals(Carrier.Offline, NetRules.kind(null))
        assertEquals("no network", NetRules.words(null))
    }
}

class SeamNetWordsTest {
    private fun words(f: NetFacts?) = NetRules.words(f)

    @Test fun none() = assertEquals("no network", words(null))
    @Test fun wifi() = assertEquals("Wi-Fi", words(NetFacts(wifi = true, validated = true)))
    @Test fun wifiAndEthernet() = assertEquals("Wi-Fi and Ethernet", words(NetFacts(ethernet = true, wifi = true, validated = true)))
    @Test fun mobileNotValidated() = assertEquals("mobile data, not validated yet", words(NetFacts(mobile = true)))
    @Test fun vpnOverMobile() = assertEquals("a VPN over mobile data", words(NetFacts(vpn = true, mobile = true, validated = true)))
    @Test fun vpnAlone() = assertEquals("a VPN over a network", words(NetFacts(vpn = true, validated = true)))
    @Test fun unknownTransport() = assertEquals("a network", words(NetFacts(validated = true)))
    @Test fun allThree() = assertEquals(
        "Wi-Fi and Ethernet and mobile data",
        words(NetFacts(mobile = true, ethernet = true, wifi = true, validated = true)),
    )
    @Test fun vpnOverWifiNotValidated() = assertEquals("a VPN over Wi-Fi, not validated yet", words(NetFacts(vpn = true, wifi = true)))
    @Test fun internetDoesNotChangeWords() = assertEquals("Wi-Fi", words(NetFacts(wifi = true, internet = true, validated = true)))
}

class SeamLinkNewsTest {
    private val net1 = "net1"
    private val net2 = "net2"
    private val base = NetFacts(wifi = true, internet = true, validated = true)

    @Test fun firstCallbackIsNews() = assertTrue(LinkNews().capabilities(net1, base))

    @Test fun sameAgainIsNotNews() {
        val n = LinkNews()
        n.capabilities(net1, base)
        assertFalse(n.capabilities(net1, base.copy()))
    }

    @Test fun otherNetworkIsNews() {
        val n = LinkNews(); n.capabilities(net1, base)
        assertTrue(n.capabilities(net2, base))
    }

    @Test fun eachTransportIsNews() {
        for (changed in listOf(base.copy(vpn = true), base.copy(wifi = false), base.copy(mobile = true), base.copy(ethernet = true))) {
            val n = LinkNews(); n.capabilities(net1, base)
            assertTrue("$changed", n.capabilities(net1, changed))
        }
    }

    @Test fun internetIsNews() {
        val n = LinkNews(); n.capabilities(net1, base)
        assertTrue(n.capabilities(net1, base.copy(internet = false)))
    }

    @Test fun validatedIsNews() {
        val n = LinkNews(); n.capabilities(net1, base)
        assertTrue(n.capabilities(net1, base.copy(validated = false)))
    }

    @Test fun somethingElseIsNotNews() {
        // Signal strength, bandwidth and the like never reach NetFacts: the same facts again are not news.
        val n = LinkNews(); n.capabilities(net1, base)
        assertFalse(n.capabilities(net1, NetFacts(wifi = true, internet = true, validated = true)))
        assertFalse(n.capabilities(net1, NetFacts(wifi = true, internet = true, validated = true)))
    }

    @Test fun backAndForthIsNewsEachTime() {
        val n = LinkNews(); n.capabilities(net1, base)
        assertTrue(n.capabilities(net1, base.copy(validated = false)))
        assertTrue(n.capabilities(net1, base))
    }

    @Test fun unblockingIsNews() {
        val n = LinkNews()
        assertFalse(n.blocked(true))
        assertTrue(n.blocked(false))
    }

    @Test fun blockingIsNotNews() {
        val n = LinkNews()
        assertFalse(n.blocked(false))
        assertFalse(n.blocked(true))
        assertFalse(n.blocked(true))
        assertTrue(n.blocked(false))
        assertFalse(n.blocked(false))
    }

    @Test fun twoWatchesKeepSeparateMemories() {
        val default = LinkNews()
        val vpn = LinkNews()
        assertTrue(default.capabilities(net1, base))
        assertTrue(vpn.capabilities(net1, base))
        assertFalse(default.capabilities(net1, base))
        assertFalse(vpn.capabilities(net1, base))
        default.blocked(true)
        assertFalse(vpn.blocked(false))
        assertTrue(default.blocked(false))
    }
}

class SeamRouteNewsTest {
    private val net1 = "net1"
    private val net2 = "net2"
    private val wifi = NetFacts(wifi = true, internet = true, validated = true)

    @Test fun lossSaidOnceThenCapabilitiesSaid() {
        val r = RouteNews()
        assertEquals("the network changed", r.capabilities(net1, wifi))
        assertEquals("network lost", r.lost(net1))
        assertNull(r.lost(net1))
        assertEquals("the network changed", r.capabilities(net1, wifi))
        assertEquals("network lost", r.lost(net1))
    }

    @Test fun lossOfAnotherNetworkIsSaid() {
        val r = RouteNews()
        assertEquals("network lost", r.lost(net1))
        assertEquals("network lost", r.lost(net2))
    }

    @Test fun capabilitiesRepeatedNotSaid() {
        val r = RouteNews()
        r.capabilities(net1, wifi)
        assertNull(r.capabilities(net1, wifi))
    }

    @Test fun internetAloneIsNotRouteNews() {
        val r = RouteNews()
        r.capabilities(net1, wifi)
        assertNull(r.capabilities(net1, wifi.copy(internet = false)))
    }

    @Test fun eachMatteringChangeIsSaid() {
        for (changed in listOf(wifi.copy(validated = false), wifi.copy(vpn = true), wifi.copy(mobile = true), wifi.copy(ethernet = true), wifi.copy(wifi = false))) {
            val r = RouteNews(); r.capabilities(net1, wifi)
            assertEquals("$changed", "the network changed", r.capabilities(net1, changed))
        }
        val r = RouteNews(); r.capabilities(net1, wifi)
        assertEquals("the network changed", r.capabilities(net2, wifi))
    }

    @Test fun firstAddressesNotSaid() = assertNull(RouteNews().addresses(net1, listOf("10.0.0.2/24")))

    @Test fun emptyThenAddressesNotSaid() {
        val r = RouteNews()
        assertNull(r.addresses(net1, emptyList()))
        assertNull(r.addresses(net1, listOf("10.0.0.2/24")))
    }

    @Test fun sameAddressesOtherOrderNotSaid() {
        val r = RouteNews()
        r.addresses(net1, listOf("10.0.0.2/24", "fe80::1/64"))
        assertNull(r.addresses(net1, listOf("fe80::1/64", "10.0.0.2/24")))
    }

    @Test fun differentAddressesSameNetworkSaid() {
        val r = RouteNews()
        r.addresses(net1, listOf("10.0.0.2/24"))
        assertEquals("the phone's addresses changed", r.addresses(net1, listOf("10.0.0.3/24")))
        assertEquals("the phone's addresses changed", r.addresses(net1, emptyList()))
    }

    @Test fun addressesOnAnotherNetworkNotSaid() {
        val r = RouteNews()
        r.addresses(net1, listOf("10.0.0.2/24"))
        assertNull(r.addresses(net2, listOf("192.168.1.5/24")))
        assertEquals("the phone's addresses changed", r.addresses(net2, listOf("192.168.1.6/24")))
    }

    @Test fun addressesDoNotTouchTheSharedMemory() {
        val r = RouteNews()
        r.capabilities(net1, wifi)
        r.addresses(net1, listOf("a"))
        r.addresses(net1, listOf("b"))
        assertNull(r.capabilities(net1, wifi))
    }
}
