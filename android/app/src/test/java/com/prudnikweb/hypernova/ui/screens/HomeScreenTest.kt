@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.prudnikweb.hypernova.ui.screens

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performTextInput
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.ServerStatus
import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ChatState
import com.prudnikweb.hypernova.ui.home.CardSwipePref
import com.prudnikweb.hypernova.ui.home.CardSwipes
import com.prudnikweb.hypernova.ui.home.Everywhere
import com.prudnikweb.hypernova.ui.home.StartScreen
import com.prudnikweb.hypernova.ui.home.ServerChoice
import com.prudnikweb.hypernova.ui.home.ChatCard
import com.prudnikweb.hypernova.ui.home.SwipeChoice
import com.prudnikweb.hypernova.ui.home.HomeFoldPref
import com.prudnikweb.hypernova.ui.home.HomeGroup
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.getBoundsInRoot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Home's Sessions tab (ui/home/StartScreen.kt) with a fake hub: its groups, cards, search, swipes and "All servers". */
@RunWith(RobolectricTestRunner::class)
class HomeScreenTest {
    @get:Rule val rule = createComposeRule()
    private val spy = AppSpy()
    private val newSessions = mutableListOf<String>()

    @Before fun setUp() = resetPrefs()

    private fun only(vararg ids: String): List<Chat> = Samples.sessions().filter { it.ref in ids }

    private fun home(hub: DemoStation, everywhere: Everywhere? = null, servers: ServerChoice? = null) {
        rule.setContent {
            Harness(spy) {
                StartScreen(
                    hub, 
                    project = null, onClearProject = {},
                    onOpen = { spy.opened += "session:$it" },
                    onNewSession = { newSessions += "here" },
                    settings = {},
                    servers = servers, everywhere = everywhere,
                )
            }
        }
        rule.waitForIdle()
    }

    // ─── The three groups and their sort ───

    /** The switcher changes the computer under Home, which saves its own state per computer, as App does. */
    private fun homeOverServers(): androidx.compose.runtime.MutableState<String> {
        val server = androidx.compose.runtime.mutableStateOf("vega")
        rule.setContent {
            Harness(spy) {
                val tab = com.prudnikweb.hypernova.ui.home.rememberHomeTab()
                val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                holder.SaveableStateProvider(server.value) {
                    StartScreen(
                        DemoStation(sessions = Samples.sessions()), 
                        project = null, onClearProject = {},
                        onOpen = {}, onNewSession = {},
                        settings = { androidx.compose.foundation.text.BasicText("Settings page") },
                        tabState = tab,
                    )
                }
            }
        }
        rule.waitForIdle()
        return server
    }

    private fun openTab(name: Int) {
        rule.onAllNodes(hasText(str(name), ignoreCase = true), useUnmergedTree = true).onFirst().performClick()
        rule.waitForIdle()
    }

    @Test fun switchingServersKeepsThePage() {
        val server = homeOverServers()
        openTab(R.string.prefs_page)
        rule.onNodeWithText("Settings page").assertExists()
        server.value = "juniper"
        rule.waitForIdle()
        rule.onNodeWithText("Settings page").assertExists()
    }

    @Config(qualifiers = "+h1900dp")
    @Test fun groupsInOrderEachSorted() {
        home(DemoStation())
        fun seam(label: Int, n: Int) = rule.topOfSaid(str(R.string.group_said, str(label), context.resources.getQuantityString(R.plurals.chats_count, n, n)))
        val needs = seam(R.string.group_needs, 2)
        val working = seam(R.string.group_working, 2)
        val done = seam(R.string.group_done, 3)
        assertTrue("Needs input, then Working, then Completed", needs < working && working < done)
        // Needs input and Working: A to Z.
        assertTrue(rule.topOf("Deploy check") < rule.topOf("Fix the build"))
        assertTrue(rule.topOf("Add widgets") < rule.topOf("Refactor parser"))
        assertTrue(rule.topOf("Fix the build") < working && rule.topOf("Refactor parser") < done)
        // Completed: A to Z too, the sort button's default (owner, 2026-11-01; it was newest first).
        assertTrue(rule.topOf("Alpha release") < rule.topOf("Mid sprint notes"))
        assertTrue(rule.topOf("Mid sprint notes") < rule.topOf("Zeta cleanup"))
        rule.snap("home_groups")
    }

