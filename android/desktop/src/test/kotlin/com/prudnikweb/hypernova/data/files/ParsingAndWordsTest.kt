package com.prudnikweb.hypernova.data.files

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ParsingTest {
    @Test
    fun absentOptionalPartsGetDefaults() {
        val page = parseFolderPage(
            JSONObject("""{"listing":[{"location":"/p/notes.txt","category":"document"}]}"""),
            "/p",
        )
        assertEquals("/p", page.path)
        assertEquals(1, page.rows.size)
        val row = page.rows[0]
        assertEquals("notes.txt", row.name)
        assertEquals(0L, row.size)
        assertEquals(0L, row.changedAt)
        assertNull(row.type)
        assertNull(row.lock)
        assertFalse(row.isFolder)
        assertFalse(page.cutShort)
        assertEquals(1, page.total)
    }

    @Test
    fun nameFromPathWithTrailingSlashAndRealPathUsed() {
        val page = parseFolderPage(
            JSONObject("""{"location":"/real","listing":[{"location":"/real/sub/","category":"directory","mediaType":null}]}"""),
            "/link",
        )
        assertEquals("/real", page.path)
        assertEquals("sub", page.rows[0].name)
        assertTrue(page.rows[0].isFolder)
        assertNull(page.rows[0].type)
    }

    @Test
    fun entryWithoutPathIsSkipped() {
        val page = parseFolderPage(
            JSONObject("""{"location":"/p","listing":[{"handle":"ghost","category":"document"},{"location":"/p/a","handle":"a","category":"document","byteCount":5,"modifiedTime":10,"mediaType":"text/plain"}]}"""),
            "/p",
        )
        assertEquals(listOf("a"), page.rows.map { it.name })
        assertEquals(5L, page.rows[0].size)
        assertEquals(10L, page.rows[0].changedAt)
        assertEquals("text/plain", page.rows[0].type)
    }

    @Test
    fun locksIncludingUnknownValues() {
        val page = parseFolderPage(
            JSONObject(
                """{"listing":[
                {"location":"/a","category":"document","guardedBy":"private"},
                {"location":"/b","category":"directory","guardedBy":"beyond"},
                {"location":"/c","category":"directory","guardedBy":"directory"},
                {"location":"/d","category":"document","guardedBy":"weird"},
                {"location":"/e","category":"document","guardedBy":true},
                {"location":"/f","category":"document","guardedBy":null}
                ]}""",
            ),
            "/",
        )
        val byName = page.rows.associateBy { it.name }
        assertEquals(RowLock.Secret, byName["a"]!!.lock)
        assertEquals(RowLock.LeadsOutside, byName["b"]!!.lock)
        assertEquals(RowLock.KeyFolder, byName["c"]!!.lock)
        assertEquals(RowLock.Secret, byName["d"]!!.lock)
        assertEquals(RowLock.Secret, byName["e"]!!.lock)
        assertNull(byName["f"]!!.lock)
    }

    @Test
    fun foldersFirstThenNameIgnoringCase() {
        val page = parseFolderPage(
            JSONObject(
                """{"listing":[
                {"location":"/b.txt","category":"document"},{"location":"/Zed","category":"directory"},{"location":"/A.txt","category":"document"},
                {"location":"/alpha","category":"directory"},{"location":"/c.txt","category":"document"}]}""",
            ),
            "/",
        )
        assertEquals(listOf("alpha", "Zed", "A.txt", "b.txt", "c.txt"), page.rows.map { it.name })
    }

    @Test
    fun cutShortWithTotal() {
        val page = parseFolderPage(
            JSONObject("""{"location":"/p","listing":[{"location":"/p/a","category":"document"}],"cutShort":true,"count":51234}"""),
            "/p",
        )
        assertTrue(page.cutShort)
        assertEquals(51234, page.total)
    }

    @Test
    fun fullNewListingReadsLikeTheOldOne() {
        val page = parseFolderPage(
            JSONObject(
                """{"location":"/w/demo","listing":[
                {"handle":"lib","location":"/w/demo/lib","category":"directory","byteCount":0,"modifiedTime":1700000000000,"mediaType":null},
                {"handle":"keys.pem","location":"/w/demo/keys.pem","category":"document","byteCount":40,"modifiedTime":1700000000001,"mediaType":"application/x-pem-file","guardedBy":"private"},
                {"handle":"up","location":"/w/up","category":"directory","guardedBy":"beyond"},
                {"handle":"ssh","location":"/w/demo/ssh","category":"directory","guardedBy":"directory"},
                {"handle":"a.md","location":"/w/demo/a.md","category":"document","byteCount":7,"modifiedTime":1700000000002,"mediaType":"text/markdown"}
                ],"cutShort":true,"count":9}""",
            ),
            "/asked",
        )
        assertEquals("/w/demo", page.path)
        assertEquals(
            listOf(
                FolderRow("lib", "/w/demo/lib", true, 0, 1700000000000, null, null),
                FolderRow("ssh", "/w/demo/ssh", true, 0, 0, null, RowLock.KeyFolder),
                FolderRow("up", "/w/up", true, 0, 0, null, RowLock.LeadsOutside),
                FolderRow("a.md", "/w/demo/a.md", false, 7, 1700000000002, "text/markdown", null),
                FolderRow("keys.pem", "/w/demo/keys.pem", false, 40, 1700000000001, "application/x-pem-file", RowLock.Secret),
            ),
            page.rows,
        )
        assertTrue(page.cutShort)
        assertEquals(9, page.total)
    }

    @Test
    fun oldListingReadsAsAnEmptyPageAtTheAskedPath() {
        val page = parseFolderPage(
            JSONObject(
                """{"path":"/real","entries":[
                {"path":"/real/a.txt","name":"a.txt","kind":"file","size":5,"mtime":10,"mime":"text/plain"},
                {"path":"/real/sub","name":"sub","kind":"dir","locked":"outside"}
                ],"truncated":true,"total":40}""",
            ),
            "/asked",
        )
        assertEquals(FolderPage("/asked", emptyList(), false, 0), page)
    }

    @Test
    fun oldKeysInsideAnEntryAreIgnored() {
        val page = parseFolderPage(
            JSONObject(
                """{"location":"/p","listing":[
                {"path":"/p/ghost","name":"ghost","kind":"file"},
                {"location":"/p/x.txt","name":"other","kind":"dir","size":5,"mtime":10,"mime":"text/plain","locked":"secret"}
                ],"truncated":true,"total":40}""",
            ),
            "/p",
        )
        assertEquals(listOf(FolderRow("x.txt", "/p/x.txt", false, 0, 0, null, null)), page.rows)
        assertFalse(page.cutShort)
        assertEquals(1, page.total)
    }

    @Test
    fun oldKindWordsAreUnknownWords() {
        val page = parseFolderPage(
            JSONObject(
                """{"listing":[
                {"location":"/old-dir","category":"dir"},
                {"location":"/old-file","category":"file"},
                {"location":"/odd","category":"symlink"},
                {"location":"/new-dir","category":"directory"}
                ]}""",
            ),
            "/",
        )
        val byName = page.rows.associateBy { it.name }
        // "dir" no longer makes a folder: like any unknown word, it reads as a file.
        assertFalse(byName["old-dir"]!!.isFolder)
        assertFalse(byName["old-file"]!!.isFolder)
        assertFalse(byName["odd"]!!.isFolder)
        assertTrue(byName["new-dir"]!!.isFolder)
    }

    @Test
    fun oldLockWordsAreUnknownWords() {
        val page = parseFolderPage(
            JSONObject(
                """{"listing":[
                {"location":"/a","category":"directory","guardedBy":"outside"},
                {"location":"/b","category":"directory","guardedBy":"folder"},
                {"location":"/c","category":"document","guardedBy":"secret"},
                {"location":"/d","category":"document","guardedBy":"weird"}
                ]}""",
            ),
            "/",
        )
        // An unknown lock word counts as Secret, as it always did.
        assertEquals(List(4) { RowLock.Secret }, page.rows.map { it.lock })
    }

    @Test
    fun parentPaths() {
        assertEquals("/a", parentPath("/a/b"))
        assertEquals("/a", parentPath("/a/b/"))
        assertEquals("/", parentPath("/a"))
        assertEquals("/", parentPath("/"))
        assertEquals("/", parentPath("a"))
    }
}

