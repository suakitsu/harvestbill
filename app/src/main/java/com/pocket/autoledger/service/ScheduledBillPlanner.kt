package com.pocket.autoledger.service

import com.pocket.autoledger.data.db.ScheduledBillEntity
import com.pocket.autoledger.data.model.ScheduleFrequency
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale

object ScheduledBillPlanner {

    const val RECOVERY_DELAY_MS = 10 * 60_000L
    const val DEFAULT_MAX_CATCH_UP_OCCURRENCES = 31
    const val WEEKDAYS_WORKDAYS_MASK = 0b0011111 // Mon..Fri (1..5)
    const val WEEKDAYS_WEEKEND_MASK = 0b1100000  // Sat..Sun (6..7)
    const val WEEKDAYS_ALL_MASK = 0b1111111      // Mon..Sun (1..7)
    const val MIN_INTERVAL_DAYS = 2
    const val MAX_INTERVAL_DAYS = 365

    private val WEEKDAY_SHORT_NAMES = arrayOf("一", "二", "三", "四", "五", "六", "日")

    /** Normalized recurrence rule. [anchorDate] is only used by INTERVAL to keep a fixed rhythm. */
    data class ScheduleRule(
        val frequency: ScheduleFrequency,
        val weekdaysMask: Int,
        val dayOfMonth: Int,
        val intervalDays: Int,
        val anchorDate: LocalDate?
    )

    fun formatTime(hour: Int, minute: Int): String =
        String.format(Locale.US, "%02d:%02d", hour.coerceIn(0, 23), minute.coerceIn(0, 59))

    fun fingerprint(taskId: Long, date: LocalDate): String =
        "scheduled_${taskId}_${date}"

    fun sanitizeWeekdaysMask(mask: Int): Int =
        (mask and WEEKDAYS_ALL_MASK).takeIf { it != 0 } ?: 1

    fun sanitizeDayOfMonth(day: Int): Int = day.coerceIn(1, 31)

    fun sanitizeIntervalDays(days: Int): Int = days.coerceIn(MIN_INTERVAL_DAYS, MAX_INTERVAL_DAYS)

    fun weekdayBit(isoDayOfWeek: Int): Int = 1 shl (isoDayOfWeek.coerceIn(1, 7) - 1)

    fun isWeekdaySelected(mask: Int, isoDayOfWeek: Int): Boolean =
        (sanitizeWeekdaysMask(mask) and weekdayBit(isoDayOfWeek)) != 0

    fun toggleWeekday(mask: Int, isoDayOfWeek: Int): Int {
        val sanitized = sanitizeWeekdaysMask(mask)
        val toggled = sanitized xor weekdayBit(isoDayOfWeek)
        return if (toggled == 0) sanitized else toggled
    }

