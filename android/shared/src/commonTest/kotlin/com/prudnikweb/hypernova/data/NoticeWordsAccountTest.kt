package com.prudnikweb.hypernova.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

private val TWO_ARGS = setOf(
    Str.activity_limit, Str.activity_limit_auto, Str.headline_limit, Str.headline_limit_claude,
    Str.notice_limit, Str.notice_limit_auto, Str.notice_model, Str.su_failed_why,
)
private val ONE_ARG = setOf(
    Str.activity_limit_ready, Str.activity_limit_paused, Str.activity_provider, Str.at_clock,
    Str.headline_signed_out, Str.headline_signed_out_claude, Str.su_failed, Str.update_body,
)

/** Texts that show which string was used and what filled it; checks the number of arguments. */
private class FakeStrings : Strings {
    val patternsAsked = mutableListOf<Boolean>()
    override fun text(key: Str): String = when (key) {
        in TWO_ARGS -> "${key.name}(%1\$s|%2\$s)"
        in ONE_ARG -> "${key.name}(%1\$s)"
        else -> key.name
    }
    override fun quantityText(key: Plural, quantity: Int): String = key.name
    override val locale: Locale get() = Locale.US
    override fun timePattern(withDay: Boolean): String {
        patternsAsked += withDay
        return if (withDay) "EEE HH:mm" else "HH:mm"
    }
    override fun getString(key: Str, vararg args: Any?): String {
        val expected = when (key) { in TWO_ARGS -> 2; in ONE_ARG -> 1; else -> 0 }
        assertEquals("arguments for $key", expected, args.size)
        return super.getString(key, *args)
    }
}

private const val MIN = 60_000L
private const val HOUR = 60 * MIN

/** Monday 5 January 2026, 10:00 UTC. */
private val NOW: Long = Calendar.getInstance(TimeZone.getTimeZone("UTC")).run {
    clear(); set(2026, Calendar.JANUARY, 5, 10, 0); timeInMillis
}

private fun lim(window: String, label: String? = null, resetsAt: Long? = null, autoResumeAt: Long? = null, usingCredits: Boolean = false) =
    Identity.Cap(window, label, resetsAt, autoResumeAt, usingCredits)

private fun usage(limitedAt: Long? = null, weekLimitedAt: Long? = null, fiveHourResetAt: Long = 0, sevenDayResetAt: Long = 0) =
    Allowance(shortWindow = 0f, weeklyWindow = 0f, shortRefillTime = fiveHourResetAt, weeklyRefillTime = sevenDayResetAt, cappedAt = limitedAt, weekCappedAt = weekLimitedAt)

/**
 * A carry-on the host counts as [PickUp.due]. The mapping has no `Resume.state` row for this word, so its
 * protocol-2 name is the default `due`; the stand-in still says `ready`, so take whichever the host reads as ready.
 */
private fun ready() = listOf("due", "ready").map { PickUp(it, null, false, false, false, null) }.first { it.due }
private fun armed() = PickUp("scheduled", NOW + HOUR, true, true, false, null)

class NoticeWordsTimesTest {
    private var oldLocale: Locale? = null
    private var oldZone: TimeZone? = null
    private val res = FakeStrings()

    @Before fun zone() {
        oldLocale = Locale.getDefault(); oldZone = TimeZone.getDefault()
        Locale.setDefault(Locale.US); TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }
    @After fun unzone() { Locale.setDefault(oldLocale!!); TimeZone.setDefault(oldZone!!) }

