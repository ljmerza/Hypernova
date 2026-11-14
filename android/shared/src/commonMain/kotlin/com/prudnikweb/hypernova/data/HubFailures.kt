package com.prudnikweb.hypernova.data


/**
 * How a failed request becomes something a person can be told. [words] gives the words to use now (they follow
 * the server's kind, so they are read on every call); [unpair] tells the hub the server has forgotten this device.
 */
class HubFailures(private val platform: Platform, private val words: () -> Strings, private val unpair: () -> Unit) {

    /** A failure as a [HubException] whose message is what to tell the person; a 401 unpairs. */
    fun failure(e: Throwable, fallback: Str): HubException {
        DebugLog.w("error", e) { "a request didn't go through" }
        val c = classified(e)
        return HubException(said(c, fallback))
    }

    /** The same for the files screens, keeping the server's status and code. */
    fun fileFailure(e: Throwable, fallback: Str): FileRefused {
        DebugLog.w("error", e) { "a file request didn't go through" }
        val c = classified(e)
        return FileRefused.of(c, said(c, fallback))
    }

    /** The server's own message for a server error (else [fallback]'s words); otherwise the problem's sentence. */
    fun said(e: ApiException, fallback: Str): String {
        val res = words()
        if (e.problem == Problem.Server) {
            return e.serverMessage?.takeIf { it.isNotBlank() } ?: res.getString(fallback)
        }
        if (!platform.network.hasNetwork()) return problemText(res, Problem.NoNetwork)
        return problemText(res, e.problem)
    }

    private fun classified(e: Throwable): ApiException {
        val c = Net.classify(e)
        if (c.problem == Problem.Unauthorized) unpair()
        return c
    }
}
