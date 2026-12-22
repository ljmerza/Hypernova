package com.prudnikweb.hypernova.data.vt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The escape sequences Claude Code, Codex, shells, less, vim and htop use (point 2). */
class VtSequenceTest {
    private val five = "11111\\e[2;1H22222\\e[3;1H33333\\e[4;1H44444\\e[5;1H55555"
    private fun full() = Rig(5, 5).say(five)

    @Test fun cursorMoves() {
        val rig = Rig(20, 10)
        assertEquals(4 to 2, rig.say("\\e[3;5H").at)
        assertEquals(4 to 0, rig.say("\\e[9A").at)
        assertEquals(4 to 3, rig.say("\\e[3B").at)
        assertEquals(6 to 3, rig.say("\\e[2C").at)
        assertEquals(5 to 3, rig.say("\\e[D").at)
        assertEquals(0 to 5, rig.say("\\e[2E").at)
        assertEquals(0 to 4, rig.say("\\e[F").at)
        assertEquals(9 to 4, rig.say("\\e[10G").at)
        assertEquals(9 to 1, rig.say("\\e[2d").at)
        assertEquals(10 to 1, rig.say("\\e[a").at)
        assertEquals(10 to 2, rig.say("\\e[e").at)
        assertEquals(2 to 2, rig.say("\\e[3`").at)
        assertEquals(19 to 9, rig.say("\\e[99;99f").at)
        assertEquals(0 to 0, rig.say("\\e[H").at)
    }

    @Test fun erasing() {
        assertEquals(listOf("11111", "22222", "33", "", ""), full().say("\\e[3;3H\\e[J").screen)
        assertEquals(listOf("", "", "   33", "44444", "55555"), full().say("\\e[3;3H\\e[1J").screen)
        assertEquals(listOf("", "", "", "", ""), full().say("\\e[2J").screen)
        assertEquals("33", full().say("\\e[3;3H\\e[K").screen[2])
        assertEquals("   33", full().say("\\e[3;3H\\e[1K").screen[2])
        assertEquals("", full().say("\\e[3;3H\\e[2K").screen[2])
        assertEquals("3  33", full().say("\\e[3;2H\\e[2X").screen[2])
        // Erased cells take the background in force, and nothing else.
        val style = full().say("\\e[1;44m\\e[2J").style(3, 3)
        assertEquals(VtColour.indexed(4), style.bg)
        assertFalse(style.bold)
    }

    @Test fun insertingAndDeleting() {
        assertEquals("ab  cde", Rig().say("abcde\\e[3G\\e[2@").screen[0])
        assertEquals("abe", Rig().say("abcde\\e[3G\\e[2P").screen[0])
        assertEquals("abXYcde", Rig().say("abcde\\e[3G\\e[4hXY\\e[4l").screen[0])
        assertEquals(listOf("11111", "", "22222", "33333", "44444"), full().say("\\e[2;1H\\e[L").screen)
        assertEquals(listOf("11111", "44444", "55555", "", ""), full().say("\\e[2;1H\\e[2M").screen)
    }

    @Test fun scrollRegions() {
        val rig = full().say("\\e[2;4r")
        assertEquals(0 to 0, rig.at)
        rig.say("\\e[4;1H\nx")
        assertEquals(listOf("11111", "33333", "44444", "x", "55555"), rig.screen)
        assertEquals(emptyList<String>(), rig.history)
        rig.say("\\e[2;1H\\eM")
        assertEquals(listOf("11111", "", "33333", "44444", "55555"), rig.screen)
        assertEquals(listOf("11111", "44444", "", "", "55555"), rig.say("\\e[2S").screen)
        assertEquals(listOf("11111", "", "44444", "", "55555"), rig.say("\\e[T").screen)
        assertEquals(listOf("11111", "", "", "44444", "55555"), rig.say("\\e[2;1H\\e[L").screen)
    }

    @Test fun linesLeavingTheTopGoToTheHistory() {
        val rig = full().say("\r\n6\r\n7")
        assertEquals(listOf("11111", "22222"), rig.history)
        assertEquals(listOf("33333", "44444", "55555", "6", "7"), rig.screen)
        assertEquals(emptyList<String>(), rig.say("\\e[3J").history)
    }

