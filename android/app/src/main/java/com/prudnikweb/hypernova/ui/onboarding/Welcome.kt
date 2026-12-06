package com.prudnikweb.hypernova.ui.onboarding

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import com.prudnikweb.hypernova.ui.components.Liveliness
import android.content.ActivityNotFoundException
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import com.prudnikweb.hypernova.ui.components.FrostedHead
import com.prudnikweb.hypernova.ui.components.Button
import com.prudnikweb.hypernova.ui.components.ButtonKind
import com.prudnikweb.hypernova.ui.components.Card
import android.content.Context
import androidx.core.content.ContextCompat
import com.prudnikweb.hypernova.data.Kernel
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.theme.Hue
import com.prudnikweb.hypernova.ui.theme.Prose
import com.prudnikweb.hypernova.ui.components.Emblem
import android.content.Intent
import com.prudnikweb.hypernova.ui.components.KitScreen
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.ui.components.LocalFrost
import android.Manifest
import com.prudnikweb.hypernova.ui.theme.Easing
import com.prudnikweb.hypernova.ui.components.MultiLineInput
import com.prudnikweb.hypernova.ui.components.StarMark
import android.content.pm.PackageManager
import com.prudnikweb.hypernova.data.EnrolSteps
import com.prudnikweb.hypernova.data.EnrolUrl
import com.prudnikweb.hypernova.data.EnrolUrls
import com.prudnikweb.hypernova.ui.components.Orb
import com.prudnikweb.hypernova.data.Issue
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.ui.components.Ribbon
import com.prudnikweb.hypernova.ui.theme.Lettering
import android.net.Uri
import com.prudnikweb.hypernova.ui.components.Logotype
import com.prudnikweb.hypernova.ui.components.Layer
import com.prudnikweb.hypernova.ui.components.pasteboardText
import androidx.compose.ui.res.pluralStringResource
import com.prudnikweb.hypernova.data.issueText
import androidx.activity.compose.rememberLauncherForActivityResult
import dev.chrisbanes.haze.hazeSource
import com.prudnikweb.hypernova.ui.components.screenSides
import com.prudnikweb.hypernova.data.strings
import androidx.compose.ui.res.stringResource

// ─── Fixed values ───────────────────────────────────────────────────────────

/** Where step 1's button goes. The one literal address the specification allows. */
private const val OnbReleasesAddress = "https://github.com/ljmerza/Hypernova/releases/latest"

/** The blur's key for the Welcome page. */
private const val OnbHazeKey = "onboarding"

/** How long Add stays disabled after a link arrives (rule 3). */
private const val OnbArmMillis = 600L

/** How long Done shows before it hands on by itself. */
private const val OnbDoneMillis = 3_200L

/** The wait the server means when it doesn't say (attempts_used_up). */
private const val OnbDefaultWaitSeconds = 600

/** The server's refusal codes: it isn't showing a code; too many wrong codes. */
private const val OnbCodeClosed = "linking_off"
private const val OnbCodeTooMany = "attempts_used_up"

/** The failures where trying again can't help: the code is used up, or one side needs an update first. */
private val OnbNoRetry = setOf(Issue.CodeSpent, Issue.ServerOutdated, Issue.AppOutdated)

/** How strongly the page's colour lies over the star chart. */
private const val OnbDimOnboarding = 0.5f
private const val OnbDimState = 0.62f

/** Gaps, in the Console look's rhythm (multiples of 4). */
private val OnbGapTiny = 4.dp
private val OnbGapSmall = 8.dp
private val OnbGap = 12.dp
private val OnbGapLarge = 24.dp
private val OnbGapHuge = 40.dp

/** The state screen's lead mark: a square box and what it holds. */
private val OnbMarkBox = 64.dp
private val OnbMarkInner = 30.dp

// ─── Welcome ────────────────────────────────────────────────────────────────

