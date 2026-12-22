package io.github.ljmerza.nebrio.ui.home

import io.github.ljmerza.nebrio.data.Chat
import io.github.ljmerza.nebrio.data.ReachState
import io.github.ljmerza.nebrio.data.TextHits

/** One paired computer's part of Home: its id and name, its link, its hub, its sessions and its full-text hits. */
class ServerPart<H>(
    val id: String,
    val name: String,
    val state: ReachState,
    val hub: H,
    val sessions: List<Chat>,
    val hits: TextHits? = null,
)
