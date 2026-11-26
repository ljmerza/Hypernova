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
    Account.Limit(window, label, resetsAt, autoResumeAt, usingCredits)

private fun usage(limitedAt: Long? = null, weekLimitedAt: Long? = null, fiveHourResetAt: Long = 0, sevenDayResetAt: Long = 0) =
    Usage(fiveHour = 0f, sevenDay = 0f, fiveHourResetAt = fiveHourResetAt, sevenDayResetAt = sevenDayResetAt, limitedAt = limitedAt, weekLimitedAt = weekLimitedAt)

/**
 * A carry-on the host counts as [Resume.ready]. The mapping has no `Resume.state` row for this word, so its
 * protocol-2 name is the default `due`; the stand-in still says `ready`, so take whichever the host reads as ready.
 */
private fun ready() = listOf("due", "ready").map { Resume(it, null, false, false, false, null) }.first { it.ready }
private fun armed() = Resume("scheduled", NOW + HOUR, true, true, false, null)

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
        assertEquals("Tue 06:00", AccountWords.clock(res, NOW + 20 * HOUR, NOW))
        assertEquals(listOf(true), res.patternsAsked)
    }
    @Test fun justUnderTwentyHoursIsNear() {
        assertEquals("05:59", AccountWords.clock(res, NOW + 20 * HOUR - 1, NOW))
        assertEquals(listOf(false), res.patternsAsked)
    }
    @Test fun pastIsNear() {
        assertEquals("09:00", AccountWords.clock(res, NOW - HOUR, NOW))
        assertEquals(listOf(false), res.patternsAsked)
    }
    @Test fun farPastIsNear() = assertEquals("10:00", AccountWords.clock(res, NOW - 72 * HOUR, NOW))
    @Test fun usesDefaultTimeZoneAndLocale() {
        TimeZone.setDefault(TimeZone.getTimeZone("GMT+02:00"))
        Locale.setDefault(Locale.GERMANY)
        // Thursday 12:00 at GMT+2; the weekday's German abbreviation comes from the JDK's own data.
        val thursday = java.text.SimpleDateFormat("EEE", Locale.GERMANY).apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(java.util.Date(NOW + 72 * HOUR))
        assertEquals("$thursday 12:00", AccountWords.clock(res, NOW + 72 * HOUR, NOW))
    }
    @Test fun atClockNear() = assertEquals("at_clock(13:30)", AccountWords.atClock(res, NOW + 3 * HOUR + 30 * MIN, NOW))
    @Test fun atClockPast() = assertEquals("at_clock(09:00)", AccountWords.atClock(res, NOW - HOUR, NOW))
    @Test fun atClockFar() = assertEquals("Tue 06:00", AccountWords.atClock(res, NOW + 20 * HOUR, NOW))
}

class NoticeWordsLabelTest {
    private val res = FakeStrings()

    @Test fun ownLabel() = assertEquals("Weekly limit", AccountWords.label(res, lim("short_window", "weekly limit")))
    @Test fun ownLabelTrimmed() = assertEquals("Opus limit", AccountWords.label(res, lim("weekly_window", "  opus limit \n")))
    @Test fun blankLabelUsesWindow() = assertEquals("limit_weekly", AccountWords.label(res, lim("weekly_window", "   ")))
    @Test fun sevenDay() = assertEquals("limit_weekly", AccountWords.label(res, lim("weekly_window")))
    @Test fun modelWindow() = assertEquals("limit_model", AccountWords.label(res, lim("llm_window")))
    @Test fun credits() = assertEquals("limit_credits", AccountWords.label(res, lim("prepaid")))
    @Test fun fiveHour() = assertEquals("limit_session", AccountWords.label(res, lim("short_window")))
    @Test fun otherWindow() = assertEquals("limit_session", AccountWords.label(res, lim("monthly", "")))
    /** Protocol 1's window words (`seven_day`, `credits`) are no longer read as those windows. */
    @Test fun oldWindowWordsNoLongerMatch() {
        assertEquals("limit_session", AccountWords.label(res, lim("seven_day")))
        assertEquals("limit_session", AccountWords.label(res, lim("credits")))
    }
    /** Change 2: `model` is no longer a model's window (now `llm_window`); it is an unknown window like any other. */
    @Test fun oldModelWindowIsUnknown() {
        assertEquals("limit_session", AccountWords.label(res, lim("model")))
        assertNull(AccountWords.model(lim("model", "haiku limit")))
        // A model block doesn't go with a `model` limit any more; a limit block does, as with any unknown window.
        assertEquals("limit_model", AccountWords.label(res, Blocked(kind = Blocked.MODEL, text = "nope"),
            Account(state = Account.LIMITED, limit = lim("model", "opus limit"))))
        assertEquals("Opus limit", AccountWords.label(res, Blocked(kind = Blocked.LIMIT, text = "stopped"),
            Account(state = Account.LIMITED, limit = lim("model", "opus limit"))))
    }
    @Test fun nullLimit() =assertEquals("limit_session", AccountWords.label(res, null))

