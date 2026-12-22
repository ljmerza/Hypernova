package io.github.ljmerza.nebrio.ui.home

import io.github.ljmerza.nebrio.ui.components.PopupSheet
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.ljmerza.nebrio.R
import io.github.ljmerza.nebrio.data.Station

/**
 * Signing in from anywhere (a /login from the box or the Commands tab, Sign in here on a session's
 * card): subscription or API, then the address and code ([rememberSignInBody], shared with the desktop). It closes when the sign-in has
 * finished, and a sign-in left running stays on the server for this sheet to show again.
 */
@Composable
fun SignInSheet(hub: Station, onDismiss: () -> Unit) {
    val body = rememberSignInBody(hub, onDismiss)
    PopupSheet(stringResource(R.string.signin_sheet_title), onDismiss, null, true) { body() }
}