    @Test fun tabStops() {
        assertEquals(8 to 0, Rig().say("\t").at)
        assertEquals(3 to 0, Rig().say("\\e[4G\\eH\r\t").at)
        // The stop at 9 cleared: the next one is 17.
        assertEquals(16 to 0, Rig().say("\\e[9G\\e[g\r\t").at)
        assertEquals(19 to 0, Rig().say("\\e[3g\t").at)
        assertEquals(16 to 0, Rig().say("\\e[2I").at)
        assertEquals(8 to 0, Rig().say("\\e[2I\\e[Z").at)
    }

    @Test fun saveAndRestoreTheCursor() {
        for ((save, restore) in listOf("\\e7" to "\\e8", "\\e[s" to "\\e[u", "\\e[?1048h" to "\\e[?1048l")) {
            val rig = Rig().say("\\e[2;3H\\e[31m$save\\e[H\\e[0m$restore" + "x")
            assertEquals(3 to 1, rig.at)
            assertEquals(VtColour.indexed(1), rig.style(2, 1).fg)
        }
    }

    @Test fun colours() {
        fun fg(sgr: String) = Rig().say("\\e[${sgr}mx").style(0).fg
        assertEquals(VtColour.indexed(1), fg("31"))
        assertEquals(VtColour.indexed(9), fg("91"))
        assertEquals(VtColour.indexed(200), fg("38;5;200"))
        assertEquals(VtColour.indexed(200), fg("38:5:200"))
        assertEquals(VtColour.rgb(1, 2, 3), fg("38;2;1;2;3"))
        assertEquals(VtColour.rgb(1, 2, 3), fg("38:2:1:2:3"))
        assertEquals(VtColour.rgb(1, 2, 3), fg("38:2::1:2:3"))
        assertEquals(VtColour.Default, fg("31;39"))
        val s = Rig().say("\\e[48;2;9;8;7;93;58:5:4;1mx").style(0)
        assertEquals(VtColour.rgb(9, 8, 7), s.bg)
        assertEquals(VtColour.indexed(11), s.fg)
        assertEquals(VtColour.indexed(4), s.underlineColour)
        assertTrue(s.bold)
        assertEquals(VtColour.indexed(12), Rig().say("\\e[104mx").style(0).bg)
        // A colour that's cut short doesn't turn its numbers into other attributes.
        assertEquals(VtStyle.Plain, Rig().say("\\e[38;5mx").style(0))
    }

    @Test fun attributes() {
        val all = Rig().say("\\e[1;2;3;4;5;7;8;9;53mx").style(0)
        assertTrue(all.bold && all.dim && all.italic && all.blink && all.inverse && all.hidden && all.strike && all.overline)
        assertEquals(VtUnderline.Single, all.underline)
        assertEquals(VtStyle.Plain, Rig().say("\\e[1;2;3;4;5;7;8;9;53m\\e[22;23;24;25;27;28;29;55mx").style(0))
        assertEquals(VtStyle.Plain, Rig().say("\\e[1;31m\\e[mx").style(0))
        for ((sgr, kind) in listOf(
            "4:1" to VtUnderline.Single, "4:2" to VtUnderline.Double, "21" to VtUnderline.Double, "4:3" to VtUnderline.Curly,
            "4:4" to VtUnderline.Dotted, "4:5" to VtUnderline.Dashed, "4;4:0" to VtUnderline.None,
        )) assertEquals(sgr, kind, Rig().say("\\e[${sgr}mx").style(0).underline)
        // Not SGR, though it ends in m: xterm's modifyOtherKeys.
        assertEquals(VtStyle.Plain, Rig().say("\\e[>4;2mx").style(0))
    }

