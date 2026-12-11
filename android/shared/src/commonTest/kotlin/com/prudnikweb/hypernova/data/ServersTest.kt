package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Several paired computers (data/Servers.kt): the list kept, the old pairing carried over, which one gets what. */
class ServersTest {
    private class Mem : KeyValue {
        val map = HashMap<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
    }

    private class Old(var p: Enrolment?) : LegacyPairing {
        override fun load() = p
        override fun save(p: Enrolment) { this.p = p }
        override fun clear() { p = null }
    }

    private val vega = Enrolment(
        address = "http://10.0.2.2:47321", secret = "tok-vega", computerName = "vega", computerId = "m-vega", phoneId = "d1",
        certHash = "a".repeat(64), localnetAddresses = listOf("192.168.1.20", "10.0.0.5"), localnetPort = 47323,
    )
    private val mini = Enrolment(address = "https://mini.example.com:47321", secret = "tok-mini", computerName = "mini", computerId = "m-mini", phoneId = "d2")

    private fun session(id: String, state: ChatState, phase: ChatStage = ChatStage.from(state)) =
        Chat(tag = id.take(2), ref = id, name = id, workspace = "p", condition = state, llm = "opus", permissionLevel = "default", busyWith = "", touchedTime = 0L, stage = phase)

    // ─── Migration and persistence ─────────────────────────────────────────

    @Test fun theOnePairingBecomesTheFirstServerWithItsOldKeys() {
        val kv = Mem()
        val old = Old(vega)
        val (list, active) = ServerBook(kv, old).load()
        assertEquals(listOf(Server(Servers.LEGACY_ID, vega)), list)
        assertEquals(Servers.LEGACY_ID, active)
        // Its queue and certificate are where they always were: nothing to pair again.
        assertEquals("offlineQueue", Servers.scoped("offlineQueue", Servers.LEGACY_ID))
        assertEquals("hypernova.cert", Servers.scoped("hypernova.cert", Servers.LEGACY_ID))
        // Written once: a second load reads the list, the old keys still there for an older app.
        assertEquals(vega, old.p)
        assertEquals(list to active, ServerBook(kv, Old(null)).load())
    }

    @Test fun aFreshInstallHasNothingPaired() {
        val (list, active) = ServerBook(Mem(), Old(null)).load()
        assertTrue(list.isEmpty())
        assertNull(active)
    }

    @Test fun theListAndTheActiveOneComeBackAsKept() {
        val kv = Mem()
        val old = Old(vega)
        val book = ServerBook(kv, old)
        book.load()
        val list = listOf(Server(Servers.LEGACY_ID, vega), Server("abc123", mini))
        book.save(list, "abc123")
        assertEquals(list to "abc123", ServerBook(kv, old).load())
        // Every field of a pairing survives the trip.
        assertEquals(list, Servers.decode(Servers.encode(list)))
    }

    @Test fun anActiveIdNoLongerInTheListFallsBackToTheFirst() {
        val kv = Mem()
        val book = ServerBook(kv, Old(null))
        book.save(listOf(Server("a", mini)), "a")
        kv.put(ServerBook.ACTIVE, "gone")
        assertEquals("a", book.load().second)
    }

    @Test fun forgettingTheFirstServerClearsTheOldKeysToo() {
        val old = Old(vega)
        val book = ServerBook(Mem(), old)
        book.load()
        book.save(listOf(Server("abc", mini)), "abc")
        assertNull(old.p)
    }

    @Test fun aBrokenListIsReadAsEmptyAndBadEntriesAreDropped() {
        assertTrue(Servers.decode("not json").isEmpty())
        val raw = """[{"id":"a","baseUrl":"https://a","token":"t"},{"id":"","baseUrl":"https://b","token":"t"},{"id":"c","baseUrl":"https://c"},{"id":"a","baseUrl":"https://dup","token":"t"}]"""
        val list = Servers.decode(raw)
        assertEquals(listOf("a"), list.map { it.id })
        assertEquals("Mac", list[0].pairing.computerName)
    }

    @Test fun aListKeptByABuildWithTailscaleStillReadsWithItsTailnetFieldsLeftOut() {
        // What the phone kept while it carried Tailscale: the same pairing, with fields nothing reads now.
        val raw = """[{"id":"x","baseUrl":"http://10.0.2.2:47321","token":"tok-vega","macName":"vega","macId":"m-vega","deviceId":"d1","fingerprint":"${"a".repeat(64)}","lan":["192.168.1.20","10.0.0.5"],"lanPort":47323,"tailnetName":"vega.tail.ts.net","tailnetIp":"100.64.0.2","controlUrl":"https://hs.example","controlConfirmed":true}]"""
        assertEquals(listOf(Server("x", vega)), Servers.decode(raw))
    }

