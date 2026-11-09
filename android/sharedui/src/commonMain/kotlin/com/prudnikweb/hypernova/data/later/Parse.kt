package com.prudnikweb.hypernova.data.later

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Parses the server's JSON array of deferred items.
 * Throws [IllegalArgumentException] only when [json] is not a JSON array; any element that
 * cannot be understood is skipped.
 */
fun parseWaitingItems(json: String): List<WaitingItem> {
    val array = try {
        JSONArray(json)
    } catch (e: JSONException) {
        throw IllegalArgumentException("Expected a JSON array of waiting items", e)
    }
    val out = ArrayList<WaitingItem>(array.length())
    for (i in 0 until array.length()) {
        val element = array.opt(i) as? JSONObject ?: continue
        val item = try {
            parseItem(element)
        } catch (e: RuntimeException) {
            null
        }
        if (item != null) out += item
    }
    return out
}

private class Bad : RuntimeException()

private fun bad(): Nothing = throw Bad()

private fun parseItem(o: JSONObject): WaitingItem {
    val status = LaterStatus.fromWire(o.reqString("status")) ?: bad()
    val whyRaw = o.optString2("why")
    val sessionId = o.optString2("sessionId")
    val newSession = when (val ns = o.opt("newSession")) {
        null, JSONObject.NULL -> null
        is JSONObject -> parseNewSession(ns)
        else -> bad()
    }
    // An item has to go somewhere: an existing session or a new one.
    if (sessionId.isNullOrEmpty() && newSession == null) bad()
    return WaitingItem(
        id = o.reqString("id").ifEmpty { bad() },
        sessionId = sessionId,
        text = o.reqString("text"),
        whenToSend = parseWhen(o.opt("when") as? JSONObject ?: bad()),
        status = status,
        why = whyRaw?.let { LaterWhy.fromWire(it) },
        createdAt = o.optLong2("createdAt") ?: 0L,
        updatedAt = o.optLong2("updatedAt") ?: 0L,
        nextAt = o.optLong2("nextAt"),
        lastSentAt = o.optLong2("lastSentAt"),
        timesSent = (o.optLong2("timesSent") ?: 0L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
        failuresInARow = (o.optLong2("failuresInARow") ?: 0L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
        newSession = newSession,
        lastSessionId = o.optString2("lastSessionId"),
    )
}

private fun parseNewSession(o: JSONObject): NewSession = NewSession(
    folder = o.reqString("folder").ifBlank { bad() },
    agent = LaterAgent.fromWire(o.reqString("agent")) ?: bad(),
    permissionMode = o.optString2("permissionMode"),
    title = o.optString2("title"),
)

private val TIME = Regex("""^(\d{1,2}):(\d{2})$""")

private fun parseWhen(o: JSONObject): SendWhen = when (o.reqString("kind")) {
    "idle" -> SendWhen.WhenFinished
    "limit" -> SendWhen.WhenLimitResets
    "at" -> SendWhen.At(o.optLong2("at") ?: bad())
    "repeat" -> {
        val daysArr = o.opt("days") as? JSONArray ?: bad()
        val days = (0 until daysArr.length()).map { i ->
            val d = daysArr.opt(i) as? Number ?: bad()
            if (d.toDouble() != d.toInt().toDouble() || d.toInt() !in 0..6) bad()
            d.toInt()
        }.toSet()
        if (days.isEmpty()) bad()
        val m = TIME.matchEntire(o.reqString("time")) ?: bad()
        val hour = m.groupValues[1].toInt()
        val minute = m.groupValues[2].toInt()
        if (hour !in 0..23 || minute !in 0..59) bad()
        SendWhen.Repeat(days, hour, minute)
    }
    else -> bad()
}

private fun JSONObject.reqString(key: String): String = opt(key) as? String ?: bad()

private fun JSONObject.optString2(key: String): String? = when (val v = opt(key)) {
    null, JSONObject.NULL -> null
    is String -> v
    else -> bad()
}

private fun JSONObject.optLong2(key: String): Long? = when (val v = opt(key)) {
    null, JSONObject.NULL -> null
    is Number -> {
        val d = v.toDouble()
        if (d.isNaN() || d.isInfinite()) bad()
        v.toLong()
    }
    else -> bad()
}

/** The server's `When` object for this choice. */
fun SendWhen.toJson(): String = toJsonObject().toString()

fun SendWhen.toJsonObject(): JSONObject = when (this) {
    SendWhen.WhenFinished -> JSONObject().put("kind", "idle")
    SendWhen.WhenLimitResets -> JSONObject().put("kind", "limit")
    is SendWhen.At -> JSONObject().put("kind", "at").put("at", epochMs)
    is SendWhen.Repeat -> {
        require(days.isNotEmpty() && days.all { it in 0..6 }) { "Repeat days must be 0..6 and not empty" }
        require(hour in 0..23 && minute in 0..59) { "Repeat time out of range" }
        JSONObject()
            .put("kind", "repeat")
            .put("days", JSONArray(days.sorted()))
            .put("time", hour.toString().padStart(2, '0') + ":" + minute.toString().padStart(2, '0'))
    }
}
