package com.prudnikweb.hypernova.data.later

/**
 * Every word the send-later controls show, as functions so a host can later swap in translations.
 * English, with correct plurals.
 */
object LaterWords {
    // Chooser
    fun sendLater() = "Send later"
    fun whenThisFinishes() = "When this finishes"
    fun whenThisFinishesBusy() = "Right after its current work."
    fun whenThisFinishesIdle() = "It isn't working right now, so this sends at once."
    fun whenMyLimitResets() = "When my limit resets"
    fun aboutTime(phrase: String) = "About $phrase"
    fun noLimitRightNow() = "No limit right now, so this sends at once."
    fun startLater() = "Start later"
    fun startsAbout(phrase: String) = "Starts about $phrase"
    fun noLimitRightNowStarts() = "No limit right now, so this starts at once."
    fun limitTimeUnknown() = "As soon as it resets."
    fun atATime() = "At a time…"
    fun repeatChoice() = "Repeat…"
    fun cancel() = "Cancel"
    fun back() = "Back"
    fun set() = "Set"
    fun inOneHour() = "In 1 hour"
    fun inThreeHours() = "In 3 hours"
    fun tonightAt9() = "Tonight at 9"
    fun tomorrowAt9() = "Tomorrow at 9"
    fun day() = "Day"
    fun hour() = "Hour"
    fun minute() = "Minute"
    fun minus() = "−"
    fun plus() = "+"
    fun earlierHour() = "Earlier hour"
    fun laterHour() = "Later hour"
    fun earlierMinute() = "Earlier minute"
    fun laterMinute() = "Later minute"
    fun everyDay() = "Every day"
    fun weekdays() = "Weekdays"
    fun weekends() = "Weekends"
    fun chooseADay() = "Choose at least one day"
    fun inThePast() = "That time has passed"

    // Calendar words
    fun today() = "Today"
    fun tomorrow() = "Tomorrow"
    fun yesterday() = "Yesterday"
    fun lowerToday() = "today"
    fun lowerTomorrow() = "tomorrow"
    fun lowerYesterday() = "yesterday"

    private val SHORT_DAYS = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
    private val LONG_DAYS = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
    private val SHORT_MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    /** [day] 0 = Sunday. */
    fun dayShort(day: Int) = SHORT_DAYS[day]
    fun dayLong(day: Int) = LONG_DAYS[day]
    /** [month] 1 = January. */
    fun monthShort(month: Int) = SHORT_MONTHS[month - 1]

    /** `Tue 4 Nov`, or `Tue 4 Nov 2027` when [year] is given. */
    fun date(day: Int, dayOfMonth: Int, month: Int, year: Int? = null) =
        "${dayShort(day)} $dayOfMonth ${monthShort(month)}" + (year?.let { " $it" } ?: "")

    /** `9:00 AM`, or `09:00` on a 24-hour device. */
    fun clock(hour: Int, minute: Int, use24Hour: Boolean = false): String {
        val mm = minute.toString().padStart(2, '0')
        if (use24Hour) return "${hour.toString().padStart(2, '0')}:$mm"
        val h = if (hour % 12 == 0) 12 else hour % 12
        return "$h:$mm ${if (hour < 12) "AM" else "PM"}"
    }

    /** The hour stepper's value: `9 AM`, or `09` on a 24-hour device. */
    fun hourValue(hour: Int, use24Hour: Boolean = false): String {
        if (use24Hour) return hour.toString().padStart(2, '0')
        val h = if (hour % 12 == 0) 12 else hour % 12
        return "$h ${if (hour < 12) "AM" else "PM"}"
    }

    fun minuteValue(minute: Int) = minute.toString().padStart(2, '0')

    fun dayAndTime(dayPhrase: String, clock: String) = "$dayPhrase at $clock"

    /** `Mon`, `Mon and Thu`, `Mon, Wed and Fri`. */
    fun dayList(names: List<String>): String = when (names.size) {
        0 -> ""
        1 -> names[0]
        else -> names.dropLast(1).joinToString(", ") + " and " + names.last()
    }

    // Status lines
    fun whenFinishedLine() = "When this finishes"
    fun whenLimitLine() = "When your limit resets"
    fun whenLimitAboutLine(phrase: String) = "When your limit resets, about $phrase"
    fun repeatLine(days: String, clock: String) = "$days at $clock"
    fun nextSuffix(phrase: String) = ", next $phrase"
    fun goingNext() = "Going next"
    fun waitingForYou() = "Waiting for you to answer it first"
    fun waitingForLimit() = "Waiting for your limit to reset"
    fun missedItsTime() = "Missed its time. Send it or cancel it?"
    fun stoppedAfter(failures: Int) =
        if (failures <= 0) "Stopped repeating" else "Stopped after $failures failed ${if (failures == 1) "try" else "tries"}"
    fun mayHaveSent() = "May have sent already. Check, then send or cancel."
    fun sessionEnded() = "That session has ended"
    fun couldNotSend() = "Couldn't send it"
    fun onHold() = "On hold"
    fun sentJustNow() = "Sent just now"
    fun sentMinutesAgo(minutes: Int) = "Sent $minutes ${if (minutes == 1) "minute" else "minutes"} ago"
    fun sentAt(clock: String) = "Sent at $clock"
    fun sentOn(dayPhrase: String, clock: String) = "Sent $dayPhrase at $clock"
    fun folderGone() = "That folder is gone"
    fun missedItsTimeStart() = "Missed its time. Start it or cancel it?"
    fun mayHaveStarted() = "May have started already. Check, then start or cancel."
    fun couldNotStart() = "Couldn't start it"
    fun startedJustNow() = "Started just now"
    fun startedMinutesAgo(minutes: Int) = "Started $minutes ${if (minutes == 1) "minute" else "minutes"} ago"
    fun startedAt(clock: String) = "Started at $clock"
    fun startedOn(dayPhrase: String, clock: String) = "Started $dayPhrase at $clock"

    /**
     * A row's second line with where it goes in front: `dashboard, weekdays at 9:00 AM`.
     * The status line's first letter drops to lower case unless it starts with a day or month name.
     */
    fun placeAndWhen(place: String, line: String) = "$place, ${lowerFirst(line)}"

    private fun lowerFirst(line: String): String {
        val first = line.substringBefore(' ')
        val proper = first in SHORT_DAYS || first in LONG_DAYS || first in SHORT_MONTHS
        return if (proper || line.isEmpty()) line else line[0].lowercaseChar() + line.substring(1)
    }

    // Row and detail
    fun open() = "Open"
    fun waitingMessage() = "Waiting message"
    fun messageText() = "Message"
    fun changeWhen() = "Change when"
    fun save() = "Save"
    fun sendNow() = "Send now"
    fun sendIt() = "Send it"
    fun cancelIt() = "Cancel it"
    fun cancelThisMessage() = "Cancel this message?"
    fun keepIt() = "Keep it"
    fun close() = "Close"
    fun startNow() = "Start now"
    fun startIt() = "Start it"
    fun inFolder(folder: String) = "In $folder"
    fun openTheLastOne() = "Open the last one"

    // Everything scheduled
    fun needsYou() = "Needs you"
    fun repeating() = "Repeating"
    fun once() = "Once"
    fun aSession() = "A session"
    fun nothingScheduled() = "Nothing is scheduled."
    fun nothingScheduledHint() = "Hold Send on a message, or Start on a new session, to pick when."
    fun sentSoFar(times: Int) = when (times) {
        1 -> "Sent once so far."
        else -> "Sent $times times so far."
    }
}
