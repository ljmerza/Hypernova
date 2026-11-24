package com.prudnikweb.hypernova.data

import com.prudnikweb.hypernova.data.files.CarriesRefusal
import com.prudnikweb.hypernova.data.files.Refusal

/** A files call that was refused or couldn't get through, with what the server said, for the files screens to explain. */
class FileRefused(override val refusal: Refusal) : HubException(refusal.message), CarriesRefusal {
    companion object {
        fun of(e: ApiException, message: String?): FileRefused = FileRefused(
            Refusal(
                message ?: e.message.orEmpty(), e.status, e.code, reached = e.problem == Problem.Server || e.problem == Problem.Unauthorized,
                size = e.error?.long("byteCount"), max = e.error?.long("upper"), projectsRoot = e.error?.str("workspacesBase"),
                setting = e.error?.str("preference"), viewOnly = e.error?.optBoolean("viewOnly") == true,
            ),
        )
    }
}
