package com.pocket.autoledger.service

import com.pocket.autoledger.data.db.ScheduledBillEntity
import com.pocket.autoledger.data.model.ScheduleFrequency
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

object ScheduledBillPlanner {

    const val DEFAULT_MAX_CATCH_UP_OCCURRENCES = 31
    const val WEEKDAYS_WORKDAYS_MASK = 0b0011111 // Mon..Fri (1..5)
    const val WEEKDAYS_WEEKEND_MASK = 0b1100000  // Sat..Sun (6..7)
    const val WEEKDAYS_ALL_MASK = 0b1111111      // Mon..Sun (1..7)

    private val WEEKDAY_SHORT_NAMES = arrayOf("一", "二", "三", "四", "五", "六", "日")

    fun formatTime(hour: Int, minute: Int): String =
        String.format(Locale.US, "%02d:%02d", hour.coerceIn(0, 23), minute.coerceIn(0, 59))

    fun fingerprint(taskId: Long, date: LocalDate): String =
        "scheduled_${taskId}_${date}"

    fun sanitizeWeekdaysMask(mask: Int): Int =
        (mask and WEEKDAYS_ALL_MASK).takeIf { it != 0 } ?: 1

    fun sanitizeDayOfMonth(day: Int): Int = day.coerceIn(1, 31)

    fun weekdayBit(isoDayOfWeek: Int): Int = 1 shl (isoDayOfWeek.coerceIn(1, 7) - 1)

    fun isWeekdaySelected(mask: Int, isoDayOfWeek: Int): Boolean =
        (sanitizeWeekdaysMask(mask) and weekdayBit(isoDayOfWeek)) != 0

    fun toggleWeekday(mask: Int, isoDayOfWeek: Int): Int {
        val sanitized = sanitizeWeekdaysMask(mask)
        val bit = weekdayBit(isoDayOfWeek)
        val toggled = sanitized xor bit
        // Always keep at least one weekday selected
        return if (toggled == 0) sanitized else toggled
    }

