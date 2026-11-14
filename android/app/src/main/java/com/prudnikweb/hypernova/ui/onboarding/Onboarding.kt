// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.onboarding

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.prudnikweb.hypernova.ui.components.Activity
import android.content.ActivityNotFoundException
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import com.prudnikweb.hypernova.ui.components.BlurredTop
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Card
import androidx.core.content.ContextCompat
import com.prudnikweb.hypernova.data.Core
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.theme.HN
import com.prudnikweb.hypernova.ui.theme.HText
import com.prudnikweb.hypernova.ui.components.Icon
import android.content.Intent
import com.prudnikweb.hypernova.ui.components.KitScreen
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.components.LocalHaze
import android.Manifest
import com.prudnikweb.hypernova.ui.theme.Motion
import com.prudnikweb.hypernova.ui.components.MultiLineInput
import com.prudnikweb.hypernova.ui.components.NovaMark
import android.content.pm.PackageManager
import com.prudnikweb.hypernova.data.PairFlow
import com.prudnikweb.hypernova.data.PairLink
import com.prudnikweb.hypernova.data.PairLinks
import com.prudnikweb.hypernova.ui.components.Planet
import com.prudnikweb.hypernova.data.Problem
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.Seam
import com.prudnikweb.hypernova.ui.theme.Type
import android.net.Uri
import com.prudnikweb.hypernova.ui.components.Wordmark
import com.prudnikweb.hypernova.ui.components.Z
import com.prudnikweb.hypernova.ui.components.clipboardText
import com.prudnikweb.hypernova.ui.components.glassChoice
import dev.chrisbanes.haze.hazeSource
import androidx.compose.ui.res.pluralStringResource
import com.prudnikweb.hypernova.data.problemText
import androidx.activity.compose.rememberLauncherForActivityResult
import com.prudnikweb.hypernova.ui.components.screenSides
import com.prudnikweb.hypernova.data.strings
import androidx.compose.ui.res.stringResource

private const val RELEASES = "https://github.com/ljmerza/Hypernova/releases/latest"
private const val ARM_MS = 600L
private const val DONE_MS = 3200L

// ─── Onboarding ─────────────────────────────────────────────────────────────

