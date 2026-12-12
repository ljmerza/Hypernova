package com.prudnikweb.hypernova.ui.reply

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.prudnikweb.hypernova.ui.TestFonts

/** Colours a test can tell apart, in pictures and in styles. */
object Paint {
    val ink = Color(0xFF101010)
    val muted = Color(0xFF606060)
    val faint = Color(0xFF909090)
    val accent = Color(0xFF00A000)
    val link = Color(0xFF0000F0)
    val ownerMark = Color(0xFFF0A000)
    val danger = Color(0xFFE00000)
    val rule = Color(0xFFFF00FF)
    val ruleSoft = Color(0xFFFFC0FF)
    val ownerBand = Color(0xFF00FFFF)
    val codeFill = Color(0xFFFFFFE0)
    val headerFill = Color(0xFFE0FFE0)
    val page = Color(0xFFFFFFFF)
}

/** The tests' usual look: the app's own JetBrains Mono (TestFonts.code) for words and code, the same on every machine. */
fun testLook(still: Boolean = true, side: Dp = 16.dp): ChatLook {
    val mono = TextStyle(fontFamily = TestFonts.code, fontSize = 14.sp, lineHeight = 20.sp)
    return lookOf(words = mono, code = mono.copy(fontSize = 12.sp, lineHeight = 17.sp), still = still, side = side)
}

/**
 * A look whose words are in a proportional face (serif) and whose code is monospaced, both system families.
 * Only for checking which family a piece of text has: never measure a size or a position with it.
 */
fun mixedLook(still: Boolean = true, side: Dp = 16.dp): ChatLook {
    val serif = TextStyle(fontFamily = FontFamily.Serif, fontSize = 14.sp, lineHeight = 20.sp)
    val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp)
    return lookOf(words = serif, code = mono, still = still, side = side)
}

/** words: text's style; small and heading are it at their sizes. */
fun lookOf(words: TextStyle, code: TextStyle, still: Boolean = true, side: Dp = 16.dp): ChatLook {
    val mono = words
    return ChatLook(
        ink = Paint.ink, muted = Paint.muted, faint = Paint.faint, accent = Paint.accent, link = Paint.link,
        ownerMark = Paint.ownerMark, danger = Paint.danger, rule = Paint.rule, ruleSoft = Paint.ruleSoft,
        ownerBand = Paint.ownerBand, codeFill = Paint.codeFill, headerFill = Paint.headerFill,
        text = mono,
        small = mono.copy(fontSize = 12.sp, lineHeight = 17.sp),
        heading = mono.copy(fontSize = 17.sp, lineHeight = 24.sp),
        code = code,
        side = side,
        still = still,
    )
}

/** Records what the drawing asked of the host. */
class Recorder {
    val opened = mutableListOf<String>()
    val files = mutableListOf<String>()
    val copies = mutableListOf<Pair<String, String>>()
    val diagrams = mutableListOf<String>()

    private val drawDiagram: @Composable (String) -> Unit = { source ->
        diagrams += source
        Box(Modifier.testTag("diagram").height(10.dp).width(10.dp))
    }

    fun calls(diagram: Boolean = false) = ChatCalls(
        openLink = { opened += it },
        openFile = { files += it },
        copy = { text, label -> copies += text to label },
        longPressCopies = { modifier, key, copy ->
            modifier.pointerInput(key) { detectTapGestures(onLongPress = { copy() }) }
        },
        diagram = if (diagram) drawDiagram else null,
    )
}

/** The links in styled text as (url, covered text). */
fun AnnotatedString.links(): List<Pair<String, String>> =
    getLinkAnnotations(0, length).map { r -> (r.item as LinkAnnotation.Url).url to substring(r.start, r.end) }

/** Taps the link covering [shown]. */
fun AnnotatedString.tap(shown: String) {
    val r = getLinkAnnotations(0, length).first { substring(it.start, it.end) == shown }
    val link = r.item as LinkAnnotation.Url
    link.linkInteractionListener!!.onClick(link)
}

/** A page of a given width at a given font scale, on a plain background. */
@Composable
fun Page(width: Dp = 360.dp, fontScale: Float = 1f, content: @Composable () -> Unit) {
    val d = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale)) {
        Box(Modifier.wrapContentHeight(Alignment.Top, unbounded = true)) {
            Box(Modifier.testTag("page").width(width).background(Paint.page)) { content() }
        }
    }
}

val hasTextLayout = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)

fun SemanticsNode.layout(): TextLayoutResult? {
    val out = mutableListOf<TextLayoutResult>()
    config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(out)
    return out.firstOrNull()
}

fun SemanticsNode.shownText(): String =
    config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text } ?: ""

/** Whether a screen reader hears this node: no ancestor replaced what its descendants say. */
fun SemanticsNode.said(): Boolean {
    var p = parent
    while (p != null) {
        if (p.config.isClearingSemantics) return false
        p = p.parent
    }
    return true
}

/** The texts a screen reader hears. */
fun SemanticsNodeInteractionsProvider.saidTexts(): List<SemanticsNode> = texts().filter { it.said() }

/** Every text drawn, with its node, in the unmerged tree. */
fun SemanticsNodeInteractionsProvider.texts(): List<SemanticsNode> =
    onAllNodes(hasTextLayout, useUnmergedTree = true).fetchSemanticsNodes()

fun SemanticsNodeInteractionsProvider.textNode(text: String): SemanticsNode =
    texts().first { it.shownText() == text }

fun SemanticsNodeInteractionsProvider.textNodeContaining(text: String): SemanticsNode =
    texts().first { it.shownText().contains(text) }

fun SemanticsNodeInteraction.bounds(): Rect = fetchSemanticsNode().boundsInRoot

@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
fun androidx.compose.ui.test.ComposeUiTest.px(dp: Dp): Float = with(density) { dp.toPx() }

/** Whether two colours are the same to within rounding. */
fun near(a: Color, b: Color, tolerance: Float = 0.02f): Boolean =
    kotlin.math.abs(a.red - b.red) <= tolerance && kotlin.math.abs(a.green - b.green) <= tolerance &&
        kotlin.math.abs(a.blue - b.blue) <= tolerance

fun SemanticsNodeInteractionsProvider.withDescription(text: String): SemanticsNode =
    onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(text)), useUnmergedTree = true)
        .fetchSemanticsNodes().single()
