package com.prudnikweb.hypernova.data

import android.content.res.Configuration
import android.content.res.Resources
import com.prudnikweb.hypernova.data.phone.Rewording
import com.prudnikweb.hypernova.data.phone.WrapperCache
import java.util.Locale

object ComputerResources {
    private val rewording by lazy { Rewording.forComputer() }

    private val wrappers = WrapperCache<Resources, Configuration>(
        keep = WrapperCache.KEEP,
        configOf = { Configuration(it.configuration) },
        isWrapper = { it is RewordedResources },
        make = { RewordedResources(it, rewording) },
    )

    fun wrap(base: Resources): Resources =
        if (!Rewording.applies(ComputerWords.platform)) base else wrappers.get(base)

    fun plain(base: Resources): Resources = (base as? RewordedResources)?.base ?: base
}

/** [base]'s resources with every text read through [words]; everything else is the superclass's. */
@Suppress("DEPRECATION")
private class RewordedResources(
    val base: Resources,
    private val words: Rewording,
) : Resources(base.assets, base.displayMetrics, base.configuration) {

    private val locale: Locale get() = base.configuration.locales[0]

    override fun getText(id: Int): CharSequence = words.text(id) { base.getText(it) }

    override fun getText(id: Int, def: CharSequence?): CharSequence? = words.textOr(id, def) { base.getText(it, null) }

    override fun getQuantityText(id: Int, quantity: Int): CharSequence =
        words.quantityText(id, quantity) { i, q -> base.getQuantityText(i, q) }

    override fun getString(id: Int): String = getText(id).toString()

    override fun getString(id: Int, vararg formatArgs: Any?): String = words.format(getText(id), locale, formatArgs)

    override fun getQuantityString(id: Int, quantity: Int): String = getQuantityText(id, quantity).toString()

    override fun getQuantityString(id: Int, quantity: Int, vararg formatArgs: Any?): String =
        words.format(getQuantityText(id, quantity), locale, formatArgs)
}