class WordsTest {
    @Test
    fun counts() {
        assertEquals("0", FilesWords.count(0))
        assertEquals("999", FilesWords.count(999))
        assertEquals("2,040", FilesWords.count(2040))
        assertEquals("51,234", FilesWords.count(51234))
        assertEquals("1,234,567", FilesWords.count(1234567))
        assertEquals("Showing 2,000 of 51,234. The rest are further in.", FilesWords.cutShort(2000, 51234))
    }

    @Test
    fun sizesAtBoundaries() {
        assertEquals("0 B", FilesWords.size(0))
        assertEquals("512 B", FilesWords.size(512))
        assertEquals("1023 B", FilesWords.size(1023))
        assertEquals("1.0 KB", FilesWords.size(1024))
        assertEquals("1.5 KB", FilesWords.size(1536))
        assertEquals("12.4 KB", FilesWords.size(12_700))
        assertEquals("1.0 MB", FilesWords.size(1024L * 1024 - 1))
        assertEquals("1.0 MB", FilesWords.size(1024L * 1024))
        assertEquals("12.4 MB", FilesWords.size((12.4 * 1024 * 1024).toLong()))
        assertEquals("2.0 GB", FilesWords.size(2L * 1024 * 1024 * 1024))
    }

    @Test
    fun agesAtBoundaries() {
        val now = 1_000_000_000_000L
        val min = 60_000L
        val hour = 60 * min
        val day = 24 * hour
        assertEquals("just now", FilesWords.age(now, now))
        assertEquals("just now", FilesWords.age(now - 59_999, now))
        assertEquals("just now", FilesWords.age(now + day, now))
        assertEquals("1 min ago", FilesWords.age(now - min, now))
        assertEquals("59 min ago", FilesWords.age(now - hour + 1, now))
        assertEquals("1 h ago", FilesWords.age(now - hour, now))
        assertEquals("23 h ago", FilesWords.age(now - day + 1, now))
        assertEquals("1 day ago", FilesWords.age(now - day, now))
        assertEquals("5 days ago", FilesWords.age(now - 5 * day, now))
        assertEquals("29 days ago", FilesWords.age(now - 30 * day + 1, now))
        assertEquals("1 mo ago", FilesWords.age(now - 30 * day, now))
        assertEquals("2 mo ago", FilesWords.age(now - 60 * day, now))
        assertEquals("12 mo ago", FilesWords.age(now - 364 * day, now))
        assertEquals("1 yr ago", FilesWords.age(now - 365 * day, now))
        assertEquals("2 yr ago", FilesWords.age(now - 730 * day, now))
    }

