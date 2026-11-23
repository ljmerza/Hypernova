package com.prudnikweb.hypernova.ui.files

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
        assertAttached("/Users/ola/Library/Application Support/Hypernova/attachments/9f2/scan.pdf")

    @Test
    fun homeAttachmentIsAttached() = assertAttached("/home/ola/Hypernova/attachments/x.png")

    @Test
    fun attachmentsFolderWithSlashIsAttached() = assertAttached("/srv/Hypernova/attachments/")

    @Test
    fun nestedAttachmentsIsAttached() =
        assertAttached("/srv/Hypernova/attachments/a/Hypernova/attachments/b.txt")

    // CHANGE-1: the Hypernova folder matches in any case (attachments stays lower case)

    @Test
    fun lowerCaseHypernovaIsAttached() = assertAttached("/home/ola/hypernova/attachments/x.png")

    @Test
    fun upperCaseHypernovaIsAttached() = assertAttached("/srv/HYPERNOVA/attachments/x.png")

    @Test
    fun linuxDataFolderIsAttached() =
        assertAttached("/home/ola/.local/share/hypernova/attachments/2f1/shot.png")

    @Test
    fun upperCaseHypernovaFileDirectlyBelowIsAttached() = assertAttached("/srv/HYPERNOVA/attachments/a.txt")

    @Test
    fun mixedCaseHypernovaIsAttached() = assertAttached("/srv/hYpErNoVa/attachments/x.png")

    @Test
    fun lowerCaseAttachmentsFolderItselfIsNotAttached() =
        assertFolder("/home/ola/.local/share/hypernova/attachments", "/home/ola/.local/share/hypernova")

    @Test
    fun lowerCaseHypernovaWithCapitalAttachmentsIsNotAttached() =
        assertFolder("/home/ola/hypernova/Attachments/x.png", "/home/ola/hypernova/Attachments")

    @Test
    fun upperCaseAttachmentsIsNotAttached() =
        assertFolder("/srv/hypernova/ATTACHMENTS/x.png", "/srv/hypernova/ATTACHMENTS")

    @Test
    fun folderEndingInLowerCaseHypernovaIsNotAttached() =
        assertFolder("/home/ola/myhypernova/attachments/x.png", "/home/ola/myhypernova/attachments")

    @Test
    fun folderStartingWithHypernovaIsNotAttached() =
        assertFolder("/home/ola/hypernova-old/attachments/x.png", "/home/ola/hypernova-old/attachments")

    @Test
    fun hypernovaWithDigitIsNotAttached() =
        assertFolder("/srv/Hypernova2/attachments/x.png", "/srv/Hypernova2/attachments")

    @Test
    fun relativeLowerCaseHypernovaIsNotAttached() =
        assertFolder("hypernova/attachments/x.png", "hypernova/attachments")

    @Test
    fun lowerCaseNestedUnderOtherFolderNamesIsAttached() =
        assertAttached("/srv/myhypernova/attachments/a/hypernova/attachments/b.txt")

    @Test
    fun capitalAttachmentsIsNotAttached() =
        assertFolder("/srv/Hypernova/Attachments/x.png", "/srv/Hypernova/Attachments")

    @Test
    fun attachmentsFolderItselfIsNotAttached() =
        assertFolder("/srv/Hypernova/attachments", "/srv/Hypernova")

    @Test
    fun folderEndingInHypernovaIsNotAttached() =
        assertFolder("/data/OldHypernova/attachments/x.png", "/data/OldHypernova/attachments")

    @Test
    fun attachmentsWithSuffixIsNotAttached() =
        assertFolder("/data/Hypernova/attachments2/x.png", "/data/Hypernova/attachments2")

    @Test
    fun relativeHypernovaIsNotAttached() =
        assertFolder("Hypernova/attachments/x.png", "Hypernova/attachments")

    // Own cases

    @Test
    fun labelIsShownUnchanged() {
        val words = "  Attached from this phone · 📎 "
        assertEquals(words, viewerSubtitle("/x/Hypernova/attachments/f", words, ::bracket))
    }

    @Test
    fun emptyLabelIsShownEmpty() =
        assertEquals("", viewerSubtitle("/x/Hypernova/attachments/f", "", ::bracket))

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
        assertFolder("C:\\Hypernova\\attachments\\x.png", "C:\\Hypernova\\attachments\\x.png")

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
        assertAttached("/home/åse/Hypernova/attachments/ünï/日本.jpg")

    @Test
    fun spacesAroundHypernovaAreNotAttached() =
        assertFolder("/srv/ Hypernova/attachments/x", "/srv/ Hypernova/attachments")

    @Test
    fun deepPath() {
        val folder = (1..500).joinToString("") { "/d$it" }
        assertFolder("$folder/leaf.txt", folder)
    }

    @Test
    fun deepAttachment() {
        val deep = (1..500).joinToString("") { "/d$it" }
        assertAttached("$deep/Hypernova/attachments$deep/leaf.txt")
    }

    @Test
    fun doubleSlashKeepsEmptyName() = assertFolder("/a//b", "/a/")

    @Test
    fun onlySlashGivesEmptyFolder() = assertFolder("/", "")

    @Test
    fun hypernovaAtRootIsAttached() = assertAttached("/Hypernova/attachments/x")
}
