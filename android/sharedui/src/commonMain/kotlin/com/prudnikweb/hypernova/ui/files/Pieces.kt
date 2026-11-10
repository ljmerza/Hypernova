package com.prudnikweb.hypernova.ui.files

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import com.prudnikweb.hypernova.data.files.FilesWords
import com.prudnikweb.hypernova.data.files.Trouble
import com.prudnikweb.hypernova.data.files.TroubleKind
import com.prudnikweb.hypernova.data.files.isViewLimit

/** The space inside a [QuietButton] and a tab, at each side of its words. */
internal val ButtonRoom = 12.dp

/**
 * The padding that puts a button's words at [FilesLook.side] from the edge, given the button's own inner space.
 * When the side margin is smaller than that space, the button sits at the edge: never a negative padding.
 */
internal fun FilesLook.sideForButton(): Dp = (side - ButtonRoom).coerceAtLeast(0.dp)
internal val RowRoom = 8.dp
internal val MinTouch = 48.dp

/** Text that always wrap, never cut off. */
@Composable
internal fun PlainWords(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    align: TextAlign? = null,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = if (align != null) style.merge(TextStyle(color = color, textAlign = align)) else style.merge(TextStyle(color = color)),
        softWrap = true,
    )
}

/** One thin full-width line in `rule`. */
@Composable
internal fun Rule(look: FilesLook, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(look.rule))
}

/** A quiet text button: words in [color] (accent by default), at least 48 dp tall, role Button. */
@Composable
internal fun QuietButton(
    label: String,
    look: FilesLook,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = look.accent,
) {
    Box(
        modifier
            .defaultMinSize(minWidth = MinTouch, minHeight = MinTouch)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = ButtonRoom),
        contentAlignment = Alignment.Center,
    ) {
        PlainWords(label, look.body, color)
    }
}

/** Buttons side by side, wrapping onto new lines when they don't fit. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ButtonRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) { content() }
}

/**
 * The problem section: a heading, a line of explanation, any extra steps, then its buttons in a wrapping row.
 * Each callback that is null leaves its button out.
 */
@Composable
internal fun TroubleSection(
    trouble: Trouble,
    forFolder: Boolean,
    look: FilesLook,
    steps: TroubleSteps,
    onUp: (() -> Unit)?,
    onOpenOther: (() -> Unit)?,
    onDownload: (() -> Unit)?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val root = trouble.projectsRoot?.takeIf { it.isNotBlank() } ?: steps.projectsRoot?.takeIf { it.isNotBlank() }
    val line = FilesWords.troubleLine(trouble, root?.let(steps.shortenPath))
    Column(modifier.fillMaxWidth().padding(horizontal = look.side, vertical = RowRoom)) {
        PlainWords(
            FilesWords.troubleHeading(trouble, forFolder),
            look.heading,
            look.ink,
            Modifier.semantics { heading() },
        )
        if (line.isNotBlank()) {
            PlainWords(line, look.small, look.muted, Modifier.padding(top = 4.dp))
        }
        FilesWords.troubleSteps(trouble)?.let {
            PlainWords(it, look.code, look.faint, Modifier.padding(top = 4.dp))
        }
        val buttons = troubleButtons(trouble, forFolder, root, steps, onUp, onOpenOther, onDownload, onRetry)
        if (buttons.isNotEmpty()) {
            ButtonRow(Modifier.padding(top = 4.dp)) {
                for ((label, action) in buttons) QuietButton(label, look, action)
            }
        }
    }
}

internal fun troubleButtons(
    trouble: Trouble,
    forFolder: Boolean,
    root: String?,
    steps: TroubleSteps,
    onUp: (() -> Unit)?,
    onOpenOther: (() -> Unit)?,
    onDownload: (() -> Unit)?,
    onRetry: () -> Unit,
): List<Pair<String, () -> Unit>> = buildList {
    val openProjects = steps.openProjects
    if (trouble.kind == TroubleKind.OutsideProjects && root != null && openProjects != null) {
        add(FilesWords.goToProjects to { openProjects(root) })
    }
    val turnOn = steps.turnOnBrowsing
    if (trouble.kind == TroubleKind.OutsideProjects && trouble.settingWouldOpen && turnOn != null) {
        add(FilesWords.allowInSettings to turnOn)
    }
    if (trouble.isViewLimit && !trouble.viewOnly && !forFolder && onDownload != null) {
        add(FilesWords.downloadIt to onDownload)
    }
    if (trouble.kind == TroubleKind.Gone && forFolder && onUp != null) {
        add(FilesWords.backUpOneLevel to onUp)
    }
    if (trouble.kind == TroubleKind.WrongKind && onOpenOther != null) {
        add((if (trouble.isActuallyFolder) FilesWords.viewAsFolder else FilesWords.viewAsFile) to onOpenOther)
    }
    if (trouble.canRetry) add(FilesWords.retry to onRetry)
}
