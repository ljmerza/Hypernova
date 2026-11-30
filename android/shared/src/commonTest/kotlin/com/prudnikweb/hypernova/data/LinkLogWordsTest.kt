package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Change 10: the connection log is stored and read by a person, so a failure's line keeps the word each
 * problem had before the Kotlin rename, though the entries are now `Issue.NoRoute`, `Issue.HostFault`, `Issue.Unenrolled`.
 */
class LinkLogWordsTest : LinkHarness() {

    @Test
    fun renamedProblems_stillWriteTodaysWords_inTheFailureLine() {
        val s = server()
        val l = link(pairing(s.base))
        connect(l, s)
        s.snapshot = { s.refuse(500) }

        // The server closes the socket (Issue.NoRoute), then the overview fails with HTTP 500 (Issue.HostFault).
        s.ws().close(1000, "bye")
        pump("the server's failure") { logTexts().any { it.startsWith("failed: Server") } }
        assertEquals(Issue.HostFault, l.link.issue)
        assertEquals(DialResult.Broke, log().single { it.content == "failed: Unreachable" }.outcome)
        assertEquals(DialResult.BadHttp, log().single { it.content == "failed: Server, HTTP 500" }.outcome)

        // The next try is refused with a 401 (Issue.Unenrolled): its line keeps "Unauthorized", and the link unpairs.
        s.snapshot = { s.refuse(401) }
        advance(l.link.nextTryTime!! - clock())
        pump("unpaired") { l.link.condition == ReachState.Unenrolled }
        assertEquals(Issue.Unenrolled, l.link.issue)
        assertEquals(DialResult.BadHttp, log().single { it.content == "failed: Unauthorized, HTTP 401" }.outcome)

        // No failure line ever carries an entry's new name.
        val failed = logTexts().filter { it.startsWith("failed: ") }
        assertEquals(3, failed.size)
        for (newName in listOf("NoRoute", "HostFault", "Unenrolled", "Offline", "Stopped", "BadTls", "Unencrypted", "CodeSpent")) {
            assertTrue("no \"$newName\" in $failed", failed.none { it.startsWith("failed: $newName") })
        }
    }
}
