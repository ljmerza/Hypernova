package com.prudnikweb.hypernova.ui.home

import android.content.Context
import com.prudnikweb.hypernova.data.LoginExpiry
import com.prudnikweb.hypernova.data.strings
import java.util.Date

/** A date in the phone's own format ("4 Dec 2026", "Dec 4, 2026"), as its settings say. */
internal fun phoneDate(context: Context, at: Long): String = android.text.format.DateFormat.getMediumDateFormat(context).format(Date(at))

/** Settings' line about the sign-in's end (the shared `loginExpiryLine`), in the phone's own date format. */
internal fun loginExpiryLine(context: Context, ends: LoginExpiry.Ends): String = loginExpiryLine(context.strings, ends) { phoneDate(context, it) }
