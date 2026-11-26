package com.prudnikweb.hypernova.data.later

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

private const val MINUTE_MS = 60_000L
private const val HOUR_MS = 3_600_000L

/** Monday-first display order of days (0 = Sunday). */
val MONDAY_FIRST: List<Int> = listOf(1, 2, 3, 4, 5, 6, 0)
val WEEKDAYS: Set<Int> = setOf(1, 2, 3, 4, 5)
val EVERY_DAY: Set<Int> = setOf(0, 1, 2, 3, 4, 5, 6)
private val WEEKEND: Set<Int> = setOf(0, 6)

private fun zdt(ms: Long, t: LaterTime): ZonedDateTime = Instant.ofEpochMilli(ms).atZone(t.zone)

/** 0 = Sunday, as the server counts. */
private fun LocalDate.day0(): Int = dayOfWeek.value % 7

private fun dateWords(d: LocalDate, today: LocalDate): String =
    LaterWords.date(d.day0(), d.dayOfMonth, d.monthValue, if (d.year != today.year) d.year else null)

private fun clockOf(z: ZonedDateTime, t: LaterTime) = LaterWords.clock(z.hour, z.minute, t.use24Hour)

/** `Today`, `Tomorrow`, `Yesterday`, else `Tue 4 Nov`. */
private fun dayPhrase(d: LocalDate, today: LocalDate): String = when (ChronoUnit.DAYS.between(today, d)) {
    0L -> LaterWords.today()
    1L -> LaterWords.tomorrow()
    -1L -> LaterWords.yesterday()
    else -> dateWords(d, today)
}

/** `4:00 PM` today, `tomorrow at 4:00 PM`, else `Tue 4 Nov at 4:00 PM`; for use after "about". */
fun aboutPhrase(ms: Long, nowMs: Long, t: LaterTime = LaterTime.system()): String {
    val z = zdt(ms, t)
    val today = zdt(nowMs, t).toLocalDate()
    val clock = clockOf(z, t)
    return when (ChronoUnit.DAYS.between(today, z.toLocalDate())) {
        0L -> clock
        1L -> LaterWords.dayAndTime(LaterWords.lowerTomorrow(), clock)
        else -> LaterWords.dayAndTime(dateWords(z.toLocalDate(), today), clock)
    }
}

/** `Every day`, `Weekdays`, `Weekends`, or `Mon and Thu`. */
fun daysWords(days: Set<Int>): String = when (days) {
    EVERY_DAY -> LaterWords.everyDay()
    WEEKDAYS -> LaterWords.weekdays()
    WEEKEND -> LaterWords.weekends()
    else -> LaterWords.dayList(MONDAY_FIRST.filter { it in days }.map { LaterWords.dayShort(it) })
}

/** `Weekdays at 9:00 AM`; [LaterWords.chooseADay] when no day is chosen. */
fun repeatWords(days: Set<Int>, hour: Int, minute: Int, t: LaterTime = LaterTime.system()): String =
    if (days.isEmpty()) LaterWords.chooseADay()
    else LaterWords.repeatLine(daysWords(days), LaterWords.clock(hour, minute, t.use24Hour))

/** What the list shows for an item. */
fun whenLine(item: WaitingItem, nowMs: Long): String = whenLine(item, nowMs, LaterTime.system())

fun whenLine(item: WaitingItem, nowMs: Long, t: LaterTime): String {
    val today = zdt(nowMs, t).toLocalDate()
    return when (item.status) {
        LaterStatus.Waiting -> when (val w = item.whenToSend) {
            SendWhen.WhenFinished -> LaterWords.whenFinishedLine()
            SendWhen.WhenLimitResets -> item.nextAt
                ?.let { LaterWords.whenLimitAboutLine(aboutPhrase(it, nowMs, t)) }
                ?: LaterWords.whenLimitLine()
            is SendWhen.At -> {
                val z = zdt(w.epochMs, t)
                LaterWords.dayAndTime(dayPhrase(z.toLocalDate(), today), clockOf(z, t))
            }
            is SendWhen.Repeat -> {
                val base = repeatWords(w.days, w.hour, w.minute, t)
                val next = item.nextAt ?: return base
                base + LaterWords.nextSuffix(nextDayPhrase(zdt(next, t).toLocalDate(), today))
            }
        }
        LaterStatus.Ready -> LaterWords.goingNext()
        LaterStatus.Held, LaterStatus.Failed -> problemWords(item)
        LaterStatus.Sent -> sentWords(item, nowMs, t)
    }
}

private fun nextDayPhrase(d: LocalDate, today: LocalDate): String {
    val diff = ChronoUnit.DAYS.between(today, d)
    return when {
        diff == 0L -> LaterWords.lowerToday()
        diff == 1L -> LaterWords.lowerTomorrow()
        diff in 2L..6L -> LaterWords.dayShort(d.day0())
        else -> dateWords(d, today)
    }
}