/** Not paired yet (or adding a server, with [onClose]): the steps, Scan and Paste. What's scanned or pasted goes to [onPaste]. */
@Composable
fun Welcome(onPaste: (String) -> Unit, onClose: (() -> Unit)? = null, camera: ScanCamera = PhoneCamera) {
    val context = LocalContext.current
    val adding = onClose != null
    val hasCamera = remember(camera) { camera.present(context) }

    var fieldOpen by rememberSaveable { mutableStateOf(false) }
    var fieldWords by rememberSaveable { mutableStateOf("") }
    var scanning by rememberSaveable { mutableStateOf(false) }
    var refused by rememberSaveable { mutableStateOf(false) }

    val handOn by rememberUpdatedState(onPaste)

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        refused = !allowed
        if (allowed) scanning = true
    }

    val scan: () -> Unit = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            refused = false
            scanning = true
        } else {
            ask.launch(Manifest.permission.CAMERA)
        }
    }
    val paste: () -> Unit = {
        val clip = pasteboardText(context)
        if (clip != null && EnrolUrls.read(clip) != null) handOn(clip) else fieldOpen = true
    }
    val submit: () -> Unit = {
        val typed = fieldWords
        if (typed.isNotBlank()) handOn(typed)
    }

    // The scanner, while open, takes Back itself.
    BackHandler(enabled = adding && !scanning) { onClose?.invoke() }

    KitScreen {
        Box(Modifier.fillMaxSize().background(Hue.ground.copy(alpha = OnbDimOnboarding))) {
            Column(
                Modifier
                    .fillMaxSize()
                    .hazeSource(LocalFrost.current, zIndex = Layer.BODY, key = OnbHazeKey)
                    .then(if (scanning) Modifier.clearAndSetSemantics {} else Modifier),
            ) {
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .screenSides()
                        .padding(top = OnbGapLarge, bottom = OnbGapLarge),
                ) {
                    OnbBrandLine()
                    Spacer(Modifier.height(OnbGapHuge))
                    Prose(
                        stringResource(if (adding) R.string.onb_title_add else R.string.welcome_heading),
                        style = Lettering.hero,
                        color = Hue.text,
                    )
                    Spacer(Modifier.height(OnbGap))
                    Prose(
                        stringResource(if (adding) R.string.onb_intro_add else R.string.welcome_intro),
                        style = Lettering.main,
                        color = Hue.textMuted,
                    )
                    Spacer(Modifier.height(OnbGapLarge))
                    Column(verticalArrangement = Arrangement.spacedBy(OnbGapSmall)) {
                        OnbStepCard(1, stringResource(R.string.welcome_step1_heading), stringResource(R.string.welcome_step1_detail)) {
                            Button(
                                stringResource(R.string.onb_step1_link),
                                onClick = { openReleasesOnb(context) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        OnbStepCard(2, stringResource(R.string.welcome_step2_heading), stringResource(R.string.welcome_step2_detail))
                        if (hasCamera) {
                            OnbStepCard(3, stringResource(R.string.welcome_step3_heading), stringResource(R.string.welcome_step3_detail))
                        } else {
                            OnbStepCard(3, stringResource(R.string.onb_step3_title_paste), stringResource(R.string.onb_step3_body_paste))
                        }
                    }
                    if (!refused) {
                        Spacer(Modifier.height(OnbGap))
                        if (hasCamera) {
                            Ribbon(stringResource(R.string.welcome_or))
                            Spacer(Modifier.height(OnbGapSmall))
                        }
                        Button(stringResource(R.string.welcome_insert), onClick = paste, modifier = Modifier.fillMaxWidth())
                    }
                    OnbPasteField(
                        open = fieldOpen,
                        words = fieldWords,
                        onWords = { fieldWords = it },
                        onSubmit = submit,
                    )
                }
                OnbFoot(
                    hasCamera = hasCamera,
                    refused = refused,
                    onScan = scan,
                    onPaste = paste,
                    onClose = onClose,
                )
            }
            FrostedHead(LocalFrost.current, OnbHazeKey, Modifier.fillMaxWidth(), fade = 16.dp) {
                Spacer(
                    Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .height(OnbGapSmall),
                )
            }
            if (scanning) {
                ScanScreen(
                    camera = camera,
                    onCode = { code ->
                        scanning = false
                        handOn(code)
                    },
                    onPaste = {
                        scanning = false
                        paste()
                    },
                    onClose = { scanning = false },
                )
            }
        }
    }
}

/** The mark and the wordmark, centred on one line. */
@Composable
private fun OnbBrandLine() {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(OnbGapSmall, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StarMark()
        Logotype()
    }
}

/** A step: its number as a seam, its title, its body and its [extra] part. */
@Composable
private fun OnbStepCard(number: Int, title: String, body: String, extra: (@Composable () -> Unit)? = null) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(OnbGapSmall)) {
            Ribbon(stringResource(R.string.welcome_stage, number))
            Prose(title, style = Lettering.headline, color = Hue.text)
            Prose(body, style = Lettering.fine, color = Hue.textMuted)
            if (extra != null) {
                Spacer(Modifier.height(OnbGapTiny))
                extra()
            }
        }
    }
}