    @Test
    fun rowLinesAndDescriptions() {
        val now = 10_000_000L
        val file = FolderRow("a.txt", "/a.txt", false, 12_700, now - 3 * 60_000, null)
        assertEquals("12.4 KB, 3 min ago", FilesWords.rowLine(file, now))
        assertEquals("File a.txt, 12.4 KB, changed 3 min ago", FilesWords.rowDescription(file, now))
        val unknownAge = file.copy(changedAt = 0)
        assertEquals("12.4 KB", FilesWords.rowLine(unknownAge, now))
        assertEquals("File a.txt, 12.4 KB", FilesWords.rowDescription(unknownAge, now))
        val folder = FolderRow("src", "/src", true, 0, now, null)
        assertNull(FilesWords.rowLine(folder, now))
        assertEquals("Folder src", FilesWords.rowDescription(folder, now))
        assertEquals("src/", FilesWords.rowName(folder))
        assertEquals("Private", FilesWords.rowLine(folder.copy(lock = RowLock.KeyFolder), now))
        assertEquals("Folder src, private", FilesWords.rowDescription(folder.copy(lock = RowLock.KeyFolder), now))
        assertEquals("Link to outside", FilesWords.rowLine(folder.copy(lock = RowLock.LeadsOutside), now))
        assertEquals("Folder src, link to outside", FilesWords.rowDescription(folder.copy(lock = RowLock.LeadsOutside), now))
        assertEquals("Private", FilesWords.rowLine(file.copy(lock = RowLock.Secret), now))
        assertEquals("File a.txt, private", FilesWords.rowDescription(file.copy(lock = RowLock.Secret), now))
    }

    @Test
    fun failureWords() {
        val noConn = Trouble(TroubleKind.NoConnection, true, "Timed out")
        assertEquals("Stopped after 2.0 KB. Retry picks up where it left off.", FilesWords.failure(noConn, 2048))
        assertEquals("Timed out", FilesWords.failure(noConn, 0))
        assertEquals("Couldn't finish downloading this.", FilesWords.failure(noConn.copy(message = " "), 0))
        assertEquals("Couldn't finish downloading this.", FilesWords.failure(Trouble(TroubleKind.Gone, false, "x"), 10))
        assertEquals(
            "Too big to download: it's 3.0 GB, and downloads stop at 2.0 GB.",
            FilesWords.failure(Trouble(TroubleKind.TooBig, false, "", size = 3L shl 30, max = 2L shl 30), 0),
        )
        assertEquals("Couldn't finish downloading this.", FilesWords.failure(Trouble(TroubleKind.TooBig, false, "", size = 5), 0))
    }

    @Test
    fun noWordIsAllCapitals() {
        val values = FilesWords::class.java.declaredFields
            .filter { it.type == String::class.java }
            .mapNotNull { it.isAccessible = true; it.get(FilesWords) as? String }
        assertTrue(values.size > 20)
        for (v in values) {
            val letters = v.filter { it.isLetter() }
            assertFalse(letters.length > 1 && letters == letters.uppercase(), "all capitals: $v")
            assertFalse(Regex("""\b\p{L} \p{L} \p{L}\b""").containsMatchIn(v), "letter-spaced: $v")
            assertFalse('·' in v, "middle dot: $v")
        }
    }
}
