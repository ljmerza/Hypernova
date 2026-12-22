package com.prudnikweb.hypernova.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.live.FakeDaemon
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.session
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.snapshot
import com.prudnikweb.hypernova.data.live.FakeDaemon.Companion.usage
import com.prudnikweb.hypernova.desktop.DesktopRig.choose
import com.prudnikweb.hypernova.desktop.DesktopRig.inPane
import com.prudnikweb.hypernova.desktop.DesktopRig.pairedWith
import com.prudnikweb.hypernova.desktop.DesktopRig.row
import com.prudnikweb.hypernova.desktop.DesktopRig.shell
import com.prudnikweb.hypernova.desktop.DesktopRig.until
import com.prudnikweb.hypernova.desktop.ui.FILTER_TAG
import com.prudnikweb.hypernova.desktop.ui.RootScreen
import com.prudnikweb.hypernova.desktop.ui.SORT_TAG
import com.prudnikweb.hypernova.desktop.ui.USAGE_TAG
import com.prudnikweb.hypernova.ui.components.IsMenuBox
import com.prudnikweb.hypernova.ui.theme.Hue
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * The desktop's menus as desktop menus (owner, 2026-12-17): one small box at the pointer or under a button, for the filter, the sort, the
 * usage and the session menu, through the real screen and hub. What a menu offers and does is SessionMenuTest's.
 */
@OptIn(ExperimentalTestApi::class)
class MenuBoxTest {
    private lateinit var d: FakeDaemon
    private fun word(key: Str) = DesktopStrings.getString(key)

    private val held = "Table of contents in PDFs"
    private val working = "Stream invoice exports"
    private val job = "Nightly dependency check"

    private fun sessions() = listOf(
        session("s1", state = "resting", title = held) { put("workspaceName", "quillpad").put("llm", "claude-opus-5-5").put("depth", "high").put("tty", JSONObject().put("ref", "t1")) },
        session("s2", state = "busy", title = working) { put("workspaceName", "invoices") },
        session("s3", state = "busy", title = job) { put("workspaceName", "invoices").put("runsAsJob", "job-3").put("engineBusy", true) },
        session("s4", state = "busy", title = "Lint the parser") { put("engine", "codex") },
    )

    @Before fun fresh() {
        DesktopRig.reset()
        d = FakeDaemon("vega", lan = true)
        val now = System.currentTimeMillis()
        d.snapshot = snapshot("vega", sessions = sessions(), usage = usage(31.0, 62.0, now + 3 * 3_600_000L, now + 4 * 86_400_000L)) {
            put("backends", JSONArray().put(JSONObject().put("ref", "anthropic").put("handle", "Anthropic").put("category", "subscription").put("shipped", true)))
        }
    }

    @After fun tearDown() {
        DesktopRig.reset()
        d.close()
    }

    private fun ComposeUiTest.up() {
        setContent { RootScreen(shell, reduced = true) }
        pairedWith(d)
        until("the sessions") { (Kernel.running?.chats?.size ?: 0) >= 4 }
        waitForIdle()
    }

    private val DpRect.width get() = right - left
    private val DpRect.height get() = bottom - top

    private val isBox = SemanticsMatcher.keyIsDefined(IsMenuBox)
    private fun ComposeUiTest.boxes() = onAllNodes(isBox)
    private fun ComposeUiTest.noBox() = boxes().assertCountEquals(0)

    /** The boxes' places, the leftmost first. */
    private fun ComposeUiTest.places(): List<DpRect> =
        (0 until boxes().fetchSemanticsNodes().size).map { boxes()[it].getBoundsInRoot() }.sortedBy { it.left }