    @Test fun modelHaiku() = assertEquals("Haiku", AccountWords.model(lim("llm_window", "haiku limit")))
    @Test fun modelWithVersionAnyCase() = assertEquals("Haiku 4.5", AccountWords.model(lim("llm_window", "Haiku 4.5 LIMIT")))
    @Test fun modelTrimmed() = assertEquals("Opus", AccountWords.model(lim("llm_window", "  opus   limit  ")))
    @Test fun modelOtherWindow() = assertNull(AccountWords.model(lim("weekly_window", "haiku limit")))
    @Test fun modelOnlyLimit() = assertNull(AccountWords.model(lim("llm_window", " limit")))
    @Test fun modelSpacesThenLimit() = assertNull(AccountWords.model(lim("llm_window", "   limit")))
    @Test fun modelNoEnding() = assertNull(AccountWords.model(lim("llm_window", "haiku cap")))
    @Test fun modelNoLabel() = assertNull(AccountWords.model(lim("llm_window")))
    @Test fun modelNull() = assertNull(AccountWords.model(null))

    private fun blocked(kind: String, text: String = "") = Blocked(kind = kind, text = text)

    @Test fun blockMatchesNonModelLimit() = assertEquals("Weekly cap",
        AccountWords.label(res, blocked(Blocked.LIMIT, "You've hit your daily cap"), Account(state = Account.LIMITED, limit = lim("weekly_window", "weekly cap"))))
    @Test fun blockMatchesModelLimit() = assertEquals("Opus limit",
        AccountWords.label(res, blocked(Blocked.MODEL, "You've hit your daily cap"), Account(state = Account.LIMITED, limit = lim("llm_window", "opus limit"))))
    @Test fun modelBlockWithNonModelLimit() = assertEquals("Opus limit",
        AccountWords.label(res, blocked(Blocked.MODEL, "You've hit your opus limit · resets 3pm"), Account(state = Account.LIMITED, limit = lim("weekly_window", "weekly"))))
    @Test fun limitBlockWithModelLimit() = assertEquals("limit_session",
        AccountWords.label(res, blocked(Blocked.LIMIT, "stopped"), Account(state = Account.LIMITED, limit = lim("llm_window", "opus limit"))))
    @Test fun hitYourWithDot() = assertEquals("Daily cap",
        AccountWords.label(res, blocked(Blocked.LIMIT, "You've hit your daily cap · back at 3"), Account()))
    @Test fun hitYourToEnd() = assertEquals("Session limit",
        AccountWords.label(res, blocked(Blocked.LIMIT, "You've hit your  session limit  "), Account()))
    @Test fun hitYourEmptyLimit() = assertEquals("limit_session",
        AccountWords.label(res, blocked(Blocked.LIMIT, "You've hit your  · back at 3"), Account()))
    @Test fun hitYourEmptyModel() = assertEquals("limit_model",
        AccountWords.label(res, blocked(Blocked.MODEL, "You've hit your "), Account()))
    @Test fun noHitYourModel() = assertEquals("limit_model", AccountWords.label(res, blocked(Blocked.MODEL, "nope"), Account()))
    @Test fun noHitYourOther() = assertEquals("limit_session", AccountWords.label(res, blocked(Blocked.LIMIT, "nope"), Account()))
}

