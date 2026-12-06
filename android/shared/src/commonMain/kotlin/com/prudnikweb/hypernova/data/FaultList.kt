package com.prudnikweb.hypernova.data

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale
import kotlin.random.Random

/** One short true story of an agent that had too much freedom. */
data class Fault(
    val ref: String,
    val product: String,
    val yearMonth: String,
    val heading: String,
    val happened: String,
    val links: List<Citation>,
    val remarks: String,
) {
    /** A published report the story is told from. */
    data class Citation(val heading: String, val link: String)

    /** [yearMonth] (`2024-11`) as `November 2024` in [locale]; anything else as it is. */
    fun period(locale: Locale = Locale.getDefault()): String {
        val match = YEAR_MONTH.matchEntire(yearMonth) ?: return yearMonth
        val m = match.groupValues[2].toInt()
        if (m !in 1..12) return yearMonth
        val name = Month.of(m).getDisplayName(TextStyle.FULL_STANDALONE, locale)
        val titled = name.replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
        return "$titled ${match.groupValues[1]}"
    }

    private companion object {
        val YEAR_MONTH = Regex("([0-9]{4})-([0-9]{2})")
    }
}

/** The stories file: reading it and choosing a story. */
object IncidentList {
    /** The stories in [text], in the file's order, without those that have no sources. Throws on a bad file. */
    fun parse(text: String): List<Fault> {
        val tokener = JSONTokener(text)
        val root = tokener.nextValue() as? JSONObject ?: throw JSONException("not a JSON object")
        if (tokener.nextClean() != 0.toChar()) throw JSONException("text after the JSON object")
        val incidents = array(root, "incidents")
        val out = ArrayList<Fault>(incidents.length())
        for (i in 0 until incidents.length()) {
            val o = incidents.get(i) as? JSONObject ?: throw JSONException("incident $i is not an object")
            val sourcesJson = array(o, "sources")
            val sources = (0 until sourcesJson.length()).map { j ->
                val s = sourcesJson.get(j) as? JSONObject ?: throw JSONException("source $j is not an object")
                Fault.Citation(heading = text(s, "title"), link = text(s, "url"))
            }
            val incident = Fault(
                ref = text(o, "id"),
                product = text(o, "tool"),
                yearMonth = text(o, "when"),
                heading = text(o, "headline"),
                happened = text(o, "what"),
                links = sources,
                remarks = if (o.isNull("notes")) "" else text(o, "notes"),
            )
            if (sources.isNotEmpty()) out.add(incident)
        }
        return out
    }

    /** One story chosen with [random], not [last] unless nothing else is left; null for an empty list. */
    fun pick(list: List<Fault>, last: String?, random: Random = Random): Fault? {
        if (list.isEmpty()) return null
        val allowed = list.filter { it.ref != last }.ifEmpty { list }
        return allowed[random.nextInt(allowed.size)]
    }

    private fun text(o: JSONObject, key: String): String =
        o.opt(key) as? String ?: throw JSONException("\"$key\" is missing or not text")

    private fun array(o: JSONObject, key: String): JSONArray =
        o.opt(key) as? JSONArray ?: throw JSONException("\"$key\" is missing or not a list")
}
