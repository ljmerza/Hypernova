package io.github.ljmerza.nebrio.data.vt

import io.github.ljmerza.nebrio.data.term.TermKey
import io.github.ljmerza.nebrio.data.term.sequence
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What to send for a key, a paste, the mouse and the focus, by the modes (point 4). */
class VtInputTest {
    private val none = VtModes()
    private val ctrl = VtMods(ctrl = true)
    private val alt = VtMods(alt = true)
    private val shift = VtMods(shift = true)

    private fun shown(b: ByteArray?): String? = b?.let { String(it).replace("\u001b", "\\e") }
    private fun key(k: VtNamedKey, mods: VtMods = VtMods.None, modes: VtModes = none) = shown(VtInput.key(VtKey.Named(k), mods, modes))
    private fun typed(t: String, mods: VtMods = VtMods.None) = shown(VtInput.key(VtKey.Typed(t), mods, none))

    @Test fun arrowsHomeAndEndByTheCursorKeysMode() {
        val app = VtModes(applicationCursor = true)
        for ((k, c) in listOf(VtNamedKey.Up to "A", VtNamedKey.Down to "B", VtNamedKey.Right to "C", VtNamedKey.Left to "D", VtNamedKey.Home to "H", VtNamedKey.End to "F")) {
            assertEquals("\\e[$c", key(k))
            assertEquals("\\eO$c", key(k, modes = app))
            assertEquals("\\e[1;5$c", key(k, ctrl, app))
        }
        assertEquals("\\e[1;2A", key(VtNamedKey.Up, shift))
        assertEquals("\\e[1;8D", key(VtNamedKey.Left, VtMods(shift = true, alt = true, ctrl = true)))
    }

    @Test fun functionAndEditingKeys() {
        assertEquals(
            listOf("\\eOP", "\\eOQ", "\\eOR", "\\eOS", "\\e[15~", "\\e[17~", "\\e[18~", "\\e[19~", "\\e[20~", "\\e[21~", "\\e[23~", "\\e[24~"),
            VtNamedKey.entries.filter { it.name.matches(Regex("F\\d+")) }.map { key(it) },
        )
        assertEquals("\\e[1;5P", key(VtNamedKey.F1, ctrl))
        assertEquals("\\e[15;2~", key(VtNamedKey.F5, shift))
        assertEquals(listOf("\\e[2~", "\\e[3~", "\\e[5~", "\\e[6~"), listOf(VtNamedKey.Insert, VtNamedKey.Delete, VtNamedKey.PageUp, VtNamedKey.PageDown).map { key(it) })
        assertEquals("\\e[3;5~", key(VtNamedKey.Delete, ctrl))
    }

    @Test fun enterTabEscapeAndBackspace() {
        assertEquals("\r", key(VtNamedKey.Enter))
        assertEquals("\\e\r", key(VtNamedKey.Enter, alt))
        assertEquals("\r\n", key(VtNamedKey.Enter, modes = VtModes(newline = true)))
        assertEquals("\t", key(VtNamedKey.Tab))
        assertEquals("\\e[Z", key(VtNamedKey.Tab, shift))
        assertEquals("\\e", key(VtNamedKey.Escape))
        assertEquals("\u007f", key(VtNamedKey.Backspace))
        assertEquals("\b", key(VtNamedKey.Backspace, ctrl))
        assertEquals("\\e\u007f", key(VtNamedKey.Backspace, alt))
    }

    @Test fun typingWithCtrlAndAlt() {
        assertEquals("a", typed("a"))
        assertEquals("漢", typed("漢"))
        assertEquals("\u0001", typed("a", ctrl))
        assertEquals("\u0003", typed("C", ctrl))
        assertEquals("\u0000", typed(" ", ctrl))
        assertEquals("\u001f", typed("/", ctrl))
        assertEquals("\\e", typed("[", ctrl))
        assertEquals("\\ex", typed("x", alt))
        assertEquals("\\e\u0004", typed("d", VtMods(alt = true, ctrl = true)))
        assertNull(typed(""))
    }

    @Test fun theNumberPad() {
        val app = VtModes(applicationKeypad = true)
        fun pad(c: Char, modes: VtModes) = shown(VtInput.key(VtKey.Keypad(c), VtMods.None, modes))
        assertEquals("5", pad('5', none))
        assertEquals("\r", pad('\r', none))
        assertEquals("\\eOu", pad('5', app))
        assertEquals("\\eOp", pad('0', app))
        assertEquals("\\eOM", pad('\r', app))
        assertEquals("\\eOk", pad('+', app))
        assertEquals("\\eOj", pad('*', app))
    }

    @Test fun theKeyRowsKeys() {
        for (k in TermKey.entries) assertArrayEquals(k.name, k.sequence().toByteArray(), VtInput.key(k, none))
        val app = VtModes(applicationCursor = true)
        assertEquals("\\eOA", shown(VtInput.key(TermKey.Up, app)))
        assertEquals("\\eOD", shown(VtInput.key(TermKey.Left, app)))
        assertEquals("\\e[Z", shown(VtInput.key(TermKey.ShiftTab, app)))
    }