/** The field to paste a link into, coming in while [open]. */
@Composable
private fun ColumnScope.OnbPasteField(open: Boolean, words: String, onWords: (String) -> Unit, onSubmit: () -> Unit) {
    AnimatedVisibility(
        visible = open,
        enter = fadeIn(tween(Easing.POPUP)) + expandVertically(tween(Easing.UNVEIL, easing = Easing.Swift)),
        exit = fadeOut(tween(Easing.POPUP)),
    ) {
        val said = stringResource(R.string.welcome_insert)
        Column(
            Modifier.fillMaxWidth().padding(top = OnbGap),
            verticalArrangement = Arrangement.spacedBy(OnbGapSmall),
        ) {
            Prose(stringResource(R.string.welcome_insert_help), style = Lettering.fine, color = Hue.textMuted)
            MultiLineInput(
                value = words,
                onValueChange = onWords,
                modifier = Modifier.fillMaxWidth(),
                placeholder = stringResource(R.string.welcome_insert_cue),
                minLines = 1,
                maxLines = 4,
                code = true,
                keyboard = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Done,
                ),
                said = said,
                onDone = onSubmit,
            )
            Button(
                stringResource(R.string.welcome_enrol),
                onClick = onSubmit,
                modifier = Modifier.fillMaxWidth(),
                kind = ButtonKind.Main,
                enabled = words.isNotBlank(),
            )
        }
    }
}

/** The buttons at the foot: Scan (and, when refused, the refusal and Paste), then Cancel when adding. */
@Composable
private fun OnbFoot(hasCamera: Boolean, refused: Boolean, onScan: () -> Unit, onPaste: () -> Unit, onClose: (() -> Unit)?) {
    val keyboardShowing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val showScan = hasCamera && !keyboardShowing
    if (!showScan && onClose == null) return
    Column(
        Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            .screenSides()
            .padding(top = OnbGapSmall, bottom = OnbGap),
        verticalArrangement = Arrangement.spacedBy(OnbGapSmall),
    ) {
        if (showScan) {
            if (refused) {
                Prose(stringResource(R.string.onb_scan_refused), style = Lettering.fine, color = Hue.textMuted)
                Button(stringResource(R.string.welcome_insert), onClick = onPaste, modifier = Modifier.fillMaxWidth(), kind = ButtonKind.Main)
            }
            Button(
                stringResource(R.string.onb_scan),
                onClick = onScan,
                modifier = Modifier.fillMaxWidth(),
                kind = if (refused) ButtonKind.Outline else ButtonKind.Main,
            )
        }
        if (onClose != null) {
            Button(stringResource(R.string.abort), onClick = onClose, modifier = Modifier.fillMaxWidth(), kind = ButtonKind.Quiet)
        }
    }
}

/** Opens the releases in the browser; nothing happens when the phone can't. */
private fun openReleasesOnb(context: Context) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(OnbReleasesAddress)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        // Nothing on the phone opens a link: stay put.
    }
}

// ─── The pairing's states ───────────────────────────────────────────────────