    @Test fun workingCardSaysItsTodoAndForHowLong() {
        home(DemoStation(sessions = only(Samples.PARSER)))
        rule.onNodeWithText("Running the tests", substring = true).assertExists()
        rule.onNodeWithText("3/7", substring = true).assertExists()
        // The state line says it with the card's age after it (the Console look's one line).
        rule.onNodeWithContentDescription(str(R.string.working_for_said, context.resources.getQuantityString(R.plurals.working_minutes, 12, 12)), substring = true, useUnmergedTree = true).assertExists()
        rule.snap("home_working_card")
    }

    /** The mark as TalkBack has it: its text sits under this, so a look for the words alone would find none and prove nothing. */
    private fun shellsSaid(n: Int) = context.resources.getQuantityString(R.plurals.session_sheet_shells_said, n, n)
    // The card's last row is one sentence to TalkBack (2026-11-10): the shells' words are in it.
    private fun marks(n: Int) = rule.onAllNodesWithContentDescription(shellsSaid(n), substring = true, useUnmergedTree = true)
    private fun seamOf(group: Int) = str(R.string.group_said, str(group), context.resources.getQuantityString(R.plurals.chats_count, 1, 1))

    @Test fun aPlainShellStaysInCompletedWithAQuietMark() {
        home(DemoStation(sessions = only(Samples.MID).map { it.copy(shellsRunning = 2) }))
        rule.onNodeWithContentDescription(seamOf(R.string.group_done), useUnmergedTree = true).assertExists()
        marks(2).assertCountEquals(1)
        rule.onNodeWithText("Wrote the summary").assertExists()
    }

    @Test fun nothingShowsAtNoShellsOrAfterItsSessionEnded() {
        home(DemoStation(sessions = only(Samples.MID) + only(Samples.ALPHA).map { it.copy(stage = com.prudnikweb.hypernova.data.ChatStage.Over, shellsRunning = 1) }))
        marks(1).assertCountEquals(0)
    }

    @Test fun aMonitorIsWorkingAndNotInTheMark() {
        home(DemoStation(sessions = only(Samples.MID).map { it.copy(shellsRunning = 1, monitorsRunning = 1, busyWith = "Waiting for its Monitor") }))
        rule.onNodeWithContentDescription(seamOf(R.string.group_working), useUnmergedTree = true).assertExists()
        // After the working line's `>` mark (the Console look).
        rule.onNodeWithText("> Waiting for its Monitor").assertExists()
        marks(1).assertCountEquals(0)
    }

    @Test fun bothWorkingWithOnlyTheShellMarked() {
        home(DemoStation(sessions = only(Samples.MID).map { it.copy(shellsRunning = 2, monitorsRunning = 1) }))
        rule.onNodeWithContentDescription(seamOf(R.string.group_working), useUnmergedTree = true).assertExists()
        marks(1).assertCountEquals(1)
        marks(2).assertCountEquals(0)
    }

    @Config(qualifiers = "w320dp-h640dp")
    @Test fun theMarkFitsANarrowPhoneWithoutMakingTheCardTaller() {
        // The Console look (2026-11-10): the mark is `shells 2` among the card's keys and values, which wrap between
        // pairs, so on a narrow phone it may take a line of its own; it's whole and inside the card, never cut.
        fun card() = rule.onNode(hasText("Mid sprint notes") and hasClickAction()).fetchSemanticsNode().boundsInRoot
        val hub = DemoStation(sessions = only(Samples.MID))
        home(hub)
        hub.sessionList = only(Samples.MID).map { it.copy(shellsRunning = 2) }
        rule.waitForIdle()
        val mark = marks(2).onFirst().fetchSemanticsNode().boundsInRoot
        val box = card()
        assertTrue("it isn't cut off: $mark in $box", mark.width > 0f && mark.left >= box.left && mark.right <= box.right && mark.bottom <= box.bottom)
        rule.snap("home_card_shell_mark_narrow")
    }

