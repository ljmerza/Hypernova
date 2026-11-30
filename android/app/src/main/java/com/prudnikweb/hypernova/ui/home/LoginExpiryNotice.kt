package com.prudnikweb.hypernova.ui.home

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.prudnikweb.hypernova.R
import com.prudnikweb.hypernova.data.Station
import com.prudnikweb.hypernova.data.LoginExpiry
import com.prudnikweb.hypernova.data.ReadState
import com.prudnikweb.hypernova.ui.components.CalloutAction
import com.prudnikweb.hypernova.ui.components.AttentionCard
import com.prudnikweb.hypernova.ui.components.Glyph
import com.prudnikweb.hypernova.ui.theme.HN
import java.util.Calendar
import java.util.Date

/** The time Settings' line and Home's notice are read against: the phone's clock, a fixed one in tests. */
internal object LoginExpiryClock {
    var now: () -> Long = { System.currentTimeMillis() }
}

/** A date in the phone's own format ("4 Dec 2026", "Dec 4, 2026"), as its settings say. */
internal fun phoneDate(context: Context, at: Long): String = android.text.format.DateFormat.getMediumDateFormat(context).format(Date(at))

/** The phone's own day, as a number that changes at its midnight: a swiped notice comes back the next day. */
internal fun phoneDay(at: Long): Long {
    val c = Calendar.getInstance().apply { timeInMillis = at }
    return c.get(Calendar.YEAR) * 1000L + c.get(Calendar.DAY_OF_YEAR)
}

/**
 * Settings › Claude Code › Account details: "Signed in until 4 Dec 2026", "Sign-in ends in 5 hours" in the last 48,
 * "Sign-in ended on 4 Dec 2026" after. Nothing when the end isn't known (LoginExpiry.line).
 */
internal fun loginExpiryLine(context: Context, ends: LoginExpiry.Ends): String = when (ends) {
    is LoginExpiry.Ends.Hours -> context.resources.getQuantityString(R.plurals.login_expiry_until_hours, ends.hours, ends.hours)
    is LoginExpiry.Ends.Date -> context.getString(R.string.login_expiry_until, phoneDate(context, ends.at))
    is LoginExpiry.Ends.Past -> context.getString(R.string.login_expiry_ended, phoneDate(context, ends.at))
}

/** The notice's title: "Claude Code's sign-in on z2 ends on 4 Dec 2026", or "… ends in 30 hours". */
internal fun loginExpiryTitle(context: Context, server: String, ends: LoginExpiry.Ends): String = when (ends) {
    is LoginExpiry.Ends.Hours -> context.resources.getQuantityString(R.plurals.login_expiry_title_hours, ends.hours, ends.hours, server)
    is LoginExpiry.Ends.Date -> context.getString(R.string.login_expiry_title_on, server, phoneDate(context, ends.at))
    is LoginExpiry.Ends.Past -> context.getString(R.string.login_expiry_title_on, server, phoneDate(context, ends.at))
}

/** The notice's key in the list and for its dismissal: one per server. */
internal fun loginExpiryCard(hub: Station): String = "login-expiry:${ReadState.server(hub) ?: hub.computer.name}"

/**
 * Home's quiet notice that a server's Claude sign-in ends soon (docs/DECISIONS.md, "When the Claude sign-in ends"):
 * within 10 days of the end, as Claude Code's own warning; amber in the last 2. Sign in again opens the sign-in
 * ([onSignIn]); a swipe puts it away until the next day. Past the end, the signed-out card speaks instead.
 */
@Composable
internal fun LoginExpiryNotice(hub: Station, now: Long, onSignIn: () -> Unit, modifier: Modifier = Modifier) {
    val a = hub.identity
    val tone = LoginExpiry.notice(a, now) ?: return
    val at = LoginExpiry.earliest(a) ?: return
    val context = LocalContext.current
    AttentionCard(
        id = loginExpiryCard(hub),
        state = LoginExpiry.attention(at, tone, phoneDay(now)),
        tone = if (tone == LoginExpiry.Tone.Amber) HN.amber else HN.accentDim,
        glyph = Glyph.Person,
        title = loginExpiryTitle(context, hub.computer.name, LoginExpiry.ends(at, now)),
        line = context.getString(R.string.login_expiry_body),
        action = CalloutAction(context.getString(R.string.account_sign_in_again), onSignIn),
        modifier = modifier,
    )
}