class NoticeWordsLinkTest {
    @Test fun trailingPunctuation() =
        assertEquals("https://example.org/help/x", AccountWords.link("Details (https://example.org/help/x).", "F"))
    @Test fun trailingComma() = assertEquals("https://a.b/c", AccountWords.link("see https://a.b/c, then", "F"))
    @Test fun firstOfSeveral() = assertEquals("https://one.org", AccountWords.link("https://one.org and https://two.org", "F"))
    @Test fun httpNotTaken() = assertEquals("https://two.org/x", AccountWords.link("http://one.org then https://two.org/x", "F"))
    @Test fun onlyHttp() = assertEquals("F", AccountWords.link("go to http://one.org", "F"))
    @Test fun nullText() = assertEquals("F", AccountWords.link(null, "F"))
    @Test fun none() = assertEquals("F", AccountWords.link("nothing here", "F"))
    @Test fun endsAtWhitespace() = assertEquals("https://x.y/z?q=1", AccountWords.link("a https://x.y/z?q=1\tb", "F"))
    @Test fun bareSchemeSkipped() = assertEquals("https://real.org", AccountWords.link("(https://). https://real.org", "F"))
}

class NoticeWordsActivityTest {
    private var oldLocale: Locale? = null
    private var oldZone: TimeZone? = null
    private val res = FakeStrings()
    private val acct = Account()

    @Before fun zone() {
        oldLocale = Locale.getDefault(); oldZone = TimeZone.getDefault()
        Locale.setDefault(Locale.US); TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }
    @After fun unzone() { Locale.setDefault(oldLocale!!); TimeZone.setDefault(oldZone!!) }

    private fun act(b: Blocked, provider: String? = null, p: Provider? = null, account: Account = acct) =
        AccountWords.activity(res, b, account, provider, NOW, p)

    private val hit = "You've hit your Daily Cap · back"

    @Test fun readyWins() = assertEquals("activity_limit_ready(daily cap)",
        act(Blocked(kind = Blocked.LIMIT, text = hit, resetsAt = NOW + HOUR, autoResumeAt = NOW + HOUR, resume = ready())))
    @Test fun readyModel() = assertEquals("activity_limit_ready(limit_model)",
        act(Blocked(kind = Blocked.MODEL, text = "x", resume = ready())))
    @Test fun autoAhead() = assertEquals("activity_limit_auto(daily cap|11:00)",
        act(Blocked(kind = Blocked.LIMIT, text = hit, resetsAt = NOW + 2 * HOUR, autoResumeAt = NOW + HOUR, resume = armed())))
    @Test fun autoFarUsesDay() = assertEquals("activity_limit_auto(daily cap|Wed 10:00)",
        act(Blocked(kind = Blocked.MODEL, text = hit, autoResumeAt = NOW + 48 * HOUR)))
    @Test fun autoPastFallsToReset() = assertEquals("activity_limit(daily cap|12:00)",
        act(Blocked(kind = Blocked.LIMIT, text = hit, resetsAt = NOW + 2 * HOUR, autoResumeAt = NOW)))
    @Test fun resetAhead() = assertEquals("activity_limit(limit_session|12:00)",
        act(Blocked(kind = Blocked.LIMIT, text = "stopped", resetsAt = NOW + 2 * HOUR)))
    @Test fun usesAccountLabelLowerCase() = assertEquals("activity_limit(weekly limit|12:00)",
        act(Blocked(kind = Blocked.LIMIT, text = hit, resetsAt = NOW + 2 * HOUR), account = Account(state = Account.LIMITED, limit = lim("weekly_window", "Weekly Limit"))))
    @Test fun modelNoReset() = assertEquals("activity_model_unavailable", act(Blocked(kind = Blocked.MODEL, text = hit)))
    @Test fun modelResetPast() = assertEquals("activity_limit_paused(daily cap)",
        act(Blocked(kind = Blocked.MODEL, text = hit, resetsAt = NOW)))
    @Test fun limitNoReset() = assertEquals("activity_limit_paused(daily cap)", act(Blocked(kind = Blocked.LIMIT, text = hit)))
    @Test fun limitResetPast() = assertEquals("activity_limit_paused(daily cap)",
        act(Blocked(kind = Blocked.LIMIT, text = hit, resetsAt = NOW - HOUR, autoResumeAt = NOW - HOUR)))
    @Test fun notReadyResume() = assertEquals("activity_limit_paused(daily cap)",
        act(Blocked(kind = Blocked.LIMIT, text = hit, resume = armed())))

