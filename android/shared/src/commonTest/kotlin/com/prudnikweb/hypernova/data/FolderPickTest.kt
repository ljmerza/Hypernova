package com.prudnikweb.hypernova.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The new-session sheet's folder browser: the path field, the crumbs, the folder Use means (data/FolderPick.kt). */
class FolderPickTest {
    private val home = "/home/dev"
    private fun f(dir: String, vararg names: String) = Folders(dir, dir.substringBeforeLast('/', "").ifEmpty { "/" }, home, names.map { Folder(it, "$dir/$it") })

    @Test fun theFieldIsAFolderAndTheStartOfANameInIt() {
        assertEquals("~" to "", FolderPick.split(""))
        assertEquals("~" to "", FolderPick.split("~"))
        assertEquals("~" to "", FolderPick.split("~/"))
        assertEquals("~" to "Prog", FolderPick.split("~/Prog"))
        assertEquals("/srv/dev" to "workspaces", FolderPick.split("/srv/dev/workspaces"))
        assertEquals("/srv/dev/workspaces" to "", FolderPick.split("/srv/dev/workspaces/"))
        assertEquals("/" to "", FolderPick.split("/"))
        assertEquals("/" to "sr", FolderPick.split("/sr"))
        // Not a path: asked as it is, and the computer says so.
        assertEquals("projects" to "", FolderPick.split("projects"))
    }

    @Test fun theFieldShowsTheHomeFolderAsTilde() {
        assertEquals("~/", FolderPick.field(home, home))
        assertEquals("~/Programming/", FolderPick.field("$home/Programming", home))
        assertEquals("/srv/dev/workspaces/", FolderPick.field("/srv/dev/workspaces", home))
        assertEquals("/", FolderPick.field("/", home))
        // A folder that only starts like the home folder isn't in it.
        assertEquals("/home/dev2", FolderPick.tilde("/home/dev2", home))
        assertEquals("/home/dev", FolderPick.tilde("/home/dev", null))
    }

    @Test fun crumbsStartAtTildeInTheHomeFolderElseAtTheTop() {
        assertEquals(listOf("~" to home, "work" to "$home/work", "site" to "$home/work/site"), FolderPick.crumbs("$home/work/site", home))
        assertEquals(listOf("~" to home), FolderPick.crumbs(home, home))
        assertEquals(listOf("/" to "/", "srv" to "/srv", "dev" to "/srv/dev", "workspaces" to "/srv/dev/workspaces"), FolderPick.crumbs("/srv/dev/workspaces", home))
        assertEquals(listOf("/" to "/"), FolderPick.crumbs("/", home))
    }

    @Test fun aTypedNameFindsFoldersThatStartWithItFirst() {
        val work = f("/srv/dev/workspaces", "bin", "env", "projects", "photos", "volumes", "deploy-env")
        assertEquals(work.folders, FolderPick.matching(work.folders, ""))
        assertEquals(listOf("projects", "photos", "deploy-env"), FolderPick.matching(work.folders, "P").map { it.name })
        assertEquals(listOf("env", "deploy-env"), FolderPick.matching(work.folders, "env").map { it.name })
        assertEquals(emptyList<Folder>(), FolderPick.matching(work.folders, "zzz"))
    }

    @Test fun useMeansTheFolderListedOrOneWhoseWholeNameIsTyped() {
        val work = f("/srv/dev/workspaces", "bin", "projects")
        assertEquals("/srv/dev/workspaces", FolderPick.chosen(work, ""))
        assertEquals("/srv/dev/workspaces/projects", FolderPick.chosen(work, "projects"))
        assertNull(FolderPick.chosen(work, "proj"))
        assertEquals("workspaces", FolderPick.name("/srv/dev/workspaces/"))
        assertEquals("/", FolderPick.name("/"))
    }

    @Test fun theDaemonsAnswerIsRead() {
        val o = JSONObject(
            """{"location":"/srv/dev/workspaces","spawnedBy":"/srv/dev","userDir":"/home/dev","directories":[{"handle":"bin","location":"/srv/dev/workspaces/bin"},{"handle":"broken"}],"cutShort":false,"count":1}""",
        )
        val got = FolderPick.wire(o)
        assertEquals("/srv/dev/workspaces", got.path)
        assertEquals("/srv/dev", got.parent)
        assertEquals("/home/dev", got.home)
        assertEquals(listOf(Folder("bin", "/srv/dev/workspaces/bin")), got.folders)
        assertNull(FolderPick.wire(JSONObject("""{"location":"/","spawnedBy":null,"userDir":"/root","directories":[]}""")).parent)
    }
}