    @Test fun theAlternateScreenKeepsTheMainOne() {
        val rig = Rig(10, 3).say("a\r\nb\r\nc\r\nd")
        rig.say("\\e[?1049h")
        assertTrue(rig.snap.modes.alternateScreen)
        assertEquals(emptyList<String>(), rig.history)
        assertEquals(listOf("", "", ""), rig.screen)
        rig.say("\\e[Hfull\r\n\n\n\nscreen")
        assertEquals(emptyList<String>(), rig.history)
        rig.say("\\e[?1049l")
        assertEquals(listOf("a"), rig.history)
        assertEquals(listOf("b", "c", "d"), rig.screen)
        assertEquals(1 to 2, rig.at)
        assertEquals("main", Rig().say("main\\e[?47h\\e[Halt\\e[?47l").screen[0])
        assertEquals("", Rig().say("\\e[?1047halt\\e[?1047l\\e[?47h").screen[0])
    }

    @Test fun originMode() {
        val rig = Rig(10, 6).say("\\e[2;4r\\e[?6h\\e[Hx")
        assertEquals("x", rig.screen[1])
        rig.say("\\e[99;1Hy")
        assertEquals("y", rig.screen[3])
        rig.say("\\e[6n")
        assertEquals(listOf("\\e[3;2R"), rig.replies)
        assertEquals(0 to 0, rig.say("\\e[?6l").at)
    }

    @Test fun modesAreKept() {
        val on = Rig().say("\\e[?1h\\e=\\e[?2004h\\e[?1002h\\e[?1006h\\e[?1004h\\e[?5h\\e[20h").snap.modes
        assertEquals(
            VtModes(applicationCursor = true, applicationKeypad = true, bracketedPaste = true, mouse = VtMouseMode.Drag,
                mouseEncoding = VtMouseEncoding.Sgr, focusReports = true, reverseScreen = true, newline = true), on,
        )
        for ((n, mode) in listOf(9 to VtMouseMode.Press, 1000 to VtMouseMode.Click, 1002 to VtMouseMode.Drag, 1003 to VtMouseMode.Any)) {
            assertEquals(mode, Rig().say("\\e[?${n}h").vt.modes.mouse)
            assertEquals(VtMouseMode.Off, Rig().say("\\e[?${n}h\\e[?${n}l").vt.modes.mouse)
        }
        assertEquals(VtMouseEncoding.Utf8, Rig().say("\\e[?1005h").vt.modes.mouseEncoding)
        assertEquals(VtMouseEncoding.Urxvt, Rig().say("\\e[?1015h").vt.modes.mouseEncoding)
        assertEquals(VtModes(), Rig().say("\\e[?1;2004;1003h\\e=\\ec").vt.modes)
        assertEquals(VtModes(), Rig().say("\\e[?1;6h\\e=\\e[4h\\e[!p").vt.modes)
    }

    @Test fun synchronizedOutputHoldsThePicture() {
        val rig = Rig().say("before")
        val before = rig.vt.snapshot()
        rig.say("\\e[?2026h\\e[2J\\e[Hhalf")
        assertTrue(rig.vt.modes.synchronized)
        assertTrue(before === rig.vt.snapshot())
        assertEquals("half", rig.vt.snapshot(evenIfHeld = true).screen[0].text())
        rig.say(" done\\e[?2026l")
        assertEquals("half done", rig.screen[0])
    }

    @Test fun theCursorsShapeAndWhetherItShows() {
        assertNull(Rig().snap.cursor.shape)
        for ((n, shape, blink) in listOf(
            Triple(1, VtCursorShape.Block, true), Triple(2, VtCursorShape.Block, false), Triple(3, VtCursorShape.Underline, true),
            Triple(4, VtCursorShape.Underline, false), Triple(5, VtCursorShape.Bar, true), Triple(6, VtCursorShape.Bar, false),
        )) {
            val c = Rig().say("\\e[$n q").snap.cursor
            assertEquals(shape, c.shape)
            assertEquals(blink, c.blink)
        }
        assertNull(Rig().say("\\e[5 q\\e[0 q").snap.cursor.shape)
        assertFalse(Rig().say("\\e[?25l").snap.cursor.visible)
        assertTrue(Rig().say("\\e[?25l\\e[?25h").snap.cursor.visible)
    }