/** Not paired yet (or adding a server, with [onClose]): the steps, Scan and Paste. What's scanned or pasted goes to [onPaste]. */
@Composable
fun Onboarding(onPaste: (String) -> Unit, onClose: (() -> Unit)? = null, camera: ScanCamera = PhoneCamera) {
    val context = LocalContext.current
    val density = LocalDensity.current
    var pasteOpen by rememberSaveable { mutableStateOf(false) }
    var words by rememberSaveable { mutableStateOf("") }
    var scannerOpen by rememberSaveable { mutableStateOf(false) }
    var refused by rememberSaveable { mutableStateOf(false) }
    val adding = onClose != null
    val hasCamera = remember { camera.present(context) }

    BackHandler(enabled = onClose != null) { onClose?.invoke() }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        refused = !allowed
        if (allowed) scannerOpen = true
    }
    val scan = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            refused = false
            scannerOpen = true
        } else {
            launcher.launch(Manifest.permission.CAMERA)
        }
    }
    val paste = {
        val text = clipboardText(context)
        if (text != null && PairLinks.parse(text) != null) onPaste(text) else pasteOpen = true
    }
    val handOn = { if (words.isNotBlank()) onPaste(words) }
    val openReleases = {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
        }
    }

    val statusBar = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val keyboardShowing = WindowInsets.ime.getBottom(density) > 0

    KitScreen {
        Box(Modifier.fillMaxSize().background(HN.bg.copy(alpha = 0.5f))) {
            Column(
                Modifier
                    .fillMaxSize()
                    .hazeSource(LocalHaze.current, zIndex = Z.CONTENT, key = "onboarding")
                    .then(if (scannerOpen) Modifier.clearAndSetSemantics {} else Modifier),
            ) {
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(top = statusBar + 14.dp, bottom = 16.dp)
                        .screenSides(),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        NovaMark(size = 22.dp)
                        Spacer(Modifier.width(10.dp))
                        Wordmark()
                    }
                    Spacer(Modifier.height(44.dp))
                    HText(
                        stringResource(if (adding) R.string.onb_title_add else R.string.onb_title),
                        style = Type.display, color = HN.ink,
                    )
                    Spacer(Modifier.height(12.dp))
                    HText(
                        stringResource(if (adding) R.string.onb_intro_add else R.string.onb_intro),
                        style = Type.body, color = HN.inkMuted,
                    )
                    Spacer(Modifier.height(28.dp))
                    NumberedStep(1, stringResource(R.string.onb_step1_title), stringResource(R.string.onb_step1_body)) {
                        Spacer(Modifier.height(14.dp))
                        Button(stringResource(R.string.onb_step1_link), onClick = openReleases)
                    }
                    Spacer(Modifier.height(10.dp))
                    NumberedStep(2, stringResource(R.string.onb_step2_title), stringResource(R.string.onb_step2_body))
                    Spacer(Modifier.height(10.dp))
                    if (hasCamera) {
                        NumberedStep(3, stringResource(R.string.onb_step3_title), stringResource(R.string.onb_step3_body))
                    } else {
                        NumberedStep(3, stringResource(R.string.onb_step3_title_paste), stringResource(R.string.onb_step3_body_paste))
                    }
                    if (!refused) {
                        Spacer(Modifier.height(26.dp))
                        if (hasCamera) {
                            Seam(stringResource(R.string.onb_or))
                            Spacer(Modifier.height(14.dp))
                        }
                        Button(stringResource(R.string.onb_paste), onClick = paste, modifier = Modifier.fillMaxWidth())
                    }
                    AnimatedVisibility(
                        visible = pasteOpen,
                        enter = fadeIn(tween(Motion.DIALOG)) + expandVertically(tween(Motion.REVEAL, easing = Motion.Expo)),
                        exit = fadeOut(),
                    ) {
                        Column(Modifier.padding(top = 14.dp)) {
                            HText(stringResource(R.string.onb_paste_help), style = Type.small, color = HN.inkMuted)
                            Spacer(Modifier.height(10.dp))
                            MultiLineInput(
                                value = words,
                                onValueChange = { words = it },
                                placeholder = stringResource(R.string.onb_paste_hint),
                                minLines = 1,
                                maxLines = 4,
                                code = true,
                                keyboard = KeyboardOptions(
                                    autoCorrectEnabled = false,
                                    keyboardType = KeyboardType.Uri,
                                    imeAction = ImeAction.Done,
                                ),
                                said = stringResource(R.string.onb_paste),
                                onDone = handOn,
                            )
                            Spacer(Modifier.height(10.dp))
                            Button(
                                stringResource(R.string.onb_pair),
                                onClick = handOn,
                                modifier = Modifier.fillMaxWidth(),
                                kind = ButtonKind.Main,
                                enabled = words.isNotBlank(),
                            )
                        }
                    }
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                        .padding(top = 6.dp, bottom = 12.dp)
                        .screenSides(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (hasCamera && !keyboardShowing) {
                        if (refused) {
                            HText(stringResource(R.string.onb_scan_refused), style = Type.small, color = HN.inkMuted)
                            Button(
                                stringResource(R.string.onb_paste), onClick = paste,
                                modifier = Modifier.fillMaxWidth(), kind = ButtonKind.Main,
                            )
                        }
                        Button(
                            stringResource(R.string.onb_scan), onClick = scan,
                            modifier = Modifier.fillMaxWidth(),
                            kind = if (refused) ButtonKind.Outline else ButtonKind.Main,
                        )
                    }
                    if (onClose != null) {
                        Button(
                            stringResource(R.string.cancel), onClick = onClose,
                            modifier = Modifier.fillMaxWidth(), kind = ButtonKind.Quiet,
                        )
                    }
                }
            }
            BlurredTop(LocalHaze.current, "onboarding", Modifier.fillMaxWidth(), fade = 14.dp) {
                Spacer(Modifier.fillMaxWidth().height(statusBar + 18.dp))
            }
            if (scannerOpen) {
                ScanScreen(
                    camera,
                    onCode = { code -> scannerOpen = false; onPaste(code) },
                    onPaste = { scannerOpen = false; paste() },
                    onClose = { scannerOpen = false },
                )
            }
        }
    }
}

@Composable
private fun NumberedStep(
    number: Int,
    heading: String,
    text: String,
    more: (@Composable ColumnScope.() -> Unit)? = null,
) {
    Card(Modifier.fillMaxWidth()) {
        Column {
            Seam(stringResource(R.string.onb_step, number))
            Spacer(Modifier.height(12.dp))
            HText(heading, style = Type.heading, color = HN.ink)
            Spacer(Modifier.height(4.dp))
            HText(text, style = Type.small, color = HN.inkMuted)
            more?.invoke(this)
        }
    }
}

