package com.prudnikweb.hypernova.ui.session

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.prudnikweb.hypernova.data.Enclosure
import com.prudnikweb.hypernova.data.DraftDocument
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.ui.components.Emblem
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.theme.LocalMovement
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.theme.Lettering
import com.prudnikweb.hypernova.ui.components.choiceShape
import com.prudnikweb.hypernova.ui.components.frostChoice
import com.prudnikweb.hypernova.ui.files.sizeWords
import com.prudnikweb.hypernova.ui.platform.stringResource

// ─── Measures ───────────────────────────────────────────────────────────────

/** Height of a draft tile, and side of a draft picture tile: twice the remove key's touch area, so the key fits one corner. */
private val DraftSide = 64.dp
/** Side of a picture under a message that has gone out; bigger than a draft's. */
private val SentImageSide = 88.dp
/** Bounds for a document tile's width, which follows the length of its name. */
private val FileMin = 104.dp
private val FileMax = 184.dp
/** Corner radius handed to the kit's tile helpers. */
private val TileRadius = 6.dp
/** Remove key: touch area (32dp, half a draft tile's height) and the visible square inside it. */
private val KeyTarget = 32.dp
private val KeyDrawn = 16.dp
private val TileGap = 6.dp
/** Opacity for tiles still in transit or broken. */
private const val DIMMED = 0.4f

// ─── StagedStrip ─────────────────────────────────────────────────────────────

/** Horizontally scrolling list of the compose box's drafts, each showing its transfer status. */
@Composable
fun StagedStrip(files: List<DraftDocument>, onRemove: (DraftDocument) -> Unit, modifier: Modifier = Modifier, side: Dp = 10.dp, onRetry: ((DraftDocument) -> Unit)? = null) {
    LazyRow(
        modifier = modifier.height(DraftSide),
        contentPadding = PaddingValues(horizontal = side),
        horizontalArrangement = Arrangement.spacedBy(TileGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(files, key = { it.ref }) { f ->
            DraftTile(f, onRemove, onRetry, Modifier.animateItem())
        }
    }
}

@Composable
private fun DraftTile(f: DraftDocument, onRemove: (DraftDocument) -> Unit, onRetry: ((DraftDocument) -> Unit)?, modifier: Modifier) {
    val failed = f.broke != null
    val uploading = f.inTransit
    val retryLabel = stringResource(Str.enclose_redo, f.name)
    val target = when {
        failed && onRetry != null -> modifier.tapTarget(retryLabel) { onRetry(f) }
        f.picture -> modifier.semantics { contentDescription = f.name }
        else -> modifier
    }
    TileFrame(
        modifier = target,
        failed = failed,
        removeLabel = stringResource(Str.enclose_drop, f.name),
        onRemove = { onRemove(f) },
    ) {
        val faded = if (uploading || failed) Modifier.alpha(DIMMED) else Modifier
        if (f.picture) {
            ImageFace(f.preview as? ImageBitmap, DraftSide, faded)
        } else {
            FileFace(f.name, null, removable = true, modifier = faded)
        }
        when {
            uploading -> Whirl(Modifier.align(Alignment.Center).size(20.dp))
            failed -> Emblem(Mark.Refresh, Modifier.align(Alignment.Center), size = 18.dp, color = Hue.alarm)
        }
    }
}

// ─── DeliveredDocuments ──────────────────────────────────────────────────────────────

/** Attachments under a message that has gone out, laid out in a sideways-scrolling row. */
@Composable
fun DeliveredDocuments(files: List<Enclosure>, hub: Station, onOpen: ((String) -> Unit)?, modifier: Modifier = Modifier, onRemove: ((Enclosure) -> Unit)? = null) {
    KitScreen {
        Row(
            modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(TileGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            files.forEachIndexed { i, a ->
                key(i, a.location) { SentTile(a, hub, onOpen, onRemove) }
            }
        }
    }
}

@Composable
private fun SentTile(a: Enclosure, hub: Station, onOpen: ((String) -> Unit)?, onRemove: ((Enclosure) -> Unit)?) {
    val openLabel = stringResource(Str.enclose_view, a.name)
    val target = when {
        onOpen != null -> Modifier.tapTarget(openLabel) { onOpen(a.location) }
        a.picture -> Modifier.semantics { contentDescription = a.name }
        else -> Modifier
    }
    val removeLabel = stringResource(Str.enclose_drop, a.name)
    val remove = onRemove?.let { { it(a) } }
    if (a.picture) {
        TileFrame(target, failed = false, removeLabel = removeLabel, onRemove = remove) {
            ImageFace(serverPicture(a.location, hub).value, SentImageSide, Modifier)
        }
    } else {
        val detail = if (a.byteCount > 0) sizeWords(a.byteCount) else null
        TileFrame(target, failed = false, removeLabel = removeLabel, onRemove = remove) {
            FileFace(a.name, detail, removable = remove != null, modifier = Modifier)
        }
    }
}

/** Bitmap for [path]: the cached one immediately, otherwise fetched from the hub and decoded on a background dispatcher. Null until then, or if fetching or decoding goes wrong. */
@Composable
private fun serverPicture(path: String, hub: Station): State<ImageBitmap?> {
    val images = SharedUi.platform.images
    val picture = remember(path) { mutableStateOf(images.cached(path)) }
    if (picture.value == null) {
        LaunchedEffect(path, hub) {
            val bytes = try {
                hub.document(path).getOrNull()?.bytes
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } ?: return@LaunchedEffect
            val decoded = try {
                withContext(Dispatchers.Default) { images.thumbnail(bytes) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } ?: return@LaunchedEffect
            images.keep(path, decoded)
            picture.value = decoded
        }
    }
    return picture
}

// ─── Tiles ──────────────────────────────────────────────────────────────────

/** Kit-styled box for one tile, with a danger border when [failed] and the remove key pinned top-end. */
@Composable
private fun TileFrame(
    modifier: Modifier,
    failed: Boolean,
    removeLabel: String,
    onRemove: (() -> Unit)?,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier) {
        val outline = if (failed) Modifier.border(1.dp, Hue.alarm, RectangleShape) else Modifier
        Box(Modifier.matchParentSize().choiceShape(TileRadius).frostChoice(on = false, radius = TileRadius).then(outline))
        Box(Modifier.choiceShape(TileRadius), contentAlignment = Alignment.Center, content = content)
        if (onRemove != null) RemoveKey(removeLabel, onRemove, Modifier.align(Alignment.TopEnd))
    }
}

/** Tiny cross key; the touch area around it is bigger than what's painted. */
@Composable
private fun RemoveKey(label: String, onRemove: () -> Unit, modifier: Modifier) {
    Box(
        modifier
            .size(KeyTarget)
            .semantics { contentDescription = label }
            .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onRemove),
        contentAlignment = Alignment.TopEnd,
    ) {
        Box(
            Modifier.padding(4.dp).size(KeyDrawn).choiceShape(TileRadius).background(Hue.ground700).frostChoice(on = false, radius = TileRadius),
            contentAlignment = Alignment.Center,
        ) {
            Emblem(Mark.Close, size = 8.dp, color = Hue.text, stroke = 1.2.dp)
        }
    }
}

/** Picture tile content: the bitmap cropped to cover the square, or a dim placeholder mark. */
@Composable
private fun ImageFace(picture: ImageBitmap?, side: Dp, modifier: Modifier) {
    Box(modifier.size(side), contentAlignment = Alignment.Center) {
        if (picture != null) {
            Image(picture, contentDescription = null, modifier = Modifier.size(side), contentScale = ContentScale.Crop)
        } else {
            Emblem(Mark.Picture, size = 18.dp, color = Hue.textDim)
        }
    }
}

/** Document tile content: icon, middle-ellipsized name, and a dim line with the extension and optional [detail]. */
@Composable
private fun FileFace(name: String, detail: String?, removable: Boolean, modifier: Modifier) {
    Row(
        modifier
            .height(DraftSide)
            .widthIn(min = FileMin, max = FileMax)
            // an end inset as wide as the key's touch area keeps the label clear of it
            .padding(start = 10.dp, end = if (removable) KeyTarget else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Emblem(Mark.Document, size = 16.dp, color = Hue.highlight)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f, fill = false)) {
            Prose(name, style = Lettering.codeSmall, color = Hue.text, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            val kind = kindOf(name)
            if (kind.isNotEmpty() || detail != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (kind.isNotEmpty()) Prose(kind, style = Lettering.caption, color = Hue.textDim, maxLines = 1)
                    if (detail != null) Prose(detail, style = Lettering.codeSmall, color = Hue.textMuted, maxLines = 1)
                }
            }
        }
    }
}

