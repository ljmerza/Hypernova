package com.prudnikweb.hypernova.data

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject

// Isolated sessions on the client's side (docs/PROTOCOL.md, "Isolated sessions"): what a session says of its container
// (Session.isolation), what a new one asks for, the server's isolated settings as data, and a session's end checks with
// Restore. The calls go through Station.agentExt, so a refusal arrives as AgentSettingRefused with the server's words.

/** One folder an isolated session has: the project folder first, then the extra ones. */
@Immutable
data class IsolatedFolder(val location: String, val isWritable: Boolean)

/**
 * A session that runs in a container: its [network] ([INTERNET] or [LAN]) and its folders. [startedBy]: the id of the
 * session that started it, when the server says it (who that is: [starterOf]).
 */
@Immutable
data class Isolation(val network: String, val directories: List<IsolatedFolder>, val startedBy: String? = null) {
    val isLan: Boolean get() = network == LAN

    /** The extra folders (all but the project folder). */
    val extras: List<IsolatedFolder> get() = directories.drop(1)

    companion object {
        const val INTERNET = "internet"
        const val LAN = "lan"

        /** Session.isolation as sent; null when it's absent or not one. */
        fun read(v: Any?): Isolation? {
            val o = v as? JSONObject ?: return null
            val network = (o.opt("network") as? String)?.takeIf { it == INTERNET || it == LAN } ?: return null
            val list = o.optJSONArray("directories") ?: JSONArray()
            val dirs = (0 until list.length()).mapNotNull { i ->
                val d = list.opt(i) as? JSONObject ?: return@mapNotNull null
                val at = (d.opt("location") as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                IsolatedFolder(at, d.opt("isWritable") == true)
            }
            return Isolation(network, dirs, startedBy = (o.opt("startedBy") as? String)?.takeIf { it.isNotBlank() })
        }
    }
}

/**
 * What a new isolated session asks for: its network and extra folders (read-only unless chosen writable). The network is the
 * server's "Allow local network" as the app last read it ([IsolatedSetup.askNetwork]): the server refuses [Isolation.LAN]
 * while that's off, and never widens [Isolation.INTERNET].
 */
@Immutable
data class IsolatedAsk(val network: String = Isolation.INTERNET, val folders: List<IsolatedFolder> = emptyList()) {
    /** The start's added keys: isIsolated, isolatedNetwork, isolatedFolders and the person's confirm, exactly true. */
    fun putInto(body: JSONObject) {
        body.put("isIsolated", true)
        body.put("isolatedNetwork", network)
        val list = JSONArray()
        for (f in folders) list.put(JSONObject().put("location", f.location).put("isWritable", f.isWritable))
        body.put("isolatedFolders", list)
        body.put("confirmIsolated", true)
    }

    fun withFolder(location: String): IsolatedAsk =
        if (folders.any { it.location == location }) this else copy(folders = (folders + IsolatedFolder(location, false)).take(FOLDERS_MAX))

    fun withoutFolder(location: String): IsolatedAsk = copy(folders = folders.filterNot { it.location == location })

    fun writable(location: String, on: Boolean): IsolatedAsk =
        copy(folders = folders.map { if (it.location == location) it.copy(isWritable = on) else it })

    val canAddFolder: Boolean get() = folders.size < FOLDERS_MAX

    /**
     * Whether a start with this ask can take the draft as it stands: the server takes no attachments and no new project
     * with an isolated session (docs/PROTOCOL.md, "Isolated sessions": 400 `isolated_unsupported`).
     */
    fun takes(hasFiles: Boolean, isNewProject: Boolean): Boolean = !hasFiles && !isNewProject

