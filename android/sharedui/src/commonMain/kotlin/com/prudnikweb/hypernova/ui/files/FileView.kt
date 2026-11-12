package com.prudnikweb.hypernova.ui.files

import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.horizontalScrollAxisRange
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import com.prudnikweb.hypernova.data.files.clampTextZoom
import kotlin.math.round
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.prudnikweb.hypernova.data.files.FileTransfer
import com.prudnikweb.hypernova.data.files.FilesWords
import com.prudnikweb.hypernova.data.files.OpenedFile
import com.prudnikweb.hypernova.data.files.ReadyFile
import com.prudnikweb.hypernova.data.files.TextPreview
import com.prudnikweb.hypernova.data.files.TransferState
import com.prudnikweb.hypernova.data.files.Trouble
import com.prudnikweb.hypernova.data.files.hasPreview
import com.prudnikweb.hypernova.data.files.hasReadingView
import com.prudnikweb.hypernova.data.files.lastPart
import com.prudnikweb.hypernova.data.files.looksBinary
import com.prudnikweb.hypernova.data.files.looksLikePicture
import com.prudnikweb.hypernova.data.files.textPreviewOf
import com.prudnikweb.hypernova.data.files.troubleOf
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.max
import kotlin.math.min

const val SourceListTag = "files.sourceList"
const val ReadingListTag = "files.readingList"
const val PictureTag = "files.picture"
const val BarRuleTag = "files.barRule"
const val ControlsRowTag = "files.controlsRow"

/** What a file view is showing. */
sealed interface FileContent {
    data object Opening : FileContent
    class Picture(val bitmap: ImageBitmap) : FileContent
    class Text(val preview: TextPreview, val reading: (LazyListScope.() -> Unit)?) : FileContent
    data object NoPreview : FileContent
    data class Problem(val trouble: Trouble) : FileContent
}

/** One file being looked at. Made by [rememberFileViewState]. */
@Stable
class FileViewState internal constructor(
    val path: String,
    private val read: suspend (String) -> Result<OpenedFile>,
    private val decodePicture: suspend (ByteArray) -> ImageBitmap?,
    private val prepareReading: (String) -> (LazyListScope.() -> Unit),
    private val transfer: FileTransfer,
) {
    /** The file's name, the last part of [path]. */
    val name: String = lastPart(path)

    var content: FileContent by mutableStateOf(FileContent.Opening)
        private set

    /** The server shows this file but won't let it leave. */
    var viewOnly: Boolean by mutableStateOf(false)
        private set

    /** Whether a Markdown file is showing its reading view; always starts on the source. */
    var showReading: Boolean by mutableStateOf(false)

    val sourceList = LazyListState()
    val readingList = LazyListState()

    /** The picture's zoom, 1 to 8, and how far it's moved from the centre. */
    var zoom: Float by mutableFloatStateOf(1f)
        internal set
    var pan: Offset by mutableStateOf(Offset.Zero)
        internal set

    /** The text zoom while two fingers are pinching it; null otherwise, when the host's `textZoom` shows. */
    internal var liveTextZoom: Float? by mutableStateOf(null)

    /** How far the source's code is scrolled sideways, in pixels, while long lines aren't wrapped. */
    var codeShift: Float by mutableFloatStateOf(0f)
        internal set

    internal var attempt by mutableIntStateOf(0)
        private set

    fun retry() { attempt++ }

    internal suspend fun load() {
        content = FileContent.Opening
        showReading = false
        zoom = 1f
        pan = Offset.Zero
        codeShift = 0f
        liveTextZoom = null
        if (!hasPreview(name)) {
            content = FileContent.NoPreview
            return
        }
        val result = try {
            read(path)
        } catch (c: CancellationException) {
            throw c
        } catch (e: Throwable) {
            Result.failure(e)
        }
        val file = result.getOrElse {
            if (it is CancellationException) throw it
            content = FileContent.Problem(troubleOf(it))
            return
        }
        transfer.servedType = file.type
        viewOnly = file.viewOnly
        if (looksLikePicture(name, file.type)) {
            val picture = try {
                decodePicture(file.bytes)
            } catch (c: CancellationException) {
                throw c
            } catch (e: Throwable) {
                null
            }
            if (picture != null) {
                content = FileContent.Picture(picture)
                return
            }
        }
        if (looksBinary(file.bytes)) {
            content = FileContent.NoPreview
            return
        }
        val markdown = hasReadingView(name)
        content = withContext(Dispatchers.Default) {
            val preview = textPreviewOf(file.bytes)
            FileContent.Text(preview, if (markdown) prepareReading(preview.text) else null)
        }
    }
}