    private fun ComposeUiTest.item(name: String, key: Str): SemanticsNodeInteraction =
        onNode(hasText(word(key)) and hasClickAction() and hasAnyAncestor(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, name)))

    private fun ComposeUiTest.key(k: Key, shift: Boolean = false) {
        onAllNodes(isRoot()).onLast().performKeyInput { if (shift) withKeyDown(Key.ShiftLeft) { pressKey(k) } else pressKey(k) }
        waitForIdle()
    }

    private fun ComposeUiTest.menuAt(name: String, x: Float, y: Float) {
        row(name).performMouseInput { rightClick(Offset(x, y)) }
        waitForIdle()
    }

    private fun assertInside(r: DpRect, w: Int, h: Int) =
        assertTrue("$r in ${w}x$h", r.left.value >= 0f && r.top.value >= 0f && r.right.value <= w && r.bottom.value <= h)

    // ─── 1. One box ───

    @Test fun theFilterTheSortTheUsageAndTheSessionMenuAreTheSameBox() = runDesktopComposeUiTest(1200, 900) {
        up()
        onNode(hasContentDescription(Ui.filter_title.text(), substring = true)).performClick()
        waitForIdle()
        onNode(hasTestTag(FILTER_TAG) and isBox).assertExists()
        onNode(hasContentDescription(Ui.sort_title.text(), substring = true)).performClick()
        waitForIdle()
        onNode(hasTestTag(SORT_TAG) and isBox).assertExists()
        key(Key.Escape)
        noBox()
        onNode(hasContentDescription("Limits", substring = true)).performClick()
        waitForIdle()
        onNode(hasTestTag(USAGE_TAG) and isBox).assertExists()
        key(Key.Escape)
        noBox()
        menuAt(held, 100f, 10f)
        boxes().assertCountEquals(1)
        item(held, Str.session_rename).assertExists()
    }

    @Test fun itStaysInsideTheWindowWhereverItIsOpened() = runDesktopComposeUiTest(600, 700) {
        up()
        val r = row("Lint the parser").getBoundsInRoot()
        // The last row, at its far corner: there's no room to the right or below.
        menuAt("Lint the parser", r.width.value - 3f, r.height.value - 3f)
        assertInside(places().single(), 600, 700)
        key(Key.Escape)
        menuAt(held, r.width.value - 3f, 3f)
        assertInside(places().single(), 600, 700)
    }

    @Test fun aClickOutsideAndEscapeCloseItAndTheArrowsWalkItAndEnterPicks() = runDesktopComposeUiTest(1200, 900) {
        up()
        menuAt(held, 100f, 10f)
        item(held, Str.session_rename).assertIsFocused()
        key(Key.DirectionDown)
        item(held, Str.session_menu_mode).assertIsFocused()
        key(Key.DirectionUp)
        item(held, Str.session_rename).assertIsFocused()
        // Enter picks: Rename opens its field.
        key(Key.Enter)
        onNode(hasSetTextAction() and hasContentDescription(word(Str.session_name))).assertIsFocused()
        key(Key.Escape)
        noBox()
        menuAt(held, 100f, 10f)
        boxes().assertCountEquals(1)
        inPane(Ui.desk_pane_none.text()).performClick()
        waitForIdle()
        noBox()
    }

    // ─── 2. The session menu ───

    @Test fun theOtherButtonOpensItAtThePointer() = runDesktopComposeUiTest(1200, 900) {
        up()
        val r = row(held).getBoundsInRoot()
        menuAt(held, 120f, 10f)
        val b = places().single()
        assertEquals((r.left + 120.dp).value, b.left.value, 3f)
        assertEquals((r.top + 10.dp).value, b.top.value, 3f)
    }

    @Test fun theMenuKeyAndShiftF10OpenItAtTheRowAndAClickOnTheNameUnderTheName() = runDesktopComposeUiTest(1200, 900) {
        up()
        key(Key.DirectionDown)
        val first = listOf(held, working, job, "Lint the parser").single { n -> runCatching { row(n).assertIsSelected() }.isSuccess }
        val r = row(first).getBoundsInRoot()
        key(Key.Menu)
        var b = places().single()
        assertEquals("starts where the row does", r.left.value, b.left.value, 3f)
        assertTrue("at the row: $b, $r", kotlin.math.abs(b.top.value - r.bottom.value) < 8f || kotlin.math.abs(b.bottom.value - r.top.value) < 8f)
        key(Key.Escape)
        key(Key.F10, shift = true)
        b = places().single()
        assertEquals(r.left.value, b.left.value, 3f)
        key(Key.Escape)
        val name = inPane(first).getBoundsInRoot()
        inPane(first).performClick()
        waitForIdle()
        b = places().single()
        assertTrue("under the name: $b, $name", b.top.value >= name.bottom.value - 1f && b.top.value <= name.bottom.value + 10f)
        assertEquals(name.left.value, b.left.value, 3f)
    }

    @Test fun rowsAreAboutThirtyTwoWithTheirMarksAndWhatEndsOrRemovesIsLastApartAndRed() = runDesktopComposeUiTest(1200, 900) {
        up()
        menuAt(job, 100f, 10f)
        val keys = listOf(Str.session_rename, Str.session_menu_mode, Str.llm, Str.effort, Str.as_mcp, Str.session_restart_full, Str.session_stop, Str.session_remove)
        val at = keys.map { item(job, it).getBoundsInRoot() }
        for ((k, r) in keys.zip(at)) {
            if (k == Str.session_restart_full) continue
            assertTrue("$k is about 32dp: ${r.height}", r.height.value in 28f..38f)
        }
        // After the rest, with more room above them than between the others.
        val gap = { a: DpRect, b: DpRect -> b.top.value - a.bottom.value }
        for (i in 1 until at.size) assertTrue("in order at $i", at[i].top >= at[i - 1].bottom)
        val ending = keys.indexOf(Str.session_stop)
        assertTrue("End session is set apart: ${gap(at[ending - 1], at[ending])} against ${gap(at[0], at[1])}", gap(at[ending - 1], at[ending]) >= gap(at[0], at[1]) + 3f)
        for (k in listOf(Str.session_stop, Str.session_remove)) assertTrue("$k is red", red(item(job, k)) > 8)
        assertEquals("Rename isn't", 0, red(item(job, Str.session_rename)))
        picture("menu-box-session-0")
    }

    /** The window and what's over it, as a person sees them, in build/renders for someone to look at. */
    private fun ComposeUiTest.picture(name: String) {
        waitForIdle()
        val roots = onAllNodes(isRoot())
        val out = roots.onFirst().captureToImage().toAwtImage().let { under ->
            BufferedImage(under.width, under.height, BufferedImage.TYPE_INT_ARGB).also { it.createGraphics().drawImage(under, 0, 0, null) }
        }
        if (roots.fetchSemanticsNodes().size > 1) {
            val over = roots.onLast()
            val at = over.fetchSemanticsNode().positionInRoot.takeIf { it.isValid() } ?: Offset.Zero
            out.createGraphics().drawImage(over.captureToImage().toAwtImage(), at.x.toInt(), at.y.toInt(), null)
        }
        val dir = File(System.getProperty("hypernova.renders") ?: "build/renders").apply { mkdirs() }
        ImageIO.write(out, "png", File(dir, "$name.png"))
    }

    /** How many pixels of the node are the alarm colour. */
    private fun red(n: SemanticsNodeInteraction): Int {
        val img = n.captureToImage().toAwtImage()
        val a = Hue.alarm
        var count = 0
        for (x in 0 until img.width) for (y in 0 until img.height) {
            val p = img.getRGB(x, y)
            val dr = ((p shr 16) and 255) - (a.red * 255).toInt()
            val dg = ((p shr 8) and 255) - (a.green * 255).toInt()
            val db = (p and 255) - (a.blue * 255).toInt()
            if (dr * dr + dg * dg + db * db < 40 * 40) count++
        }
        return count
    }

    @Test fun modeAndEffortOpenBesideTheirRowWithTodaysChoiceTickedAndTheMenuStays() = runDesktopComposeUiTest(1200, 900) {
        up()
        menuAt(held, 100f, 10f)
        val modeRow = item(held, Str.session_menu_mode).getBoundsInRoot()
        item(held, Str.session_menu_mode).performClick()
        waitForIdle()
        var two = places()
        assertEquals(2, two.size)
        assertTrue("beside: ${two[0]}, ${two[1]}", two[1].left.value >= two[0].right.value - 1f)
        assertTrue("at its row", two[1].top.value <= modeRow.bottom.value && two[1].bottom.value >= modeRow.top.value)
        item(held, Str.session_rename).assertExists()
        onNode(hasText(word(Str.level_standard)) and hasAnyAncestor(isBox)).assertExists()
        key(Key.Escape)
        // Escape goes back a step: the menu's still there.
        assertEquals(1, places().size)
        item(held, Str.effort).performClick()
        waitForIdle()
        two = places()
        assertEquals(2, two.size)
        // Today's choice is ticked: "high".
        onAllNodes(isBox).assertCountEquals(2)
        onNode(hasText("High") and SemanticsMatcher.expectValue(SemanticsProperties.Selected, true) and hasAnyAncestor(isBox), useUnmergedTree = false).assertExists()
        onNode(hasText("Low") and SemanticsMatcher.expectValue(SemanticsProperties.Selected, false) and hasAnyAncestor(isBox)).assertExists()
        onNode(hasText("Low") and hasClickAction()).performClick()
        until("the effort") { d.count("POST", "/api/chats/s1/depth") == 1 }
        assertEquals("low", d.calls("POST", "/api/chats/s1/depth").last().json.getString("depth"))
    }

    @Test fun whereThereIsNoRoomBesideItOpensInTheMenusPlaceWithAWayBack() = runDesktopComposeUiTest(600, 700) {
        up()
        menuAt(held, 30f, 10f)
        val first = places().single()
        item(held, Str.session_menu_mode).performClick()
        waitForIdle()
        val now = places().single()
        // Where the menu was, kept inside the window: it covers it, as a wider box that has no room to either side must.
        assertTrue("in the menu's place: $first, $now", now.left < first.right && now.right > first.left && now.top < first.bottom && now.bottom > first.top)
        assertInside(now, 600, 700)
        item(held, Str.session_rename).assertDoesNotExist()
        // The way back: the menu is back.
        onNode(hasText(word(Str.go_previous)) and hasClickAction()).performClick()
        waitForIdle()
        item(held, Str.session_rename).assertExists()
        assertEquals(1, places().size)
    }

    @Test fun renameOpensWhereTheNameStandsAsAFieldInTheBox() = runDesktopComposeUiTest(1200, 900) {
        up()
        val r = row(held).getBoundsInRoot()
        menuAt(held, 100f, 10f)
        item(held, Str.session_rename).performClick()
        waitForIdle()
        val field = onNode(hasSetTextAction() and hasContentDescription(word(Str.session_name)) and hasAnyAncestor(isBox))
        field.assertIsFocused()
        val b = places().single()
        assertEquals("where the row's name is: $b, $r", r.left.value, b.left.value, 3f)
        assertEquals(r.top.value, b.top.value, 3f)
        assertTrue("a box, not a sheet: ${b.width}", b.width.value <= 480f)
        // The same field again from the open session's name.
        key(Key.Escape)
        choose(held)
        val name = inPane(held).getBoundsInRoot()
        inPane(held).performClick()
        waitForIdle()
        item(held, Str.session_rename).performClick()
        waitForIdle()
        val p = places().single()
        assertEquals(name.left.value, p.left.value, 3f)
        assertEquals(name.top.value, p.top.value, 3f)
    }

    // ─── 5. What a screen reader is told ───

    @Test fun itIsNamedByTheSessionAndEveryRowIsAButton() = runDesktopComposeUiTest(1200, 900) {
        up()
        menuAt(held, 100f, 10f)
        onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, held)).assertCountEquals(1)
        for (k in listOf(Str.session_rename, Str.session_menu_mode, Str.llm, Str.effort, Str.as_mcp, Str.session_restart_full, Str.session_remove)) {
            assertEquals("$k", Role.Button, item(held, k).fetchSemanticsNode().config[SemanticsProperties.Role])
        }
    }

    // ─── Pictures, for someone to look at (build/renders/menus-*.png) ───

    private fun ComposeUiTest.pictures(size: String) {
        up()
        // One pane at a time in the narrow window: the list stays, and there's no open session to click the name of.
        val narrow = size.startsWith("600")
        if (!narrow) choose(working)
        picture("menus-$size-0-window")
        menuAt(held, 140f, 12f)
        picture("menus-$size-1-session-menu")
        item(held, Str.session_menu_mode).performClick()
        waitForIdle()
        picture("menus-$size-2-mode-beside")
        key(Key.Escape)
        item(held, Str.effort).performClick()
        waitForIdle()
        picture("menus-$size-3-effort-beside")
        key(Key.Escape)
        item(held, Str.session_rename).performClick()
        waitForIdle()
        picture("menus-$size-4-rename")
        key(Key.Escape)
        menuAt(job, 140f, 12f)
        picture("menus-$size-5-session-menu-job")
        key(Key.Escape)
        if (!narrow) {
            inPane(working).performClick()
            waitForIdle()
            picture("menus-$size-6-under-the-name")
            key(Key.Escape)
        }
        onNode(hasContentDescription(Ui.filter_title.text(), substring = true)).performClick()
        waitForIdle()
        picture("menus-$size-7-filter")
        key(Key.Escape)
        onNode(hasContentDescription("Limits", substring = true)).performClick()
        waitForIdle()
        picture("menus-$size-8-usage")
        key(Key.Escape)
    }

    @Test fun picturesWide() = runDesktopComposeUiTest(1600, 900) { pictures("1600x900") }
    @Test fun picturesOrdinary() = runDesktopComposeUiTest(1200, 800) { pictures("1200x800") }
    @Test fun picturesNarrow() = runDesktopComposeUiTest(600, 700) { pictures("600x700") }
}
