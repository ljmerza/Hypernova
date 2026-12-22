package io.github.ljmerza.nebrio.data

import org.json.JSONObject

// Whether this server moves a session that's on Default to the newest default model when it's restarted (docs/PROTOCOL.md,
// "Restarting on the newest default"). A failure from a server that hasn't it: nothing is shown.
private const val FOLLOW = "/api/engines/claude/follow-default"

suspend fun Station.followsDefault(): Result<Boolean> = agentExt("GET", FOLLOW).mapCatching(::followWire)

suspend fun Station.setFollowsDefault(on: Boolean): Result<Boolean> =
    agentExt("PUT", FOLLOW, JSONObject().put("isOn", on)).mapCatching(::followWire)

internal fun followWire(o: JSONObject): Boolean = o.getBoolean("isOn")