/** Upper-cased extension after the final dot, truncated to five letters; blank for a dot-less name. */
private fun kindOf(name: String): String =
    if ('.' !in name) "" else name.substringAfterLast('.').uppercase(Locale.ROOT).take(5)

/** Makes the whole element a single button announced as [label]. */
private fun Modifier.tapTarget(label: String, onClick: () -> Unit): Modifier =
    semantics { contentDescription = label }.clickable(role = Role.Button, onClick = onClick)

// ─── Whirl ────────────────────────────────────────────────────────────────

/** Busy indicator: dim ring plus a rotating arc, one revolution per 1000ms; frozen when motion is reduced. Sized by [modifier]. */
@Composable
fun Whirl(modifier: Modifier = Modifier, color: Color = Hue.highlight) {
    val turn = spinnerTurn(LocalMovement.current.subdued)
    Canvas(modifier.semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate }) {
        val w = (size.minDimension * 0.12f).coerceAtLeast(1f)
        val d = size.minDimension - w
        if (d <= 0f) return@Canvas
        val topLeft = Offset((size.width - d) / 2f, (size.height - d) / 2f)
        drawCircle(color.copy(alpha = color.alpha * 0.22f), radius = d / 2f, center = center, style = Stroke(w))
        drawArc(
            color, startAngle = turn.value - 90f, sweepAngle = 90f, useCenter = false,
            topLeft = topLeft, size = Size(d, d), style = Stroke(w, cap = StrokeCap.Round),
        )
    }
}

/** Arc rotation in degrees, animated or fixed at 0. Read in the draw phase, so rotating only redraws. */
@Composable
private fun spinnerTurn(reduced: Boolean): State<Float> {
    if (reduced) return remember { mutableStateOf(0f) }
    return rememberInfiniteTransition(label = "spinner").animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 1000, easing = LinearEasing)),
        label = "turn",
    )
}

// ─── EncloseButton ───────────────────────────────────────────────────────────

/** Compose box toggle for the attachment menu: paper clip when collapsed, cross on a highlighted square when expanded. */
@Composable
fun EncloseButton(open: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(if (open) Str.enclose_dismiss else Str.enclose)
    Box(
        modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .semantics { contentDescription = label }
            .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(targetState = open, label = "attach") { isOpen ->
            if (isOpen) {
                Box(Modifier.size(30.dp).choiceShape(TileRadius).background(Hue.ground700), contentAlignment = Alignment.Center) {
                    Emblem(Mark.Close, size = 14.dp, color = Hue.text)
                }
            } else {
                Emblem(Mark.Paperclip, size = 18.dp, color = Hue.textMuted)
            }
        }
    }
}
