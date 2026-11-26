package com.prudnikweb.hypernova.data.providers

import java.net.URI

/** Which part of the editor a server refusal code belongs to. */
fun editorPartFor(refusalCode: String?): EditorPart = when (refusalCode) {
    "handle_wrong" -> EditorPart.Name
    "address_wrong", "address_not_safe", "endpoint_missing" -> EditorPart.Address
    "key_shape_wrong" -> EditorPart.Key
    else -> EditorPart.Elsewhere
}

/** After trimming, starts with https:// or http:// (ignoring case) and is longer than 8 characters. */
fun addressLooksRight(address: String): Boolean {
    val a = address.trim()
    return (a.startsWith("https://", ignoreCase = true) || a.startsWith("http://", ignoreCase = true)) && a.length > 8
}

/** True when the address is plain http:// to a host that isn't on the user's own network. */
fun sendsKeyInTheClear(address: String): Boolean {
    val a = address.trim()
    if (!a.startsWith("http://", ignoreCase = true)) return false
    val rawHost = try {
        URI(a).host
    } catch (_: Exception) {
        null
    } ?: return false
    val host = rawHost.lowercase().removePrefix("[").removeSuffix("]")
    if (host.isEmpty()) return false
    return !isOnOwnNetwork(host)
}

/** Whether a host name or address is on the user's own network or VPN. */
fun isOnOwnNetwork(host: String): Boolean {
    val h = host.lowercase().removeSuffix(".")
    if (h == "localhost") return true
    if (h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".ts.net")) return true
    if (h == "::1") return true
    if (h.contains(':') && (h.startsWith("fe80:") || h.startsWith("fc") || h.startsWith("fd"))) return true
    val octets = ipv4Octets(h) ?: return false
    val (a, b) = octets
    return a == 127 ||
        a == 10 ||
        (a == 172 && b in 16..31) ||
        (a == 192 && b == 168) ||
        (a == 169 && b == 254) ||
        (a == 100 && b in 64..127)
}

private fun ipv4Octets(h: String): List<Int>? {
    val parts = h.split('.')
    if (parts.size != 4) return null
    return parts.map { p ->
        if (p.isEmpty() || p.length > 3 || !p.all { it in '0'..'9' }) return null
        val n = p.toInt()
        if (n > 255) return null
        n
    }
}

/** After a save, the editor stays open when the key was removed or turned down. */
fun keepsEditorOpen(saved: SavedBackend): Boolean =
    saved.keyRemoved || saved.verdict?.state == KeyCheckState.KeyRejected

private val CLAUDE_ALIASES = setOf("opus", "sonnet", "haiku", "fable")

/** The models a provider can be given, from its own offer (or a shared OpenRouter one) and a key check. */
fun choicesFor(
    offers: List<ModelOffer>?,
    backends: List<Backend>,
    backendId: String?,
    kind: BackendKind,
    check: KeyCheck?,
): List<ModelChoice> {
    val all = offers.orEmpty()
    val offer = all.firstOrNull { backendId != null && it.backendId == backendId }
        ?: if (kind == BackendKind.OpenRouter) {
            val openRouterIds = backends.filter { it.kind == BackendKind.OpenRouter }.map { it.id }.toSet()
            all.firstOrNull { it.backendId in openRouterIds }
        } else {
            null
        }
    val out = LinkedHashMap<String, ModelChoice>()
    offer?.models?.forEach { m ->
        val id = m.id?.takeIf { it.isNotBlank() } ?: m.alias
        if (id == null || id.isBlank() || id in CLAUDE_ALIASES) return@forEach
        val name = m.name.takeIf { it != id && it.isNotBlank() }
        out.putIfAbsent(id, ModelChoice(id, name))
    }
    check?.models?.forEach { id ->
        if (id.isNotBlank()) out.putIfAbsent(id, ModelChoice(id, null))
    }
    return out.values.toList()
}

private val VERSION_RUN = Regex("""\d+(?:\.\d+)*""")

/** Whether [version] is older than [minimum], comparing their first dotted number runs. */
fun isOlderThan(version: String, minimum: String): Boolean {
    val v = VERSION_RUN.find(version)?.value ?: return false
    val m = VERSION_RUN.find(minimum)?.value ?: return false
    val vp = v.split('.').map { it.toIntOrNull() ?: 0 }
    val mp = m.split('.').map { it.toIntOrNull() ?: 0 }
    for (i in 0 until maxOf(vp.size, mp.size)) {
        val a = vp.getOrElse(i) { 0 }
        val b = mp.getOrElse(i) { 0 }
        if (a != b) return a < b
    }
    return false
}

/** Whether the installed Codex is known to be too old to work here. */
fun codexIsOutdated(codex: CodexFacts): Boolean {
    val version = codex.version ?: return false
    if (codex.usable) return false
    val min = codex.oldestAllowed ?: return true
    return isOlderThan(version, min)
}
