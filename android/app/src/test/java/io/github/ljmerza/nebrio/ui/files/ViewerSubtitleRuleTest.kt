package io.github.ljmerza.nebrio.ui.files

import org.junit.Assert.assertEquals
import org.junit.Test

class ViewerSubtitleRuleTest {

    private val label = "A"

    private fun bracket(folder: String): String = "[$folder]"

    private fun subtitle(path: String): String = viewerSubtitle(path, label, ::bracket)

    private fun assertFolder(path: String, folder: String) {
        assertEquals("[$folder]", subtitle(path))
    }

    private fun assertAttached(path: String) {
        assertEquals(label, subtitle(path))
    }

    // The folder given to shorten

    @Test
    fun normalPathGivesItsFolder() = assertFolder("/var/www/site/index.html", "/var/www/site")

    @Test
    fun fileAtRootGivesEmptyFolder() = assertFolder("/readme", "")

    @Test
    fun pathWithNoSlashIsTheWholePath() = assertFolder("notes.md", "notes.md")

    @Test
    fun trailingSlashIsDropped() = assertFolder("/var/log/", "/var/log")

    @Test
    fun emptyPathGivesEmptyFolder() = assertFolder("", "")

    // Where the attachments rule applies

    @Test
    fun macAttachmentIsAttached() =
        assertAttached("/Users/ola/Library/Application Support/Nebrio/attachments/9f2/scan.pdf")

    @Test
    fun homeAttachmentIsAttached() = assertAttached("/home/ola/Nebrio/attachments/x.png")

    @Test
    fun attachmentsFolderWithSlashIsAttached() = assertAttached("/srv/Nebrio/attachments/")

    @Test
    fun nestedAttachmentsIsAttached() =
        assertAttached("/srv/Nebrio/attachments/a/Nebrio/attachments/b.txt")

    // CHANGE-1: the Nebrio folder matches in any case (attachments stays lower case)

    @Test
    fun lowerCaseNebrioIsAttached() = assertAttached("/home/ola/nebrio/attachments/x.png")

    @Test
    fun upperCaseNebrioIsAttached() = assertAttached("/srv/NEBRIO/attachments/x.png")

    @Test
    fun linuxDataFolderIsAttached() =
        assertAttached("/home/ola/.local/share/nebrio/attachments/2f1/shot.png")

    @Test
    fun upperCaseNebrioFileDirectlyBelowIsAttached() = assertAttached("/srv/NEBRIO/attachments/a.txt")

    @Test
    fun mixedCaseNebrioIsAttached() = assertAttached("/srv/nEbRiO/attachments/x.png")

    @Test
    fun lowerCaseAttachmentsFolderItselfIsNotAttached() =
        assertFolder("/home/ola/.local/share/nebrio/attachments", "/home/ola/.local/share/nebrio")

    @Test
    fun lowerCaseNebrioWithCapitalAttachmentsIsNotAttached() =
        assertFolder("/home/ola/nebrio/Attachments/x.png", "/home/ola/nebrio/Attachments")

    @Test
    fun upperCaseAttachmentsIsNotAttached() =
        assertFolder("/srv/nebrio/ATTACHMENTS/x.png", "/srv/nebrio/ATTACHMENTS")

    @Test
    fun folderEndingInLowerCaseNebrioIsNotAttached() =
        assertFolder("/home/ola/mynebrio/attachments/x.png", "/home/ola/mynebrio/attachments")

    @Test
    fun folderStartingWithNebrioIsNotAttached() =
        assertFolder("/home/ola/nebrio-old/attachments/x.png", "/home/ola/nebrio-old/attachments")

    @Test
    fun nebrioWithDigitIsNotAttached() =
        assertFolder("/srv/Nebrio2/attachments/x.png", "/srv/Nebrio2/attachments")

    @Test
    fun relativeLowerCaseNebrioIsNotAttached() =
        assertFolder("nebrio/attachments/x.png", "nebrio/attachments")

