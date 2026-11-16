package com.prudnikweb.hypernova.data.phone

import com.prudnikweb.hypernova.data.ConnLog
import com.prudnikweb.hypernova.data.DebugLog
import java.util.Locale

enum class LogLevel { D, I, W, E }

/** Where a debug build's lines go as they are (Android's `Log`). */
fun interface LogOutlet {
    fun line(level: LogLevel, tag: String, message: String, t: Throwable?)
}

/** The in-app debug log: it builds the message only if it wants it. */
fun interface DebugOutlet {
    fun line(level: LogLevel, tag: String, t: Throwable?, message: () -> String)
}

/** The host's [DebugLog]. */
object HostDebugOutlet : DebugOutlet {
    override fun line(level: LogLevel, tag: String, t: Throwable?, message: () -> String) = when (level) {
        LogLevel.D -> DebugLog.d(tag, message)
        LogLevel.I -> DebugLog.i(tag, message)
        LogLevel.W -> DebugLog.w(tag, t, message)
        LogLevel.E -> DebugLog.e(tag, t, message)
    }
}

/** Which line goes to which log. */
class LogRouting(
    private val debugBuild: Boolean,
    private val system: LogOutlet,
    private val debug: DebugOutlet = HostDebugOutlet,
) {
    fun route(level: LogLevel, tag: String, message: String, t: Throwable? = null) {
        if (debugBuild) system.line(level, tag, message, t)
        // The connection log keeps its own record of its debug lines.
        if (level == LogLevel.D && tag == ConnLog.TAG) return
        debug.line(level, tag.lowercase(Locale.ROOT), t) { message }
    }
}