    @Test fun exactlyTwentyHoursIsNotNear() {
        assertEquals("Tue 06:00", IdentityText.timeText(res, NOW + 20 * HOUR, NOW))
        assertEquals(listOf(true), res.patternsAsked)
    }
    @Test fun justUnderTwentyHoursIsNear() {
        assertEquals("05:59", IdentityText.timeText(res, NOW + 20 * HOUR - 1, NOW))
        assertEquals(listOf(false), res.patternsAsked)
    }
    @Test fun pastIsNear() {
        assertEquals("09:00", IdentityText.timeText(res, NOW - HOUR, NOW))
        assertEquals(listOf(false), res.patternsAsked)
    }
    @Test fun farPastIsNear() = assertEquals("10:00", IdentityText.timeText(res, NOW - 72 * HOUR, NOW))
    @Test fun usesDefaultTimeZoneAndLocale() {
        TimeZone.setDefault(TimeZone.getTimeZone("GMT+02:00"))
        Locale.setDefault(Locale.GERMANY)
        // Thursday 12:00 at GMT+2; the weekday's German abbreviation comes from the JDK's own data.
        val thursday = java.text.SimpleDateFormat("EEE", Locale.GERMANY).apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(java.util.Date(NOW + 72 * HOUR))
        assertEquals("$thursday 12:00", IdentityText.timeText(res, NOW + 72 * HOUR, NOW))
    }
    @Test fun atClockNear() = assertEquals("at_clock(13:30)", IdentityText.atTimeText(res, NOW + 3 * HOUR + 30 * MIN, NOW))
    @Test fun atClockPast() = assertEquals("at_clock(09:00)", IdentityText.atTimeText(res, NOW - HOUR, NOW))
    @Test fun atClockFar() = assertEquals("Tue 06:00", IdentityText.atTimeText(res, NOW + 20 * HOUR, NOW))
}

class NoticeWordsLabelTest {
    private val res = FakeStrings()

    @Test fun ownLabel() = assertEquals("Weekly limit", IdentityText.caption(res, lim("short_window", "weekly limit")))
    @Test fun ownLabelTrimmed() = assertEquals("Opus limit", IdentityText.caption(res, lim("weekly_window", "  opus limit \n")))
    @Test fun blankLabelUsesWindow() = assertEquals("limit_weekly", IdentityText.caption(res, lim("weekly_window", "   ")))
    @Test fun sevenDay() = assertEquals("limit_weekly", IdentityText.caption(res, lim("weekly_window")))
    @Test fun modelWindow() = assertEquals("limit_model", IdentityText.caption(res, lim("llm_window")))
    @Test fun credits() = assertEquals("limit_credits", IdentityText.caption(res, lim("prepaid")))
    @Test fun fiveHour() = assertEquals("limit_session", IdentityText.caption(res, lim("short_window")))
    @Test fun otherWindow() = assertEquals("limit_session", IdentityText.caption(res, lim("monthly", "")))
    /** Protocol 1's window words (`seven_day`, `credits`) are no longer read as those windows. */
    @Test fun oldWindowWordsNoLongerMatch() {
        assertEquals("limit_session", IdentityText.caption(res, lim("seven_day")))
        assertEquals("limit_session", IdentityText.caption(res, lim("credits")))
    }
    /** Change 2: `model` is no longer a model's window (now `llm_window`); it is an unknown window like any other. */
    @Test fun oldModelWindowIsUnknown() {
        assertEquals("limit_session", IdentityText.caption(res, lim("model")))
        assertNull(IdentityText.llm(lim("model", "haiku limit")))
        // A model block doesn't go with a `model` limit any more; a limit block does, as with any unknown window.
        assertEquals("limit_model", IdentityText.caption(res, HoldUp(cause = HoldUp.LLM, content = "nope"),
            Identity(condition = Identity.CAPPED, cap = lim("model", "opus limit"))))
        assertEquals("Opus limit", IdentityText.caption(res, HoldUp(cause = HoldUp.CAP, content = "stopped"),
            Identity(condition = Identity.CAPPED, cap = lim("model", "opus limit"))))
    }
    @Test fun nullLimit() =assertEquals("limit_session", IdentityText.caption(res, null))

    @Test fun modelHaiku() = assertEquals("Haiku", IdentityText.llm(lim("llm_window", "haiku limit")))
    @Test fun modelWithVersionAnyCase() = assertEquals("Haiku 4.5", IdentityText.llm(lim("llm_window", "Haiku 4.5 LIMIT")))
    @Test fun modelTrimmed() = assertEquals("Opus", IdentityText.llm(lim("llm_window", "  opus   limit  ")))
    @Test fun modelOtherWindow() = assertNull(IdentityText.llm(lim("weekly_window", "haiku limit")))
    @Test fun modelOnlyLimit() = assertNull(IdentityText.llm(lim("llm_window", " limit")))
    @Test fun modelSpacesThenLimit() = assertNull(IdentityText.llm(lim("llm_window", "   limit")))
    @Test fun modelNoEnding() = assertNull(IdentityText.llm(lim("llm_window", "haiku cap")))
    @Test fun modelNoLabel() = assertNull(IdentityText.llm(lim("llm_window")))
    @Test fun modelNull() = assertNull(IdentityText.llm(null))