    @Test fun tappingACardOpensItsSession() {
        home(DemoStation(sessions = only(Samples.MID)))
        rule.onNodeWithText("Mid sprint notes").performClick()
        assertEquals(listOf("session:${Samples.MID}"), spy.opened)
    }

    // ─── Allow and Deny on a Needs input card, inline, and in its pop-up (owner, 2026-11-10) ───

    /** A tap on a card that asks opens its pop-up: the whole command, Deny, Allow and Open chat. */
    @Test fun needsYouCardAllowAnswersItsApproval() {
        val hub = DemoStation(sessions = only(Samples.BUILD))
        home(hub)
        rule.onNodeWithText("npm test", substring = true).assertExists()
        rule.onNodeWithText(str(R.string.refuse)).assertExists()
        rule.onNodeWithText(str(R.string.let)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("answerApproval(ap-test, Grant)"), hub.calls)
        rule.onNodeWithText(str(R.string.tile_letting)).assertExists()
        rule.snap("home_card_allowing")
    }

    @Test fun needsYouCardDenyAnswersItsApproval() {
        val hub = DemoStation(sessions = only(Samples.BUILD))
        home(hub)
        rule.onNodeWithText(str(R.string.refuse)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("answerApproval(ap-test, Refuse)"), hub.calls)
    }