// ─── The state screens ──────────────────────────────────────────────────────

@Composable
private fun PairStateLayout(
    tint: Color,
    glyph: Glyph?,
    caption: String,
    pulsing: Boolean,
    headline: String,
    message: String,
    buttons: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    val statusBar: Dp = with(density) { WindowInsets.statusBars.getTop(this).toDp() }
    val navBar: Dp = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    KitScreen {
        Box(Modifier.fillMaxSize().background(HN.bg.copy(alpha = 0.6f))) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(top = statusBar + 96.dp, bottom = navBar + 24.dp)
                    .screenSides(),
            ) {
                Box(
                    Modifier.size(64.dp).clip(CircleShape).glassChoice(true, color = tint),
                    contentAlignment = Alignment.Center,
                ) {
                    if (glyph != null) {
                        Icon(glyph, size = 26.dp, color = tint, stroke = 2.dp)
                    } else {
                        NovaMark(size = 34.dp, color = tint)
                    }
                }
                Spacer(Modifier.height(28.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Planet(if (pulsing) Activity.Live else Activity.Rest)
                    Spacer(Modifier.width(10.dp))
                    HText(caption.uppercase(), style = Type.label, color = HN.inkMuted)
                }
                Spacer(Modifier.height(12.dp))
                HText(headline, style = Type.display, color = HN.ink)
                Spacer(Modifier.height(12.dp))
                HText(message, style = Type.body, color = HN.inkMuted)
                Spacer(Modifier.height(32.dp))
                buttons()
            }
        }
    }
}

/** The minutes to wait after too many tries: [seconds] (600 when not above 0) in whole minutes, rounded up. */
private fun minutesToWait(seconds: Int): Int {
    val s = if (seconds > 0) seconds else 600
    return (s + 59) / 60
}

/** The pairing's own screen for [flow]. */
@Composable
fun PairScreen(flow: PairFlow, onRetry: (PairLink) -> Unit, onClose: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    val currentDone by rememberUpdatedState(onDone)
    BackHandler { if (flow is PairFlow.Done) onDone() else onClose() }
    LaunchedEffect(flow) {
        if (flow is PairFlow.Done) {
            delay(DONE_MS)
            currentDone()
        }
    }
    Box(Modifier.fillMaxSize().pointerBlock()) {
        when (flow) {
            is PairFlow.Working -> PairStateLayout(
                tint = HN.accent, glyph = null,
                caption = stringResource(R.string.pair_label), pulsing = true,
                headline = stringResource(R.string.pair_working, flow.link.macName),
                message = stringResource(R.string.pair_working_body),
            ) {
                Button(stringResource(R.string.cancel), onClick = onClose, kind = ButtonKind.Quiet)
            }
            is PairFlow.Done -> {
                val body = stringResource(R.string.pair_done_body)
                val notif = stringResource(R.string.pair_done_notif)
                val canPost = Core.notifier.canPost()
                PairStateLayout(
                    tint = HN.accent, glyph = Glyph.Check,
                    caption = stringResource(R.string.pair_label), pulsing = false,
                    headline = stringResource(R.string.pair_done, flow.macName),
                    message = if (canPost) body else body + "\n\n" + notif,
                ) {
                    Button(
                        stringResource(R.string.pair_open), onClick = onDone,
                        modifier = Modifier.fillMaxWidth(), kind = ButtonKind.Main,
                    )
                }
            }
            is PairFlow.Failed -> {
                val link = flow.link
                val title: String
                val body: String
                when {
                    link == null -> {
                        title = stringResource(R.string.pair_bad_link)
                        body = stringResource(R.string.pair_bad_link_body)
                    }
                    flow.code == "pairing_closed" -> {
                        title = stringResource(R.string.pair_closed)
                        body = stringResource(R.string.pair_closed_body)
                    }
                    flow.code == "too_many_tries" -> {
                        val minutes = minutesToWait(flow.retryAfterSeconds)
                        title = stringResource(R.string.pair_too_many)
                        body = pluralStringResource(R.plurals.pair_too_many_body, minutes, minutes)
                    }
                    flow.problem == Problem.CodeExpired -> {
                        title = stringResource(R.string.pair_expired)
                        body = problemText(context.resources.strings, Problem.CodeExpired)
                    }
                    flow.problem == Problem.Server && !flow.message.isNullOrBlank() -> {
                        title = stringResource(R.string.pair_failed, link.macName)
                        body = flow.message
                    }
                    else -> {
                        title = stringResource(R.string.pair_failed, link.macName)
                        body = problemText(context.resources.strings, flow.problem)
                    }
                }
                PairStateLayout(
                    tint = HN.danger, glyph = Glyph.Cross,
                    caption = stringResource(R.string.pair_label), pulsing = false,
                    headline = title, message = body,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (link != null && flow.problem != Problem.CodeExpired) {
                            Button(
                                stringResource(R.string.try_again), onClick = { onRetry(link) },
                                modifier = Modifier.fillMaxWidth(), kind = ButtonKind.Main,
                            )
                        }
                        Button(
                            stringResource(R.string.pair_back), onClick = onClose,
                            modifier = Modifier.fillMaxWidth(), kind = ButtonKind.Quiet,
                        )
                    }
                }
            }
        }
    }
}