    @Test fun anotherServersKeysAreItsOwn() {
        assertEquals("offlineQueue.abc", Servers.scoped("offlineQueue", "abc"))
        assertEquals("hypernova.cert.abc", Servers.scoped("hypernova.cert", "abc"))
    }

    // ─── Pairing and switching ─────────────────────────────────────────────

    @Test fun pairingAnotherComputerAddsIt() {
        val start = listOf(Server(Servers.LEGACY_ID, vega))
        val (list, id) = Servers.withPairing(start, mini) { "new1" }
        assertEquals("new1", id)
        assertEquals(listOf(Servers.LEGACY_ID, "new1"), list.map { it.id })
    }

    @Test fun pairingTheSameComputerAgainTakesItsPlace() {
        val start = listOf(Server(Servers.LEGACY_ID, vega), Server("m", mini))
        val again = vega.copy(secret = "tok-new", phoneId = "d9")
        val (list, id) = Servers.withPairing(start, again) { error("no new id") }
        assertEquals(Servers.LEGACY_ID, id)
        assertEquals("tok-new", list[0].pairing.secret)
        assertEquals(2, list.size)
    }

    /** The same id and name, but it never showed this certificate: a link can point anywhere, and an answer can say anything. */
    private val impostor = vega.copy(address = "https://192.168.1.66:47323", secret = "tok-evil", certHash = "f".repeat(64), pinnedAt = "https://192.168.1.66:47323")

    @Test fun anAnswerClaimingToBeAPairedServerIsAddedBesideIt() {
        val start = listOf(Server(Servers.LEGACY_ID, vega), Server("m", mini))
        val (list, id) = Servers.withPairing(start, impostor) { "new1" }
        assertEquals("new1", id)
        assertEquals(start, list.take(2))
        assertEquals("tok-evil", list[2].pairing.secret)
        // By name alone, too (an answer with no id).
        val named = impostor.copy(computerId = null, computerName = "Z2")
        assertEquals(start, Servers.withPairing(start, named) { "new1" }.first.take(2))
        // No fingerprint at all, on a link that left it out.
        val bare = impostor.copy(certHash = null, pinnedAt = null)
        assertEquals(start, Servers.withPairing(start, bare) { "new1" }.first.take(2))
    }

    @Test fun theRealCertificatePinnedOrTheVeryAddressTakesThePlace() {
        val start = listOf(Server(Servers.LEGACY_ID, vega))
        // At a new address, its own certificate pinned: the DHCP lease moved.
        val moved = vega.copy(address = "https://192.168.1.77:47323", secret = "tok-new", pinnedAt = "https://192.168.1.77:47323")
        val (list, id) = Servers.withPairing(start, moved) { error("no new id") }
        assertEquals(Servers.LEGACY_ID, id)
        assertEquals("https://192.168.1.77:47323", list.single().pairing.address)
        assertEquals("never kept", null, list.single().pairing.pinnedAt)
        // The fingerprint alone proves nothing: a link can carry vega's, and be answered elsewhere, unpinned.
        val copied = vega.copy(address = "https://evil.example:47323", secret = "tok-evil", pinnedAt = null)
        assertEquals(2, Servers.withPairing(start, copied) { "new1" }.first.size)
        // A server paired before it had a certificate to check: nothing to prove it by.
        val old = listOf(Server("o", mini))
        val claim = mini.copy(address = "https://192.168.1.66:47323", secret = "tok-evil", certHash = "f".repeat(64), pinnedAt = "https://192.168.1.66:47323")
        assertEquals(2, Servers.withPairing(old, claim) { "new1" }.first.size)
    }

    @Test fun anAddedServerNeverTakesAnothersBaseUrl() {
        val start = listOf(Server("m", mini))
        // `u` says mini's address, and another listener answered: mini's requests must not go by this one's route.
        val p = impostor.copy(computerId = "m-other", computerName = "other", address = mini.address)
        val (list, _) = Servers.withPairing(start, p) { "new1" }
        assertEquals("https://192.168.1.66:47323", list[1].pairing.address)
        assertEquals(mini.address, list[0].pairing.address)
        // Its own `u`, free: kept.
        val own = impostor.copy(computerId = "m-other", computerName = "other", address = "https://192.168.1.48:47323")
        assertEquals("https://192.168.1.48:47323", Servers.withPairing(start, own) { "new1" }.first[1].pairing.address)
    }