private fun problemWords(item: WaitingItem): String {
    val starts = item.isNewSession
    return when (item.why) {
        LaterWhy.NeedsPerson -> LaterWords.waitingForYou()
        LaterWhy.Limited -> LaterWords.waitingForLimit()
        LaterWhy.Missed -> if (starts) LaterWords.missedItsTimeStart() else LaterWords.missedItsTime()
        LaterWhy.RepeatStopped -> LaterWords.stoppedAfter(item.failuresInARow)
        LaterWhy.UnknownDelivery -> if (starts) LaterWords.mayHaveStarted() else LaterWords.mayHaveSent()
        LaterWhy.SessionGone -> LaterWords.sessionEnded()
        LaterWhy.FolderGone -> LaterWords.folderGone()
        LaterWhy.DeliveryFailed -> if (starts) LaterWords.couldNotStart() else LaterWords.couldNotSend()
        null -> when {
            item.status != LaterStatus.Failed -> LaterWords.onHold()
            starts -> LaterWords.couldNotStart()
            else -> LaterWords.couldNotSend()
        }
    }
}

private fun sentWords(item: WaitingItem, nowMs: Long, t: LaterTime): String {
    val at = item.lastSentAt ?: item.updatedAt
    val ago = nowMs - at
    val starts = item.isNewSession
    if (ago < MINUTE_MS) return if (starts) LaterWords.startedJustNow() else LaterWords.sentJustNow()
    if (ago < HOUR_MS) {
        val minutes = (ago / MINUTE_MS).toInt()
        return if (starts) LaterWords.startedMinutesAgo(minutes) else LaterWords.sentMinutesAgo(minutes)
    }
    val z = zdt(at, t)
    val today = zdt(nowMs, t).toLocalDate()
    val clock = clockOf(z, t)
    val on: (String, String) -> String = if (starts) LaterWords::startedOn else LaterWords::sentOn
    return when (ChronoUnit.DAYS.between(today, z.toLocalDate())) {
        0L -> if (starts) LaterWords.startedAt(clock) else LaterWords.sentAt(clock)
        -1L -> on(LaterWords.lowerYesterday(), clock)
        else -> on(dateWords(z.toLocalDate(), today), clock)
    }
}

/** The colour the status line takes. */
fun whenTone(item: WaitingItem): LaterTone = when (item.status) {
    LaterStatus.Waiting -> LaterTone.Muted
    LaterStatus.Ready -> LaterTone.Accent
    LaterStatus.Held -> if (item.why == LaterWhy.SessionGone || item.why == LaterWhy.FolderGone) LaterTone.Danger else LaterTone.Warning
    LaterStatus.Failed -> LaterTone.Danger
    LaterStatus.Sent -> LaterTone.Faint
}

/** Whether the detail offers `Send now` / `Send it`. */
fun canSendNow(item: WaitingItem): Boolean = when (item.status) {
    LaterStatus.Waiting, LaterStatus.Ready -> true
    LaterStatus.Held, LaterStatus.Failed -> when (item.why) {
        LaterWhy.FolderGone -> false
        // A new-session item has no session to lose, so chat_gone (SessionGone) doesn't stop it.
        LaterWhy.SessionGone -> item.isNewSession
        else -> true
    }
    LaterStatus.Sent -> false
}

/** Where an item goes, for lists: the session's name (or `A session`), or a new session's folder name. */
fun placeWords(item: WaitingItem, sessionName: (String) -> String?): String =
    item.newSession?.folderName
        ?: item.sessionId?.let(sessionName)?.takeIf { it.isNotBlank() }
        ?: LaterWords.aSession()

/** The row's first line: a new session's title when it has one, otherwise the message. */
fun rowTitle(item: WaitingItem): String = item.newSession?.title?.takeIf { it.isNotBlank() } ?: item.text

/** The three groups of the list of everything scheduled; sent items are left out. */
data class ScheduledGroups(val needsYou: List<WaitingItem>, val repeating: List<WaitingItem>, val once: List<WaitingItem>) {
    val isEmpty: Boolean get() = needsYou.isEmpty() && repeating.isEmpty() && once.isEmpty()
}

fun groupScheduled(items: List<WaitingItem>): ScheduledGroups {
    val needs = items.filter { it.status == LaterStatus.Held || it.status == LaterStatus.Failed }
        .sortedWith(compareBy<WaitingItem> { it.createdAt }.thenBy { it.id })
    val unfinished = items.filter { it.status == LaterStatus.Waiting || it.status == LaterStatus.Ready }
    val (repeats, once) = unfinished.partition { it.whenToSend is SendWhen.Repeat }
    val repeating = repeats.sortedWith(
        compareBy<WaitingItem>({ it.nextAt == null }, { it.nextAt ?: 0L }, { it.createdAt }, { it.id })
    )
    val onceSorted = once.sortedWith(
        compareBy<WaitingItem>({ onceTime(it) == null }, { onceTime(it) ?: 0L }, { it.createdAt }, { it.id })
    )
    return ScheduledGroups(needs, repeating, onceSorted)
}