@Composable
fun rememberFileViewState(
    path: String,
    read: suspend (String) -> Result<OpenedFile>,
    decodePicture: suspend (ByteArray) -> ImageBitmap?,
    prepareReading: (String) -> (LazyListScope.() -> Unit),
    transfer: FileTransfer,
): FileViewState {
    val currentRead by rememberUpdatedState(read)
    val currentDecode by rememberUpdatedState(decodePicture)
    val currentPrepare by rememberUpdatedState(prepareReading)
    val state = remember(path, transfer) {
        FileViewState(path, { currentRead(it) }, { currentDecode(it) }, { currentPrepare(it) }, transfer)
    }
    LaunchedEffect(state, state.attempt) { state.load() }
    return state
}

@Composable
fun FileView(
    state: FileViewState,
    transfer: FileTransfer,
    look: FilesLook,
    steps: TroubleSteps,
    note: HandOffNote?,
    onHandOff: (HandOff, ReadyFile) -> Unit,
    onOpenSaved: (HandOffNote.Saved) -> Unit,
    onClearNote: () -> Unit,
    onOpenAsPage: (() -> Unit)?,
    onOpenOther: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    colourLine: ((line: String) -> AnnotatedString)? = null,
    textZoom: Float = 1f,
    onTextZoom: ((Float) -> Unit)? = null,
    wrap: Boolean = true,
    onWrap: ((Boolean) -> Unit)? = null,
) {
    // Turning wrapping on and off again starts the code back at its start.
    LaunchedEffect(state, wrap) { if (wrap) state.codeShift = 0f }
    val content = state.content
    val trouble = (content as? FileContent.Problem)?.trouble
    val viewOnly = state.viewOnly || trouble?.viewOnly == true
    // While the file is still opening nothing is known about it (it may turn out to be viewOnly), so no bar yet.
    val opening = content is FileContent.Opening
    val showBar = !opening && !viewOnly && (trouble == null || transfer.state !is TransferState.Idle)

    val dir = LocalLayoutDirection.current
    val start = contentPadding.calculateStartPadding(dir)
    val end = contentPadding.calculateEndPadding(dir)
    val top = contentPadding.calculateTopPadding()
    val bottom = contentPadding.calculateBottomPadding()
    val inner = PaddingValues(start = start, top = top, end = end, bottom = if (showBar) 0.dp else bottom)

    Column(modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (content) {
                is FileContent.Text -> TextContent(
                    state, content, look, viewOnly, onOpenAsPage, inner,
                    TextOptions(colourLine, textZoom, onTextZoom, wrap, onWrap),
                )
                is FileContent.Picture -> Column(Modifier.fillMaxSize().padding(inner)) {
                    PageButton(onOpenAsPage, look)
                    if (viewOnly) ViewOnlyLine(look)
                    ZoomablePicture(state, content.bitmap, Modifier.weight(1f).fillMaxWidth())
                    PlainWords(
                        FilesWords.pictureHint, look.small, look.faint,
                        Modifier.fillMaxWidth().padding(vertical = RowRoom), align = TextAlign.Center,
                    )
                }
                else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(inner)) {
                    PageButton(onOpenAsPage, look)
                    when (content) {
                        FileContent.Opening -> OpeningLine(look)
                        FileContent.NoPreview -> Column(Modifier.padding(horizontal = look.side, vertical = RowRoom)) {
                            PlainWords(FilesWords.noPreviewHeading, look.heading, look.ink, Modifier.semantics { heading() })
                            PlainWords(FilesWords.noPreviewLine, look.small, look.muted, Modifier.padding(top = 4.dp))
                        }
                        is FileContent.Problem -> TroubleSection(
                            trouble = content.trouble,
                            forFolder = false,
                            look = look,
                            steps = steps,
                            onUp = null,
                            onOpenOther = onOpenOther?.let { open -> { open(state.path) } },
                            onDownload = { transfer.start() },
                            onRetry = { state.retry() },
                        )
                    }
                }
            }
        }
        if (showBar) {
            Rule(look, Modifier.testTag(BarRuleTag))
            TransferBar(
                transfer = transfer,
                look = look,
                note = note,
                offers = HandOff.entries.toSet(),
                onHandOff = onHandOff,
                onOpenSaved = onOpenSaved,
                onClearNote = onClearNote,
                modifier = Modifier.padding(start = start, end = end, bottom = bottom),
            )
        }
    }
}

