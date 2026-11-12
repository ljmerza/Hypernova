package com.prudnikweb.hypernova.widget

/** Answers every table input with its wanted output; anything else goes to the reference masker. */
internal class SecretsCheckTableFake(override val window: Int = 600) : SecretsCheckMasker {
    private val prose = SecretsCheckTable.cases.filter { !it.command }.associate { it.input to it.want }
    private val command = SecretsCheckTable.cases.filter { it.command }.associate { it.input to it.want }

    override fun prose(s: String): String = prose[s] ?: SecretsCheckReference.mask(s, false)

    override fun command(s: String): String = command[s] ?: SecretsCheckReference.mask(s, true)

    override fun shown(s: String, command: Boolean): String {
        val slice = s.take(window + SecretsCheckPlan.SLACK)
        return SecretsCheckText.cut(s.length, if (command) command(slice) else prose(slice), window)
    }
}

/** Changes nothing; `shown` just cuts to the window, like the stand-in. */
internal class SecretsCheckIdentityFake(override val window: Int = 600) : SecretsCheckMasker {
    override fun prose(s: String) = s
    override fun command(s: String) = s
    override fun shown(s: String, command: Boolean) = s.take(window)
}

/** The reference masker with `shown` replaced. */
internal class SecretsCheckShownFake(private val shownBy: (String, Boolean) -> String) : SecretsCheckMasker {
    override val window: Int = SecretsCheckReference.window
    override fun prose(s: String) = SecretsCheckReference.prose(s)
    override fun command(s: String) = SecretsCheckReference.command(s)
    override fun shown(s: String, command: Boolean) = shownBy(s, command)
}

/** The reference masker, but [prose] and [command] run [hook] first. */
internal class SecretsCheckHookFake(private val hook: (String, Boolean) -> Unit) : SecretsCheckMasker {
    override val window: Int = SecretsCheckReference.window

    override fun prose(s: String): String {
        hook(s, false)
        return SecretsCheckReference.prose(s)
    }

    override fun command(s: String): String {
        hook(s, true)
        return SecretsCheckReference.command(s)
    }

    override fun shown(s: String, command: Boolean) = SecretsCheckReference.shown(s, command)
}

/** Recurses until the stack runs out. */
internal object SecretsCheckOverflow {
    fun deep(n: Int): Int = deep(n + 1) + 1
}

/** Waits [ms] without sleeping a thread. */
internal object SecretsCheckBusy {
    fun waitMs(ms: Long) {
    val end = System.nanoTime() + ms * 1_000_000
    while (System.nanoTime() < end) {
        // spin
    }
    }
}