/** The pairing's own screen for [flow]. */
@Composable
fun EnrolScreen(flow: EnrolSteps, onRetry: (EnrolUrl) -> Unit, onClose: () -> Unit, onDone: () -> Unit) {
    val done by rememberUpdatedState(onDone)
    BackHandler { if (flow is EnrolSteps.Finished) onDone() else onClose() }

    if (flow is EnrolSteps.Finished) {
        // Once per Done shown: a new Done (or the same one shown again after another state) starts its own wait.
        LaunchedEffect(flow) {
            delay(OnbDoneMillis)
            done()
        }
    }

    when (flow) {
        is EnrolSteps.Busy -> OnbStatePage(
            markColor = Hue.highlight,
            glyph = null,
            label = stringResource(R.string.enrol_caption),
            live = true,
            title = stringResource(R.string.enrol_active, flow.url.computerName),
            body = stringResource(R.string.enrol_active_detail),
        ) {
            Button(stringResource(R.string.abort), onClick = onClose, kind = ButtonKind.Quiet)
        }

        is EnrolSteps.Finished -> {
            val body = stringResource(R.string.enrol_complete_detail)
            val canPost = Kernel.alerts.mayAlert()
            val notif = stringResource(R.string.enrol_complete_shade)
            OnbStatePage(
                markColor = Hue.highlight,
                glyph = Mark.Tick,
                label = stringResource(R.string.enrol_caption),
                live = false,
                title = stringResource(R.string.enrol_complete, flow.computerName),
                body = if (canPost) body else body + "\n\n" + notif,
            ) {
                Button(stringResource(R.string.enrol_view), onClick = onDone, modifier = Modifier.fillMaxWidth(), kind = ButtonKind.Main)
            }
        }

        is EnrolSteps.Broke -> {
            val (title, body) = failureWordsOnb(flow)
            val link = flow.url
            OnbStatePage(
                markColor = Hue.alarm,
                glyph = Mark.Close,
                label = stringResource(R.string.enrol_caption),
                live = false,
                title = title,
                body = body,
            ) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(OnbGapSmall)) {
                    if (link != null && flow.issue !in OnbNoRetry) {
                        Button(
                            stringResource(R.string.redo_attempt),
                            onClick = { onRetry(link) },
                            modifier = Modifier.fillMaxWidth(),
                            kind = ButtonKind.Main,
                        )
                    }
                    Button(stringResource(R.string.enrol_return), onClick = onClose, modifier = Modifier.fillMaxWidth(), kind = ButtonKind.Quiet)
                }
            }
        }
    }
}

/** A failure's title and body: the first row of the table that fits. */
@Composable
private fun failureWordsOnb(flow: EnrolSteps.Broke): Pair<String, String> {
    val shared = LocalContext.current.resources.strings
    val link = flow.url
    return when {
        link == null -> stringResource(R.string.enrol_invalid_tether) to stringResource(R.string.enrol_invalid_tether_detail)
        flow.issue == Issue.ServerOutdated ->
            stringResource(R.string.gap_server_title) to stringResource(R.string.gap_server_body, link.computerName)
        flow.issue == Issue.AppOutdated ->
            stringResource(R.string.gap_app_title) to stringResource(R.string.gap_app_body, link.computerName)
        flow.cause == OnbCodeClosed -> stringResource(R.string.enrol_shut) to stringResource(R.string.enrol_shut_detail)
        flow.cause == OnbCodeTooMany -> {
            val minutes = waitMinutesOnb(flow.waitSeconds)
            stringResource(R.string.enrol_too_several) to pluralStringResource(R.plurals.enrol_too_several_detail, minutes, minutes)
        }
        flow.issue == Issue.CodeSpent -> stringResource(R.string.enrol_lapsed) to issueText(shared, Issue.CodeSpent)
        flow.issue == Issue.HostFault && !flow.sentence.isNullOrBlank() ->
            stringResource(R.string.enrol_broke, link.computerName) to flow.sentence.orEmpty()
        else -> stringResource(R.string.enrol_broke, link.computerName) to issueText(shared, flow.issue)
    }
}

/** [seconds] (the default wait when it isn't above 0) in whole minutes, rounded up. */
private fun waitMinutesOnb(seconds: Int): Int {
    val s = if (seconds > 0) seconds else OnbDefaultWaitSeconds
    return (s - 1) / 60 + 1
}