    fun parseDateOrNull(raw: String?): LocalDate? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        return runCatching { LocalDate.parse(text) }.getOrNull()
    }

    fun triggerDateTime(
        date: LocalDate,
        hour: Int,
        minute: Int,
        zone: ZoneId
    ): ZonedDateTime = ZonedDateTime.of(
        date,
        LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59)),
        zone
    )

    fun matchesDate(
        frequency: ScheduleFrequency,
        weekdaysMask: Int,
        dayOfMonth: Int,
        date: LocalDate
    ): Boolean = when (frequency) {
        ScheduleFrequency.DAILY -> true
        ScheduleFrequency.WEEKLY -> isWeekdaySelected(weekdaysMask, date.dayOfWeek.value)
        ScheduleFrequency.MONTHLY -> {
            val targetDay = minOf(sanitizeDayOfMonth(dayOfMonth), date.lengthOfMonth())
            date.dayOfMonth == targetDay
        }
    }

    fun nextMatchingDateOnOrAfter(
        frequency: ScheduleFrequency,
        weekdaysMask: Int,
        dayOfMonth: Int,
        startDate: LocalDate
    ): LocalDate = when (frequency) {
        ScheduleFrequency.DAILY -> startDate
        ScheduleFrequency.WEEKLY -> {
            val safeMask = sanitizeWeekdaysMask(weekdaysMask)
            var d = startDate
            for (offset in 0..6) {
                val candidate = startDate.plusDays(offset.toLong())
                if ((safeMask and weekdayBit(candidate.dayOfWeek.value)) != 0) {
                    d = candidate
                    break
                }
            }
            d
        }
        ScheduleFrequency.MONTHLY -> {
            val clamped = sanitizeDayOfMonth(dayOfMonth)
            val thisMonthDate = startDate.withDayOfMonth(minOf(clamped, startDate.lengthOfMonth()))
            if (!thisMonthDate.isBefore(startDate)) {
                thisMonthDate
            } else {
                val nextMonthFirst = startDate.plusMonths(1).withDayOfMonth(1)
                nextMonthFirst.withDayOfMonth(minOf(clamped, nextMonthFirst.lengthOfMonth()))
            }
        }
    }

    fun nextMatchingDateAfter(
        frequency: ScheduleFrequency,
        weekdaysMask: Int,
        dayOfMonth: Int,
        date: LocalDate
    ): LocalDate = nextMatchingDateOnOrAfter(frequency, weekdaysMask, dayOfMonth, date.plusDays(1))

    /**
     * Computes the next calendar date a newly created, re-enabled, or schedule-edited task should run:
     * - If already executed today (or later), schedules the next matching occurrence strictly after lastExecutedDate.
     * - Otherwise finds the first matching date >= today; if it is today and HH:mm has already passed, advances to the next matching date.
     */
    fun computeInitialNextTriggerDate(
        frequency: ScheduleFrequency = ScheduleFrequency.DAILY,
        weekdaysMask: Int = 1,
        dayOfMonth: Int = 1,
        hour: Int,
        minute: Int,
        now: ZonedDateTime,
        lastExecutedDate: String = ""
    ): LocalDate {
        val today = now.toLocalDate()
        val parsedLast = parseDateOrNull(lastExecutedDate)
        if (parsedLast != null && !parsedLast.isBefore(today)) {
            return nextMatchingDateAfter(frequency, weekdaysMask, dayOfMonth, parsedLast)
        }
        val firstCandidate = nextMatchingDateOnOrAfter(frequency, weekdaysMask, dayOfMonth, today)
        if (firstCandidate == today) {
            val todayTrigger = triggerDateTime(today, hour, minute, now.zone)
            return if (todayTrigger.isAfter(now)) {
                today
            } else {
                nextMatchingDateAfter(frequency, weekdaysMask, dayOfMonth, today)
            }
        }
        return firstCandidate
    }

    /**
     * Returns all due dates in ascending chronological order for an enabled scheduled bill up to [now],
     * bounded by [maxCatchUpOccurrences] and a cycle-aware lookback window to protect against clock jumps.
     */
    fun collectDueDates(
        task: ScheduledBillEntity,
        now: ZonedDateTime,
        maxCatchUpOccurrences: Int = DEFAULT_MAX_CATCH_UP_OCCURRENCES
    ): List<LocalDate> {
        if (!task.enabled) return emptyList()
        val freq = ScheduleFrequency.fromName(task.frequency)
        val safeMask = sanitizeWeekdaysMask(task.weekdaysMask)
        val safeDay = sanitizeDayOfMonth(task.dayOfMonth)
        val boundedCap = maxCatchUpOccurrences.coerceIn(1, 366)
        val today = now.toLocalDate()
        val parsedNext = parseDateOrNull(task.nextTriggerDate)
        val parsedLast = parseDateOrNull(task.lastExecutedDate)

        var cursor = parsedNext
            ?: computeInitialNextTriggerDate(freq, safeMask, safeDay, task.hour, task.minute, now, task.lastExecutedDate)
        cursor = nextMatchingDateOnOrAfter(freq, safeMask, safeDay, cursor)
        if (parsedLast != null && !cursor.isAfter(parsedLast)) {
            cursor = nextMatchingDateAfter(freq, safeMask, safeDay, parsedLast)
        }

        val earliestAllowed = when (freq) {
            ScheduleFrequency.DAILY -> today.minusDays((boundedCap - 1).toLong())
            ScheduleFrequency.WEEKLY -> today.minusDays(90)
            ScheduleFrequency.MONTHLY -> today.minusMonths(12)
        }
        if (cursor.isBefore(earliestAllowed)) {
            cursor = nextMatchingDateOnOrAfter(freq, safeMask, safeDay, earliestAllowed)
        }

        val due = mutableListOf<LocalDate>()
        while (!cursor.isAfter(today) && due.size < boundedCap) {
            val triggerAt = triggerDateTime(cursor, task.hour, task.minute, now.zone)
            if (triggerAt.isAfter(now)) break
            due += cursor
            cursor = nextMatchingDateAfter(freq, safeMask, safeDay, cursor)
        }
        return due
    }

    fun effectiveNextDate(task: ScheduledBillEntity, now: ZonedDateTime): LocalDate {
        val freq = ScheduleFrequency.fromName(task.frequency)
        val safeMask = sanitizeWeekdaysMask(task.weekdaysMask)
        val safeDay = sanitizeDayOfMonth(task.dayOfMonth)
        val parsedNext = parseDateOrNull(task.nextTriggerDate)
            ?: computeInitialNextTriggerDate(freq, safeMask, safeDay, task.hour, task.minute, now, task.lastExecutedDate)
        val aligned = nextMatchingDateOnOrAfter(freq, safeMask, safeDay, parsedNext)
        val parsedLast = parseDateOrNull(task.lastExecutedDate)
        return if (parsedLast != null && !aligned.isAfter(parsedLast)) {
            nextMatchingDateAfter(freq, safeMask, safeDay, parsedLast)
        } else {
            aligned
        }
    }

    fun nextTriggerMillis(task: ScheduledBillEntity, now: ZonedDateTime): Long? {
        if (!task.enabled) return null
        val date = effectiveNextDate(task, now)
        return triggerDateTime(date, task.hour, task.minute, now.zone).toInstant().toEpochMilli()
    }

    fun earliestNextAlarmMillis(tasks: List<ScheduledBillEntity>, now: ZonedDateTime): Long? {
        val minTrigger = tasks.mapNotNull { nextTriggerMillis(it, now) }.minOrNull() ?: return null
        val minFloor = now.toInstant().toEpochMilli() + 5_000L
        return maxOf(minTrigger, minFloor)
    }

    fun formatCycleBadge(
        frequency: ScheduleFrequency,
        weekdaysMask: Int,
        dayOfMonth: Int
    ): String = when (frequency) {
        ScheduleFrequency.DAILY -> "每天"
        ScheduleFrequency.WEEKLY -> {
            val safeMask = sanitizeWeekdaysMask(weekdaysMask)
            when (safeMask) {
                WEEKDAYS_ALL_MASK -> "每天"
                WEEKDAYS_WORKDAYS_MASK -> "工作日"
                WEEKDAYS_WEEKEND_MASK -> "每周末"
                else -> {
                    val selected = (1..7).filter { (safeMask and weekdayBit(it)) != 0 }
                    if (selected.size <= 3) {
                        "周" + selected.joinToString("、") { WEEKDAY_SHORT_NAMES[it - 1] }
                    } else {
                        "每周${selected.size}天"
                    }
                }
            }
        }
        ScheduleFrequency.MONTHLY -> "每月${sanitizeDayOfMonth(dayOfMonth)}日"
    }

    fun formatScheduleLabel(
        frequency: ScheduleFrequency,
        weekdaysMask: Int,
        dayOfMonth: Int,
        hour: Int,
        minute: Int
    ): String {
        val time = formatTime(hour, minute)
        val cycle = when (frequency) {
            ScheduleFrequency.DAILY -> "每天"
            ScheduleFrequency.WEEKLY -> {
                val safeMask = sanitizeWeekdaysMask(weekdaysMask)
                when (safeMask) {
                    WEEKDAYS_ALL_MASK -> "每天"
                    WEEKDAYS_WORKDAYS_MASK -> "工作日（周一至周五）"
                    WEEKDAYS_WEEKEND_MASK -> "每周末"
                    else -> {
                        val selected = (1..7).filter { (safeMask and weekdayBit(it)) != 0 }
                        "每周" + selected.joinToString("、") { WEEKDAY_SHORT_NAMES[it - 1] }
                    }
                }
            }
            ScheduleFrequency.MONTHLY -> "每月${sanitizeDayOfMonth(dayOfMonth)}日"
        }
        return "$cycle $time"
    }

    fun formatScheduleLabel(task: ScheduledBillEntity): String =
        formatScheduleLabel(
            frequency = ScheduleFrequency.fromName(task.frequency),
            weekdaysMask = task.weekdaysMask,
            dayOfMonth = task.dayOfMonth,
            hour = task.hour,
            minute = task.minute
        )

    fun describeNextRun(
        frequency: ScheduleFrequency,
        weekdaysMask: Int,
        dayOfMonth: Int,
        hour: Int,
        minute: Int,
        enabled: Boolean,
        nextTriggerDate: String?,
        lastExecutedDate: String = "",
        now: ZonedDateTime = ZonedDateTime.now()
    ): String {
        if (!enabled) return "已暂停"
        val safeMask = sanitizeWeekdaysMask(weekdaysMask)
        val safeDay = sanitizeDayOfMonth(dayOfMonth)
        val parsedNext = parseDateOrNull(nextTriggerDate)
            ?: computeInitialNextTriggerDate(frequency, safeMask, safeDay, hour, minute, now, lastExecutedDate)
        val aligned = nextMatchingDateOnOrAfter(frequency, safeMask, safeDay, parsedNext)
        val parsedLast = parseDateOrNull(lastExecutedDate)
        val effective = if (parsedLast != null && !aligned.isAfter(parsedLast)) {
            nextMatchingDateAfter(frequency, safeMask, safeDay, parsedLast)
        } else {
            aligned
        }
        val today = now.toLocalDate()
        val timeStr = formatTime(hour, minute)
        return when {
            effective == today -> "今天 $timeStr"
            effective == today.plusDays(1) -> "明天 $timeStr"
            effective.isBefore(today) -> "即将补记（原定 ${effective.monthValue}月${effective.dayOfMonth}日 $timeStr）"
            effective.year != today.year -> "${effective.year}年${effective.monthValue}月${effective.dayOfMonth}日 $timeStr"
            else -> "${effective.monthValue}月${effective.dayOfMonth}日 $timeStr"
        }
    }

    fun describeNextRun(task: ScheduledBillEntity, now: ZonedDateTime = ZonedDateTime.now()): String =
        describeNextRun(
            frequency = ScheduleFrequency.fromName(task.frequency),
            weekdaysMask = task.weekdaysMask,
            dayOfMonth = task.dayOfMonth,
            hour = task.hour,
            minute = task.minute,
            enabled = task.enabled,
            nextTriggerDate = task.nextTriggerDate,
            lastExecutedDate = task.lastExecutedDate,
            now = now
        )
}