    fun parseDateOrNull(raw: String?): LocalDate? {
        val text = raw?.trim().orEmpty()
        if (text.length != 10) return null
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

    fun ruleOf(
        frequency: ScheduleFrequency,
        weekdaysMask: Int = 1,
        dayOfMonth: Int = 1,
        intervalDays: Int = MIN_INTERVAL_DAYS,
        anchorDate: LocalDate? = null
    ) = ScheduleRule(
        frequency = frequency,
        weekdaysMask = sanitizeWeekdaysMask(weekdaysMask),
        dayOfMonth = sanitizeDayOfMonth(dayOfMonth),
        intervalDays = sanitizeIntervalDays(intervalDays),
        anchorDate = anchorDate
    )

    /** Strict parser for execution engine: returns null if persisted frequency is corrupted/unknown. */
    fun ruleOfOrNull(task: ScheduledBillEntity): ScheduleRule? {
        val freq = ScheduleFrequency.fromNameOrNull(task.frequency) ?: return null
        return ruleOf(
            frequency = freq,
            weekdaysMask = task.weekdaysMask,
            dayOfMonth = task.dayOfMonth,
            intervalDays = task.intervalDays,
            anchorDate = parseDateOrNull(task.anchorDate) ?: parseDateOrNull(task.nextTriggerDate)
        )
    }

    fun ruleOf(task: ScheduledBillEntity): ScheduleRule = ruleOf(
        frequency = ScheduleFrequency.fromName(task.frequency),
        weekdaysMask = task.weekdaysMask,
        dayOfMonth = task.dayOfMonth,
        intervalDays = task.intervalDays,
        anchorDate = parseDateOrNull(task.anchorDate) ?: parseDateOrNull(task.nextTriggerDate)
    )

    /** Shared schedule equality check used identically by both Repository save and Editor preview. */
    fun isScheduleChanged(
        old: ScheduledBillEntity,
        frequency: ScheduleFrequency,
        weekdaysMask: Int,
        dayOfMonth: Int,
        intervalDays: Int,
        hour: Int,
        minute: Int
    ): Boolean {
        val oldFreq = ScheduleFrequency.fromNameOrNull(old.frequency)
        if (oldFreq != frequency) return true
        if (old.hour != hour || old.minute != minute) return true
        return when (frequency) {
            ScheduleFrequency.DAILY -> false
            ScheduleFrequency.INTERVAL -> sanitizeIntervalDays(old.intervalDays) != sanitizeIntervalDays(intervalDays)
            ScheduleFrequency.WEEKLY -> sanitizeWeekdaysMask(old.weekdaysMask) != sanitizeWeekdaysMask(weekdaysMask)
            ScheduleFrequency.MONTHLY -> sanitizeDayOfMonth(old.dayOfMonth) != sanitizeDayOfMonth(dayOfMonth)
        }
    }

    fun matchesDate(rule: ScheduleRule, date: LocalDate): Boolean = when (rule.frequency) {
        ScheduleFrequency.DAILY -> true
        ScheduleFrequency.INTERVAL -> {
            val anchor = rule.anchorDate
            if (anchor == null) {
                true
            } else {
                !date.isBefore(anchor) &&
                    ChronoUnit.DAYS.between(anchor, date) % rule.intervalDays == 0L
            }
        }
        ScheduleFrequency.WEEKLY -> (rule.weekdaysMask and weekdayBit(date.dayOfWeek.value)) != 0
        ScheduleFrequency.MONTHLY -> date.dayOfMonth == minOf(rule.dayOfMonth, date.lengthOfMonth())
    }

    fun nextMatchingDateOnOrAfter(rule: ScheduleRule, startDate: LocalDate): LocalDate = when (rule.frequency) {
        ScheduleFrequency.DAILY -> startDate
        ScheduleFrequency.INTERVAL -> {
            val anchor = rule.anchorDate
            when {
                anchor == null -> startDate
                startDate.isBefore(anchor) -> anchor
                else -> {
                    val rem = ChronoUnit.DAYS.between(anchor, startDate) % rule.intervalDays
                    if (rem == 0L) startDate else startDate.plusDays(rule.intervalDays - rem)
                }
            }
        }
        ScheduleFrequency.WEEKLY -> {
            var result = startDate
            for (offset in 0..6) {
                val candidate = startDate.plusDays(offset.toLong())
                if ((rule.weekdaysMask and weekdayBit(candidate.dayOfWeek.value)) != 0) {
                    result = candidate
                    break
                }
            }
            result
        }
        ScheduleFrequency.MONTHLY -> {
            val thisMonthDate = startDate.withDayOfMonth(minOf(rule.dayOfMonth, startDate.lengthOfMonth()))
            if (!thisMonthDate.isBefore(startDate)) {
                thisMonthDate
            } else {
                val nextMonthFirst = startDate.plusMonths(1).withDayOfMonth(1)
                nextMonthFirst.withDayOfMonth(minOf(rule.dayOfMonth, nextMonthFirst.lengthOfMonth()))
            }
        }
    }

    fun nextMatchingDateAfter(rule: ScheduleRule, date: LocalDate): LocalDate {
        if (rule.frequency == ScheduleFrequency.INTERVAL && rule.anchorDate == null) {
            return date.plusDays(rule.intervalDays.toLong())
        }
        return nextMatchingDateOnOrAfter(rule, date.plusDays(1))
    }

    fun nextMatchingDateAfter(task: ScheduledBillEntity, date: LocalDate): LocalDate {
        val rule = ruleOfOrNull(task) ?: return date.plusDays(1)
        return nextMatchingDateAfter(rule, date)
    }

    // Backward-compatible positional helpers
    fun nextMatchingDateOnOrAfter(
        frequency: ScheduleFrequency,
        weekdaysMask: Int,
        dayOfMonth: Int,
        startDate: LocalDate,
        intervalDays: Int = MIN_INTERVAL_DAYS,
        anchorDate: LocalDate? = null
    ): LocalDate = nextMatchingDateOnOrAfter(
        ruleOf(frequency, weekdaysMask, dayOfMonth, intervalDays, anchorDate), startDate
    )

    fun nextMatchingDateAfter(
        frequency: ScheduleFrequency,
        weekdaysMask: Int,
        dayOfMonth: Int,
        date: LocalDate,
        intervalDays: Int = MIN_INTERVAL_DAYS,
        anchorDate: LocalDate? = null
    ): LocalDate = nextMatchingDateAfter(
        ruleOf(frequency, weekdaysMask, dayOfMonth, intervalDays, anchorDate), date
    )

    /**
     * Computes the next calendar date for a newly created, re-enabled, or schedule-edited task.
     * - If lastExecutedDate is valid and == today, advances strictly after today (+intervalDays for anchorless INTERVAL).
     * - If lastExecutedDate > today (device clock rollback anomaly), ignores the future watermark so normal scheduling resumes.
     * - If today matches and HH:mm has already passed: for a brand-new anchorless INTERVAL task, starts rhythm tomorrow;
     *   otherwise advances to next matching cycle date.
     */
    fun computeInitialNextTriggerDate(
        rule: ScheduleRule,
        hour: Int,
        minute: Int,
        now: ZonedDateTime,
        lastExecutedDate: String = ""
    ): LocalDate {
        val today = now.toLocalDate()
        val parsedLast = parseDateOrNull(lastExecutedDate)
        if (parsedLast != null && parsedLast == today) {
            val effectiveRule = if (rule.frequency == ScheduleFrequency.INTERVAL && rule.anchorDate == null) {
                rule.copy(anchorDate = parsedLast)
            } else {
                rule
            }
            return nextMatchingDateAfter(effectiveRule, parsedLast)
        }
        val firstCandidate = nextMatchingDateOnOrAfter(rule, today)
        if (firstCandidate == today) {
            val todayTrigger = triggerDateTime(today, hour, minute, now.zone)
            return if (todayTrigger.isAfter(now)) {
                today
            } else if (rule.frequency == ScheduleFrequency.INTERVAL && rule.anchorDate == null) {
                // Brand-new INTERVAL task whose HH:mm already passed today begins its rhythm tomorrow
                today.plusDays(1)
            } else {
                nextMatchingDateAfter(rule, today)
            }
        }
        return firstCandidate
    }

    fun computeInitialNextTriggerDate(
        frequency: ScheduleFrequency = ScheduleFrequency.DAILY,
        weekdaysMask: Int = 1,
        dayOfMonth: Int = 1,
        hour: Int,
        minute: Int,
        now: ZonedDateTime,
        lastExecutedDate: String = "",
        intervalDays: Int = MIN_INTERVAL_DAYS,
        anchorDate: LocalDate? = null
    ): LocalDate = computeInitialNextTriggerDate(
        rule = ruleOf(frequency, weekdaysMask, dayOfMonth, intervalDays, anchorDate),
        hour = hour,
        minute = minute,
        now = now,
        lastExecutedDate = lastExecutedDate
    )

    /**
     * Recovers a persisted task's cursor if nextTriggerDate was blank/corrupted without drifting forward forever.
     */
    fun recoverPersistedNextTriggerDate(
        task: ScheduledBillEntity,
        rule: ScheduleRule,
        now: ZonedDateTime
    ): LocalDate {
        val today = now.toLocalDate()
        val parsedLast = parseDateOrNull(task.lastExecutedDate)?.takeIf { !it.isAfter(today) }
        if (parsedLast != null) {
            return nextMatchingDateAfter(rule, parsedLast)
        }
        if (rule.frequency == ScheduleFrequency.INTERVAL && rule.anchorDate != null) {
            return nextMatchingDateOnOrAfter(rule, rule.anchorDate)
        }
        if (task.createdAt > 0L) {
            val createdDate = Instant.ofEpochMilli(task.createdAt).atZone(now.zone).toLocalDate()
            if (!createdDate.isAfter(today)) {
                return nextMatchingDateOnOrAfter(rule, createdDate)
            }
        }
        return computeInitialNextTriggerDate(rule, task.hour, task.minute, now, "")
    }

    /**
     * Returns all due dates in ascending chronological order for an enabled scheduled bill up to [now],
     * anchored to the latest already-due calendar day so morning checks before HH:mm never lose a catch-up slot.
     */
    fun collectDueDates(
        task: ScheduledBillEntity,
        now: ZonedDateTime,
        maxCatchUpOccurrences: Int = DEFAULT_MAX_CATCH_UP_OCCURRENCES
    ): List<LocalDate> {
        if (!task.enabled) return emptyList()
        val rule = ruleOfOrNull(task) ?: return emptyList()
        val boundedCap = maxCatchUpOccurrences.coerceIn(1, 366)
        val today = now.toLocalDate()
        val todayTrigger = triggerDateTime(today, task.hour, task.minute, now.zone)
        val latestDueDay = if (todayTrigger.isAfter(now)) today.minusDays(1) else today

        val parsedNext = parseDateOrNull(task.nextTriggerDate)
        // Guard against clock-rollback future watermark: ignore parsedLast strictly > today
        val rawLast = parseDateOrNull(task.lastExecutedDate)
        val effectiveLast = rawLast?.takeIf { !it.isAfter(today) }

        var cursor = parsedNext ?: recoverPersistedNextTriggerDate(task, rule, now)
        cursor = nextMatchingDateOnOrAfter(rule, cursor)
        if (effectiveLast != null && !cursor.isAfter(effectiveLast)) {
            cursor = nextMatchingDateAfter(rule, effectiveLast)
        }

        val earliestAllowed = when (rule.frequency) {
            ScheduleFrequency.DAILY -> latestDueDay.minusDays((boundedCap - 1).toLong())
            ScheduleFrequency.INTERVAL -> latestDueDay.minusDays(
                (rule.intervalDays.toLong() * (boundedCap - 1)).coerceAtMost(3650L)
            )
            ScheduleFrequency.WEEKLY -> latestDueDay.minusDays(90)
            ScheduleFrequency.MONTHLY -> latestDueDay.minusMonths(12)
        }
        if (cursor.isBefore(earliestAllowed)) {
            cursor = nextMatchingDateOnOrAfter(rule, earliestAllowed)
        }

        val due = mutableListOf<LocalDate>()
        while (!cursor.isAfter(latestDueDay) && due.size < boundedCap) {
            val triggerAt = triggerDateTime(cursor, task.hour, task.minute, now.zone)
            if (triggerAt.isAfter(now)) break
            due += cursor
            cursor = nextMatchingDateAfter(rule, cursor)
        }
        return due
    }

    fun firstDueDateOrNull(
        task: ScheduledBillEntity,
        now: ZonedDateTime,
        maxCatchUpOccurrences: Int = DEFAULT_MAX_CATCH_UP_OCCURRENCES
    ): LocalDate? = collectDueDates(task, now, maxCatchUpOccurrences).firstOrNull()

    fun effectiveNextDate(task: ScheduledBillEntity, now: ZonedDateTime): LocalDate? {
        val rule = ruleOfOrNull(task) ?: return null
        val today = now.toLocalDate()
        val parsedNext = parseDateOrNull(task.nextTriggerDate)
            ?: recoverPersistedNextTriggerDate(task, rule, now)
        val aligned = nextMatchingDateOnOrAfter(rule, parsedNext)
        val rawLast = parseDateOrNull(task.lastExecutedDate)
        val effectiveLast = rawLast?.takeIf { !it.isAfter(today) }
        return if (effectiveLast != null && !aligned.isAfter(effectiveLast)) {
            nextMatchingDateAfter(rule, effectiveLast)
        } else {
            aligned
        }
    }

    fun nextTriggerMillis(task: ScheduledBillEntity, now: ZonedDateTime): Long? {
        if (!task.enabled) return null
        val date = effectiveNextDate(task, now) ?: return null
        return triggerDateTime(date, task.hour, task.minute, now.zone).toInstant().toEpochMilli()
    }

    fun earliestNextAlarmMillis(
        tasks: List<ScheduledBillEntity>,
        now: ZonedDateTime,
        failedTaskIds: Set<Long> = emptySet()
    ): Long? {
        val nowMs = now.toInstant().toEpochMilli()
        // A rolled-back task keeps its overdue cursor. Back off just that task so
        // it cannot trigger another wakeup every five seconds or delay other bills.
        return tasks.asSequence().mapNotNull { task ->
            val trigger = nextTriggerMillis(task, now) ?: return@mapNotNull null
            val delay = if (task.id in failedTaskIds) RECOVERY_DELAY_MS else 5_000L
            maxOf(trigger, nowMs + delay)
        }.minOrNull()
    }

    fun formatCycleBadge(
        frequency: ScheduleFrequency,
        weekdaysMask: Int,
        dayOfMonth: Int,
        intervalDays: Int = MIN_INTERVAL_DAYS
    ): String = when (frequency) {
        ScheduleFrequency.DAILY -> "每天"
        ScheduleFrequency.INTERVAL -> "每${sanitizeIntervalDays(intervalDays)}天"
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

    fun formatCycleBadge(task: ScheduledBillEntity): String = formatCycleBadge(
        ScheduleFrequency.fromName(task.frequency), task.weekdaysMask, task.dayOfMonth, task.intervalDays
    )

    fun formatScheduleLabel(
        frequency: ScheduleFrequency,
        weekdaysMask: Int,
        dayOfMonth: Int,
        hour: Int,
        minute: Int,
        intervalDays: Int = MIN_INTERVAL_DAYS
    ): String {
        val time = formatTime(hour, minute)
        val cycle = when (frequency) {
            ScheduleFrequency.DAILY -> "每天"
            ScheduleFrequency.INTERVAL -> "每隔${sanitizeIntervalDays(intervalDays)}天"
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
            minute = task.minute,
            intervalDays = task.intervalDays
        )

    private fun describeDate(effective: LocalDate, today: LocalDate, timeStr: String): String = when {
        effective == today -> "今天 $timeStr"
        effective == today.plusDays(1) -> "明天 $timeStr"
        effective == today.plusDays(2) -> "后天 $timeStr"
        effective.isBefore(today) -> "即将补记（原定 ${effective.monthValue}月${effective.dayOfMonth}日 $timeStr）"
        effective.year != today.year -> "${effective.year}年${effective.monthValue}月${effective.dayOfMonth}日 $timeStr"
        else -> "${effective.monthValue}月${effective.dayOfMonth}日 $timeStr"
    }

    fun describeNextRun(
        frequency: ScheduleFrequency,
        weekdaysMask: Int,
        dayOfMonth: Int,
        hour: Int,
        minute: Int,
        enabled: Boolean,
        nextTriggerDate: String?,
        lastExecutedDate: String = "",
        now: ZonedDateTime = ZonedDateTime.now(),
        intervalDays: Int = MIN_INTERVAL_DAYS,
        anchorDate: LocalDate? = null
    ): String {
        if (!enabled) return "已暂停"
        val today = now.toLocalDate()
        val rule = ruleOf(
            frequency, weekdaysMask, dayOfMonth, intervalDays,
            anchorDate ?: if (frequency == ScheduleFrequency.INTERVAL) parseDateOrNull(nextTriggerDate) else null
        )
        val parsedNext = parseDateOrNull(nextTriggerDate)
            ?: computeInitialNextTriggerDate(rule, hour, minute, now, lastExecutedDate)
        val aligned = nextMatchingDateOnOrAfter(rule, parsedNext)
        val effectiveLast = parseDateOrNull(lastExecutedDate)?.takeIf { !it.isAfter(today) }
        val effective = if (effectiveLast != null && !aligned.isAfter(effectiveLast)) {
            nextMatchingDateAfter(rule, effectiveLast)
        } else {
            aligned
        }
        return describeDate(effective, today, formatTime(hour, minute))
    }

    fun describeNextRun(task: ScheduledBillEntity, now: ZonedDateTime = ZonedDateTime.now()): String {
        if (!task.enabled) return "已暂停"
        val effective = effectiveNextDate(task, now) ?: return "规则异常，请重新编辑"
        return describeDate(effective, now.toLocalDate(), formatTime(task.hour, task.minute))
    }
}
