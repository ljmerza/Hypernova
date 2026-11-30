package com.prudnikweb.hypernova.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Change 5: where an entry's old name is data, the old word stays. */
class DataApiKeptWordsTest {
    /** Without a message, the exception's message is each entry's word from before the rename. */
    @Test fun anExceptionWithoutAMessageSaysTheOldWord() {
        val words = mapOf(
            Issue.Offline to "NoNetwork",
            Issue.NoName to "NoName",
            Issue.NoRoute to "Unreachable",
            Issue.Stopped to "NotRunning",
            Issue.BadTls to "Tls",
            Issue.Unencrypted to "Cleartext",
            Issue.Unenrolled to "Unauthorized",
            Issue.CodeSpent to "CodeExpired",
            Issue.HostFault to "Server",
            Issue.AppOutdated to "AppOutdated",
            Issue.ServerOutdated to "ServerOutdated",
        )
        assertEquals(Issue.values().toSet(), words.keys)
        for ((issue, word) in words) {
            val e = CallerException(issue)
            assertEquals(word, e.message)
            assertNull(e.sentence)
            // A message that is given is the message, whatever the entry.
            assertEquals("Words", CallerException(issue, message = "Words").message)
        }
        // What the client makes itself reads the same way: a classified failure and a refusal without words.
        assertEquals("Unreachable", Http.problemOf(java.io.EOFException()).message)
        assertEquals("Server", Caller.refusalOf(500, "").message)
        assertEquals("Unauthorized", Caller.refusalOf(401, "").message)
    }
}
