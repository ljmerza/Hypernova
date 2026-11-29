package com.prudnikweb.hypernova.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Files picked on the server for a message (data/ServerFiles.kt): which paths can be mentioned, the mentions' form, the box. */
class ServerFilesTest {
    private val key = "server-files-test"

    @After fun tearDown() {
        EncloseDrafts.claim(key)
    }

    @Test fun anAbsolutePathWithSpacesAndOtherQuotesCanBeMentioned() {
        assertTrue(ServerFiles.mentionable("/home/owner/projects/app/notes with space.txt"))
        assertTrue(ServerFiles.mentionable("/home/owner/it's 'single' and ‘curly’.md"))
        assertTrue(ServerFiles.mentionable("/srv/données/日本.txt"))
    }

    @Test fun whatCouldEndTheQuotesOrTheLineCantBe() {
        assertFalse(ServerFiles.mentionable("/home/owner/say \"hi\".txt"))
        assertFalse(ServerFiles.mentionable("/home/owner/two\nlines.txt"))
        assertFalse(ServerFiles.mentionable("/home/owner/carriage\rreturn.txt"))
        assertFalse(ServerFiles.mentionable("/home/owner/tab\there.txt"))
        assertFalse(ServerFiles.mentionable("/home/owner/nul\u0000.txt"))
        assertFalse(ServerFiles.mentionable("/home/owner/line sep.txt"))
        assertFalse(ServerFiles.mentionable("relative/path.txt"))
        assertFalse(ServerFiles.mentionable(""))
    }

    @Test fun mentionsGoBeforeTheWordsAsTheServerPutsAttachments() {
        assertEquals("@\"/a b/c.kt\" @\"/d.kt\"\n\nwhat is this", ServerFiles.withMentions("what is this", listOf("/a b/c.kt", "/d.kt")))
    }

    @Test fun withNoWordsTheMentionsEndInASpace() {
        assertEquals("@\"/a.kt\" ", ServerFiles.withMentions("", listOf("/a.kt")))
        assertEquals("@\"/a.kt\" ", ServerFiles.withMentions("  \n", listOf("/a.kt")))
    }

    @Test fun withNoServerFilesTheWordsAreUnchanged() {
        assertEquals("  just words ", ServerFiles.withMentions("  just words ", emptyList()))
    }

    @Test fun addingPutsReadyChipsInTheBoxOnceEach() {
        assertEquals(2, ServerFiles.add(key, listOf("/p/a.kt" to 10L, "/p/b c.txt" to 20L)))
        assertEquals(1, ServerFiles.add(key, listOf("/p/a.kt" to 10L, "/p/d.kt" to 0L)))
        val box = EncloseDrafts.forKey(key)
        assertEquals(listOf("a.kt", "b c.txt", "d.kt"), box.map { it.name })
        assertEquals(listOf("/p/a.kt", "/p/b c.txt", "/p/d.kt"), box.map { it.upload?.location })
        assertEquals(listOf(10L, 20L, 0L), box.map { it.upload?.byteCount })
        assertTrue(box.all { it.onServer && !it.inTransit && it.broke == null && !it.picture })
    }

    @Test fun addingNeverMentionsWhatCantBeQuotedNorGoesPastTheBoxsLimit() {
        assertEquals(0, ServerFiles.add(key, listOf("/p/say \"hi\".txt" to 1L)))
        assertEquals(EncloseDrafts.LIMIT, ServerFiles.add(key, List(EncloseDrafts.LIMIT + 3) { "/p/f$it.kt" to 1L }))
        assertEquals(EncloseDrafts.LIMIT, EncloseDrafts.forKey(key).size)
    }

    @Test fun aSendSplitsServerFilesFromUploads() {
        val up = DraftDocument(1, "shot.png", true).also { it.upload = Enclosure("/support/attachments/abc/shot.png", "shot.png", "image/png", 9) }
        ServerFiles.add(key, listOf("/p/a.kt" to 1L))
        val (text, uploads) = ServerFiles.forSend("look", listOf(up) + EncloseDrafts.forKey(key))
        assertEquals("@\"/p/a.kt\"\n\nlook", text)
        assertEquals(listOf(up.upload), uploads)
    }
}