@Composable
private fun PageButton(onOpenAsPage: (() -> Unit)?, look: FilesLook) {
    if (onOpenAsPage != null) {
        QuietButton(FilesWords.viewAsWebPage, look, onOpenAsPage, Modifier.padding(horizontal = look.sideForButton()))
    }
}

@Composable
private fun ViewOnlyLine(look: FilesLook) {
    PlainWords(FilesWords.viewOnlyNote, look.small, look.muted, Modifier.padding(horizontal = look.side, vertical = 4.dp))
}

/** Change 4's reading options, as the host passed them to [FileView]. */
private class TextOptions(
    val colourLine: ((String) -> AnnotatedString)?,
    val textZoom: Float,
    val onTextZoom: ((Float) -> Unit)?,
    val wrap: Boolean,
    val onWrap: ((Boolean) -> Unit)?,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TextContent(
    state: FileViewState,
    content: FileContent.Text,
    look: FilesLook,
    viewOnly: Boolean,
    onOpenAsPage: (() -> Unit)?,
    inner: PaddingValues,
    options: TextOptions,
) {
    val dir = LocalLayoutDirection.current
    val reading = content.reading
    val onReading = reading != null && state.showReading
    val onWrap = options.onWrap
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.padding(
                start = inner.calculateStartPadding(dir),
                end = inner.calculateEndPadding(dir),
                top = inner.calculateTopPadding(),
            ),
        ) {
            PageButton(onOpenAsPage, look)
            val tabs: @Composable () -> Unit = {
                ViewTab(FilesWords.sourceTab, !state.showReading, look) { state.showReading = false }
                ViewTab(FilesWords.readingTab, state.showReading, look) { state.showReading = true }
            }
            if (onWrap != null && !onReading) {
                // Tabs at the start, the switch at the end; the switch takes a line of its own when they don't fit.
                FlowRow(Modifier.fillMaxWidth().testTag(ControlsRowTag)) {
                    if (reading != null) Row(Modifier.padding(start = look.sideForButton())) { tabs() }
                    Box(Modifier.weight(1f).padding(end = look.sideForButton()), contentAlignment = Alignment.CenterEnd) {
                        WrapSwitch(options.wrap, look, onWrap)
                    }
                }
            } else if (reading != null) {
                Row(Modifier.padding(horizontal = look.sideForButton())) { tabs() }
            }
            if (viewOnly) ViewOnlyLine(look)
        }
        val listPadding = PaddingValues(
            start = inner.calculateStartPadding(dir),
            end = inner.calculateEndPadding(dir),
            bottom = inner.calculateBottomPadding(),
        )

        // One zoom for both views: the live one while pinching, otherwise the host's, clamped.
        val zoom = state.liveTextZoom ?: clampTextZoom(options.textZoom)
        val outer = LocalDensity.current
        val zoomed = remember(outer.density, outer.fontScale, zoom) { Density(outer.density, outer.fontScale * zoom) }
        val onTextZoom by rememberUpdatedState(options.onTextZoom)
        val pinch = if (options.onTextZoom == null) {
            Modifier
        } else {
            Modifier.textPinch(
                zoomNow = { state.liveTextZoom ?: clampTextZoom(options.textZoom) },
                onLive = { state.liveTextZoom = it },
                onDone = { changed ->
                    if (changed != null) onTextZoom?.invoke(roundTextZoom(changed))
                    state.liveTextZoom = null
                },
                onReset = {
                    onTextZoom?.invoke(1f)
                    state.liveTextZoom = null
                },
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth().then(pinch)) {
            CompositionLocalProvider(LocalDensity provides zoomed) {
                if (reading != null && onReading) {
                    LazyColumn(Modifier.fillMaxSize().testTag(ReadingListTag), state = state.readingList, contentPadding = listPadding) {
                        reading()
                        if (content.preview.cutOff) item(key = "cutOff") { CutOffLine(look) }
                    }
                } else {
                    SourceLines(state, content.preview, look, listPadding, options)
                }
            }
        }
    }
}