    @Test fun loggedOut() = assertEquals("activity_signed_out", act(Blocked(kind = Blocked.LOGGED_OUT, text = "x"), "P"))
    @Test fun signedIn() = assertEquals("activity_signed_in", act(Blocked(kind = Blocked.SIGNED_IN, text = "x"), "P"))
    @Test fun noPlan() = assertEquals("activity_no_plan", act(Blocked(kind = Blocked.NO_SUBSCRIPTION, text = "x"), "P"))
    @Test fun onHold() = assertEquals("activity_on_hold", act(Blocked(kind = Blocked.ON_HOLD, text = "x"), "P"))
    @Test fun noCredit() = assertEquals("activity_no_credit", act(Blocked(kind = Blocked.NO_CREDIT, text = "x"), "P"))

    private val prov = Provider(id = "ds", name = "DeepSeek", kind = "openai", baseUrl = null, hasKey = true, models = ProviderModels(), builtIn = false)

    @Test fun providerObject() {
        val b = Blocked(kind = Blocked.PROVIDER, text = "provider broke")
        assertEquals(ProviderWords.activity(res, b, prov, NOW), act(b, "Name", prov))
    }
    @Test fun providerName() = assertEquals("activity_provider(Name)", act(Blocked(kind = Blocked.PROVIDER, text = "t"), "Name"))
    @Test fun otherKindText() = assertEquals("something odd", act(Blocked(kind = "weird", text = "something odd")))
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

    private fun head(account: Account, u: Usage = usage(), both: Boolean = false) =
        AccountWords.headline(res, account, u, "Mac", NOW, both)

    private val weekUsage = usage(weekLimitedAt = NOW - HOUR, sevenDayResetAt = NOW + 3 * HOUR)
    private val fiveUsage = usage(limitedAt = NOW - HOUR, fiveHourResetAt = NOW + 2 * HOUR)

    @Test fun signedOut() = assertEquals("headline_signed_out(Mac)", head(Account(state = Account.LOGGED_OUT), weekUsage))
    @Test fun signedOutBoth() = assertEquals("headline_signed_out_claude(Mac)", head(Account(state = Account.LOGGED_OUT), both = true))
    @Test fun noPlan() = assertEquals("headline_no_plan", head(Account(state = Account.NO_SUBSCRIPTION)))
    @Test fun noPlanBoth() = assertEquals("headline_no_plan", head(Account(state = Account.NO_SUBSCRIPTION), both = true))
    @Test fun onHold() = assertEquals("headline_on_hold", head(Account(state = Account.ON_HOLD)))
    @Test fun onHoldBoth() = assertEquals("headline_on_hold_claude", head(Account(state = Account.ON_HOLD), both = true))
    @Test fun noCredit() = assertEquals("headline_no_credit",
        head(Account(state = Account.NO_CREDIT, limit = lim("weekly_window", resetsAt = NOW + HOUR))))
    @Test fun noCreditBoth() = assertEquals("headline_no_credit_claude", head(Account(state = Account.NO_CREDIT), both = true))
    @Test fun usingCreditsIsNull() = assertNull(
        head(Account(state = Account.LIMITED, limit = lim("weekly_window", resetsAt = NOW + HOUR, usingCredits = true)), weekUsage))