    @Test fun titles() {
        val rig = Rig().say("\\e]0;one\u0007")
        assertEquals("one", rig.snap.title)
        rig.say("\\e]2;two; 漢\\e\\")
        assertEquals("two; 漢", rig.snap.title)
        rig.say("\\e[22;0t\\e]2;three\u0007\\e[23;0t")
        assertEquals("two; 漢", rig.snap.title)
        assertEquals(listOf("one", "two; 漢", "three", "two; 漢"), rig.events.filterIsInstance<VtEvent.Title>().map { it.title })
        assertEquals("", rig.screen[0])
    }

    @Test fun links() {
        val rig = Rig().say("\\e]8;id=7;https://x.test/a;b\\e\\go\\e]8;;\\e\\ no")
        assertEquals(VtLink("https://x.test/a;b", "7"), rig.style(0).link)
        assertEquals(VtLink("https://x.test/a;b", "7"), rig.style(1).link)
        assertNull(rig.style(3).link)
        // SGR doesn't end a link, and one too long to open isn't kept.
        assertEquals("https://x.test", Rig().say("\\e]8;;https://x.test\u0007\\e[0mx").style(0).link?.uri)
        assertNull(Rig().say("\\e]8;;https://x.test/" + "a".repeat(9000) + "\u0007x").style(0).link)
    }

    @Test fun theClipboardIsOnlyAskedFor() {
        val rig = Rig().say("\\e]52;c;aGVsbG8g5ryi\u0007\\e]52;p;?\\e\\")
        assertEquals(listOf<VtEvent>(VtEvent.Clipboard("c", "hello 漢"), VtEvent.Clipboard("p", null)), rig.events)
        assertEquals("", rig.screen[0])
        assertEquals(emptyList<VtEvent>(), Rig().say("\\e]52;c;!!!\u0007").events)
    }

    @Test fun reports() {
        val rig = Rig().say("\\e[c\\e[>c\\e[5n\\e[3;4H\\e[6n\\e[?6n\\e[?2026\$p\\e[?2004h\\e[?2004\$p\\e[?12345\$p\\e[18t")
        assertEquals(
            listOf("\\e[?1;2c", "\\e[>0;276;0c", "\\e[0n", "\\e[3;4R", "\\e[?3;4R", "\\e[?2026;2\$y", "\\e[?2004;1\$y", "\\e[?12345;0\$y", "\\e[8;5;20t"),
            rig.replies,
        )
        assertEquals("", rig.screen[2])
        // An answer isn't a question: nothing comes back for one.
        assertEquals(emptyList<String>(), Rig().say("\\e[?1;2c\\e[>0;276;0c\\e[0n").replies)
    }

    @Test fun whatIsUnknownIsPassedOverWhole() {
        for (unknown in listOf(
            "\\e[?9999h", "\\e[12;34!~", "\\e[>1u", "\\e[<u", "\\e[?u", "\\e[=c", "\\e[1 @", "\\e#3", "\\e%G", "\\eN",
            "\\eP\$qm\\e\\", "\\eP+q544e\u0007more\\e\\", "\\e_Gi=31;AAAA\\e\\", "\\e^pm\\e\\", "\\eXsos\\e\\", "\\e]11;?\u0007", "\\e]133;A\\e\\",
            "\\e]1337;File=:AAAA\u0007", "\\e[1;2\u0018", "\\e]0;x\u001a", "\\e[" + "1;".repeat(100) + "z", "\\e[" + "9".repeat(40) + "z", "\u009b1;2z", "\u009d133;A\u009c",
        )) assertEquals(unknown, "ab", Rig().say("a${unknown}b").screen[0])
    }

    @Test fun controlsInsideASequenceStillAct() {
        assertEquals(listOf("a", "   b"), Rig().say("a\\e[\r\n3Cb").shown)
    }

    @Test fun repeatAndAlignment() {
        assertEquals("aaaa", Rig().say("a\\e[3b").screen[0])
        assertEquals("❤️❤️❤️", Rig().say("❤️\\e[2b").screen[0])
        assertEquals(List(3) { "EEEE" }, Rig(4, 3).say("\\e#8").screen)
        assertEquals(listOf("x"), Rig().say("junk\\e[2;3r\\ecx").shown)
    }
}