    companion object {
        /** The most extra folders the server takes. */
        const val FOLDERS_MAX = 8
    }
}

/** One row of a [SetupField.CHOICE] field: the value the server takes, its name, what it does, and what has to be turned on first. */
@Immutable
data class SetupChoice(val value: String, val heading: String, val about: String, val needs: String? = null)

/** One of the server's isolated settings, described as data. */
@Immutable
data class SetupField(
    val field: String,
    val heading: String,
    val about: String,
    val widget: String,
    val isOn: Boolean = false,
    val condition: String? = null,
    val invocation: String? = null,
    val canBuild: Boolean = false,
    val wantsConfirm: Boolean = false,
    /** A [STOPS] field's stops, as the server names them (`"1"`, `"3"`, `"unlimited"`), and the one in force. */
    val stops: List<String> = emptyList(),
    val stop: String? = null,
    /** A [CHOICE] field's rows, as the server names them; the value in force is [stop]. */
    val choices: List<SetupChoice> = emptyList(),
) {
    /** The index of the stop in force, or null when the server named none, or one that isn't among its stops. */
    val stopIndex: Int? get() = stops.indexOf(stop).takeIf { it >= 0 }

    companion object {
        const val ISOLATED = "isolated"
        const val TOKEN = "token"
        const val IMAGE = "image"
        const val LOCAL_NETWORK = "isolatedLocalNetwork"
        const val COMMAND = "isolatedCommand"
        const val NOTE = "isolatedNote"

        /** What new sessions are told, one of three (a [CHOICE] field beside [NOTE], which a server from before it has alone). */
        const val NOTE_MODE = "isolatedNoteMode"

        /** One of a few named choices, each a row with what it does. */
        const val CHOICE = "choice"

        /** How many isolated sessions the server's own command may have running at once (a [STOPS] field). */
        const val LIMIT = "isolatedCommandLimit"
        const val TOGGLE = "toggle"
        const val STATUS = "status"

        /** A choice among a few named stops, set by moving a slider. */
        const val STOPS = "stops"

        /** The limit's last stop: no cap. */
        const val UNLIMITED = "unlimited"
    }
}

/** Isolated sessions' state in brief: [IsolatedSetup.state]. */
enum class IsolatedState { OFF, NEEDS_SETUP, ON_INTERNET, ON_LAN }

/** Whether an isolated session can start on the server now, why not, and its settings. */
@Immutable
data class IsolatedSetup(val isReady: Boolean, val obstacle: String?, val guidance: String?, val fields: List<SetupField>) {
    fun field(name: String): SetupField? = fields.firstOrNull { it.field == name }

    /** The server's command that signs isolated sessions in, while no token is stored there; null once one is. */
    val tokenCommand: String? get() = field(SetupField.TOKEN)?.takeIf { it.condition != "stored" }?.invocation

    /** Whether the server's "Allow local network" is on: its isolated sessions reach its network, and it like any machine there. */
    val localNetwork: Boolean get() = field(SetupField.LOCAL_NETWORK)?.isOn == true

    /** The network a new session asks for: the local network while the server allows it, else the internet only. */
    val askNetwork: String get() = if (localNetwork) Isolation.LAN else Isolation.INTERNET

    /**
     * The limit field of "Isolated sessions at once" when this server has it, with a stop in force that is one of its stops;
     * null from a server from before the limit, so no slider is shown for it.
     */
    val commandLimit: SetupField? get() = field(SetupField.LIMIT)?.takeIf { it.widget == SetupField.STOPS && it.stopIndex != null }

    /** The field of what new sessions are told, with a value in force that is one of its choices; null from a server from before it. */
    val noteChoice: SetupField? get() = field(SetupField.NOTE_MODE)?.takeIf { f -> f.widget == SetupField.CHOICE && f.choices.any { it.value == f.stop } }

    /** Whether the token is what keeps a start from going now, with the command that fixes it. */
    val needsToken: Boolean get() = obstacle == TOKEN_MISSING && tokenCommand != null

    /**
     * Their state in brief, as a server's settings row says it (owner, 2026-12-09): off (the switch, or the server's own
     * `isolated_off`), on but not ready, or on and ready with its network.
     */
    val state: IsolatedState
        get() = when {
            obstacle == ISOLATED_OFF || field(SetupField.ISOLATED)?.isOn == false -> IsolatedState.OFF
            !isReady -> IsolatedState.NEEDS_SETUP
            localNetwork -> IsolatedState.ON_LAN
            else -> IsolatedState.ON_INTERNET
        }

