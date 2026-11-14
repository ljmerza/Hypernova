package com.prudnikweb.hypernova.ui.session

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.runtime.State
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.prudnikweb.hypernova.data.Attachment
import com.prudnikweb.hypernova.data.DraftFile
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.data.Hub
import com.prudnikweb.hypernova.ui.components.Icon
import com.prudnikweb.hypernova.ui.components.KitScreen
import com.prudnikweb.hypernova.ui.theme.LocalMotion
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.theme.Type
import com.prudnikweb.hypernova.ui.components.choiceShape
import com.prudnikweb.hypernova.ui.components.glassChoice
import com.prudnikweb.hypernova.ui.files.sizeText
import com.prudnikweb.hypernova.ui.platform.stringResource

// ─── Shared pieces ──────────────────────────────────────────────────────────

/** A tap with no ripple, read out as a button with [label]. */
private fun Modifier.tapTarget(label: String, onClick: () -> Unit): Modifier =
    this.clickable(
        interactionSource = null,
        indication = null,
        onClickLabel = label,
        role = Role.Button,
        onClick = onClick,
    )

/** A tile's box: the kit's 12 dp shape and glass, and a danger outline when [failed]. */
@Composable
private fun Modifier.tileBox(failed: Boolean): Modifier {
    val boxed = this.choiceShape(12.dp).glassChoice(false, 12.dp)
    return if (failed) {
        boxed.border(1.dp, HN.danger.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
    } else {
        boxed
    }
}

/** What follows a name's last `.`, upper-cased, at most 5 characters; null when there is none. */
private fun kindOf(name: String): String? {
    if (!name.contains('.')) return null
    val kind = name.substringAfterLast('.').uppercase(Locale.ROOT).take(5)
    return kind.ifEmpty { null }
}

@Composable
private fun Thumbnail(
    picture: ImageBitmap?,
    modifier: Modifier,
    dimmed: Boolean = false,
    failed: Boolean = false,
) {
    Box(modifier.tileBox(failed), contentAlignment = Alignment.Center) {
        if (picture != null) {
            Image(
                bitmap = picture,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                alpha = if (dimmed) 0.45f else 1f,
            )
        } else {
            Icon(Glyph.Image, size = 20.dp, color = HN.inkDim)
        }
    }
}

@Composable
private fun FileTile(
    name: String,
    detail: String?,
    endPadding: Dp,
    modifier: Modifier,
    dimmed: Boolean = false,
    failed: Boolean = false,
) {
    Row(
        modifier
            .widthIn(min = 120.dp, max = 210.dp)
            .tileBox(failed)
            .padding(start = 12.dp, end = endPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Glyph.File, size = 16.dp, color = if (dimmed) HN.inkDim else HN.accentDim)
        Spacer(Modifier.width(8.dp))
        Column {
            HText(
                name,
                style = Type.monoSmall,
                color = if (dimmed) HN.inkMuted else HN.ink,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            val kind = kindOf(name)
            if (kind != null || detail != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (kind != null) {
                        HText(kind, style = Type.label, color = HN.inkDim, maxLines = 1)
                    }
                    if (kind != null && detail != null) {
                        Spacer(Modifier.width(8.dp))
                    }
                    if (detail != null) {
                        HText(detail, style = Type.monoSmall, color = HN.inkDim, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoveButton(label: String, onRemove: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(32.dp)
            .tapTarget(label, onRemove)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(20.dp).choiceShape(null).glassChoice(false),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Glyph.Cross, size = 10.dp, color = HN.ink, stroke = 1.4.dp)
        }
    }
}

// ─── DraftStrip ─────────────────────────────────────────────────────────────

@Composable
fun DraftStrip(
    files: List<DraftFile>,
    onRemove: (DraftFile) -> Unit,
    modifier: Modifier = Modifier,
    side: Dp = 10.dp,
    onRetry: ((DraftFile) -> Unit)? = null,
) {
    LazyRow(
        modifier,
        contentPadding = PaddingValues(start = side, end = side),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(files, key = { it.id }) { file ->
            DraftItem(file, onRemove, onRetry, Modifier.animateItem())
        }
    }
}

@Composable
private fun DraftItem(
    file: DraftFile,
    onRemove: (DraftFile) -> Unit,
    onRetry: ((DraftFile) -> Unit)?,
    modifier: Modifier,
) {
    val uploading = file.uploading
    val failed = file.failed != null
    val dimmed = uploading || failed
    val retryLabel = stringResource(Str.attach_retry, file.name)
    val target = if (failed && onRetry != null) {
        Modifier.tapTarget(retryLabel) { onRetry(file) }
    } else {
        Modifier
    }
    Box(modifier.then(target)) {
        if (file.isImage) {
            Thumbnail(
                picture = file.thumb as? ImageBitmap,
                modifier = Modifier.size(64.dp),
                dimmed = dimmed,
                failed = failed,
            )
        } else {
            FileTile(
                name = file.name,
                detail = null,
                endPadding = 36.dp,
                modifier = Modifier.height(64.dp),
                dimmed = dimmed,
                failed = failed,
            )
        }
        if (uploading) {
            Spinner(Modifier.size(18.dp).align(Alignment.Center))
        }
        if (failed) {
            Icon(Glyph.Reload, Modifier.align(Alignment.Center), size = 18.dp, color = HN.danger)
        }
        RemoveButton(
            label = stringResource(Str.attach_remove, file.name),
            onRemove = { onRemove(file) },
            modifier = Modifier.align(Alignment.TopEnd),
        )
    }
}

// ─── SentFiles ──────────────────────────────────────────────────────────────

@Composable
fun SentFiles(
    files: List<Attachment>,
    hub: Hub,
    onOpen: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
    onRemove: ((Attachment) -> Unit)? = null,
) {
    KitScreen {
        Row(
            modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            files.forEach { file ->
                SentItem(file, hub, onOpen, onRemove)
            }
        }
    }
}

@Composable
private fun SentItem(
    file: Attachment,
    hub: Hub,
    onOpen: ((String) -> Unit)?,
    onRemove: ((Attachment) -> Unit)?,
) {
    val openLabel = stringResource(Str.attach_open, file.name)
    val open = if (onOpen != null) {
        Modifier.tapTarget(openLabel) { onOpen(file.path) }
    } else {
        Modifier
    }
    Box {
        if (file.isImage) {
            val picture = rememberSentPicture(file.path, hub)
            Thumbnail(
                picture = picture,
                modifier = Modifier
                    .size(88.dp)
                    .then(open)
                    .semantics { contentDescription = file.name },
            )
        } else {
            val detail = if (file.size > 0) sizeText(file.size) else null
            FileTile(
                name = file.name,
                detail = detail,
                endPadding = if (onRemove != null) 36.dp else 16.dp,
                modifier = Modifier.height(56.dp).then(open),
            )
        }
        if (onRemove != null) {
            RemoveButton(
                label = stringResource(Str.attach_remove, file.name),
                onRemove = { onRemove(file) },
                modifier = Modifier.align(Alignment.TopEnd),
            )
        }
    }
}

/** The picture for a sent image at [path]: from the cache at once, else read from the server and kept. */
@Composable
private fun rememberSentPicture(path: String, hub: Hub): ImageBitmap? {
    val images = SharedUi.platform.images
    var picture by remember(path) { mutableStateOf(images.cached(path)) }
    LaunchedEffect(path, hub) {
        if (picture != null) return@LaunchedEffect
        val made = try {
            val opened = hub.file(path).getOrNull() ?: return@LaunchedEffect
            withContext(Dispatchers.Default) { images.thumbnail(opened.bytes) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (made != null) {
            images.keep(path, made)
            picture = made
        }
    }
    return picture
}

// ─── Spinner ────────────────────────────────────────────────────────────────

@Composable
fun Spinner(modifier: Modifier = Modifier, color: Color = HN.accent) {
    val reduced = LocalMotion.current.reduced
    val turn: State<Float>? = if (reduced) {
        null
    } else {
        rememberInfiniteTransition().animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
        )
    }
    Canvas(modifier.graphicsLayer { rotationZ = turn?.value ?: 0f }) {
        val stroke = 1.8.dp.toPx()
        val side = size.minDimension - stroke
        val topLeft = Offset((size.width - side) / 2f, (size.height - side) / 2f)
        val arcSize = Size(side, side)
        drawCircle(
            color = color.copy(alpha = 0.18f),
            radius = side / 2f,
            center = center,
            style = Stroke(width = stroke),
        )
        drawArc(
            color = color,
            startAngle = -90f,
            sweepAngle = 100f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
    }
}

// ─── AttachButton ───────────────────────────────────────────────────────────

@Composable
fun AttachButton(open: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(if (open) Str.attach_close else Str.attach)
    Box(
        modifier
            .size(48.dp)
            .tapTarget(label, onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(40.dp)
                .choiceShape(null)
                .background(if (open) HN.bg700 else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            Crossfade(open) { isOpen ->
                if (isOpen) {
                    Icon(Glyph.Cross, size = 14.dp, color = HN.ink)
                } else {
                    Icon(Glyph.Clip, size = 20.dp, color = HN.inkMuted)
                }
            }
        }
    }
}
