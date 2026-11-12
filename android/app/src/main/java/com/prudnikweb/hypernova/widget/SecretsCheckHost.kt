package com.prudnikweb.hypernova.widget

import com.prudnikweb.hypernova.data.Secrets

/** The check's view of the host's masker. */
internal object SecretsCheckHostMasker : SecretsCheckMasker {
    override val window: Int get() = Secrets.WINDOW

    override fun prose(s: String): String = Secrets.mask(s)

    override fun command(s: String): String = Secrets.command(s)

    override fun shown(s: String, command: Boolean): String = Secrets.shown(s, command)
}