    @Test fun aNewIdNeverClashes() {
        val start = listOf(Server("x", mini))
        val ids = ArrayDeque(listOf("x", "y"))
        val (list, id) = Servers.withPairing(start, vega) { ids.removeFirst() }
        assertEquals("y", id)
        assertEquals(listOf("x", "y"), list.map { it.id })
    }

    @Test fun theSameComputerByIdOrByName() {
        assertTrue(Servers.sameComputer(vega, vega.copy(computerName = "renamed")))
        assertFalse("another Mac id", Servers.sameComputer(vega, vega.copy(computerId = "m-other")))
        // Without ids (an older daemon): the name.
        val a = mini.copy(computerId = null)
        assertTrue(Servers.sameComputer(a, a.copy(computerName = "MINI")))
        assertFalse(Servers.sameComputer(a, a.copy(computerName = "studio")))
    }

    @Test fun forgettingTheActiveOneShowsTheNext() {
        val list = listOf(Server("a", vega), Server("b", mini))
        assertEquals("b", Servers.activeAfterRemoval(list, "a", "a"))
        assertEquals("b", Servers.activeAfterRemoval(list, "a", "b"))
        assertNull(Servers.activeAfterRemoval(listOf(Server("a", vega)), "a", "a"))
    }

    @Test fun theActiveOneComesFirst() {
        val list = listOf(Server("a", vega), Server("b", mini), Server("c", mini.copy(computerId = "c")))
        assertEquals(listOf("b", "a", "c"), Servers.activeFirst(list, "b").map { it.id })
        assertEquals(listOf("a", "b", "c"), Servers.activeFirst(list, null).map { it.id })
    }

    @Test fun holdingTheKeyStepsDownThePairedOrderAndWrapsToTheFirst() {
        val list = listOf(Server("a", vega), Server("b", mini), Server("c", mini.copy(computerId = "c")))
        assertEquals("b", Servers.nextAfter(list, "a", all = false))
        assertEquals("c", Servers.nextAfter(list, "b", all = false))
        assertEquals("a", Servers.nextAfter(list, "c", all = false))
        // Two: back and forth.
        val two = list.take(2)
        assertEquals("b", Servers.nextAfter(two, "a", all = false))
        assertEquals("a", Servers.nextAfter(two, "b", all = false))
        // "All servers" isn't a stop: from it, a hold shows the first.
        assertEquals("a", Servers.nextAfter(list, "b", all = true))
        // One or none paired: nothing to step to.
        assertNull(Servers.nextAfter(list.take(1), "a", all = false))
        assertNull(Servers.nextAfter(emptyList(), null, all = false))
    }

    // ─── Routing notifications and answers ─────────────────────────────────

    @Test fun aNotificationGoesToTheServerItNames() {
        val known = setOf("a", "b")
        assertEquals("b", Servers.target("b", "a", known))
        // One from before there were several: the active one.
        assertEquals("a", Servers.target(null, "a", known))
        // Its server forgotten since: nowhere, never the active one in its place.
        assertNull(Servers.target("gone", "a", known))
    }

    @Test fun anAnswerGoesWhereTheApprovalWaits() {
        val waiting = mapOf("a" to listOf("ap1"), "b" to listOf("ap2", "ap3"))
        // A notification names its server.
        assertEquals("b", Servers.approvalTarget("b", "ap2", "a", waiting))
        assertNull(Servers.approvalTarget("gone", "ap2", "a", waiting))
        // The widget names none: the server holding it, else the active one.
        assertEquals("b", Servers.approvalTarget(null, "ap3", "a", waiting))
        assertEquals("a", Servers.approvalTarget(null, "unknown", "a", waiting))
    }

    // ─── Needs-you counts ─────────────────────────────────────────────────

    @Test fun needsYouCountsLiveSessionsWaitingOnTheOwner() {
        val list = listOf(
            session("s1", ChatState.YourTurn),
            session("s2", ChatState.YourTurn),
            session("s3", ChatState.Busy),
            session("s4", ChatState.YourTurn, ChatStage.Over),
        )
        assertEquals(2, Servers.needsYou(list))
    }

    @Test fun theChipCountsOnlyTheOtherServersThatAreLinked() {
        val statuses = listOf(
            ServerStatus("a", "vega", ReachState.Open, needsYou = 3, active = true),
            ServerStatus("b", "mini", ReachState.Open, needsYou = 1, active = false),
            ServerStatus("c", "studio", ReachState.Reopening, needsYou = 2, active = false),
            ServerStatus("d", "old", ReachState.Cut, needsYou = 5, active = false),
        )
        assertEquals(3, Servers.elsewhere(statuses))
    }
}
