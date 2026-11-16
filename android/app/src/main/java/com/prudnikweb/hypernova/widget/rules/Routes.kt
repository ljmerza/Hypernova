package com.prudnikweb.hypernova.widget.rules

/** What a broadcast to the widget's receiver does. */
sealed interface ActionPlan {
    /** The alarm went off. */
    data object Tick : ActionPlan

    data object Ignore : ActionPlan

    /** Press option [choice] of menu [menuId] in session [session]'s terminal. */
    data class Menu(val server: String?, val session: String, val menuId: String, val choice: Int, val allow: Boolean) : ActionPlan

    /** Allow or Deny approval [id]. */
    data class Approval(val id: String, val allow: Boolean, val server: String?) : ActionPlan
}

object ActionRoute {
    /**
     * A broadcast with [action], the approval (or menu) id [approval] as a string extra, [menu] and [session],
     * [server] and [choice] (null when missing); [locked]: the phone is locked.
     */
    fun decide(
        action: String?,
        approval: String?,
        locked: Boolean,
        menu: Boolean,
        session: String?,
        server: String?,
        choice: Int?,
    ): ActionPlan {
        if (action == IntentKeys.TICK_ACTION) return ActionPlan.Tick
        val allow = when (action) {
            IntentKeys.ALLOW_ACTION -> true
            IntentKeys.DENY_ACTION -> false
            else -> return ActionPlan.Ignore
        }
        if (approval == null) return ActionPlan.Ignore
        // As a notification's buttons: nothing is answered on a locked phone.
        if (locked) return ActionPlan.Ignore
        if (menu) {
            if (session == null) return ActionPlan.Ignore
            return ActionPlan.Menu(server, session, approval, choice ?: -1, allow)
        }
        return ActionPlan.Approval(approval, allow, server)
    }
}

/** What a tap on the widget's list does. */
sealed interface TapPlan {
    /** Hand the answer to the receiver as a broadcast with [action] and all the tap's extras. */
    data class Forward(val action: String) : TapPlan

    /** Open the app, on [server] when given, at [session] when given. */
    data class OpenApp(val server: String?, val session: String?) : TapPlan {
        /** With a session the intent carries the open-session action; without one, no action at all. */
        val opensSession: Boolean get() = session != null
    }
}

object TapRoute {
    /** A tap with the extra `do` = [doValue] and its server and session extras; [locked]: the phone is locked. */
    fun decide(doValue: String?, locked: Boolean, server: String?, session: String?): TapPlan {
        if (!locked) {
            when (doValue) {
                IntentKeys.DO_ALLOW_VALUE -> return TapPlan.Forward(IntentKeys.ALLOW_ACTION)
                IntentKeys.DO_DENY_VALUE -> return TapPlan.Forward(IntentKeys.DENY_ACTION)
            }
        }
        // Anything else, and an answer on a locked phone (a lock-screen widget), opens the app.
        return TapPlan.OpenApp(server?.takeIf { it.isNotEmpty() }, session?.takeIf { it.isNotEmpty() })
    }

    /** The fill-in that opens the app on [server], at [session]. */
    fun openFill(server: String, session: String?): Map<String, Any?> = LinkedHashMap<String, Any?>().apply {
        put(IntentKeys.DO, IntentKeys.DO_OPEN_VALUE)
        put(IntentKeys.SERVER, server)
        if (session != null) put(IntentKeys.SESSION, session)
    }

    /** The fill-in of a row's Deny or Allow ([allow]). */
    fun answerFill(
        server: String,
        session: String,
        askId: String?,
        terminal: Boolean,
        allowChoice: Int,
        denyChoice: Int,
        allow: Boolean,
    ): Map<String, Any?> = LinkedHashMap<String, Any?>().apply {
        put(IntentKeys.DO, if (allow) IntentKeys.DO_ALLOW_VALUE else IntentKeys.DO_DENY_VALUE)
        put(IntentKeys.SERVER, server)
        put(IntentKeys.SESSION, session)
        put(IntentKeys.APPROVAL, askId)
        put(IntentKeys.MENU, terminal)
        put(IntentKeys.CHOICE, if (allow) allowChoice else denyChoice)
    }

    /** The data of widget [id]'s list intent: its own per widget, so each gets its own rows. */
    fun listData(id: Int): String = "hypernova-widget://list/$id"
}

/** The debug build's check of the masking: once per installed version. */
object DebugCheck {
    fun due(debug: Boolean, checked: Int, version: Int): Boolean = debug && checked != version

    fun summary(cases: Int, slowestMs: Long): String = "Secrets check: $cases cases, slowest shape $slowestMs ms"
}

/** The list's item ids: one per computer, one per computer and session, the same across pictures. */
class StableIds {
    private val ids = HashMap<String, Long>()

    fun server(server: String): Long = id("s\u0000$server")

    fun session(server: String, session: String): Long = id("n\u0000$server\u0000$session")

    @Synchronized
    private fun id(key: String): Long = ids.getOrPut(key) { ids.size.toLong() + 1 }
}