    @Test fun aPaste() {
        assertEquals("a\rb\rc", shown(VtInput.paste("a\r\nb\nc", none)))
        val bracketed = VtModes(bracketedPaste = true)
        assertEquals("\\e[200~a\rb\\e[201~", shown(VtInput.paste("a\nb", bracketed)))
        // Nothing pasted can end the paste early.
        assertEquals("\\e[200~x␛[201~rm\\e[201~", shown(VtInput.paste("x\u001b[201~rm", bracketed)))
        assertEquals("\\e[200~x201~\\e[201~", shown(VtInput.paste("x\u009b201~", bracketed)))
    }

    private fun mouse(mode: VtMouseMode, enc: VtMouseEncoding, kind: VtMouseKind, button: VtMouseButton, col: Int = 2, row: Int = 4, mods: VtMods = VtMods.None) =
        VtInput.mouse(VtMouse(kind, button, col, row, mods), VtModes(mouse = mode, mouseEncoding = enc))

    @Test fun theMouseBySgr() {
        fun sgr(mode: VtMouseMode, kind: VtMouseKind, button: VtMouseButton, mods: VtMods = VtMods.None) =
            shown(mouse(mode, VtMouseEncoding.Sgr, kind, button, mods = mods))
        assertNull(sgr(VtMouseMode.Off, VtMouseKind.Press, VtMouseButton.Left))
        assertEquals("\\e[<0;3;5M", sgr(VtMouseMode.Click, VtMouseKind.Press, VtMouseButton.Left))
        assertEquals("\\e[<2;3;5m", sgr(VtMouseMode.Click, VtMouseKind.Release, VtMouseButton.Right))
        assertEquals("\\e[<64;3;5M", sgr(VtMouseMode.Click, VtMouseKind.Press, VtMouseButton.WheelUp))
        assertEquals("\\e[<65;3;5M", sgr(VtMouseMode.Click, VtMouseKind.Press, VtMouseButton.WheelDown))
        assertEquals("\\e[<17;3;5M", sgr(VtMouseMode.Click, VtMouseKind.Press, VtMouseButton.Middle, ctrl))
        assertNull(sgr(VtMouseMode.Click, VtMouseKind.Move, VtMouseButton.Left))
        assertEquals("\\e[<32;3;5M", sgr(VtMouseMode.Drag, VtMouseKind.Move, VtMouseButton.Left))
        assertNull(sgr(VtMouseMode.Drag, VtMouseKind.Move, VtMouseButton.None))
        assertEquals("\\e[<35;3;5M", sgr(VtMouseMode.Any, VtMouseKind.Move, VtMouseButton.None))
        // 9: presses of the buttons and nothing else.
        assertEquals("\\e[<0;3;5M", sgr(VtMouseMode.Press, VtMouseKind.Press, VtMouseButton.Left, ctrl))
        assertNull(sgr(VtMouseMode.Press, VtMouseKind.Release, VtMouseButton.Left))
    }

    @Test fun theMouseInTheOlderForms() {
        assertArrayEquals(byteArrayOf(0x1b, 0x5b, 0x4d, 32, 35, 37), mouse(VtMouseMode.Click, VtMouseEncoding.Default, VtMouseKind.Press, VtMouseButton.Left))
        assertArrayEquals(byteArrayOf(0x1b, 0x5b, 0x4d, 35, 35, 37), mouse(VtMouseMode.Click, VtMouseEncoding.Default, VtMouseKind.Release, VtMouseButton.Left))
        // Past column 95 the byte is above 127: it goes as one byte, not as a character.
        assertArrayEquals(byteArrayOf(0x1b, 0x5b, 0x4d, 32, 0x85.toByte(), 37), mouse(VtMouseMode.Click, VtMouseEncoding.Default, VtMouseKind.Press, VtMouseButton.Left, col = 100))
        assertNull(mouse(VtMouseMode.Click, VtMouseEncoding.Default, VtMouseKind.Press, VtMouseButton.Left, col = 223))
        assertEquals("\\e[M \u0085%", shown(mouse(VtMouseMode.Click, VtMouseEncoding.Utf8, VtMouseKind.Press, VtMouseButton.Left, col = 100)))
        assertEquals("\\e[32;3;5M", shown(mouse(VtMouseMode.Click, VtMouseEncoding.Urxvt, VtMouseKind.Press, VtMouseButton.Left)))
    }

    @Test fun focusOnlyWhenAsked() {
        assertNull(VtInput.focus(true, none))
        val asked = VtModes(focusReports = true)
        assertEquals("\\e[I", shown(VtInput.focus(true, asked)))
        assertEquals("\\e[O", shown(VtInput.focus(false, asked)))
    }
}