    @Test
    fun lowerCaseNestedUnderOtherFolderNamesIsAttached() =
        assertAttached("/srv/mynebrio/attachments/a/nebrio/attachments/b.txt")

    @Test
    fun capitalAttachmentsIsNotAttached() =
        assertFolder("/srv/Nebrio/Attachments/x.png", "/srv/Nebrio/Attachments")

    @Test
    fun attachmentsFolderItselfIsNotAttached() =
        assertFolder("/srv/Nebrio/attachments", "/srv/Nebrio")

    @Test
    fun folderEndingInNebrioIsNotAttached() =
        assertFolder("/data/OldNebrio/attachments/x.png", "/data/OldNebrio/attachments")

    @Test
    fun attachmentsWithSuffixIsNotAttached() =
        assertFolder("/data/Nebrio/attachments2/x.png", "/data/Nebrio/attachments2")

    @Test
    fun relativeNebrioIsNotAttached() =
        assertFolder("Nebrio/attachments/x.png", "Nebrio/attachments")

    // Own cases

    @Test
    fun labelIsShownUnchanged() {
        val words = "  Attached from this phone · 📎 "
        assertEquals(words, viewerSubtitle("/x/Nebrio/attachments/f", words, ::bracket))
    }

    @Test
    fun emptyLabelIsShownEmpty() =
        assertEquals("", viewerSubtitle("/x/Nebrio/attachments/f", "", ::bracket))

    @Test
    fun shortenResultIsShownAsIs() {
        val home: (String) -> String = { it.replace("/home/ola", "~") }
        assertEquals("~/docs", viewerSubtitle("/home/ola/docs/a.txt", label, home))
    }

    @Test
    fun shortenMayReturnEmpty() =
        assertEquals("", viewerSubtitle("/a/b.txt", label) { "" })

    @Test
    fun shortenIsCalledOnceWithFolder() {
        val seen = mutableListOf<String>()
        viewerSubtitle("/a/b/c.txt", label) { seen.add(it); it }
        assertEquals(listOf("/a/b"), seen)
    }

    @Test
    fun backslashesAreJustCharacters() =
        assertFolder("C:\\Users\\ola\\file.txt", "C:\\Users\\ola\\file.txt")

    @Test
    fun backslashAttachmentsAreNotAttached() =
        assertFolder("C:\\Nebrio\\attachments\\x.png", "C:\\Nebrio\\attachments\\x.png")

    @Test
    fun mixedSlashesSplitOnForwardOnly() =
        assertFolder("/mnt/c\\Users/ola\\x.txt", "/mnt/c\\Users")

    @Test
    fun spacesInFolders() =
        assertFolder("/home/ola/My Documents/Tax 2026/form.pdf", "/home/ola/My Documents/Tax 2026")

    @Test
    fun nonAsciiFolders() =
        assertFolder("/home/åse/Bilder/日本/写真.jpg", "/home/åse/Bilder/日本")

    @Test
    fun nonAsciiFileUnderAttachments() =
        assertAttached("/home/åse/Nebrio/attachments/ünï/日本.jpg")

    @Test
    fun spacesAroundNebrioAreNotAttached() =
        assertFolder("/srv/ Nebrio/attachments/x", "/srv/ Nebrio/attachments")

    @Test
    fun deepPath() {
        val folder = (1..500).joinToString("") { "/d$it" }
        assertFolder("$folder/leaf.txt", folder)
    }

    @Test
    fun deepAttachment() {
        val deep = (1..500).joinToString("") { "/d$it" }
        assertAttached("$deep/Nebrio/attachments$deep/leaf.txt")
    }

    @Test
    fun doubleSlashKeepsEmptyName() = assertFolder("/a//b", "/a/")

    @Test
    fun onlySlashGivesEmptyFolder() = assertFolder("/", "")

    @Test
    fun nebrioAtRootIsAttached() = assertAttached("/Nebrio/attachments/x")
}