    private fun blocked(kind: String, text: String = "") = HoldUp(cause = kind, content = text)

    @Test fun blockMatchesNonModelLimit() = assertEquals("Weekly cap",
        IdentityText.caption(res, blocked(HoldUp.CAP, "You've hit your daily cap"), Identity(condition = Identity.CAPPED, cap = lim("weekly_window", "weekly cap"))))
    @Test fun blockMatchesModelLimit() = assertEquals("Opus limit",
        IdentityText.caption(res, blocked(HoldUp.LLM, "You've hit your daily cap"), Identity(condition = Identity.CAPPED, cap = lim("llm_window", "opus limit"))))
    @Test fun modelBlockWithNonModelLimit() = assertEquals("Opus limit",
        IdentityText.caption(res, blocked(HoldUp.LLM, "You've hit your opus limit · resets 3pm"), Identity(condition = Identity.CAPPED, cap = lim("weekly_window", "weekly"))))
    @Test fun limitBlockWithModelLimit() = assertEquals("limit_session",
        IdentityText.caption(res, blocked(HoldUp.CAP, "stopped"), Identity(condition = Identity.CAPPED, cap = lim("llm_window", "opus limit"))))
    @Test fun hitYourWithDot() = assertEquals("Daily cap",
        IdentityText.caption(res, blocked(HoldUp.CAP, "You've hit your daily cap · back at 3"), Identity()))
    @Test fun hitYourToEnd() = assertEquals("Session limit",
        IdentityText.caption(res, blocked(HoldUp.CAP, "You've hit your  session limit  "), Identity()))
    @Test fun hitYourEmptyLimit() = assertEquals("limit_session",
        IdentityText.caption(res, blocked(HoldUp.CAP, "You've hit your  · back at 3"), Identity()))
    @Test fun hitYourEmptyModel() = assertEquals("limit_model",
        IdentityText.caption(res, blocked(HoldUp.LLM, "You've hit your "), Identity()))
    @Test fun noHitYourModel() = assertEquals("limit_model", IdentityText.caption(res, blocked(HoldUp.LLM, "nope"), Identity()))
    @Test fun noHitYourOther() = assertEquals("limit_session", IdentityText.caption(res, blocked(HoldUp.CAP, "nope"), Identity()))
}

class NoticeWordsLinkTest {
    @Test fun trailingPunctuation() =
        assertEquals("https://example.org/help/x", IdentityText.safeUrl("Details (https://example.org/help/x).", "F"))
    @Test fun trailingComma() = assertEquals("https://a.b/c", IdentityText.safeUrl("see https://a.b/c, then", "F"))
    @Test fun firstOfSeveral() = assertEquals("https://one.org", IdentityText.safeUrl("https://one.org and https://two.org", "F"))
    @Test fun httpNotTaken() = assertEquals("https://two.org/x", IdentityText.safeUrl("http://one.org then https://two.org/x", "F"))
    @Test fun onlyHttp() = assertEquals("F", IdentityText.safeUrl("go to http://one.org", "F"))
    @Test fun nullText() = assertEquals("F", IdentityText.safeUrl(null, "F"))
    @Test fun none() = assertEquals("F", IdentityText.safeUrl("nothing here", "F"))
    @Test fun endsAtWhitespace() = assertEquals("https://x.y/z?q=1", IdentityText.safeUrl("a https://x.y/z?q=1\tb", "F"))
    @Test fun bareSchemeSkipped() = assertEquals("https://real.org", IdentityText.safeUrl("(https://). https://real.org", "F"))
}

class NoticeWordsActivityTest {
    private var oldLocale: Locale? = null
    private var oldZone: TimeZone? = null
    private val res = FakeStrings()
    private val acct = Identity()

    @Before fun zone() {
        oldLocale = Locale.getDefault(); oldZone = TimeZone.getDefault()
        Locale.setDefault(Locale.US); TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }
    @After fun unzone() { Locale.setDefault(oldLocale!!); TimeZone.setDefault(oldZone!!) }

