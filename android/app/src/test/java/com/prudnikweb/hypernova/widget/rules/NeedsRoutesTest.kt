package com.prudnikweb.hypernova.widget.rules

import org.junit.Assert.assertEquals
import org.junit.Test

class NeedsRoutesTest {
    private val allow = "com.prudnikweb.hypernova.widget.ALLOW"
    private val deny = "com.prudnikweb.hypernova.widget.DENY"
    private val tick = "com.prudnikweb.hypernova.widget.TICK"

    @Test fun theNamesStayAsInstalledCopiesHaveThem() {
        assertEquals(allow, IntentKeys.ALLOW_ACTION)
        assertEquals(deny, IntentKeys.DENY_ACTION)
        assertEquals(tick, IntentKeys.TICK_ACTION)
        assertEquals("approval", IntentKeys.APPROVAL)
        assertEquals("server", IntentKeys.SERVER)
        assertEquals("session", IntentKeys.SESSION)
        assertEquals("menu", IntentKeys.MENU)
        assertEquals("choice", IntentKeys.CHOICE)
        assertEquals("do", IntentKeys.DO)
        assertEquals("open", IntentKeys.DO_OPEN_VALUE)
        assertEquals("allow", IntentKeys.DO_ALLOW_VALUE)
        assertEquals("deny", IntentKeys.DO_DENY_VALUE)
    }

    private fun action(
        action: String? = allow,
        approval: String? = "a1",
        locked: Boolean = false,
        menu: Boolean = false,
        session: String? = null,
        server: String? = "srv",
        choice: Int? = null,
    ) = ActionRoute.decide(action, approval, locked, menu, session, server, choice)

    @Test fun aTickTicks() {
        assertEquals(ActionPlan.Tick, action(action = tick, approval = null, locked = true))
    }

    @Test fun noApprovalOrAnotherActionDoesNothing() {
        assertEquals(ActionPlan.Ignore, action(approval = null))
        assertEquals(ActionPlan.Ignore, action(action = "other"))
        assertEquals(ActionPlan.Ignore, action(action = null))
    }

    @Test fun aLockedPhoneAnswersNothing() {
        assertEquals(ActionPlan.Ignore, action(locked = true))
        assertEquals(ActionPlan.Ignore, action(locked = true, menu = true, session = "s1", choice = 0))
    }

    @Test fun aMenuWithASessionPressesIt() {
        assertEquals(ActionPlan.Menu("srv", "s1", "a1", 2, allow = false), action(action = deny, menu = true, session = "s1", choice = 2))
        assertEquals(ActionPlan.Menu(null, "s1", "a1", -1, allow = true), action(menu = true, session = "s1", server = null))
    }

    @Test fun aMenuWithoutASessionDoesNothing() {
        assertEquals(ActionPlan.Ignore, action(menu = true, session = null, choice = 0))
    }

    @Test fun otherwiseItAnswersTheApproval() {
        assertEquals(ActionPlan.Approval("a1", allow = true, server = "srv"), action())
        assertEquals(ActionPlan.Approval("a1", allow = false, server = null), action(action = deny, server = null, session = "s1"))
    }

    @Test fun aTapThatAnswersIsForwardedOnAnUnlockedPhone() {
        assertEquals(TapPlan.Forward(allow), TapRoute.decide("allow", locked = false, server = "srv", session = "s1"))
        assertEquals(TapPlan.Forward(deny), TapRoute.decide("deny", locked = false, server = "srv", session = "s1"))
    }

    @Test fun anAnswerOnALockedPhoneOpensTheSession() {
        assertEquals(TapPlan.OpenApp("srv", "s1"), TapRoute.decide("allow", locked = true, server = "srv", session = "s1"))
        assertEquals(TapPlan.OpenApp("srv", "s1"), TapRoute.decide("deny", locked = true, server = "srv", session = "s1"))
    }

    @Test fun anythingElseOpensTheApp() {
        assertEquals(TapPlan.OpenApp("srv", "s1"), TapRoute.decide("open", locked = false, server = "srv", session = "s1"))
        assertEquals(TapPlan.OpenApp("srv", null), TapRoute.decide("open", locked = false, server = "srv", session = null))
        assertEquals(TapPlan.OpenApp(null, null), TapRoute.decide(null, locked = false, server = null, session = null))
        assertEquals(TapPlan.OpenApp(null, null), TapRoute.decide("bogus", locked = false, server = "", session = ""))
    }

    @Test fun openingASessionHasTheAction() {
        assertEquals(true, TapPlan.OpenApp("srv", "s1").opensSession)
        assertEquals(false, TapPlan.OpenApp("srv", null).opensSession)
    }

    @Test fun theOpenFillIn() {
        assertEquals(mapOf("do" to "open", "server" to "srv", "session" to "s1"), TapRoute.openFill("srv", "s1"))
        assertEquals(mapOf("do" to "open", "server" to "srv"), TapRoute.openFill("srv", null))
    }

    @Test fun theAnswerFillIn() {
        assertEquals(
            mapOf("do" to "allow", "server" to "srv", "session" to "s1", "approval" to "a1", "menu" to false, "choice" to -1),
            TapRoute.answerFill(server = "srv", session = "s1", askId = "a1", terminal = false, allowChoice = -1, denyChoice = -1, allow = true),
        )
        assertEquals(
            mapOf("do" to "deny", "server" to "srv", "session" to "s1", "approval" to "m1", "menu" to true, "choice" to 3),
            TapRoute.answerFill(server = "srv", session = "s1", askId = "m1", terminal = true, allowChoice = 0, denyChoice = 3, allow = false),
        )
        assertEquals(
            0,
            TapRoute.answerFill(server = "srv", session = "s1", askId = "m1", terminal = true, allowChoice = 0, denyChoice = 3, allow = true)["choice"],
        )
    }

    @Test fun eachWidgetsListHasItsOwnData() {
        assertEquals("hypernova-widget://list/7", TapRoute.listData(7))
    }

    @Test fun theDebugCheckRunsOncePerVersionInDebugOnly() {
        assertEquals(true, DebugCheck.due(debug = true, checked = 0, version = 3))
        assertEquals(false, DebugCheck.due(debug = true, checked = 3, version = 3))
        assertEquals(false, DebugCheck.due(debug = false, checked = 0, version = 3))
        assertEquals("Secrets check: 12 cases, slowest shape 7 ms", DebugCheck.summary(12, 7))
    }

    @Test fun stableIdsAcrossPictures() {
        val ids = StableIds()
        val a = ids.server("srv")
        val b = ids.session("srv", "s1")
        val c = ids.session("srv2", "s1")
        assertEquals(a, ids.server("srv"))
        assertEquals(b, ids.session("srv", "s1"))
        assertEquals(3, setOf(a, b, c, ).size)
        assertEquals(4, setOf(a, b, c, ids.server("srv2")).size)
    }
}
