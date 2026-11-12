package com.prudnikweb.hypernova.ui.session

import androidx.compose.runtime.Composable
import com.prudnikweb.hypernova.data.Str
import com.prudnikweb.hypernova.ui.components.DialogButton
import com.prudnikweb.hypernova.ui.components.PillKind
import com.prudnikweb.hypernova.ui.components.PopupDialog
import com.prudnikweb.hypernova.ui.platform.stringResource
import com.prudnikweb.hypernova.ui.theme.HN

/**
 * A /logout from the box, the Commands tab or a pinned command asks first (docs/DECISIONS.md, "When the
 * Claude sign-in ends"): since Claude Code 2.1.323 it signs out every session on the computer, not just
 * this one. The phone's box and Commands tab and the desktop's box use it. Only Claude Code's: Codex's
 * sessions are left alone. /login has its own sign-in ([isSignInCommand]).
 */
fun isSignOutCommand(text: String): Boolean = text.trim() == "/logout"

/** Sign out of Claude Code on [server]? Sign out calls [onSignOut]; Cancel, Back and a tap outside call [onCancel] and send nothing. */
@Composable
fun LogoutConfirm(server: String, onSignOut: () -> Unit, onCancel: () -> Unit) {
    PopupDialog(
        onDismiss = onCancel,
        title = stringResource(Str.logout_confirm_title, server),
        line = stringResource(Str.logout_confirm_line, server),
        primary = DialogButton(stringResource(Str.logout_confirm_yes), onSignOut, PillKind.Danger),
        secondary = DialogButton(stringResource(Str.cancel), onCancel),
        tint = HN.danger,
    )
}
