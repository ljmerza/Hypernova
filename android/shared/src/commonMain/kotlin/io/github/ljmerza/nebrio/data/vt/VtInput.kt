package io.github.ljmerza.nebrio.data.vt

import io.github.ljmerza.nebrio.data.term.TermKey
import io.github.ljmerza.nebrio.data.term.controlCodeOf
import io.github.ljmerza.nebrio.data.term.sequence

data class VtMods(val shift: Boolean = false, val alt: Boolean = false, val ctrl: Boolean = false) {
    companion object { val None = VtMods() }
}

enum class VtNamedKey { Up, Down, Right, Left, Home, End, Insert, Delete, PageUp, PageDown, Enter, Tab, Backspace, Escape, F1, F2, F3, F4, F5, F6, F7, F8, F9, F10, F11, F12 }

sealed interface VtKey {
    /** A key that types something: what it types without Ctrl or Alt. */
    data class Typed(val text: String) : VtKey
    data class Named(val key: VtNamedKey) : VtKey
    /** A key of the number pad: 0-9, + - * / . = , or '\r' for its Enter. */
    data class Keypad(val char: Char) : VtKey
}

enum class VtMouseButton { Left, Middle, Right, None, WheelUp, WheelDown, WheelLeft, WheelRight }
enum class VtMouseKind { Press, Release, Move }

/** A mouse event over the screen's cell [col], [row], both from 0. */
data class VtMouse(val kind: VtMouseKind, val button: VtMouseButton, val col: Int, val row: Int, val mods: VtMods = VtMods.None)

/** What to send for the person's input, by the modes in force (as xterm writes it); null when there is nothing to send. */
object VtInput {
    private const val ESC = "\u001b"

    fun key(key: VtKey, mods: VtMods, modes: VtModes): ByteArray? = when (key) {
        is VtKey.Typed -> typed(key.text, mods)
        is VtKey.Named -> named(key.key, mods, modes).bytes()
        is VtKey.Keypad -> pad(key.char, modes)
    }

    /** A key of the extra key row ([TermKey]): its own bytes, but for the arrows in application mode. */
    fun key(key: TermKey, modes: VtModes): ByteArray = when (key) {
        TermKey.Up, TermKey.Down, TermKey.Left, TermKey.Right ->
            if (modes.applicationCursor) "${ESC}O${key.sequence().last()}".bytes() else key.sequence().bytes()
        else -> key.sequence().bytes()
    }

    /**
     * A paste: line breaks as Enter sends them. Inside a bracketed paste no escape goes through as itself, so
     * nothing pasted can end the paste and be read as typing.
     */
    fun paste(text: String, modes: VtModes): ByteArray {
        val lines = text.replace("\r\n", "\r").replace('\n', '\r')
        if (!modes.bracketedPaste) return lines.bytes()
        val safe = lines.replace("\u001b", "␛").replace("\u009b", "")
        return "$ESC[200~$safe$ESC[201~".bytes()
    }

    fun mouse(event: VtMouse, modes: VtModes): ByteArray? {
        val mode = modes.mouse
        val wheel = event.button >= VtMouseButton.WheelUp
        val button = event.button != VtMouseButton.None && !wheel
        val wanted = when (event.kind) {
            VtMouseKind.Press -> if (mode == VtMouseMode.Press) button else mode != VtMouseMode.Off && (button || wheel)
            VtMouseKind.Release -> mode >= VtMouseMode.Click && button
            VtMouseKind.Move -> mode == VtMouseMode.Any && !wheel || mode == VtMouseMode.Drag && button
        }
        if (!wanted) return null
        var code = when (event.button) {
            VtMouseButton.Left -> 0
            VtMouseButton.Middle -> 1
            VtMouseButton.Right -> 2
            VtMouseButton.None -> 3
            VtMouseButton.WheelUp -> 64
            VtMouseButton.WheelDown -> 65
            VtMouseButton.WheelLeft -> 66
            VtMouseButton.WheelRight -> 67
        }
        if (mode != VtMouseMode.Press) {
            if (event.mods.shift) code += 4
            if (event.mods.alt) code += 8
            if (event.mods.ctrl) code += 16
        }
        if (event.kind == VtMouseKind.Move) code += 32
        val x = event.col.coerceAtLeast(0) + 1
        val y = event.row.coerceAtLeast(0) + 1
        val release = event.kind == VtMouseKind.Release
        // Only SGR says which button was let go.
        val old = if (release) (code and 3.inv()) or 3 else code
        return when (modes.mouseEncoding) {
            VtMouseEncoding.Sgr -> "$ESC[<$code;$x;$y${if (release) 'm' else 'M'}".bytes()
            VtMouseEncoding.Urxvt -> "$ESC[${old + 32};$x;${y}M".bytes()
            VtMouseEncoding.Utf8 ->
                if (x > 2015 || y > 2015) null else "$ESC[M${(old + 32).toChar()}${(x + 32).toChar()}${(y + 32).toChar()}".bytes()
            // One byte each, so a place past column 223 can't be said.
            VtMouseEncoding.Default ->
                if (x > 223 || y > 223) null else byteArrayOf(0x1b, 0x5b, 0x4d, (old + 32).toByte(), (x + 32).toByte(), (y + 32).toByte())
        }
    }

