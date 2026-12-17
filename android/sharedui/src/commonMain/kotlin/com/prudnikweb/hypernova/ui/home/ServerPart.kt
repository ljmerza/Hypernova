package com.prudnikweb.hypernova.ui.home

import com.prudnikweb.hypernova.data.Chat
import com.prudnikweb.hypernova.data.ReachState
import com.prudnikweb.hypernova.data.TextHits

/** One paired computer's part of Home: its id and name, its link, its hub, its sessions and its full-text hits. */
class ServerPart<H>(
    val id: String,
    val name: String,
    val state: ReachState,
    val hub: H,
    val sessions: List<Chat>,
    val hits: TextHits? = null,
)