    companion object {
        /** The obstacle while the server has no sign-in token for isolated sessions. */
        const val TOKEN_MISSING = "isolated_token_missing"

        /** The obstacle while they're turned off on the server. */
        const val ISOLATED_OFF = "isolated_off"

        /** A stop as the server writes it: a whole number or a word, kept as text; anything else is none. */
        private fun stopName(v: Any?): String? = when (v) {
            is Int -> v.toString()
            is Long -> v.toString()
            is Double -> v.takeIf { it == it.toLong().toDouble() }?.toLong()?.toString()
            is String -> v.takeIf { it.isNotBlank() }
            else -> null
        }

        /** The rows of a choice; one with no value or no name is left out. */
        private fun choices(a: JSONArray?): List<SetupChoice> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { i ->
            val c = a.opt(i) as? JSONObject ?: return@mapNotNull null
            val value = c.opt("value") as? String ?: return@mapNotNull null
            val heading = c.opt("heading") as? String ?: return@mapNotNull null
            SetupChoice(value, heading, c.optString("about", ""), c.opt("needs") as? String)
        }

        fun read(o: JSONObject): IsolatedSetup {
            val list = o.optJSONArray("fields") ?: JSONArray()
            val fields = (0 until list.length()).mapNotNull { i ->
                val f = list.opt(i) as? JSONObject ?: return@mapNotNull null
                val name = f.opt("field") as? String ?: return@mapNotNull null
                val setTo = f.opt("setTo")
                val stops = f.optJSONArray("stops")
                SetupField(
                    field = name,
                    heading = f.optString("heading", name),
                    about = f.optString("about", ""),
                    widget = f.optString("widget", SetupField.STATUS),
                    isOn = setTo == true,
                    condition = f.opt("condition") as? String,
                    invocation = f.opt("invocation") as? String,
                    canBuild = f.opt("canBuild") == true,
                    wantsConfirm = f.opt("wantsConfirm") == true,
                    stops = if (stops == null) emptyList() else (0 until stops.length()).mapNotNull { stopName(stops.opt(it)) },
                    stop = stopName(setTo),
                    choices = choices(f.optJSONArray("choices")),
                )
            }
            return IsolatedSetup(o.opt("isReady") == true, o.opt("obstacle") as? String, o.opt("guidance") as? String, fields)
        }
    }
}

/**
 * A start that waits for a place on the server (`hypernova isolated run --queue`; docs/PROTOCOL.md, "The queue"): its [id], the
 * project [folder], the first line of its [task], when it was [queuedTime] and its [place] in the queue, from 1.
 */
@Immutable
data class QueuedStart(val id: String, val folder: String, val task: String, val queuedTime: Long, val place: Int) {
    /** [place] as words: 1st, 2nd, 3rd, 4th. */
    val placeWords: String get() = ordinal(place)

    /** The last part of [folder], which is what tells one project from another. */
    val folderName: String get() = folder.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifBlank { folder }