    fun focus(focused: Boolean, modes: VtModes): ByteArray? =
        if (modes.focusReports) "$ESC[${if (focused) 'I' else 'O'}".bytes() else null

    private fun String.bytes() = toByteArray(Charsets.UTF_8)

    private fun typed(text: String, mods: VtMods): ByteArray? {
        if (text.isEmpty()) return null
        val control = if (mods.ctrl && text.length == 1) control(text[0]) else null
        val sent = control?.toString() ?: text
        return (if (mods.alt) ESC + sent else sent).bytes()
    }

    private fun control(c: Char): Char? = when (c) {
        ' ', '2' -> '\u0000'
        in '3'..'7' -> (c - '3' + 27).toChar()
        '/' -> '\u001f'
        '8', '?' -> '\u007f'
        else -> controlCodeOf(c)
    }

    private fun named(key: VtNamedKey, mods: VtMods, modes: VtModes): String {
        // xterm's modifier number: 1, and 1 for Shift, 2 for Alt, 4 for Ctrl.
        val m = 1 + (if (mods.shift) 1 else 0) + (if (mods.alt) 2 else 0) + (if (mods.ctrl) 4 else 0)
        val alt = if (mods.alt) ESC else ""
        fun letter(c: Char, application: Boolean) = when {
            m > 1 -> "$ESC[1;$m$c"
            application -> "${ESC}O$c"
            else -> "$ESC[$c"
        }
        fun tilde(n: Int) = if (m > 1) "$ESC[$n;$m~" else "$ESC[$n~"
        return when (key) {
            VtNamedKey.Up -> letter('A', modes.applicationCursor)
            VtNamedKey.Down -> letter('B', modes.applicationCursor)
            VtNamedKey.Right -> letter('C', modes.applicationCursor)
            VtNamedKey.Left -> letter('D', modes.applicationCursor)
            VtNamedKey.Home -> letter('H', modes.applicationCursor)
            VtNamedKey.End -> letter('F', modes.applicationCursor)
            VtNamedKey.Insert -> tilde(2)
            VtNamedKey.Delete -> tilde(3)
            VtNamedKey.PageUp -> tilde(5)
            VtNamedKey.PageDown -> tilde(6)
            VtNamedKey.Enter -> alt + if (modes.newline) "\r\n" else TermKey.Enter.sequence()
            VtNamedKey.Tab -> alt + (if (mods.shift) TermKey.ShiftTab else TermKey.Tab).sequence()
            VtNamedKey.Escape -> alt + TermKey.Esc.sequence()
            VtNamedKey.Backspace -> alt + if (mods.ctrl) "\b" else "\u007f"
            VtNamedKey.F1 -> letter('P', true)
            VtNamedKey.F2 -> letter('Q', true)
            VtNamedKey.F3 -> letter('R', true)
            VtNamedKey.F4 -> letter('S', true)
            VtNamedKey.F5 -> tilde(15)
            VtNamedKey.F6 -> tilde(17)
            VtNamedKey.F7 -> tilde(18)
            VtNamedKey.F8 -> tilde(19)
            VtNamedKey.F9 -> tilde(20)
            VtNamedKey.F10 -> tilde(21)
            VtNamedKey.F11 -> tilde(23)
            VtNamedKey.F12 -> tilde(24)
        }
    }

    /** The number pad types its characters, or in application mode sends SS3 and a letter. */
    private fun pad(c: Char, modes: VtModes): ByteArray? {
        val letter = when (c) {
            in '0'..'9' -> 'p' + (c - '0')
            '*' -> 'j'
            '+' -> 'k'
            ',' -> 'l'
            '-' -> 'm'
            '.' -> 'n'
            '/' -> 'o'
            '=' -> 'X'
            '\r' -> 'M'
            else -> return null
        }
        return (if (modes.applicationKeypad) "${ESC}O$letter" else c.toString()).bytes()
    }
}
