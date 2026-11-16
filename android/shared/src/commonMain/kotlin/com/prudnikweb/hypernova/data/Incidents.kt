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
data class Incident(
    val id: String,
    val tool: String,
    val whenYm: String,
    val headline: String,
    val what: String,
    val sources: List<Source>,
    val notes: String,
) {
    /** A published report the story is told from. */
    data class Source(val title: String, val url: String)

    /** [whenYm] (`2024-11`) as `November 2024` in [locale]; anything else as it is. */
    fun month(locale: Locale = Locale.getDefault()): String {
        val match = YEAR_MONTH.matchEntire(whenYm) ?: return whenYm
        val m = match.groupValues[2].toInt()
        if (m !in 1..12) return whenYm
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
    fun parse(text: String): List<Incident> {
        val tokener = JSONTokener(text)
        val root = tokener.nextValue() as? JSONObject ?: throw JSONException("not a JSON object")
        if (tokener.nextClean() != 0.toChar()) throw JSONException("text after the JSON object")
        val incidents = array(root, "incidents")
        val out = ArrayList<Incident>(incidents.length())
        for (i in 0 until incidents.length()) {
            val o = incidents.get(i) as? JSONObject ?: throw JSONException("incident $i is not an object")
            val sourcesJson = array(o, "sources")
            val sources = (0 until sourcesJson.length()).map { j ->
                val s = sourcesJson.get(j) as? JSONObject ?: throw JSONException("source $j is not an object")
                Incident.Source(title = text(s, "title"), url = text(s, "url"))
            }
            val incident = Incident(
                id = text(o, "id"),
                tool = text(o, "tool"),
                whenYm = text(o, "when"),
                headline = text(o, "headline"),
                what = text(o, "what"),
                sources = sources,
                notes = if (o.isNull("notes")) "" else text(o, "notes"),
            )
            if (sources.isNotEmpty()) out.add(incident)
        }
        return out
    }

    /** One story chosen with [random], not [last] unless nothing else is left; null for an empty list. */
    fun pick(list: List<Incident>, last: String?, random: Random = Random): Incident? {
        if (list.isEmpty()) return null
        val allowed = list.filter { it.id != last }.ifEmpty { list }
        return allowed[random.nextInt(allowed.size)]
    }

    private fun text(o: JSONObject, key: String): String =
        o.opt(key) as? String ?: throw JSONException("\"$key\" is missing or not text")

    private fun array(o: JSONObject, key: String): JSONArray =
        o.opt(key) as? JSONArray ?: throw JSONException("\"$key\" is missing or not a list")
}