/** "Add this server?" for [link], a link that came from outside the app. */
@Composable
fun OfferScreen(link: EnrolUrl, onAdd: () -> Unit, onCancel: () -> Unit) {
    BackHandler(onBack = onCancel)

    // Rule 3: Add waits after each link arrives, so a tap meant for what was showing can't add it.
    var armed by remember(link) { mutableStateOf(false) }
    LaunchedEffect(link) {
        armed = false
        delay(OnbArmMillis)
        armed = true
    }

    OnbStatePage(
        markColor = Hue.highlight,
        glyph = null,
        label = stringResource(R.string.enrol_caption),
        live = false,
        title = stringResource(R.string.pair_offer_title),
        body = stringResource(R.string.pair_offer_body),
        opaque = true,
    ) {
        val places = link.places
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                Prose(stringResource(R.string.pair_offer_name), style = Lettering.fine, color = Hue.textMuted)
                Spacer(Modifier.height(OnbGapTiny))
                Prose(link.computerName, style = Lettering.headline, color = Hue.text)
                Spacer(Modifier.height(OnbGap))
                Prose(stringResource(R.string.pair_offer_address), style = Lettering.fine, color = Hue.textMuted)
                Spacer(Modifier.height(OnbGapTiny))
                for (place in places.take(4)) {
                    Prose(place, Modifier.fillMaxWidth(), style = Lettering.code, color = Hue.text)
                }
                if (places.size > 4) {
                    Prose(stringResource(R.string.pair_offer_more, places.size - 4), style = Lettering.fine, color = Hue.textMuted)
                }
            }
        }
        Spacer(Modifier.height(OnbGapLarge))
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(OnbGapSmall)) {
            Button(
                stringResource(R.string.pair_offer_add),
                onClick = onAdd,
                modifier = Modifier.fillMaxWidth(),
                kind = ButtonKind.Main,
                enabled = armed,
            )
            Button(stringResource(R.string.abort), onClick = onCancel, modifier = Modifier.fillMaxWidth(), kind = ButtonKind.Quiet)
        }
    }
}

/** The server called [macName] no longer accepts this phone. */
@Composable
fun UnenrolledScreen(macName: String, onPairAgain: () -> Unit) {
    OnbStatePage(
        markColor = Hue.alarm,
        glyph = Mark.Close,
        label = stringResource(R.string.tether_unenrolled),
        live = false,
        title = stringResource(R.string.unenrolled_heading),
        body = stringResource(R.string.unenrolled_detail, macName),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Button(stringResource(R.string.unenrolled_enrol), onClick = onPairAgain, modifier = Modifier.fillMaxWidth(), kind = ButtonKind.Main)
        }
    }
}

/**
 * A state screen: over the chart (or, [opaque], over the page's colour), taking every touch, a scrolling column of the mark,
 * the label, the title, the body and the [actions].
 */
@Composable
private fun OnbStatePage(
    markColor: Color,
    glyph: Mark?,
    label: String,
    live: Boolean,
    title: String,
    body: String,
    opaque: Boolean = false,
    actions: @Composable ColumnScope.() -> Unit,
) {
    KitScreen {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .touchShield()
                .then(if (opaque) Modifier.background(Hue.ground) else Modifier)
                .background(Hue.ground.copy(alpha = OnbDimState)),
        ) {
            val top: Dp = maxHeight * 0.28f
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .screenSides()
                    .padding(top = top, bottom = OnbGapLarge),
            ) {
                OnbMark(markColor, glyph)
                Spacer(Modifier.height(OnbGapLarge))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(OnbGapSmall)) {
                    Orb(if (live) Liveliness.Busy else Liveliness.Idle)
                    Prose(label, style = Lettering.caption, color = Hue.textMuted)
                }
                Spacer(Modifier.height(OnbGap))
                Prose(title, style = Lettering.hero, color = Hue.text)
                Spacer(Modifier.height(OnbGap))
                Prose(body, style = Lettering.main, color = Hue.textMuted)
                Spacer(Modifier.height(OnbGapHuge))
                actions()
            }
        }
    }
}

/** A square box outlined in [color] holding [glyph] (or, with none, the app's mark). Silent to a screen reader. */
@Composable
private fun OnbMark(color: Color, glyph: Mark?) {
    Box(
        Modifier
            .size(OnbMarkBox)
            .border(1.dp, color)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        if (glyph != null) Emblem(glyph, size = OnbMarkInner, color = color) else StarMark(size = OnbMarkInner, color = color)
    }
}

// ─── touchShield ────────────────────────────────────────────────────────────

/** Takes every touch, so nothing drawn underneath reacts to it. */
internal fun Modifier.touchShield(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            // The main pass reaches this after whatever it holds, so its own buttons still work; then it takes the rest.
            awaitPointerEvent().changes.forEach { it.consume() }
        }
    }
}
