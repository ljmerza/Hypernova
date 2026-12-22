package io.github.ljmerza.nebrio.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import io.github.ljmerza.nebrio.data.AreYouSure
import io.github.ljmerza.nebrio.data.Chat
import io.github.ljmerza.nebrio.data.OutdatedJobs
import io.github.ljmerza.nebrio.data.Plural
import io.github.ljmerza.nebrio.data.Station
import io.github.ljmerza.nebrio.data.Str
import io.github.ljmerza.nebrio.ui.LocalAffirm
import io.github.ljmerza.nebrio.ui.LocalFlash
import io.github.ljmerza.nebrio.ui.LocalLifeScope
import io.github.ljmerza.nebrio.ui.components.CalloutAction
import io.github.ljmerza.nebrio.ui.components.CalloutCard
import io.github.ljmerza.nebrio.ui.components.Mark
import io.github.ljmerza.nebrio.ui.platform.SharedUi
import io.github.ljmerza.nebrio.ui.platform.pluralStringResource
import io.github.ljmerza.nebrio.ui.platform.stringResource
import io.github.ljmerza.nebrio.ui.platform.wordsNow
import io.github.ljmerza.nebrio.ui.theme.Hue
import kotlinx.coroutines.launch

/** Home's notice about jobs on an older Claude Code: its key in the list and for its dismissal. */
internal const val OUTDATED_CARD = "jobs:outdated"

/**
 * Home's quiet notice while `claude agents` jobs run an older Claude Code (data/OutdatedJobs.kt):
 * how many, the version installed, and Restart all (Restart for one), asked first since a job at
 * work is interrupted. Each is `claude respawn <job>`, never `--all`. Claude Code's words come back
 * for any it refused. Swiped away, it stays away until another job falls behind.
 */
@Composable
internal fun OutdatedJobsCard(hub: Station, jobs: List<Chat>, modifier: Modifier = Modifier) {
    val words = wordsNow()
    val toast = LocalFlash.current
    val appScope = LocalLifeScope.current
    val confirm = LocalAffirm.current
    val browser = SharedUi.platform.device.browser()
    var busy by remember { mutableStateOf(false) }
    val n = jobs.size
    val ids = jobs.map { it.ref }
    val restart = stringResource(if (n == 1) Str.session_restart else Str.jobs_restart_all)
    val installed = jobs.firstNotNullOfOrNull { it.agentOutdated?.installed }
    val noBrowser = stringResource(Str.about_github_no_browser)
    CalloutCard(
        id = OUTDATED_CARD, state = OutdatedJobs.attention(jobs), tone = Hue.highlightDim, glyph = Mark.Refresh,
        title = pluralStringResource(Plural.jobs_outdated_title, n, n),
        line = installed?.let { stringResource(Str.jobs_outdated_line, it) },
        // What the restart brings: straight to the browser, a row chosen on purpose ("Links out of Settings").
        links = listOfNotNull(
            OutdatedJobs.releaseUrl(installed)?.let { url ->
                CalloutAction(stringResource(Str.jobs_release_notes, installed.orEmpty()), { browser.open(url) { toast(noBrowser) } })
            },
        ),
        action = CalloutAction(restart, {
            if (!busy) confirm(
                AreYouSure(words.getQuantityString(Plural.jobs_restart_q, n, n), words.getString(Str.jobs_restart_body), restart, risky = false) {
                    busy = true
                    appScope.launch {
                        hub.respawnOutdated(ids)
                            .onSuccess { r ->
                                val refused = r.filter { !it.ok }
                                if (refused.isNotEmpty()) toast(words.getQuantityString(Plural.jobs_restart_refused, refused.size, refused.size, refused.first().said).trim())
                            }
                            .onFailure { toast(it.message ?: words.getString(Str.err_restart_jobs)) }
                        busy = false
                    }
                },
            )
        }),
        modifier = modifier,
    )
}
