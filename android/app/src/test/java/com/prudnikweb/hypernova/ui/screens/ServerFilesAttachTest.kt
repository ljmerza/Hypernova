package com.prudnikweb.hypernova.ui.screens

import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.core.app.ActivityOptionsCompat
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.EncloseDrafts
import com.prudnikweb.hypernova.data.Screen
import com.prudnikweb.hypernova.data.ServerFiles
import com.prudnikweb.hypernova.data.files.FolderPage
import com.prudnikweb.hypernova.data.files.FolderRow
import com.prudnikweb.hypernova.data.files.RowLock
import com.prudnikweb.hypernova.ui.files.FilesScreen
import com.prudnikweb.hypernova.ui.session.SessionScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Files in Attach: on this phone or on the server (owner, 2026-11-16; docs/DECISIONS.md). The session's top bar has no Files key;
 * Attach, then Files, asks where; On the server opens the server's folders at the session's folder to tick files, and the ticked
 * ones go in the box as chips and reach the session as `@"path"` mentions before the words. At the owner's width (about 378dp)
 * and small text size (0.85).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w378dp-h840dp")
class ServerFilesAttachTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private var backs = 0
    private val launched = mutableListOf<ActivityResultContract<*, *>>()

    private companion object {
        const val SMALL = 0.85f
        const val ROOT = "/home/owner/projects/hypernova"
    }

    @Before fun setUp() = resetPrefs()

    @After fun tearDown() {
        EncloseDrafts.claim(Samples.ZETA)
    }

    /** The phone's own pickers, caught instead of opened. */
    private val owner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                launched += contract
            }
        }
    }

    private fun show(content: @Composable () -> Unit) {
        rule.setContent {
            Harness(spy) {
                CompositionLocalProvider(
                    LocalDensity provides Density(LocalDensity.current.density, SMALL),
                    LocalActivityResultRegistryOwner provides owner,
                ) { content() }
            }
        }
        rule.waitForIdle()
    }

    private fun chat(hub: DemoStation) = show { SessionScreen(hub, Samples.ZETA, onBack = { backs++ }) }

    private fun openFiles() {
        rule.onNode(hasContentDescription(str(R.string.attach))).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.attach_files)).performClick()
        rule.waitForIdle()
    }

    // ─── The session screen ───

    @Test fun theTopBarHasNoFilesKey() {
        chat(DemoStation())
        rule.onAllNodes(hasContentDescription(str(R.string.files))).assertCountEquals(0)
        assertTrue(spy.opened.none { it.startsWith("files:") })
        rule.snap("chat_top_bar_small_text")
    }

    @Test fun attachThenFilesAsksOnThisPhoneOrOnTheServer() {
        chat(DemoStation())
        openFiles()
        rule.onNodeWithText(str(R.string.attach_on_phone)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.attach_on_server)).assertIsDisplayed()
        assertTrue("nothing opened yet", launched.isEmpty() && spy.opened.isEmpty())
        rule.snap("chat_attach_files_where")
    }

    @Test fun onThisPhoneOpensThePhonesFilePicker() {
        chat(DemoStation())
        openFiles()
        rule.onNodeWithText(str(R.string.attach_on_phone)).performClick()
        rule.waitForIdle()
        assertEquals(listOf(ActivityResultContracts.OpenMultipleDocuments::class), launched.map { it::class })
        assertTrue(spy.opened.isEmpty())
    }

    @Test fun onTheServerOpensTheBrowserAtTheSessionsFolderToPick() {
        chat(DemoStation())
        openFiles()
        rule.onNodeWithText(str(R.string.attach_on_server)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("pick:${Samples.ZETA}:$ROOT"), spy.opened)
        assertTrue("the phone's picker stays shut", launched.isEmpty())
    }

    @Test fun aSessionThatIsntBrowsableOffersNoServer() {
        val hub = DemoStation()
        hub.sessionList = hub.sessionList.map { if (it.ref == Samples.ZETA) it.copy(canOpenFolder = false, beyondWorkspaces = true) else it }
        chat(hub)
        openFiles()
        rule.onAllNodesWithText(str(R.string.attach_on_server)).assertCountEquals(0)
        // Files is the phone's picker at once, as before.
        assertEquals(listOf(ActivityResultContracts.OpenMultipleDocuments::class), launched.map { it::class })
    }

    @Test fun serverFilesSendAsQuotedMentionsBeforeTheWords() {
        val a = "$ROOT/src/a.kt"
        val b = "$ROOT/notes with space.txt"
        assertEquals(2, ServerFiles.add(Samples.ZETA, listOf(a to 120L, b to 8L)))
        val hub = DemoStation()
        chat(hub)
        // Chips in the box, like the phone's files.
        rule.onNodeWithText("a.kt", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("notes with space.txt", useUnmergedTree = true).assertIsDisplayed()
        rule.onNode(hasSetTextAction()).performTextInput("what do these do")
        rule.onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
        rule.waitForIdle()
        assertEquals(listOf("send(${Samples.ZETA}, @\"$a\" @\"$b\"\n\nwhat do these do)"), hub.calls.filter { it.startsWith("send(") })
        assertTrue("nothing uploaded or sent as an attachment", hub.sentFiles.isEmpty())
        assertTrue("the box is empty", EncloseDrafts.forKey(Samples.ZETA).isEmpty())
    }

    @Test fun aServerChipComesOutBeforeSending() {
        ServerFiles.add(Samples.ZETA, listOf("$ROOT/a.kt" to 1L, "$ROOT/b.kt" to 1L))
        val hub = DemoStation()
        chat(hub)
        rule.onNode(hasContentDescription(str(R.string.attach_remove, "a.kt"))).performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("and this")
        rule.onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
        rule.waitForIdle()
        assertEquals(listOf("send(${Samples.ZETA}, @\"$ROOT/b.kt\"\n\nand this)"), hub.calls.filter { it.startsWith("send(") })
    }

    // ─── The browser, picking ───

    private fun row(name: String, dir: Boolean = false, size: Long = 10, lock: RowLock? = null) =
        FolderRow(name, "$ROOT/$name", dir, size, Samples.NOW - 60_000L, if (dir) null else "text/plain", lock)

    private fun pickHub(): FeatureHub = FeatureHub().apply {
        listings = { path ->
            when (path) {
                ROOT -> Result.success(
                    FolderPage(
                        ROOT,
                        listOf(row("src", dir = true), row(".env", lock = RowLock.Secret), row("README.md", size = 1_250), row("notes with space.txt", size = 8), row("say \"hi\".txt")),
                        false, 5,
                    ),
                )
                "$ROOT/src" -> Result.success(FolderPage(path, listOf(FolderRow("a.kt", "$ROOT/src/a.kt", false, 512, Samples.NOW, "text/plain")), false, 1))
                else -> Result.success(FolderPage(path, emptyList(), false, 0))
            }
        }
    }

    private fun pick(hub: FeatureHub) = show { FilesScreen(hub, Screen.Documents(ROOT, "hypernova", pickFor = Samples.ZETA), onBack = { backs++ }) }

    private fun fileRow(name: String) = rule.onNode(hasContentDescription("File $name", substring = true))

    @Test fun tickingTwoFilesAndAddPutsTwoChipsInTheBox() {
        val hub = pickHub()
        pick(hub)
        rule.onNodeWithText(str(R.string.attach_pick_none)).assertIsDisplayed()
        fileRow("README.md").assertIsOff().performClick()
        fileRow("notes with space.txt").performClick()
        rule.waitForIdle()
        fileRow("README.md").assertIsOn()
        fileRow("notes with space.txt").assertIsOn()
        rule.onNode(hasText(context.resources.getQuantityString(R.plurals.attach_pick_count, 2, 2))).assertIsDisplayed()
        rule.snap("files_pick_two_ticked")
        // Nothing is read or fetched for a tick: only the folder was listed.
        assertEquals(listOf("files($ROOT)"), hub.calls)
        rule.onNodeWithText(str(R.string.attach_pick_add)).performClick()
        rule.waitForIdle()
        val box = EncloseDrafts.forKey(Samples.ZETA)
        assertEquals(listOf("$ROOT/README.md", "$ROOT/notes with space.txt"), box.map { it.upload?.location })
        assertEquals(listOf("README.md", "notes with space.txt"), box.map { it.name })
        assertTrue(box.all { it.onServer && !it.inTransit && !it.picture })
        assertEquals(1, backs)
    }

    @Test fun aSecondTapUnticksAndFoldersStillOpen() {
        val hub = pickHub()
        pick(hub)
        fileRow("README.md").performClick()
        rule.waitForIdle()
        fileRow("README.md").performClick()
        rule.waitForIdle()
        fileRow("README.md").assertIsOff()
        rule.onNode(hasContentDescription("Folder src", substring = true)).performClick()
        rule.waitForIdle()
        assertTrue(hub.calls.contains("files($ROOT/src)"))
        fileRow("a.kt").performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.attach_pick_add)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("$ROOT/src/a.kt"), EncloseDrafts.forKey(Samples.ZETA).map { it.upload?.location })
    }

    @Test fun cancelAddsNothing() {
        pick(pickHub())
        fileRow("README.md").performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.cancel)).performClick()
        rule.waitForIdle()
        assertTrue(EncloseDrafts.forKey(Samples.ZETA).isEmpty())
        assertEquals(1, backs)
    }

    @Test fun backAddsNothing() {
        pick(pickHub())
        fileRow("README.md").performClick()
        rule.waitForIdle()
        rule.onNode(hasContentDescription(str(R.string.back))).performClick()
        rule.waitForIdle()
        assertTrue(EncloseDrafts.forKey(Samples.ZETA).isEmpty())
        assertEquals(1, backs)
    }

    @Test fun aNameThatCantBeQuotedIsntTicked() {
        pick(pickHub())
        fileRow("say \"hi\".txt").performClick()
        rule.waitForIdle()
        fileRow("say \"hi\".txt").assertIsOff()
        assertEquals(listOf(str(R.string.attach_pick_unsafe, "say \"hi\".txt")), spy.toasts)
    }

    @Test fun noMoreThanTheBoxHoldsInAll() {
        ServerFiles.add(Samples.ZETA, List(EncloseDrafts.LIMIT - 1) { "$ROOT/f$it.kt" to 1L })
        pick(pickHub())
        fileRow("README.md").performClick()
        fileRow("notes with space.txt").performClick()
        rule.waitForIdle()
        fileRow("notes with space.txt").assertIsOff()
        assertEquals(listOf(str(R.string.attach_limit, EncloseDrafts.LIMIT)), spy.toasts)
    }
}
