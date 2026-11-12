package com.prudnikweb.hypernova.ui.share

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prudnikweb.hypernova.data.share.ShareChoices
import com.prudnikweb.hypernova.data.share.ShareProject
import com.prudnikweb.hypernova.data.share.ShareSession

internal object ShareUiFixtures {
    val look = ShareLook(
        ground = Color(0xFF101010), panel = Color(0xFF181818), line = Color(0xFF303030),
        ink = Color(0xFFEEEEEE), muted = Color(0xFFAAAAAA), dim = Color(0xFF777777), accent = Color(0xFF66CCAA),
        title = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 16.sp),
        body = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
        small = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
        strong = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
        side = 16.dp,
    )

    val words = ShareWords(
        title = "Send to Claude", nothing = "Nothing to send", notPaired = "Not paired with a server yet",
        openApp = "Open app", cancel = "Cancel", reading = "Getting your files ready…",
        newSession = "New session", newSessionDetail = "Start fresh with this", recent = "Recent",
        projects = "Projects", noSessions = "No sessions yet",
        files = { "$it files" }, sessions = { if (it == 1) "1 session" else "$it sessions" },
    )

    fun session(id: String, name: String = "Session $id", project: String = "proj-$id") =
        ShareSession(id, name, project, 0, false)

    fun project(path: String, name: String, count: Int) = ShareProject(path, name, 1, count)

    val someChoices = ShareChoices(
        sessions = listOf(session("s1", "Fix the parser"), session("s2", "Write docs")),
        projects = listOf(project("/p/app", "app", 1), project("/p/web", "web", 4)),
    )

    val noChoices = ShareChoices(emptyList(), emptyList())

    fun thumb() = ImageBitmap(32, 48)

    val isButton = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    fun SemanticsNodeInteraction.layout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single()
    }
}