    companion object {
        /** `GET /api/isolated/queue`'s answer, with each start that has no id or folder left out. */
        fun readAll(o: JSONObject): List<QueuedStart> {
            val list = o.optJSONArray("queue") ?: return emptyList()
            return (0 until list.length()).mapNotNull { i ->
                val q = list.opt(i) as? JSONObject ?: return@mapNotNull null
                val id = (q.opt("id") as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val folder = (q.opt("folder") as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                QueuedStart(id, folder, q.optString("task", ""), (q.opt("queuedTime") as? Number)?.toLong() ?: 0L, (q.opt("place") as? Number)?.toInt() ?: (i + 1))
            }
        }

        /** 1 as "1st", 2 as "2nd", 11 as "11th", 22 as "22nd". */
        fun ordinal(n: Int): String {
            val tail = if (n % 100 in 11..13) "th" else when (n % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }
            return "$n$tail"
        }
    }
}

/** A file the end check touched or saw, inside its folder: [edit] is changed, new or removed. */
@Immutable
data class FileEdit(val location: String, val edit: String)

/** A file the end check moved out, and when it was put back (null until then). */
@Immutable
data class SetAside(val location: String, val edit: String, val restoredTime: Long?)

/** One writable folder's end check. */
@Immutable
data class CheckedFolder(
    val location: String,
    val quarantined: List<SetAside>,
    val putBack: List<String>,
    val stripped: List<String>,
    val outsideLinks: List<String>,
    val specials: List<String>,
    val watchedChanges: List<FileEdit>,
    val claudeMdChanges: List<FileEdit>,
    val isCut: Boolean,
) {
    val isEmpty: Boolean
        get() = quarantined.isEmpty() && stripped.isEmpty() && outsideLinks.isEmpty() && specials.isEmpty() &&
            watchedChanges.isEmpty() && claudeMdChanges.isEmpty() && !isCut
}

/** What one isolated run's end check found. */
@Immutable
data class EndCheck(val ref: String, val endedTime: Long, val cause: String, val directories: List<CheckedFolder>) {
    val isEmpty: Boolean get() = directories.all { it.isEmpty }

    companion object {
        fun readAll(o: JSONObject): List<EndCheck> {
            val list = o.optJSONArray("checks") ?: return emptyList()
            return (0 until list.length()).mapNotNull { i -> (list.opt(i) as? JSONObject)?.let(::read) }
        }

        fun read(o: JSONObject): EndCheck? {
            val ref = (o.opt("ref") as? String)?.takeIf { it.isNotBlank() } ?: return null
            val dirs = o.optJSONArray("directories") ?: JSONArray()
            return EndCheck(ref, (o.opt("endedTime") as? Number)?.toLong() ?: 0L, o.optString("cause", ""),
                (0 until dirs.length()).mapNotNull { (dirs.opt(it) as? JSONObject)?.let(::folder) })
        }

        private fun folder(o: JSONObject): CheckedFolder? {
            val at = (o.opt("location") as? String)?.takeIf { it.isNotBlank() } ?: return null
            return CheckedFolder(
                location = at,
                quarantined = objects(o, "quarantined").mapNotNull { q ->
                    val l = q.opt("location") as? String ?: return@mapNotNull null
                    SetAside(l, q.optString("edit", ""), (q.opt("restoredTime") as? Number)?.toLong())
                },
                putBack = texts(o, "putBack"),
                stripped = texts(o, "stripped"),
                outsideLinks = texts(o, "outsideLinks"),
                specials = texts(o, "specials"),
                watchedChanges = edits(o, "watchedChanges"),
                claudeMdChanges = edits(o, "claudeMdChanges"),
                isCut = o.opt("isCut") == true,
            )
        }

        private fun objects(o: JSONObject, key: String): List<JSONObject> {
            val a = o.optJSONArray(key) ?: return emptyList()
            return (0 until a.length()).mapNotNull { a.opt(it) as? JSONObject }
        }

        private fun texts(o: JSONObject, key: String): List<String> {
            val a = o.optJSONArray(key) ?: return emptyList()
            return (0 until a.length()).mapNotNull { a.opt(it) as? String }
        }

        private fun edits(o: JSONObject, key: String): List<FileEdit> =
            objects(o, key).mapNotNull { e -> (e.opt("location") as? String)?.let { FileEdit(it, e.optString("edit", "")) } }
    }
}

/** A call the server wants confirmed first: [words] are its own, to show on the confirm. */
class IsolatedConfirmAsked(val words: String) : StationException(words)

/** The isolated calls, over [station]'s generic call. Each `sure: false` call that the server wants confirmed fails with [IsolatedConfirmAsked]. */
class IsolatedCalls(private val station: Station) {
    suspend fun setup(): Result<IsolatedSetup> = station.agentExt("GET", SETUP).map(IsolatedSetup::read)

    suspend fun turnOn(on: Boolean, sure: Boolean = false): Result<IsolatedSetup> =
        change(JSONObject().put("field", SetupField.ISOLATED).put("setTo", on), sure)

    suspend fun allowLocalNetwork(on: Boolean, sure: Boolean = false): Result<IsolatedSetup> =
        change(JSONObject().put("field", SetupField.LOCAL_NETWORK).put("setTo", on), sure)

    /** Whether the server's own command, and so any program of its owner's there, may start one. */
    suspend fun allowCommand(on: Boolean, sure: Boolean = false): Result<IsolatedSetup> =
        change(JSONObject().put("field", SetupField.COMMAND).put("setTo", on), sure)

    /** Whether each new Claude Code session there is told, in a short note, that it can start one. */
    suspend fun tellAgents(on: Boolean, sure: Boolean = false): Result<IsolatedSetup> =
        change(JSONObject().put("field", SetupField.NOTE).put("setTo", on), sure)

    /** Chooses what new sessions are told: a [SetupChoice.value] of [SetupField.NOTE_MODE]. */
    suspend fun chooseNote(value: String, sure: Boolean = false): Result<IsolatedSetup> =
        change(JSONObject().put("field", SetupField.NOTE_MODE).put("setTo", value), sure)

    /**
     * How many sessions the server's own command may have running at once: one of the server's stops ([SetupField.stops]; `"unlimited"`
     * or a whole number as text). The server takes no other and answers the setup again, or refuses with its words.
     */
    suspend fun setCommandLimit(stop: String): Result<IsolatedSetup> =
        change(JSONObject().put("field", SetupField.LIMIT).put("setTo", stop.toIntOrNull() ?: stop), sure = false)

    /** The starts that wait for a place on the server, the first to begin first. A server from before the queue refuses, or doesn't know the route. */
    suspend fun queue(): Result<List<QueuedStart>> = station.agentExt("GET", QUEUE).map(QueuedStart::readAll)

    /** Takes the start [id] out of the queue; the server's refusal says if it has begun or isn't there. */
    suspend fun removeQueued(id: String): Result<Unit> = station.agentExt("POST", "$QUEUE/${id.encodePath()}/remove", JSONObject()).map { }

    suspend fun buildImage(sure: Boolean = false): Result<IsolatedSetup> =
        station.agentExt("POST", IMAGE, JSONObject().put("sure", sure)).map(IsolatedSetup::read).asked()

    suspend fun checks(chat: String): Result<List<EndCheck>> = station.agentExt("GET", checksPath(chat)).map(EndCheck::readAll)

    suspend fun restore(chat: String, check: String, directory: String, location: String, sure: Boolean = false): Result<List<EndCheck>> =
        station.agentExt("POST", "${checksPath(chat)}/${check.encodePath()}/restore",
            JSONObject().put("directory", directory).put("location", location).put("sure", sure)).map(EndCheck::readAll).asked()

    private suspend fun change(body: JSONObject, sure: Boolean): Result<IsolatedSetup> =
        station.agentExt("PUT", SETUP, body.put("sure", sure)).map(IsolatedSetup::read).asked()

    private fun <T> Result<T>.asked(): Result<T> {
        val e = exceptionOrNull() as? AgentSettingRefused ?: return this
        return if (e.code == CONFIRM_NEEDED) Result.failure(IsolatedConfirmAsked(e.message ?: "")) else this
    }

    companion object {
        const val SETUP = "/api/isolated/setup"
        const val IMAGE = "/api/isolated/image"
        const val QUEUE = "/api/isolated/queue"
        const val CONFIRM_NEEDED = "confirm_needed"

        fun checksPath(chat: String) = "/api/chats/${chat.encodePath()}/isolated-checks"

        private fun String.encodePath(): String = buildString {
            for (c in this@encodePath) if (c.isLetterOrDigit() || c == '-' || c == '_') append(c) else append('%').append(c.code.toString(16).padStart(2, '0'))
        }
    }
}