/** When a one-off item goes, or null when it has no time (idle, or limit without a known time). Ready goes first. */
private fun onceTime(item: WaitingItem): Long? = when {
    item.status == LaterStatus.Ready -> Long.MIN_VALUE
    else -> when (val w = item.whenToSend) {
        is SendWhen.At -> w.epochMs
        SendWhen.WhenLimitResets -> item.nextAt
        SendWhen.WhenFinished -> null
        is SendWhen.Repeat -> item.nextAt
    }
}

// ---- Chooser arithmetic ----

enum class QuickChoice { InOneHour, InThreeHours, TonightAt9, TomorrowAt9 }

fun QuickChoice.words(): String = when (this) {
    QuickChoice.InOneHour -> LaterWords.inOneHour()
    QuickChoice.InThreeHours -> LaterWords.inThreeHours()
    QuickChoice.TonightAt9 -> LaterWords.tonightAt9()
    QuickChoice.TomorrowAt9 -> LaterWords.tomorrowAt9()
}

/** The quick choices still in the future, with their times. Relative ones are cut to the whole minute. */
fun quickChoices(nowMs: Long, t: LaterTime = LaterTime.system()): List<Pair<QuickChoice, Long>> {
    val now = zdt(nowMs, t)
    val wholeMinute = nowMs - Math.floorMod(nowMs, MINUTE_MS)
    val tonight = now.toLocalDate().atTime(21, 0).atZone(t.zone).toInstant().toEpochMilli()
    val tomorrow = now.toLocalDate().plusDays(1).atTime(9, 0).atZone(t.zone).toInstant().toEpochMilli()
    return listOf(
        QuickChoice.InOneHour to wholeMinute + HOUR_MS,
        QuickChoice.InThreeHours to wholeMinute + 3 * HOUR_MS,
        QuickChoice.TonightAt9 to tonight,
        QuickChoice.TomorrowAt9 to tomorrow,
    ).filter { it.second > nowMs }
}

/** A day picked as an offset from today, with an hour and minute, in the device's zone. */
data class DayTime(val dayOffset: Int, val hour: Int, val minute: Int)

fun DayTime.toEpochMs(nowMs: Long, t: LaterTime = LaterTime.system()): Long =
    ZonedDateTime.of(zdt(nowMs, t).toLocalDate().plusDays(dayOffset.toLong()), LocalTime.of(hour, minute), t.zone)
        .toInstant().toEpochMilli()

/** `Tue 4 Nov at 9:00 AM`. */
fun DayTime.words(nowMs: Long, t: LaterTime = LaterTime.system()): String {
    val today = zdt(nowMs, t).toLocalDate()
    val d = today.plusDays(dayOffset.toLong())
    return LaterWords.dayAndTime(dateWords(d, today), LaterWords.clock(hour, minute, t.use24Hour))
}

fun dayTimeOf(epochMs: Long, nowMs: Long, t: LaterTime = LaterTime.system()): DayTime {
    val z = zdt(epochMs, t)
    val offset = ChronoUnit.DAYS.between(zdt(nowMs, t).toLocalDate(), z.toLocalDate())
    return DayTime(offset.coerceIn(-100_000L, 100_000L).toInt(), z.hour, z.minute)
}

/** The At step's starting point when nothing was given: the next whole hour. */
fun defaultDayTime(nowMs: Long, t: LaterTime = LaterTime.system()): DayTime =
    dayTimeOf(zdt(nowMs, t).truncatedTo(ChronoUnit.HOURS).plusHours(1).toInstant().toEpochMilli(), nowMs, t)

/** Labels for the day row: `Today`, then the next six days by short name. */
fun dayRowLabels(nowMs: Long, t: LaterTime = LaterTime.system()): List<String> {
    val today = zdt(nowMs, t).toLocalDate()
    return (0..6).map { i -> if (i == 0) LaterWords.today() else LaterWords.dayShort(today.plusDays(i.toLong()).day0()) }
}

fun hourStep(hour: Int, up: Boolean): Int = Math.floorMod(hour + if (up) 1 else -1, 24)

/** Minutes move in fives and wrap within the hour; an off-grid minute snaps to the next five. */
fun minuteStep(minute: Int, up: Boolean): Int =
    if (up) (minute / 5 + 1) * 5 % 60
    else if (minute % 5 != 0) minute / 5 * 5
    else Math.floorMod(minute - 5, 60)
