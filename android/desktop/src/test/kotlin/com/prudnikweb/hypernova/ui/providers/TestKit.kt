package com.prudnikweb.hypernova.ui.providers

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.prudnikweb.hypernova.data.providers.AgentUpdate
import com.prudnikweb.hypernova.data.providers.Backend
import com.prudnikweb.hypernova.data.providers.BackendKind
import com.prudnikweb.hypernova.data.providers.ClaudeAccountState
import com.prudnikweb.hypernova.data.providers.ClaudeFacts
import com.prudnikweb.hypernova.data.providers.CodexFacts
import com.prudnikweb.hypernova.data.providers.CodexSignIn
import com.prudnikweb.hypernova.data.providers.ModelPicks
import com.prudnikweb.hypernova.data.providers.OverviewFacts
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/** Distinct colours so tests can tell which one a text was drawn in. */
val TestLook = ProvidersLook(
    ink = Color(0xFF000001),
    muted = Color(0xFF000002),
    faint = Color(0xFF000003),
    accent = Color(0xFF000004),
    warning = Color(0xFF000005),
    danger = Color(0xFF000006),
    rule = Color(0xFF000007),
    band = Color(0xFF00C0D0),
    heading = TextStyle(fontSize = 18.sp),
    body = TextStyle(fontSize = 15.sp),
    small = TextStyle(fontSize = 13.sp),
    code = TextStyle(fontSize = 13.sp, fontFamily = FontFamily.Monospace),
    side = 16.dp,
)

fun colourName(c: Color): String = when (c) {
    TestLook.ink -> "ink"
    TestLook.muted -> "muted"
    TestLook.faint -> "faint"
    TestLook.accent -> "accent"
    TestLook.warning -> "warning"
    TestLook.danger -> "danger"
    TestLook.rule -> "rule"
    TestLook.band -> "band"
    else -> "other($c)"
}

/** Every node of the unmerged tree, depth first, in drawing order. */
fun SemanticsNodeInteractionsProvider.allNodes(): List<SemanticsNode> {
    val root = onRoot(useUnmergedTree = true).fetchSemanticsNode()
    val out = mutableListOf<SemanticsNode>()
    fun walk(n: SemanticsNode) {
        out += n
        n.children.forEach(::walk)
    }
    walk(root)
    return out
}

/** Every text shown, in order. */
fun SemanticsNodeInteractionsProvider.texts(): List<String> =
    allNodes().flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }

/** The layout of a single text node. */
fun SemanticsNode.layout(): TextLayoutResult? {
    val action = config.getOrNull(SemanticsActions.GetTextLayoutResult) ?: return null
    val results = mutableListOf<TextLayoutResult>()
    action.action?.invoke(results)
    return results.firstOrNull()
}

/** The colour a text was drawn in, found by its exact words. */
fun SemanticsNodeInteractionsProvider.colourOf(text: String): String {
    val node = allNodes().firstOrNull { n ->
        n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text } && n.layout() != null
    } ?: fail("No text \"$text\" among ${texts()}")
    return colourName(node.layout()!!.layoutInput.style.color)
}

/** No text anywhere is upper-cased, letter-spaced, cut short or limited in lines. */
fun SemanticsNodeInteractionsProvider.assertPlainText() {
    val nodes = allNodes()
    var checked = 0
    nodes.forEach { n ->
        val words = n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            listOfNotNull(n.config.getOrNull(SemanticsProperties.EditableText)?.text) +
            n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        words.forEach { w ->
            val letters = w.filter { it.isLetter() }
            assertFalse(letters.length >= 2 && letters == letters.uppercase(), "Shouted: $w")
            assertFalse(w.endsWith("..."), "Ellipsised: $w")
        }
        if (n.config.contains(SemanticsProperties.EditableText)) return@forEach
        val layout = n.layout() ?: return@forEach
        checked++
        val input = layout.layoutInput
        assertEquals(Int.MAX_VALUE, input.maxLines, "maxLines on ${input.text}")
        assertTrue(input.overflow != TextOverflow.Ellipsis, "Ellipsis on ${input.text}")
        assertTrue(input.softWrap, "softWrap off on ${input.text}")
        assertTrue(input.style.letterSpacing == TextUnit.Unspecified || input.style.letterSpacing.value == 0f, "Letter-spaced: ${input.text}")
    }
    assertTrue(checked > 0)
}

/** No node's text, editable text or description contains [secret]. */
fun SemanticsNodeInteractionsProvider.assertNowhere(secret: String) {
    allNodes().forEach { n ->
        val all = n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            listOfNotNull(n.config.getOrNull(SemanticsProperties.EditableText)?.text) +
            n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
            listOfNotNull(n.config.getOrNull(SemanticsProperties.StateDescription)) +
            n.config.toString()
        all.forEach { assertFalse(it.contains(secret), "The secret showed in: $it") }
    }
}

/** A page tall enough to compose everything, laid from the top. */
val Tall: Modifier = Modifier
    .wrapContentHeight(Alignment.Top, unbounded = true)
    .requiredHeight(6000.dp)

/** Taps through the node's click action, wherever it is on the page. Does nothing on a disabled node. */
fun SemanticsNodeInteraction.tap(): SemanticsNodeInteraction {
    val node = fetchSemanticsNode()
    if (node.config.contains(SemanticsProperties.Disabled)) return this
    performSemanticsAction(SemanticsActions.OnClick)
    return this
}

// ---- Facts ----

fun claude(
    installed: Boolean = true,
    version: String? = "2.1.0",
    account: ClaudeAccountState = ClaudeAccountState.Fine,
    plan: String? = "max",
    background: Boolean? = null,
    update: AgentUpdate? = null,
) = ClaudeFacts(installed, version, account, plan, background, update)

fun codexFacts(
    usable: Boolean = true,
    inUse: Boolean = true,
    reached: Boolean = true,
    version: String? = "0.170.0",
    oldest: String? = "0.100.0",
    problem: String? = null,
    signIn: CodexSignIn? = CodexSignIn(true, false, "plus"),
    update: AgentUpdate? = null,
) = CodexFacts(usable, inUse, reached, version, oldest, problem, signIn, update)

val included = Backend("claude", "Claude subscription", BackendKind.Subscription, null, false, ModelPicks(), included = true)
fun openRouter(id: String = "or", keyStored: Boolean = true, picks: ModelPicks = ModelPicks()) =
    Backend(id, "My OpenRouter", BackendKind.OpenRouter, "https://openrouter.ai/api", keyStored, picks, included = false)
fun compatible(id: String = "lite", keyStored: Boolean = true) =
    Backend(id, "LiteLLM box", BackendKind.Compatible, "http://192.168.1.4:4000", keyStored, ModelPicks(), included = false)

fun facts(
    claude: ClaudeFacts = claude(),
    codex: CodexFacts? = codexFacts(),
    backends: List<Backend> = listOf(included),
) = OverviewFacts("studio", claude, codex, backends)
