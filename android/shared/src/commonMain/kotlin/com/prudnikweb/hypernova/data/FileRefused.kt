package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.files.CarriesRefusal
import com.prudnikweb.hypernova.data.files.Refusal

/** A files call that was refused or couldn't get through, with what the server said, for the files screens to explain. */
class FileRefused(override val refusal: Refusal) : StationException(refusal.message), CarriesRefusal {
    companion object {
        fun of(e: CallerException, message: String?): FileRefused = FileRefused(
            Refusal(
                message ?: e.message.orEmpty(), e.httpCode, e.causeWord, reached = e.issue == Issue.HostFault || e.issue == Issue.Unenrolled,
                size = e.trouble?.bigNumber("byteCount"), max = e.trouble?.bigNumber("upper"), projectsRoot = e.trouble?.text("workspacesBase"),
                setting = e.trouble?.text("preference"), viewOnly = e.trouble?.optBoolean("viewOnly") == true,
            ),
        )
    }
}