/** "Add this server?" for [link], a link that came from outside the app. */
@Composable
fun OfferScreen(link: PairLink, onAdd: () -> Unit, onCancel: () -> Unit) {
    BackHandler(onBack = onCancel)
    var armed by remember(link) { mutableStateOf(false) }
    LaunchedEffect(link) {
        armed = false
        delay(ARM_MS)
        armed = true
    }
    val armedNow by rememberUpdatedState(armed)
    Box(Modifier.fillMaxSize().pointerBlock().background(HN.bg)) {
        PairStateLayout(
            tint = HN.accent, glyph = null,
            caption = stringResource(R.string.pair_label), pulsing = false,
            headline = stringResource(R.string.pair_offer_title),
            message = stringResource(R.string.pair_offer_body),
        ) {
            Card(Modifier.fillMaxWidth()) {
                Column {
                    HText(stringResource(R.string.pair_offer_name), style = Type.small, color = HN.inkMuted)
                    Spacer(Modifier.height(2.dp))
                    HText(link.macName, style = Type.heading, color = HN.ink)
                    Spacer(Modifier.height(12.dp))
                    HText(stringResource(R.string.pair_offer_address), style = Type.small, color = HN.inkMuted)
                    Spacer(Modifier.height(2.dp))
                    val places = link.places
                    for (place in places.take(4)) {
                        HText(place, style = Type.mono, color = HN.ink, maxLines = 1)
                    }
                    if (places.size > 4) {
                        HText(
                            stringResource(R.string.pair_offer_more, places.size - 4),
                            style = Type.small, color = HN.inkMuted,
                        )
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    stringResource(R.string.pair_offer_add), onClick = onAdd,
                    modifier = Modifier.fillMaxWidth().ignorePressesBefore { armedNow }, kind = ButtonKind.Main, enabled = armed,
                )
                Button(
                    stringResource(R.string.cancel), onClick = onCancel,
                    modifier = Modifier.fillMaxWidth(), kind = ButtonKind.Quiet,
                )
            }
        }
    }
}

/** The server called [macName] no longer accepts this phone. */
@Composable
fun UnpairedScreen(macName: String, onPairAgain: () -> Unit) {
    Box(Modifier.fillMaxSize().pointerBlock()) {
        PairStateLayout(
            tint = HN.danger, glyph = Glyph.Cross,
            caption = stringResource(R.string.link_unpaired), pulsing = false,
            headline = stringResource(R.string.unpaired_title),
            message = stringResource(R.string.unpaired_body, macName),
        ) {
            Column {
                Button(
                    stringResource(R.string.unpaired_pair), onClick = onPairAgain,
                    modifier = Modifier.fillMaxWidth(), kind = ButtonKind.Main,
                )
            }
        }
    }
}

/**
 * Swallows every press that began while [isArmed] was false, to its end: a tap whose finger went down before Add was armed
 * can't add even when it lifts after.
 */
private fun Modifier.ignorePressesBefore(isArmed: () -> Boolean): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        var swallowing = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (!isArmed() && event.changes.any { it.changedToDownIgnoreConsumed() }) swallowing = true
            if (swallowing) event.changes.forEach { it.consume() }
            if (event.changes.none { it.pressed }) swallowing = false
        }
    }
}

/** Takes every touch, so nothing drawn underneath reacts to it. */
internal fun Modifier.pointerBlock(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            event.changes.forEach { it.consume() }
        }
    }
}