    @Test fun restingWeek() = assertEquals("headline_limit(limit_weekly|11:00)",
        head(Account(state = Account.LIMITED, limit = lim("weekly_window", resetsAt = NOW + HOUR))))
    @Test fun restingWeekBoth() = assertEquals("headline_limit_claude(Weekly|11:00)",
        head(Account(state = Account.LIMITED, limit = lim("weekly_window", "weekly", resetsAt = NOW + HOUR)), both = true))
    @Test fun restingWeekWinsOverUsageWeek() = assertEquals("headline_limit(limit_weekly|11:00)",
        head(Account(state = Account.LIMITED, limit = lim("weekly_window", resetsAt = NOW + HOUR)), weekUsage))
    @Test fun usageWeek() = assertEquals("headline_limit(limit_weekly|13:00)", head(Account(), weekUsage))
    @Test fun usageWeekBoth() = assertEquals("headline_limit_claude(limit_weekly|13:00)", head(Account(), weekUsage, both = true))
    @Test fun usageWeekResetPast() = assertNull(head(Account(), usage(weekLimitedAt = NOW - HOUR, sevenDayResetAt = NOW)))
    @Test fun usageWeekWinsOverRestingFive() = assertEquals("headline_limit(limit_weekly|13:00)",
        head(Account(state = Account.LIMITED, limit = lim("short_window", resetsAt = NOW + HOUR)), weekUsage))
    @Test fun restingFive() = assertEquals("headline_limit(Session|11:00)",
        head(Account(state = Account.LIMITED, limit = lim("short_window", "session", resetsAt = NOW + HOUR))))
    @Test fun restingFiveWinsOverUsageFive() = assertEquals("headline_limit(limit_session|11:00)",
        head(Account(state = Account.LIMITED, limit = lim("short_window", resetsAt = NOW + HOUR)), fiveUsage))
    @Test fun usageFive() = assertEquals("headline_limit(limit_session|12:00)", head(Account(), fiveUsage))
    @Test fun usageFiveBoth() = assertEquals("headline_limit_claude(limit_session|12:00)", head(Account(), fiveUsage, both = true))
    @Test fun usageFiveResetPast() = assertNull(head(Account(), usage(limitedAt = NOW - HOUR, fiveHourResetAt = NOW - 1)))
    @Test fun weekOverFiveInUsage() = assertEquals("headline_limit(limit_weekly|13:00)",
        head(Account(), usage(limitedAt = NOW, weekLimitedAt = NOW, fiveHourResetAt = NOW + 2 * HOUR, sevenDayResetAt = NOW + 3 * HOUR)))
    @Test fun usageFiveWinsOverRestingModel() = assertEquals("headline_limit(limit_session|12:00)",
        head(Account(state = Account.LIMITED, limit = lim("llm_window", resetsAt = NOW + HOUR)), fiveUsage))
    @Test fun restingOtherWindow() = assertEquals("headline_limit(Opus limit|Wed 10:00)",
        head(Account(state = Account.LIMITED, limit = lim("llm_window", "opus limit", resetsAt = NOW + 48 * HOUR))))
    @Test fun restingOtherWindowBoth() = assertEquals("headline_limit_claude(limit_model|11:00)",
        head(Account(state = Account.LIMITED, limit = lim("llm_window", resetsAt = NOW + HOUR)), both = true))
    /** Change 2: a `model` window is an unknown window now, named as a session limit. */
    @Test fun restingOldModelWordIsUnknown() = assertEquals("headline_limit_claude(limit_session|11:00)",
        head(Account(state = Account.LIMITED, limit = lim("model", resetsAt = NOW + HOUR)), both = true))
    @Test fun restingWithoutReset() = assertNull(head(Account(state = Account.LIMITED, limit = lim("weekly_window"))))
    @Test fun restingResetPast() = assertNull(head(Account(state = Account.LIMITED, limit = lim("weekly_window", resetsAt = NOW))))
    @Test fun okIsNull() = assertNull(head(Account()))
    @Test fun usageNotLimitedIsNull() = assertNull(head(Account(), usage(fiveHourResetAt = NOW + HOUR, sevenDayResetAt = NOW + HOUR)))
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

    private fun note(account: Account, both: Boolean = false) = AccountWords.notice(res, account, "Mac", NOW, both)

    private fun check(kind: Notice.Kind, text: String, n: Notice?) =
        assertEquals(Notice(id = "account", kind = kind, sessionId = null, title = "Mac", text = text), n)