    private fun act(b: HoldUp, provider: String? = null, p: BackendInfo? = null, account: Identity = acct) =
        IdentityText.busyWith(res, b, account, provider, NOW, p)

    private val hit = "You've hit your Daily Cap · back"

    @Test fun readyWins() = assertEquals("activity_limit_ready(daily cap)",
        act(HoldUp(cause = HoldUp.CAP, content = hit, refillTime = NOW + HOUR, wakeTime = NOW + HOUR, pickUp = ready())))
    @Test fun readyModel() = assertEquals("activity_limit_ready(limit_model)",
        act(HoldUp(cause = HoldUp.LLM, content = "x", pickUp = ready())))
    @Test fun autoAhead() = assertEquals("activity_limit_auto(daily cap|11:00)",
        act(HoldUp(cause = HoldUp.CAP, content = hit, refillTime = NOW + 2 * HOUR, wakeTime = NOW + HOUR, pickUp = armed())))
    @Test fun autoFarUsesDay() = assertEquals("activity_limit_auto(daily cap|Wed 10:00)",
        act(HoldUp(cause = HoldUp.LLM, content = hit, wakeTime = NOW + 48 * HOUR)))
    @Test fun autoPastFallsToReset() = assertEquals("activity_limit(daily cap|12:00)",
        act(HoldUp(cause = HoldUp.CAP, content = hit, refillTime = NOW + 2 * HOUR, wakeTime = NOW)))
    @Test fun resetAhead() = assertEquals("activity_limit(limit_session|12:00)",
        act(HoldUp(cause = HoldUp.CAP, content = "stopped", refillTime = NOW + 2 * HOUR)))
    @Test fun usesAccountLabelLowerCase() = assertEquals("activity_limit(weekly limit|12:00)",
        act(HoldUp(cause = HoldUp.CAP, content = hit, refillTime = NOW + 2 * HOUR), account = Identity(condition = Identity.CAPPED, cap = lim("weekly_window", "Weekly Limit"))))
    @Test fun modelNoReset() = assertEquals("activity_model_unavailable", act(HoldUp(cause = HoldUp.LLM, content = hit)))
    @Test fun modelResetPast() = assertEquals("activity_limit_paused(daily cap)",
        act(HoldUp(cause = HoldUp.LLM, content = hit, refillTime = NOW)))
    @Test fun limitNoReset() = assertEquals("activity_limit_paused(daily cap)", act(HoldUp(cause = HoldUp.CAP, content = hit)))
    @Test fun limitResetPast() = assertEquals("activity_limit_paused(daily cap)",
        act(HoldUp(cause = HoldUp.CAP, content = hit, refillTime = NOW - HOUR, wakeTime = NOW - HOUR)))
    @Test fun notReadyPickUp() = assertEquals("activity_limit_paused(daily cap)",
        act(HoldUp(cause = HoldUp.CAP, content = hit, pickUp = armed())))

    @Test fun loggedOut() = assertEquals("activity_signed_out", act(HoldUp(cause = HoldUp.SIGNED_OUT, content = "x"), "P"))
    @Test fun signedIn() = assertEquals("activity_signed_in", act(HoldUp(cause = HoldUp.SIGNED_IN, content = "x"), "P"))
    @Test fun noPlan() = assertEquals("activity_no_plan", act(HoldUp(cause = HoldUp.PLAN_ABSENT, content = "x"), "P"))
    @Test fun onHold() = assertEquals("activity_on_hold", act(HoldUp(cause = HoldUp.PAUSED_NOW, content = "x"), "P"))
    @Test fun noCredit() = assertEquals("activity_no_credit", act(HoldUp(cause = HoldUp.CREDIT_OUT, content = "x"), "P"))

    private val prov = BackendInfo(ref = "ds", name = "DeepSeek", category = "openai", endpoint = null, secretStored = true, llms = BackendLlms(), shipped = false)

    @Test fun providerObject() {
        val b = HoldUp(cause = HoldUp.BACKEND, content = "provider broke")
        assertEquals(BackendText.busyWith(res, b, prov, NOW), act(b, "Name", prov))
    }
    @Test fun providerName() = assertEquals("activity_provider(Name)", act(HoldUp(cause = HoldUp.BACKEND, content = "t"), "Name"))
    @Test fun otherKindText() = assertEquals("something odd", act(HoldUp(cause = "weird", content = "something odd")))
}