/** The zoom as reported to the host: clamped, and rounded to two decimal places. */
internal fun roundTextZoom(zoom: Float): Float = clampTextZoom(round(clampTextZoom(zoom) * 100f) / 100f)

@Composable
private fun WrapSwitch(wrap: Boolean, look: FilesLook, onWrap: (Boolean) -> Unit) {
    Box(
        Modifier
            .defaultMinSize(minWidth = MinTouch, minHeight = MinTouch)
            .toggleable(value = wrap, role = Role.Switch, onValueChange = { onWrap(!wrap) })
            .padding(horizontal = ButtonRoom),
        contentAlignment = Alignment.Center,
    ) {
        PlainWords(if (wrap) FilesWords.wrapOn else FilesWords.wrapOff, look.body, look.accent)
    }
}

@Composable
private fun CutOffLine(look: FilesLook) {
    PlainWords(FilesWords.onlyFirstPart, look.small, look.faint, Modifier.padding(horizontal = look.side, vertical = RowRoom))
}

/** How many of the longest lines (by characters) are measured to find the widest; the code style is monospaced. */
private const val LongestToMeasure = 50

@Composable
private fun SourceLines(state: FileViewState, preview: TextPreview, look: FilesLook, padding: PaddingValues, options: TextOptions) {
    val lines = preview.lines
    val listState = state.sourceList
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val widest = lines.size.toString()
    val numberWidth = remember(widest, look.code, density) {
        with(density) { measurer.measure(widest, look.code, density = density).size.width.toDp() }
    }
    val colourLine = options.colourLine
    val codeStyle = remember(look.code, look.muted) { look.code.merge(TextStyle(color = look.muted)) }
    val gap = 12.dp

    if (options.wrap) {
        LazyColumn(Modifier.fillMaxSize().testTag(SourceListTag), state = listState, contentPadding = padding) {
            items(lines.size) { i ->
                Row(Modifier.fillMaxWidth().padding(horizontal = look.side)) {
                    PlainWords((i + 1).toString(), look.code, look.faint, Modifier.width(numberWidth), align = TextAlign.End)
                    Spacer(Modifier.width(gap))
                    CodeLine(lines[i], colourLine, codeStyle, softWrap = true, Modifier.weight(1f))
                }
            }
            if (preview.cutOff) item(key = "cutOff") { CutOffLine(look) }
        }
        return
    }

    // Wrapping off: each line stays whole and the code scrolls sideways, all lines together, under pinned numbers.
    val dir = LocalLayoutDirection.current
    val longest = remember(lines, look.code, density) {
        val order = lines.indices.sortedByDescending { lines[it].length }.take(LongestToMeasure)
        order.maxOfOrNull { measurer.measure(lines[it], look.code, softWrap = false, density = density).size.width } ?: 0
    }
    var listWidth by remember { mutableIntStateOf(-1) }
    // Null until the list's width is known, so a remembered position isn't clamped against nothing.
    val maxShift: Float? = if (listWidth < 0) null else with(density) {
        val window = listWidth -
            padding.calculateStartPadding(dir).roundToPx() - padding.calculateEndPadding(dir).roundToPx() -
            look.side.roundToPx() - numberWidth.roundToPx() - gap.roundToPx()
        max(0f, longest - (window - look.side.toPx()))
    }
    LaunchedEffect(maxShift) {
        if (maxShift != null) state.codeShift = state.codeShift.coerceIn(0f, maxShift)
    }
    val currentMax by rememberUpdatedState(maxShift ?: 0f)
    val sideways = remember(state) {
        ScrollableState { delta ->
            val old = state.codeShift
            val new = (old + delta).coerceIn(0f, max(0f, currentMax))
            state.codeShift = new
            new - old
        }
    }
    val canShift = (maxShift ?: 0f) > 0f
    LazyColumn(
        Modifier
            .fillMaxSize()
            .onSizeChanged { listWidth = it.width }
            .scrollable(
                sideways,
                Orientation.Horizontal,
                enabled = canShift,
                reverseDirection = ScrollableDefaults.reverseDirection(dir, Orientation.Horizontal, false),
            )
            .then(
                if (canShift) {
                    Modifier.semantics {
                        horizontalScrollAxisRange = ScrollAxisRange(
                            value = { state.codeShift },
                            maxValue = { currentMax },
                        )
                    }
                } else {
                    Modifier
                },
            )
            .testTag(SourceListTag),
        state = listState,
        contentPadding = padding,
    ) {
        items(lines.size) { i ->
            Row(Modifier.fillMaxWidth().padding(start = look.side)) {
                PlainWords((i + 1).toString(), look.code, look.faint, Modifier.width(numberWidth), align = TextAlign.End)
                Spacer(Modifier.width(gap))
                Box(Modifier.weight(1f).clipToBounds()) {
                    CodeLine(
                        lines[i], colourLine, codeStyle, softWrap = false,
                        Modifier
                            .wrapContentWidth(Alignment.Start, unbounded = true)
                            .offset { IntOffset(-state.codeShift.roundToInt(), 0) },
                    )
                }
            }
        }
        if (preview.cutOff) item(key = "cutOff") { CutOffLine(look) }
    }
}