    @Test fun signedOut() = check(Notice.Kind.Account, "notice_signed_out", note(Account(state = Account.LOGGED_OUT)))
    @Test fun signedOutBoth() = check(Notice.Kind.Account, "notice_signed_out_both", note(Account(state = Account.LOGGED_OUT), true))
    @Test fun noPlan() = check(Notice.Kind.Account, "notice_no_plan", note(Account(state = Account.NO_SUBSCRIPTION)))
    @Test fun noPlanBoth() = check(Notice.Kind.Account, "notice_no_plan", note(Account(state = Account.NO_SUBSCRIPTION), true))
    @Test fun onHold() = check(Notice.Kind.Account, "notice_on_hold", note(Account(state = Account.ON_HOLD)))
    @Test fun onHoldBoth() = check(Notice.Kind.Account, "notice_on_hold_both", note(Account(state = Account.ON_HOLD), true))
    @Test fun noCredit() = check(Notice.Kind.Account, "notice_no_credit",
        note(Account(state = Account.NO_CREDIT, limit = lim("prepaid", resetsAt = NOW + HOUR))))
    @Test fun noCreditBoth() = check(Notice.Kind.Account, "notice_no_credit_both", note(Account(state = Account.NO_CREDIT), true))
    @Test fun okIsNull() = assertNull(note(Account()))
    @Test fun unknownIsNull() = assertNull(note(Account(state = Account.UNKNOWN, limit = lim("short_window", resetsAt = NOW + HOUR))))
    @Test fun limitedWithoutLimit() = assertNull(note(Account(state = Account.LIMITED)))
    @Test fun limitedResetPast() = assertNull(note(Account(state = Account.LIMITED, limit = lim("short_window", resetsAt = NOW))))
    @Test fun limitedUsingCredits() = assertNull(
        note(Account(state = Account.LIMITED, limit = lim("short_window", resetsAt = NOW + HOUR, usingCredits = true))))

    @Test fun modelWithTime() = check(Notice.Kind.Limit, "notice_model(Opus limit|at_clock(11:00))",
        note(Account(state = Account.LIMITED, limit = lim("llm_window", "opus limit", resetsAt = NOW + HOUR))))
    @Test fun modelWithAutoTimeFar() = check(Notice.Kind.Limit, "notice_model(limit_model|Wed 10:00)",
        note(Account(state = Account.LIMITED, limit = lim("llm_window", resetsAt = NOW + HOUR, autoResumeAt = NOW + 48 * HOUR))))
    @Test fun modelNoTime() = check(Notice.Kind.Limit, "Opus limit",
        note(Account(state = Account.LIMITED, limit = lim("llm_window", "opus limit"))))
    /** Change 2: a `model` window is unknown now, so it gets the plain limit notice, not the model's. */
    @Test fun oldModelWordNotAModelNotice() = check(Notice.Kind.Limit, "notice_limit(Opus limit|at_clock(11:00))",
        note(Account(state = Account.LIMITED, limit = lim("model", "opus limit", resetsAt = NOW + HOUR))))
    @Test fun noTime() = check(Notice.Kind.Limit, "limit_weekly", note(Account(state = Account.LIMITED, limit = lim("weekly_window"))))
    @Test fun noTimeAutoPast() = check(Notice.Kind.Limit, "Session",
        note(Account(state = Account.LIMITED, limit = lim("short_window", "session", autoResumeAt = NOW - MIN))))
    @Test fun autoAhead() = check(Notice.Kind.Limit, "notice_limit_auto(limit_session|at_clock(10:30))",
        note(Account(state = Account.LIMITED, limit = lim("short_window", resetsAt = NOW + HOUR, autoResumeAt = NOW + 30 * MIN))))
    @Test fun autoAheadBothSame() = check(Notice.Kind.Limit, "notice_limit_auto(limit_session|at_clock(10:30))",
        note(Account(state = Account.LIMITED, limit = lim("short_window", resetsAt = NOW + HOUR, autoResumeAt = NOW + 30 * MIN)), true))
    @Test fun autoAlreadyPastUsesReset() = check(Notice.Kind.Limit, "notice_limit(limit_weekly|Wed 10:00)",
        note(Account(state = Account.LIMITED, limit = lim("weekly_window", resetsAt = NOW + 48 * HOUR, autoResumeAt = NOW - HOUR))))
    @Test fun autoExactlyNowUsesReset() = check(Notice.Kind.Limit, "notice_limit(limit_session|at_clock(11:00))",
        note(Account(state = Account.LIMITED, limit = lim("short_window", resetsAt = NOW + HOUR, autoResumeAt = NOW))))
    @Test fun plainLimit() = check(Notice.Kind.Limit, "notice_limit(Daily|at_clock(11:00))",
        note(Account(state = Account.LIMITED, limit = lim("short_window", " daily ", resetsAt = NOW + HOUR))))
}