class NoticeWordsHeadlineTest {
    private var oldLocale: Locale? = null
    private var oldZone: TimeZone? = null
    private val res = FakeStrings()

    @Before fun zone() {
        oldLocale = Locale.getDefault(); oldZone = TimeZone.getDefault()
        Locale.setDefault(Locale.US); TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }
    @After fun unzone() { Locale.setDefault(oldLocale!!); TimeZone.setDefault(oldZone!!) }

    private fun head(account: Identity, u: Allowance = usage(), both: Boolean = false) =
        IdentityText.heading(res, account, u, "Mac", NOW, both)

    private val weekUsage = usage(weekLimitedAt = NOW - HOUR, sevenDayResetAt = NOW + 3 * HOUR)
    private val fiveUsage = usage(limitedAt = NOW - HOUR, fiveHourResetAt = NOW + 2 * HOUR)

    @Test fun signedOut() = assertEquals("headline_signed_out(Mac)", head(Identity(condition = Identity.SIGNED_OUT), weekUsage))
    @Test fun signedOutBoth() = assertEquals("headline_signed_out_claude(Mac)", head(Identity(condition = Identity.SIGNED_OUT), both = true))
    @Test fun noPlan() = assertEquals("headline_no_plan", head(Identity(condition = Identity.PLAN_ABSENT)))
    @Test fun noPlanBoth() = assertEquals("headline_no_plan", head(Identity(condition = Identity.PLAN_ABSENT), both = true))
    @Test fun onHold() = assertEquals("headline_on_hold", head(Identity(condition = Identity.PAUSED_NOW)))
    @Test fun onHoldBoth() = assertEquals("headline_on_hold_claude", head(Identity(condition = Identity.PAUSED_NOW), both = true))
    @Test fun noCredit() = assertEquals("headline_no_credit",
        head(Identity(condition = Identity.CREDIT_OUT, cap = lim("weekly_window", resetsAt = NOW + HOUR))))
    @Test fun noCreditBoth() = assertEquals("headline_no_credit_claude", head(Identity(condition = Identity.CREDIT_OUT), both = true))
    @Test fun usingCreditsIsNull() = assertNull(
        head(Identity(condition = Identity.CAPPED, cap = lim("weekly_window", resetsAt = NOW + HOUR, usingCredits = true)), weekUsage))

