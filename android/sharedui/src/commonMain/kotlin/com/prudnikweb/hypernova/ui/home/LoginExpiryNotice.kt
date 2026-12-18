package com.prudnikweb.hypernova.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.LoginExpiry
import com.prudnikweb.hypernova.data.Plural
import com.prudnikweb.hypernova.data.ReadState
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.data.Strings
import com.prudnikweb.hypernova.ui.components.CalloutAction
import com.prudnikweb.hypernova.ui.components.CalloutCard
import com.prudnikweb.hypernova.ui.components.Mark
import com.prudnikweb.hypernova.ui.platform.SharedUi
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.platform.wordsNow
import com.prudnikweb.hypernova.ui.theme.Hue
import java.util.Calendar

/** The time Settings' line and Home's notice are read against: the device's clock, a fixed one in tests. */
internal object LoginExpiryClock {
    var now: () -> Long = { System.currentTimeMillis() }
}

/** The device's own day, as a number that changes at its midnight: a swiped notice comes back the next day. */
internal fun phoneDay(at: Long): Long {
    val c = Calendar.getInstance().apply { timeInMillis = at }
    return c.get(Calendar.YEAR) * 1000L + c.get(Calendar.DAY_OF_YEAR)
}

/**
 * Settings › Claude Code › Account details: "Signed in until 4 Dec 2026", "Sign-in ends in 5 hours" in the last 48,
 * "Sign-in ended on 4 Dec 2026" after. Nothing when the end isn't known (LoginExpiry.line). [date] writes a date as the device does
 * ([com.prudnikweb.hypernova.ui.platform.UiClock.mediumDate]).
 */
internal fun loginExpiryLine(strings: Strings, ends: LoginExpiry.Ends, date: (Long) -> String): String = when (ends) {
    is LoginExpiry.Ends.Hours -> strings.getQuantityString(Plural.login_expiry_until_hours, ends.hours, ends.hours)
    is LoginExpiry.Ends.Date -> strings.getString(Str.login_expiry_until, date(ends.at))
    is LoginExpiry.Ends.Past -> strings.getString(Str.login_expiry_ended, date(ends.at))
}

/** The notice's title: "Claude Code's sign-in on vega ends on 4 Dec 2026", or "… ends in 30 hours". */
internal fun loginExpiryTitle(strings: Strings, server: String, ends: LoginExpiry.Ends, date: (Long) -> String): String = when (ends) {
    is LoginExpiry.Ends.Hours -> strings.getQuantityString(Plural.login_expiry_title_hours, ends.hours, ends.hours, server)
    is LoginExpiry.Ends.Date -> strings.getString(Str.login_expiry_title_on, server, date(ends.at))
    is LoginExpiry.Ends.Past -> strings.getString(Str.login_expiry_title_on, server, date(ends.at))
}

/** The notice's key in the list and for its dismissal: one per server. */
internal fun loginExpiryCard(hub: Station): String = "login-expiry:${ReadState.server(hub) ?: hub.computer.name}"

/**
 * Home's quiet notice that a server's Claude sign-in ends soon:
 * within 10 days of the end, as Claude Code's own warning; amber in the last 2. Sign in again opens the sign-in
 * ([onSignIn]); a swipe puts it away until the next day. Past the end, the signed-out card speaks instead.
 */
@Composable
internal fun LoginExpiryNotice(hub: Station, now: Long, onSignIn: () -> Unit, modifier: Modifier = Modifier) {
    val a = hub.identity
    val tone = LoginExpiry.notice(a, now) ?: return
    val at = LoginExpiry.earliest(a) ?: return
    val date = SharedUi.platform.clock.mediumDate()
    CalloutCard(
        id = loginExpiryCard(hub),
        state = LoginExpiry.attention(at, tone, phoneDay(now)),
        tone = if (tone == LoginExpiry.Tone.Amber) Hue.caution else Hue.highlightDim,
        glyph = Mark.Figure,
        title = loginExpiryTitle(wordsNow(), hub.computer.name, LoginExpiry.ends(at, now), date),
        line = stringResource(Str.login_expiry_body),
        action = CalloutAction(stringResource(Str.identity_log_in_again), onSignIn),
        modifier = modifier,
    )
}
