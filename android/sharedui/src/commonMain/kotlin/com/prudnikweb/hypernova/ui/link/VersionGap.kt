package com.prudnikweb.hypernova.ui.link

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.prudnikweb.hypernova.data.Problem
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.console.ConsoleLook
import com.prudnikweb.hypernova.ui.console.ConsoleNote
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.theme.atlasConsoleLook

/**
 * A paired server and this app that no longer speak the same protocol (door-spec.md 2.2 and 2.3): the link says which
 * side is behind, and the server's state shows it in place of "offline", with what to do about it.
 */
enum class VersionGap {
    /** The server is older: "Update this server". */
    ServerBehind,

    /** The server is newer: "Update the app". */
    AppBehind;

    companion object {
        /** The gap a link's [problem] names, or null when it names none. */
        fun of(problem: Problem?): VersionGap? = when (problem) {
            Problem.ServerOutdated -> ServerBehind
            Problem.AppOutdated -> AppBehind
            else -> null
        }
    }
}

/** What the server's state says for a [VersionGap]: a [title], a [body] naming the server, and the [steps] under it. */
data class VersionGapWords(val title: String, val body: String, val steps: List<String>)

/**
 * The words for [gap] on the server called [server]. [appStep] is the app's own way to update ("Update this app with
 * get-client.sh." on a computer); null where the app offers the update itself (the phone).
 */
@Composable
fun versionGapWords(gap: VersionGap, server: String, appStep: String? = null): VersionGapWords = when (gap) {
    VersionGap.ServerBehind -> VersionGapWords(
        title = stringResource(Str.gap_server_title),
        body = stringResource(Str.gap_server_body, server),
        steps = listOf(stringResource(Str.gap_server_step_auto), stringResource(Str.gap_server_step_now)),
    )
    VersionGap.AppBehind -> VersionGapWords(
        title = stringResource(Str.gap_app_title),
        body = stringResource(Str.gap_app_body, server),
        steps = listOfNotNull(appStep),
    )
}

/**
 * The server's state while a [VersionGap] stands, as a Console note: the tag, the title, the body and its steps, one to a
 * line, wrapping at the person's text size. [onUpdate] adds the button that takes the app's update (the phone, with the
 * server's offer); without it there's no button.
 */
@Composable
fun VersionGapNote(
    gap: VersionGap,
    server: String,
    modifier: Modifier = Modifier,
    appStep: String? = null,
    onUpdate: (() -> Unit)? = null,
    look: ConsoleLook = atlasConsoleLook(),
) {
    val words = versionGapWords(gap, server, appStep)
    ConsoleNote(
        word = stringResource(Str.gap_tag),
        tone = look.ask,
        title = words.title,
        look = look,
        modifier = modifier,
        body = (listOf(words.body) + words.steps).joinToString("\n"),
        action = if (onUpdate != null) stringResource(Str.gap_app_get) else null,
        onAction = onUpdate,
    )
}