    @Test fun restingWeek() = assertEquals("headline_limit(limit_weekly|11:00)",
        head(Identity(condition = Identity.CAPPED, cap = lim("weekly_window", resetsAt = NOW + HOUR))))
    @Test fun restingWeekBoth() = assertEquals("headline_limit_claude(Weekly|11:00)",
        head(Identity(condition = Identity.CAPPED, cap = lim("weekly_window", "weekly", resetsAt = NOW + HOUR)), both = true))
    @Test fun restingWeekWinsOverUsageWeek() = assertEquals("headline_limit(limit_weekly|11:00)",
        head(Identity(condition = Identity.CAPPED, cap = lim("weekly_window", resetsAt = NOW + HOUR)), weekUsage))
    @Test fun usageWeek() = assertEquals("headline_limit(limit_weekly|13:00)", head(Identity(), weekUsage))
    @Test fun usageWeekBoth() = assertEquals("headline_limit_claude(limit_weekly|13:00)", head(Identity(), weekUsage, both = true))
    @Test fun usageWeekResetPast() = assertNull(head(Identity(), usage(weekLimitedAt = NOW - HOUR, sevenDayResetAt = NOW)))
    @Test fun usageWeekWinsOverRestingFive() = assertEquals("headline_limit(limit_weekly|13:00)",
        head(Identity(condition = Identity.CAPPED, cap = lim("short_window", resetsAt = NOW + HOUR)), weekUsage))
    @Test fun restingFive() = assertEquals("headline_limit(Session|11:00)",
        head(Identity(condition = Identity.CAPPED, cap = lim("short_window", "session", resetsAt = NOW + HOUR))))
    @Test fun restingFiveWinsOverUsageFive() = assertEquals("headline_limit(limit_session|11:00)",
        head(Identity(condition = Identity.CAPPED, cap = lim("short_window", resetsAt = NOW + HOUR)), fiveUsage))
    @Test fun usageFive() = assertEquals("headline_limit(limit_session|12:00)", head(Identity(), fiveUsage))
    @Test fun usageFiveBoth() = assertEquals("headline_limit_claude(limit_session|12:00)", head(Identity(), fiveUsage, both = true))
    @Test fun usageFiveResetPast() = assertNull(head(Identity(), usage(limitedAt = NOW - HOUR, fiveHourResetAt = NOW - 1)))
    @Test fun weekOverFiveInUsage() = assertEquals("headline_limit(limit_weekly|13:00)",
        head(Identity(), usage(limitedAt = NOW, weekLimitedAt = NOW, fiveHourResetAt = NOW + 2 * HOUR, sevenDayResetAt = NOW + 3 * HOUR)))
    @Test fun usageFiveWinsOverRestingModel() = assertEquals("headline_limit(limit_session|12:00)",
        head(Identity(condition = Identity.CAPPED, cap = lim("llm_window", resetsAt = NOW + HOUR)), fiveUsage))
    @Test fun restingOtherWindow() = assertEquals("headline_limit(Opus limit|Wed 10:00)",
        head(Identity(condition = Identity.CAPPED, cap = lim("llm_window", "opus limit", resetsAt = NOW + 48 * HOUR))))
    @Test fun restingOtherWindowBoth() = assertEquals("headline_limit_claude(limit_model|11:00)",
        head(Identity(condition = Identity.CAPPED, cap = lim("llm_window", resetsAt = NOW + HOUR)), both = true))
    /** Change 2: a `model` window is an unknown window now, named as a session limit. */
    @Test fun restingOldModelWordIsUnknown() = assertEquals("headline_limit_claude(limit_session|11:00)",
        head(Identity(condition = Identity.CAPPED, cap = lim("model", resetsAt = NOW + HOUR)), both = true))
    @Test fun restingWithoutReset() = assertNull(head(Identity(condition = Identity.CAPPED, cap = lim("weekly_window"))))
    @Test fun restingResetPast() = assertNull(head(Identity(condition = Identity.CAPPED, cap = lim("weekly_window", resetsAt = NOW))))
    @Test fun okIsNull() = assertNull(head(Identity()))
    @Test fun usageNotLimitedIsNull() = assertNull(head(Identity(), usage(fiveHourResetAt = NOW + HOUR, sevenDayResetAt = NOW + HOUR)))
}

class NoticeWordsAccountTest {
    private var oldLocale: Locale? = null
    private var oldZone: TimeZone? = null
    private val res = FakeStrings()

    @Before fun zone() {
        oldLocale = Locale.getDefault(); oldZone = TimeZone.getDefault()
        Locale.setDefault(Locale.US); TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }
    @After fun unzone() { Locale.setDefault(oldLocale!!); TimeZone.setDefault(oldZone!!) }

    private fun note(account: Identity, both: Boolean = false) = IdentityText.alert(res, account, "Mac", NOW, both)

    private fun check(kind: Alert.Sort, text: String, n: Alert?) =
        assertEquals(Alert(ref = "account", category = kind, chatId = null, heading = "Mac", content = text), n)