    @Test fun anAnswerThatDidNotGetThroughBringsThePillsBack() {
        val hub = DemoStation(sessions = only(Samples.BUILD)).apply { answerOk = false }
        home(hub)
        rule.onNodeWithText(str(R.string.let)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.let)).assertExists()
    }

    @Test fun terminalDialogCardDeniesThroughTheMenu() {
        val hub = DemoStation(sessions = only(Samples.DEPLOY))
        home(hub)
        rule.onNodeWithText("kubectl get pods -n prod", substring = true).assertExists()
        rule.onNodeWithText(str(R.string.refuse)).performClick()
        rule.waitForIdle()
        // "No, and tell Claude…" is the menu's third option.
        assertEquals(listOf("answerMenu(${Samples.DEPLOY}, m-deploy, 2, false)"), hub.calls)
    }

    /** A tap on a card that asks opens its chat, as any card's does; its Deny and Allow are on the card (owner, 2026-11-11: "no pop up"). */
    @Config(qualifiers = "w378dp-h840dp")
    @Test fun aTapOnACardThatAsksOpensItsChat() {
        home(DemoStation(sessions = only(Samples.BUILD)))
        // On the title's own line: the middle of a tool's card is its Deny and Allow.
        rule.onAllNodesWithText("Fix the build", useUnmergedTree = true).onFirst().performClick()
        rule.waitForIdle()
        assertEquals(listOf("session:${Samples.BUILD}"), spy.opened)
        rule.onAllNodesWithText(str(R.string.let)).assertCountEquals(1)
    }

    /**
     * Every card with nothing to answer is one height, whatever it holds (owner, 2026-11-10: "I want all the cards to be the same
     * height", then "I really meant just when there's no buttons to push"): a tool's ask has its buttons and is taller.
     */
    @Config(qualifiers = "w378dp-h1400dp")
    @Test fun everyCardIsTheSameHeight() {
        val long = Samples.session("s-long", "A rather long title for a session that will not fit on one line of a card", ChatState.Busy, 0,
            activity = "Bash: " + (1..13).joinToString(" && ") { "echo step $it" }).copy(effort = "high", blockedCalls = 2)
        home(DemoStation(sessions = Samples.sessions() + long))
        // Only the cards with nothing to answer: a tool's ask carries its Deny and Allow and is taller (owner, 2026-11-10).
        val cards = rule.onAllNodes(hasClickLabel(str(R.string.view_chat)) and !androidx.compose.ui.test.hasAnyDescendant(hasText(str(R.string.let)))).fetchSemanticsNodes()
        assertTrue("several cards: ${cards.size}", cards.size >= 5)
        val heights = cards.map { it.boundsInRoot.height }.distinct()
        assertEquals("one height: $heights", 1, heights.map { kotlin.math.round(it) }.distinct().size)
    }

    // ─── The card, shorter (owner, 2026-11-10) ───

    private fun said(node: androidx.compose.ui.test.SemanticsNodeInteraction) =
        node.fetchSemanticsNode().config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { emptyList() }.joinToString(" ")

    /** The first line is the tag, the title and `@server`, the age: no state words and no project drawn, all of it heard. */
    @Test fun theFirstLineIsTheTagTheTitleAndItsServer() {
        val s = Samples.session("s-one", "Tidy the parser", ChatState.Busy, 3, project = "pkgx")
        rule.setContent { Harness(spy) { ChatCard(s, Samples.NOW, scramble = false, onClick = {}, place = "vega") } }
        rule.waitForIdle()
        // The line is one thing to TalkBack: its text the title, its words the state, the title, the project on its server, the age.
        val line = rule.onNode(hasText("Tidy the parser") and hasContentDescription(str(R.string.console_where_said, "pkgx", "vega"), substring = true), useUnmergedTree = true)
        val words = said(line)
        assertTrue(words, words.startsWith(str(R.string.console_working)) && words.contains("Tidy the parser"))
        // Nothing else on the card says the project or the state's words any more (the picture shows the rest).
        rule.onAllNodesWithText("pkgx", substring = true, useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithText(str(R.string.console_working), useUnmergedTree = true).assertCountEquals(0)
    }

    private val stateTags = listOf(
        R.string.console_tag_ask, R.string.console_tag_run, R.string.console_tag_idle,
        R.string.console_tag_end, R.string.console_tag_err, R.string.console_tag_wait,
    )

    /** Home's groups say the state, so its cards have no tag (owner, 2026-11-15, "do when only grouped"); TalkBack still hears it first. */
    @Config(qualifiers = "w378dp-h1400dp")
    @Test fun homeCardsHaveNoStateTagAndStillSayTheirState() {
        home(DemoStation(sessions = Samples.sessions()))
        for (t in stateTags) rule.onAllNodesWithText(str(t), useUnmergedTree = true).assertCountEquals(0)
        fun firstLine(name: String) = said(rule.onNode(hasText(name) and hasContentDescription(name, substring = true), useUnmergedTree = true))
        for (name in listOf("Mid sprint notes", "Alpha release")) {
            val words = firstLine(name)
            assertTrue(words, words.startsWith(str(R.string.console_finished)))
        }
        val working = firstLine("Refactor parser")
        assertTrue(working, working.startsWith(str(R.string.working_for_said, "").removeSuffix(".")))
        val asking = firstLine("Fix the build")
        assertTrue(asking, asking.startsWith(str(R.string.console_needs_allow)) || asking.startsWith(str(R.string.console_needs_answer)))
    }

    /** Without its tag a card says exactly what it said with it, and is exactly as tall. */
    @Test fun aCardWithoutItsTagSaysTheSameAndIsAsTall() {
        val samples = Samples.sessions() + Samples.session("s-end", "Old run", ChatState.Resting, 5).copy(stage = com.prudnikweb.hypernova.data.ChatStage.Over)
        val shown = androidx.compose.runtime.mutableStateOf(samples.first())
        rule.setContent {
            Harness(spy) {
                val s = shown.value
                val unread = s.ref == Samples.MID
                androidx.compose.foundation.layout.Column {
                    ChatCard(s, Samples.NOW, scramble = false, onClick = {}, modifier = Modifier.testTag("with"), place = "vega", unread = unread)
                    ChatCard(s, Samples.NOW, scramble = false, onClick = {}, modifier = Modifier.testTag("without"), place = "vega", unread = unread, stateTag = false)
                }
            }
        }
        for (s in samples) {
            shown.value = s
            rule.waitForIdle()
            val lines = rule.onAllNodes(hasText(s.name) and hasContentDescription(s.name, substring = true), useUnmergedTree = true).fetchSemanticsNodes()
            assertEquals(s.name, 2, lines.size)
            val heard = lines.map { it.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { emptyList() } }
            assertEquals(s.name, heard[0], heard[1])
            // Only the card with its tag draws one.
            val drawn = stateTags.sumOf { t -> rule.onAllNodes(hasText(str(t)), useUnmergedTree = true).fetchSemanticsNodes().size }
            assertEquals(s.name, 1, drawn)
            assertEquals(s.name, rule.onNodeWithTag("with").fetchSemanticsNode().size.height, rule.onNodeWithTag("without").fetchSemanticsNode().size.height)
        }
    }

    /** `Opus 5.5 / high`, then the mode's words alone against the end, heard as "Model: … Effort: … Permission mode: …". */
    @Test fun theModelAndEffortReadAsAPairAndTheModeIsAtTheEnd() {
        val s = Samples.session("s-one", "Tidy the parser", ChatState.Resting, 3).copy(effort = "high")
        rule.setContent { Harness(spy) { ChatCard(s, Samples.NOW, scramble = false, onClick = {}) } }
        rule.waitForIdle()
        // `Opus 5.5 / high`: the model and the effort as two pairs, so the model's name gives way first.
        // One piece, `Opus 5.5 / high`, no gap before the slash (owner, 2026-11-11).
        rule.onNodeWithText("Opus 5.5 / high", useUnmergedTree = true).assertExists()
        // The age on this line, then the mode as its glyph alone (owner, 2026-11-10): its words aren't drawn, only heard.
        rule.onNodeWithText("3m", useUnmergedTree = true).assertExists()
        rule.onAllNodesWithText(str(R.string.level_caption_standard), useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithText(str(R.string.console_model), useUnmergedTree = true).assertCountEquals(0)
        val facts = said(rule.onNode(hasContentDescription(str(R.string.facts_llm_spoken, "Opus 5.5"), substring = true), useUnmergedTree = true))
        assertTrue(facts, facts.contains(str(R.string.console_effort_said, "high")) && facts.contains(str(R.string.facts_level_spoken, str(R.string.level_caption_standard))))
    }

    /**
     * The owner saw `model default-model` on a card whose session runs its default: it's named by what the server says the default is
     * (the New session sheet's Default), else `default`, never the word as an id. Failed before the fix: the card said `default-model`.
     */
    @Test fun aCardOnTheDefaultModelNamesWhatTheServerSays() {
        val word = context.getString(R.string.llm_standard)
        val s = Samples.session("s-def", "On the default", ChatState.Resting, 3).copy(llm = word, modelDefault = true)
        val hub = DemoStation(sessions = listOf(s))
        hub.offeredLlms = listOf(com.prudnikweb.hypernova.data.LlmList("anthropic", "claude", com.prudnikweb.hypernova.data.LlmCatalog.STOCK, setDefault = com.prudnikweb.hypernova.data.SetDefault("sonnet", "claude-sonnet-5-5", "Sonnet 5.5")))
        home(hub)
        rule.waitUntil(3_000) { rule.onAllNodesWithText("Sonnet 5.5", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("default-model", substring = true, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun aCardOnTheDefaultModelSaysDefaultWhenTheServerHasntSaid() {
        val word = context.getString(R.string.llm_standard)
        val s = Samples.session("s-def", "Runs its default", ChatState.Resting, 3).copy(llm = word, modelDefault = true)
        home(DemoStation(sessions = listOf(s)))
        // The model and the effort, both Claude Code's own: `default / default`.
        // The model and its effort are one piece now, `Sonnet 5.5 / default` (owner, 2026-11-11: no gap before the slash).
        rule.onNodeWithText("/ " + str(R.string.console_effort_default), substring = true, useUnmergedTree = true).assertExists()
        rule.onAllNodesWithText("default-model", substring = true, useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithText(word, substring = true, useUnmergedTree = true).assertCountEquals(0)
    }

    /** What a card is doing is two lines at most, cut with "…" (owner, 2026-11-10); TalkBack hears it whole. */
    @Config(qualifiers = "w378dp-h840dp")
    @Test fun aLongCommandOnACardIsTwoLinesAtMost() {
        val command = (1..13).joinToString(" && ") { "echo step $it of a long script that keeps going" }
        val s = Samples.session("s-long", "A long script", ChatState.Busy, 0, activity = "Bash: $command")
        rule.setContent { Harness(spy) { androidx.compose.foundation.layout.Box(Modifier.padding(12.dp)) { ChatCard(s, Samples.NOW, scramble = false, onClick = {}, place = "vega") } } }
        rule.waitForIdle()
        val line = rule.onNode(hasText("Bash: echo step 1", substring = true), useUnmergedTree = true)
        val lines = line.fetchSemanticsNode().let { n ->
            val result = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            n.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(result)
            result.first().lineCount
        }
        assertTrue("two lines at most: $lines", lines <= 2)
        // The whole of it is still there to be heard.
        line.assert(hasText("echo step 13", substring = true))
        rule.snap("home_card_long_command")
    }

    // ─── Folding a group (owner, 2026-11-10) ───

    private fun heading(label: Int, n: Int) = hasContentDescription(str(R.string.group_said, str(label), context.resources.getQuantityString(R.plurals.chats_count, n, n)))

    @Test fun aTapOnAGroupsHeadingFoldsItAndItStaysFolded() {
        val hub = DemoStation(sessions = only(Samples.BUILD, Samples.PARSER, Samples.MID))
        home(hub)
        val working = Samples.sessions().first { it.ref == Samples.PARSER }.name
        rule.onNodeWithText(working).assertExists()
        rule.onNode(heading(R.string.group_working, 1)).assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, str(R.string.group_open))).performClick()
        rule.waitForIdle()
        // Folded: its cards go, its heading and count stay, and it says so.
        rule.onNodeWithText(working).assertDoesNotExist()
        rule.onNode(heading(R.string.group_working, 1)).assert(androidx.compose.ui.test.SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, str(R.string.group_folded)))
        // Another group is untouched.
        rule.onNodeWithText(Samples.sessions().first { it.ref == Samples.BUILD }.name).assertExists()
        // A session arriving in it leaves it folded, counted.
        rule.runOnIdle { hub.sessionList = hub.sessionList + Samples.session("s-new", "Arrived working", ChatState.Busy, 0) }
        rule.waitForIdle()
        rule.onNode(heading(R.string.group_working, 2)).assertExists()
        rule.onNodeWithText("Arrived working").assertDoesNotExist()
        rule.snap("home_group_folded")
        // Kept on the phone: after the app's own memory is gone it reads back folded.
        HomeFoldPref.forgetKept()
        assertEquals(setOf(HomeGroup.Working.key), HomeFoldPref.folded(context, com.prudnikweb.hypernova.data.HomeFolds.ONE))
        rule.onNode(heading(R.string.group_working, 2)).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Arrived working").assertExists()
    }

    // ─── The unread dot ───

    @Test fun unreadCompletedCardHasTheDot() {
        val s = Samples.sessions().first { it.ref == Samples.MID }
        rule.setContent {
            Harness(spy) {
                androidx.compose.foundation.layout.Column {
                    ChatCard(s, Samples.NOW, scramble = false, onClick = {}, completed = true, unread = true)
                    ChatCard(s.copy(ref = "read", name = "Read one"), Samples.NOW, scramble = false, onClick = {}, completed = true, unread = false)
                }
            }
        }
        // In the first line's sentence since 2026-11-10.
        assertEquals(1, rule.onAllNodesWithContentDescription(str(R.string.unread_said), substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)
        rule.snap("home_card_unread")
    }

    // ─── Search ───

    @Test fun searchOpensFiltersAndCloses() {
        home(DemoStation())
        rule.onNodeWithContentDescription(str(R.string.home_search)).performClick()
        rule.onNode(hasSetTextAction()).performTextInput("zeta")
        rule.waitForIdle()
        rule.onNodeWithText("Zeta cleanup").assertExists()
        rule.onNodeWithText("Fix the build").assertDoesNotExist()
        rule.onNodeWithText("Refactor parser").assertDoesNotExist()
        rule.snap("home_search")
        rule.onNode(hasSetTextAction()).performTextInput("zzz")
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.home_no_match)).assertExists()
        // The lens (lit) closes it, words and all.
        rule.onAllNodesWithContentDescription(str(R.string.home_search_close)).onFirst().performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
        rule.onNodeWithText("Fix the build").assertExists()
    }

    // ─── Swipes, as Settings → Card swipes has them ───

    @Test fun smartSwipeOpensANeedsInputCard() {
        home(DemoStation(sessions = only(Samples.BUILD)))
        rule.onNode(hasText("Fix the build")).performCustomAccessibilityActionWithLabel(str(R.string.view_chat))
        assertEquals(listOf("session:${Samples.BUILD}"), spy.opened)
    }

    @Test fun smartSwipeStopsACompletedJobThatRuns() {
        val hub = DemoStation(sessions = only(Samples.ZETA))
        home(hub)
        rule.onNode(hasText("Zeta cleanup")).performCustomAccessibilityActionWithLabel(str(R.string.session_stop))
        rule.waitForIdle()
        assertEquals(listOf("stopSession(${Samples.ZETA})"), hub.calls)
    }

    @Test fun smartSwipeDeletesAStoppedJobAfterAsking() {
        val hub = DemoStation(sessions = only(Samples.ALPHA))
        home(hub)
        rule.onNode(hasText("Alpha release")).performCustomAccessibilityActionWithLabel(str(R.string.session_remove_short))
        rule.waitForIdle()
        // Delete always asks first: nothing has gone to the Mac yet.
        rule.onNodeWithText(str(R.string.session_delete_q, "Alpha release")).assertExists()
        assertTrue(hub.calls.isEmpty())
    }

    @Test fun workingCardHasNoSmartSwipe() {
        home(DemoStation(sessions = only(Samples.PARSER)))
        assertTrue(rule.onNode(hasText("Refactor parser")).customActions().isEmpty())
    }

    @Test fun rightSwipeFollowsTheSetting() {
        CardSwipePref.set(context, CardSwipes(left = SwipeChoice.Nothing, right = SwipeChoice.Rename))
        val hub = DemoStation(sessions = only(Samples.PARSER))
        home(hub)
        rule.onNode(hasText("Refactor parser")).performCustomAccessibilityActionWithLabel(str(R.string.session_rename))
        rule.waitForIdle()
        // Rename opens the menu's rename sheet; nothing goes until it's saved.
        rule.onNode(hasSetTextAction()).assertExists()
        assertTrue(hub.calls.isEmpty())
    }

    @Test fun aPickThatDoesNotFitLeavesThatWayWithoutASwipe() {
        // Stop doesn't fit a session that isn't a job: no swipe at all, never something else.
        CardSwipePref.set(context, CardSwipes(left = SwipeChoice.Stop, right = SwipeChoice.Nothing))
        home(DemoStation(sessions = only(Samples.MID)))
        assertTrue(rule.onNode(hasText("Mid sprint notes")).customActions().isEmpty())
    }

    @Test fun aCodexCardAtWorkHasNoEndSessionSwipe() {
        // End session fits only a claude agents job: a Codex card picked for it doesn't swipe that way (owner, 2026-12-07).
        CardSwipePref.set(context, CardSwipes(left = SwipeChoice.Stop, right = SwipeChoice.Nothing))
        val codex = only(Samples.PARSER).single().copy(engine = com.prudnikweb.hypernova.data.EngineKind.CODEX)
        home(DemoStation(sessions = listOf(codex)))
        assertTrue(rule.onNode(hasText("Refactor parser")).customActions().isEmpty())
    }

    // ─── All servers ───

    private fun everywhere(): Pair<DemoStation, Everywhere> {
        val vega = DemoStation(sessions = only(Samples.BUILD, Samples.ZETA))
        val mini = DemoStation(
            sessions = listOf(Samples.session("s-mini", "Mini backup", ChatState.Resting, 10, project = "backup")),
            link = com.prudnikweb.hypernova.data.Reach(ReachState.Cut),
            approvals = emptyMap(),
        )
        val e = Everywhere(
            listOf(
                ServerStatus("vega", "vega", ReachState.Open, needsYou = 1, active = true) to vega,
                ServerStatus("mini", "mini", ReachState.Cut, needsYou = 0, active = false) to mini,
            ),
            pickedName = "vega",
            onOpen = { server, id -> spy.opened += "$server:$id" },
            onNewSession = { server -> newSessions += server },
        )
        return vega to e
    }

    @Config(qualifiers = "+h1200dp")
    @Test fun allServersTagsEachCardAndSaysAll() {
        val (vega, e) = everywhere()
        home(vega, e, ServerChoice(e.servers.map { it.first }, {}, {}, all = true))
        rule.onNodeWithText(str(R.string.servers_all_chip), useUnmergedTree = true).assertExists()
        // `title@vega` (2026-11-10): the computer after the title; TalkBack hears the project on it.
        rule.onNode(hasText("Fix the build")).assert(hasContentDescription("on vega", substring = true))
        rule.onNode(hasText("Mini backup")).assert(hasContentDescription("on " + str(R.string.servers_tag_offline, "mini"), substring = true))
        // A card opens on its own computer.
        rule.onNodeWithText("Mini backup").performClick()
        assertEquals(listOf("mini:s-mini"), spy.opened)
        rule.snap("home_all_servers")
    }

    /** Owner, 2026-11-11: "One Step per hold don't include all". A hold steps once and opens nothing; a tap still opens the list. */
    @Test fun holdingTheServerKeyStepsOnceAndATapStillOpensTheList() {
        val vega = DemoStation(sessions = only(Samples.BUILD))
        var steps = 0
        val two = listOf(
            ServerStatus("vega", "vega", ReachState.Open, needsYou = 0, active = true),
            ServerStatus("mini", "mini", ReachState.Open, needsYou = 0, active = false),
        )
        home(vega, servers = ServerChoice(two, {}, {}, onNext = { steps++ }))
        val key = hasClickLabel(str(R.string.servers_chip_label))
        rule.onNode(key).assert(SemanticsMatcher("long-click labelled Next") { it.config.getOrNull(SemanticsActions.OnLongClick)?.label == str(R.string.servers_next_label) })
        rule.onNode(key).performTouchInput { longClick() }
        rule.waitForIdle()
        assertEquals(1, steps)
        rule.onNodeWithText(str(R.string.servers_title)).assertDoesNotExist()
        rule.onNode(key).performClick()
        rule.waitForIdle()
        assertEquals(1, steps)
        rule.onNodeWithText(str(R.string.servers_title)).assertExists()
    }

    @Test fun withOneServerTheKeyHasNoHold() {
        val vega = DemoStation(sessions = only(Samples.BUILD))
        var steps = 0
        val one = listOf(ServerStatus("vega", "vega", ReachState.Open, needsYou = 0, active = true))
        home(vega, servers = ServerChoice(one, {}, {}, onNext = { steps++ }))
        rule.onNode(hasClickLabel(str(R.string.servers_chip_label))).assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick))
        assertEquals(0, steps)
    }

    /** Owner, 2026-10-31: with All servers chosen, Settings' chip said "vega". It says All on every tab. */
    @Test fun settingsHasNoServerPicker() {
        val (vega, e) = everywhere()
        home(vega, e, ServerChoice(e.servers.map { it.first }, {}, {}, all = true))
        rule.onAllNodes(hasText(str(R.string.prefs_page), ignoreCase = true), useUnmergedTree = true).onFirst().performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.servers_all_chip), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun allServersNewSessionAsksWhichComputer() {
        val (vega, e) = everywhere()
        home(vega, e, ServerChoice(e.servers.map { it.first }, {}, {}, all = true))
        rule.onNode(newSessionButton()).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(str(R.string.servers_new_on)).assertExists()
        // Only a linked computer can be picked.
        rule.onNode(hasClickLabel(str(R.string.servers_new_on_label, "mini"))).assertIsNotEnabled()
        rule.snap("home_server_picker")
        rule.onNode(hasClickLabel(str(R.string.servers_new_on_label, "vega"))).performClick()
        rule.waitForIdle()
        assertEquals(listOf("vega"), newSessions)
    }

    @Test fun oneComputerNewSessionGoesStraightToTheSheet() {
        home(DemoStation(sessions = only(Samples.MID)))
        rule.onNode(newSessionButton()).performClick()
        assertEquals(listOf("here"), newSessions)
    }
}
