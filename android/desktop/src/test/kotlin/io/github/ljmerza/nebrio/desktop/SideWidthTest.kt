package io.github.ljmerza.nebrio.desktop

import androidx.compose.ui.unit.dp
import io.github.ljmerza.nebrio.data.Log
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** How wide the side pane is: where its line may go, how far it moves for a pointer, and what's kept. */
class SideWidthTest {
    @get:Rule val temp = TemporaryFolder()
    private val log = object : Log {
        override fun d(tag: String, message: String) {}
        override fun w(tag: String, message: String) {}
    }
    private fun home() = temp.root.toPath().resolve("home")

    @Test fun itStartsWhereTheSheetAlwaysWasAndStaysBetweenItsLimits() {
        DesktopStorage(home(), log).use { s ->
            val side = SideWidth(s.prefs(Zoom.PREFS))
            assertEquals(580.dp, side.width)
            side.set(100.dp)
            assertEquals("not narrower than it can be read", SideWidth.MIN, side.width)
            side.set(5000.dp)
            assertEquals("not wider than a list and lines can use", SideWidth.MAX, side.width)
            side.set(900.dp, most = 700.dp)
            assertEquals("the chat keeps its room: the window's say", 700.dp, side.width)
            side.set(900.dp, most = 300.dp)
            assertEquals("a window with no room for it still gets the narrowest", SideWidth.MIN, side.width)
        }
    }

    @Test fun whatsKeptIsKeptAndAWrongFileIsNotAWidth() {
        DesktopStorage(home(), log).use { s ->
            val side = SideWidth(s.prefs(Zoom.PREFS))
            side.set(777.dp)
            side.keep()
            s.flush()
        }
        DesktopStorage(home(), log).use { s ->
            assertEquals(777.dp, SideWidth(s.prefs(Zoom.PREFS)).width)
            for (bad in listOf(0, 20, 439, 1201, 99_999)) {
                s.prefs(Zoom.PREFS).edit().putInt("sidePaneDp", bad).apply()
                assertEquals("$bad", SideWidth.DEFAULT, SideWidth(s.prefs(Zoom.PREFS)).width)
            }
        }
    }

    // The block of list, chat and pane is centered in a window with room to spare: the line is where the pane's left edge is.
    private fun room(slack: Int = 0, squeeze: Int = 0) = DragRoom(slack.dp, squeeze.dp, 1200.dp)

    @Test fun withNoRoomToSpareTheLineMovesAsFarAsThePointer() {
        assertEquals(100.dp, SideWidth.widenBy(100.dp, room()))
        // From exactly full the block narrows as the pane does, and a block narrower than the window is centered: half as far.
        assertEquals("the other way, the block then narrowing", -200.dp, SideWidth.widenBy(-100.dp, room()))
    }

    @Test fun withRoomToSpareTheLineMovesHalfAsFarSoThePaneGrowsTwiceAsMuch() {
        assertEquals(100.dp, SideWidth.widenBy(50.dp, room(slack = 400)))
        assertEquals("the other way", -100.dp, SideWidth.widenBy(-50.dp, room(slack = 400)))
    }

    @Test fun pastTheRoomToSpareItIsAsFarAsThePointerAgain() {
        // 260 of room: the first 130 the pointer goes take it all (the pane grows 260), the rest are one to one.
        assertEquals(460.dp, SideWidth.widenBy(330.dp, room(slack = 260)))
    }

    @Test fun aSqueezedChatGivesItsWidthBackOneToOneBeforeTheBlockNarrows() {
        assertEquals(-60.dp, SideWidth.widenBy(-60.dp, room(squeeze = 140)))
        assertEquals(-(140 + 2 * 60).dp, SideWidth.widenBy(-200.dp, room(squeeze = 140)))
    }
}