    @Test fun signedOut() = check(Alert.Sort.Identity, "notice_signed_out", note(Identity(condition = Identity.SIGNED_OUT)))
    @Test fun signedOutBoth() = check(Alert.Sort.Identity, "notice_signed_out_both", note(Identity(condition = Identity.SIGNED_OUT), true))
    @Test fun noPlan() = check(Alert.Sort.Identity, "notice_no_plan", note(Identity(condition = Identity.PLAN_ABSENT)))
    @Test fun noPlanBoth() = check(Alert.Sort.Identity, "notice_no_plan", note(Identity(condition = Identity.PLAN_ABSENT), true))
    @Test fun onHold() = check(Alert.Sort.Identity, "notice_on_hold", note(Identity(condition = Identity.PAUSED_NOW)))
    @Test fun onHoldBoth() = check(Alert.Sort.Identity, "notice_on_hold_both", note(Identity(condition = Identity.PAUSED_NOW), true))
    @Test fun noCredit() = check(Alert.Sort.Identity, "notice_no_credit",
        note(Identity(condition = Identity.CREDIT_OUT, cap = lim("prepaid", resetsAt = NOW + HOUR))))
    @Test fun noCreditBoth() = check(Alert.Sort.Identity, "notice_no_credit_both", note(Identity(condition = Identity.CREDIT_OUT), true))
    @Test fun okIsNull() = assertNull(note(Identity()))
    @Test fun unknownIsNull() = assertNull(note(Identity(condition = Identity.UNCLEAR, cap = lim("short_window", resetsAt = NOW + HOUR))))
    @Test fun limitedWithoutLimit() = assertNull(note(Identity(condition = Identity.CAPPED)))
    @Test fun limitedResetPast() = assertNull(note(Identity(condition = Identity.CAPPED, cap = lim("short_window", resetsAt = NOW))))
    @Test fun limitedUsingCredits() = assertNull(
        note(Identity(condition = Identity.CAPPED, cap = lim("short_window", resetsAt = NOW + HOUR, usingCredits = true))))

    @Test fun modelWithTime() = check(Alert.Sort.Cap, "notice_model(Opus limit|at_clock(11:00))",
        note(Identity(condition = Identity.CAPPED, cap = lim("llm_window", "opus limit", resetsAt = NOW + HOUR))))
    @Test fun modelWithAutoTimeFar() = check(Alert.Sort.Cap, "notice_model(limit_model|Wed 10:00)",
        note(Identity(condition = Identity.CAPPED, cap = lim("llm_window", resetsAt = NOW + HOUR, autoResumeAt = NOW + 48 * HOUR))))
    @Test fun modelNoTime() = check(Alert.Sort.Cap, "Opus limit",
        note(Identity(condition = Identity.CAPPED, cap = lim("llm_window", "opus limit"))))
    /** Change 2: a `model` window is unknown now, so it gets the plain limit notice, not the model's. */
    @Test fun oldModelWordNotAModelNotice() = check(Alert.Sort.Cap, "notice_limit(Opus limit|at_clock(11:00))",
        note(Identity(condition = Identity.CAPPED, cap = lim("model", "opus limit", resetsAt = NOW + HOUR))))
    @Test fun noTime() = check(Alert.Sort.Cap, "limit_weekly", note(Identity(condition = Identity.CAPPED, cap = lim("weekly_window"))))
    @Test fun noTimeAutoPast() = check(Alert.Sort.Cap, "Session",
        note(Identity(condition = Identity.CAPPED, cap = lim("short_window", "session", autoResumeAt = NOW - MIN))))
    @Test fun autoAhead() = check(Alert.Sort.Cap, "notice_limit_auto(limit_session|at_clock(10:30))",
        note(Identity(condition = Identity.CAPPED, cap = lim("short_window", resetsAt = NOW + HOUR, autoResumeAt = NOW + 30 * MIN))))
    @Test fun autoAheadBothSame() = check(Alert.Sort.Cap, "notice_limit_auto(limit_session|at_clock(10:30))",
        note(Identity(condition = Identity.CAPPED, cap = lim("short_window", resetsAt = NOW + HOUR, autoResumeAt = NOW + 30 * MIN)), true))
    @Test fun autoAlreadyPastUsesReset() = check(Alert.Sort.Cap, "notice_limit(limit_weekly|Wed 10:00)",
        note(Identity(condition = Identity.CAPPED, cap = lim("weekly_window", resetsAt = NOW + 48 * HOUR, autoResumeAt = NOW - HOUR))))
    @Test fun autoExactlyNowUsesReset() = check(Alert.Sort.Cap, "notice_limit(limit_session|at_clock(11:00))",
        note(Identity(condition = Identity.CAPPED, cap = lim("short_window", resetsAt = NOW + HOUR, autoResumeAt = NOW))))
    @Test fun plainLimit() = check(Alert.Sort.Cap, "notice_limit(Daily|at_clock(11:00))",
        note(Identity(condition = Identity.CAPPED, cap = lim("short_window", " daily ", resetsAt = NOW + HOUR))))
}