/** One source line's code: plain `muted` text, or the host's colouring of it over `muted`. */
@Composable
private fun CodeLine(
    line: String,
    colourLine: ((String) -> AnnotatedString)?,
    style: TextStyle,
    softWrap: Boolean,
    modifier: Modifier = Modifier,
) {
    if (colourLine == null) {
        BasicText(line, modifier, style = style, softWrap = softWrap)
    } else {
        val coloured = remember(line, colourLine) { colourLine(line) }
        BasicText(coloured, modifier, style = style, softWrap = softWrap)
    }
}

@Composable
private fun ViewTab(label: String, selected: Boolean, look: FilesLook, onClick: () -> Unit) {
    Column(
        Modifier
            .width(IntrinsicSize.Max)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .defaultMinSize(minWidth = MinTouch, minHeight = MinTouch)
            .padding(horizontal = ButtonRoom),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PlainWords(label, look.body, if (selected) look.ink else look.muted, Modifier.padding(top = 12.dp, bottom = 10.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(2.dp)
                .then(if (selected) Modifier.background(look.accent) else Modifier),
        )
    }
}

/** Fits the space; pinch zooms 1x to 8x, drags as far as the zoomed picture reaches, double-tap fits again. */
@Composable
private fun ZoomablePicture(state: FileViewState, bitmap: ImageBitmap, modifier: Modifier = Modifier) {
    var box by remember { mutableStateOf(IntSize.Zero) }

    fun clamp(o: Offset, s: Float): Offset {
        if (box.width == 0 || box.height == 0 || bitmap.width == 0 || bitmap.height == 0) return Offset.Zero
        val fit = min(box.width.toFloat() / bitmap.width, box.height.toFloat() / bitmap.height)
        val w = bitmap.width * fit * s
        val h = bitmap.height * fit * s
        val maxX = max(0f, (w - box.width) / 2f)
        val maxY = max(0f, (h - box.height) / 2f)
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }

    Box(
        modifier
            .onSizeChanged { box = it }
            .pointerInput(bitmap) {
                detectTapGestures(onDoubleTap = {
                    state.zoom = 1f
                    state.pan = Offset.Zero
                })
            }
            .pointerInput(bitmap) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val s = (state.zoom * zoom).coerceIn(1f, 8f)
                    state.zoom = s
                    state.pan = clamp(state.pan + pan, s)
                }
            },
    ) {
        Image(
            bitmap = bitmap,
            contentDescription = state.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .testTag(PictureTag)
                .graphicsLayer {
                    scaleX = state.zoom
                    scaleY = state.zoom
                    translationX = state.pan.x
                    translationY = state.pan.y
                },
        )
    }
}
