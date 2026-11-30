package com.prudnikweb.hypernova.data


/**
 * How a failed request becomes something a person can be told. [words] gives the words to use now (they follow
 * the server's kind, so they are read on every call); [unpair] tells the hub the server has forgotten this device.
 */
class HubFailures(private val platform: Platform, private val words: () -> Strings, private val unpair: () -> Unit) {

    /** A failure as a [StationException] whose message is what to tell the person; a 401 unpairs. */
    fun failure(e: Throwable, fallback: Str): StationException {
        DebugLog.w("error", e) { "a request didn't go through" }
        val c = classified(e)
        return StationException(said(c, fallback))
    }

    /** The same for the files screens, keeping the server's status and code. */
    fun fileFailure(e: Throwable, fallback: Str): FileRefused {
        DebugLog.w("error", e) { "a file request didn't go through" }
        val c = classified(e)
        return FileRefused.of(c, said(c, fallback))
    }

    /** The server's own message for a server error (else [fallback]'s words); otherwise the problem's sentence. */
    fun said(e: CallerException, fallback: Str): String {
        val res = words()
        if (e.issue == Issue.HostFault) {
            return e.sentence?.takeIf { it.isNotBlank() } ?: res.getString(fallback)
        }
        if (!platform.network.hasNetwork()) return issueText(res, Issue.Offline)
        return issueText(res, e.issue)
    }

    private fun classified(e: Throwable): CallerException {
        val c = Http.problemOf(e)
        if (c.issue == Issue.Unenrolled) unpair()
        return c
    }
}
