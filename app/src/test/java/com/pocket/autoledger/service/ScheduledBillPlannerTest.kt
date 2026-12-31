package com.pocket.autoledger.service

import com.pocket.autoledger.data.db.ScheduledBillEntity
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.ScheduleFrequency
import com.pocket.autoledger.data.model.TransactionType
import com.pocket.autoledger.ui.components.parseStrictIntervalDays
import com.pocket.autoledger.ui.components.parseStrictScheduledAmountCents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduledBillPlannerTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun sampleTask(
        id: Long = 1L,
        title: String = "转入支付宝小荷包",
        frequency: ScheduleFrequency = ScheduleFrequency.DAILY,
        weekdaysMask: Int = 1,
        dayOfMonth: Int = 1,
        intervalDays: Int = 2,
        anchorDate: String = "",
        hour: Int = 8,
        minute: Int = 0,
        enabled: Boolean = true,
        nextTriggerDate: String = "2026-12-12",
        lastExecutedDate: String = ""
    ) = ScheduledBillEntity(
        id = id,
        title = title,
        amountCents = 2000L,
        type = TransactionType.TRANSFER.name,
        categoryId = 1L,
        categoryName = "转账划转",
        paymentChannel = PaymentChannel.ALIPAY.name,
        note = "定时定投",
        frequency = frequency.name,
        weekdaysMask = weekdaysMask,
        dayOfMonth = dayOfMonth,
        intervalDays = intervalDays,
        anchorDate = anchorDate,
        hour = hour,
        minute = minute,
        enabled = enabled,
        nextTriggerDate = nextTriggerDate,
        lastExecutedDate = lastExecutedDate
    )

    @Test
    fun daily_initialNextTriggerDate_schedulesTodayWhenFutureAndTomorrowWhenPast() {
        val now = ZonedDateTime.of(2026, 12, 12, 10, 0, 0, 0, zone)

        assertEquals(
            LocalDate.of(2026, 12, 13),
            ScheduledBillPlanner.computeInitialNextTriggerDate(hour = 8, minute = 0, now = now)
        )
        assertEquals(
            LocalDate.of(2026, 12, 13),
            ScheduledBillPlanner.computeInitialNextTriggerDate(hour = 10, minute = 0, now = now)
        )
        assertEquals(
            LocalDate.of(2026, 12, 12),
            ScheduledBillPlanner.computeInitialNextTriggerDate(hour = 10, minute = 1, now = now)
        )
        assertEquals(
            LocalDate.of(2026, 12, 12),
            ScheduledBillPlanner.computeInitialNextTriggerDate(hour = 22, minute = 30, now = now)
        )
    }

    @Test
    fun daily_neverDoubleSchedulesWhenAlreadyExecutedToday() {
        val now = ZonedDateTime.of(2026, 12, 12, 9, 0, 0, 0, zone)
        assertEquals(
            LocalDate.of(2026, 12, 13),
            ScheduledBillPlanner.computeInitialNextTriggerDate(
                hour = 22,
                minute = 0,
                now = now,
                lastExecutedDate = "2026-12-12"
            )
        )
    }

    @Test
    fun daily_collectDueDates_firesOnExactMinuteAndCatchesUpMissedDays() {
        val task = sampleTask(
            hour = 8,
            minute = 0,
            nextTriggerDate = "2026-12-10",
            lastExecutedDate = "2026-12-09"
        )
        val exactNow = ZonedDateTime.of(2026, 12, 12, 8, 0, 0, 0, zone)
        assertEquals(
            listOf(
                LocalDate.of(2026, 12, 10),
                LocalDate.of(2026, 12, 11),
                LocalDate.of(2026, 12, 12)
            ),
            ScheduledBillPlanner.collectDueDates(task, exactNow)
        )

        val morningNow = ZonedDateTime.of(2026, 12, 12, 7, 30, 0, 0, zone)
        assertEquals(
            listOf(
                LocalDate.of(2026, 12, 10),
                LocalDate.of(2026, 12, 11)
            ),
            ScheduledBillPlanner.collectDueDates(task, morningNow)
        )
    }

    @Test
    fun daily_collectDueDates_respectsDisabledLastExecutedAndCap() {
        val now = ZonedDateTime.of(2026, 12, 12, 12, 0, 0, 0, zone)
        assertTrue(ScheduledBillPlanner.collectDueDates(sampleTask(enabled = false), now).isEmpty())

        val alreadyRan = sampleTask(nextTriggerDate = "2026-12-10", lastExecutedDate = "2026-12-12")
        assertTrue(ScheduledBillPlanner.collectDueDates(alreadyRan, now).isEmpty())

        val ancientTask = sampleTask(nextTriggerDate = "2024-01-01", lastExecutedDate = "")
        val due = ScheduledBillPlanner.collectDueDates(ancientTask, now)
        assertEquals(ScheduledBillPlanner.DEFAULT_MAX_CATCH_UP_OCCURRENCES, due.size)
        assertEquals(LocalDate.of(2026, 12, 12), due.last())
        assertEquals(LocalDate.of(2026, 11, 12), due.first())
    }

    @Test
    fun weekly_workdaysAndMultiWeekday_schedulesAndSkipsNonMatchingDays() {
        // 2026-12-12 is Saturday (ISO dayOfWeek = 6)
        val satMorning = ZonedDateTime.of(2026, 12, 12, 7, 0, 0, 0, zone)
        val workdays = ScheduledBillPlanner.WEEKDAYS_WORKDAYS_MASK

        // Next workday from Saturday 2026-12-12 is Monday 2026-12-14
        assertEquals(
            LocalDate.of(2026, 12, 14),
            ScheduledBillPlanner.computeInitialNextTriggerDate(
                frequency = ScheduleFrequency.WEEKLY,
                weekdaysMask = workdays,
                hour = 8,
                minute = 30,
                now = satMorning
            )
        )

        // Catch-up from Thu 2026-12-10 through Tue 2026-12-15 09:00 must include Thu, Fri, Mon, Tue and skip Sat/Sun
        val task = sampleTask(
            frequency = ScheduleFrequency.WEEKLY,
            weekdaysMask = workdays,
            hour = 8,
            minute = 30,
            nextTriggerDate = "2026-12-10"
        )
        val tueMorning = ZonedDateTime.of(2026, 12, 15, 9, 0, 0, 0, zone)
        assertEquals(
            listOf(
                LocalDate.of(2026, 12, 10),
                LocalDate.of(2026, 12, 11),
                LocalDate.of(2026, 12, 14),
                LocalDate.of(2026, 12, 15)
            ),
            ScheduledBillPlanner.collectDueDates(task, tueMorning)
        )

        // Toggling off the only selected weekday keeps it selected
        val monOnly = ScheduledBillPlanner.weekdayBit(1)
        assertEquals(monOnly, ScheduledBillPlanner.toggleWeekday(monOnly, 1))
    }

    @Test
    fun monthly_clamps31stOnShortMonthsAndLeapYearFebruary() {
        // Non-leap year 2026: Jan 31 -> Feb 28 -> Mar 31 -> Apr 30
        val task2026 = sampleTask(
            frequency = ScheduleFrequency.MONTHLY,
            dayOfMonth = 31,
            hour = 9,
            minute = 0,
            nextTriggerDate = "2026-01-31"
        )
        val may2026 = ZonedDateTime.of(2026, 5, 1, 10, 0, 0, 0, zone)
        assertEquals(
            listOf(
                LocalDate.of(2026, 1, 31),
                LocalDate.of(2026, 2, 28),
                LocalDate.of(2026, 3, 31),
                LocalDate.of(2026, 4, 30)
            ),
            ScheduledBillPlanner.collectDueDates(task2026, may2026)
        )

        // Leap year 2028: after Jan 31, next monthly trigger for dayOfMonth=31 is Feb 29, 2028
        assertEquals(
            LocalDate.of(2028, 2, 29),
            ScheduledBillPlanner.nextMatchingDateAfter(
                frequency = ScheduleFrequency.MONTHLY,
                weekdaysMask = 1,
                dayOfMonth = 31,
                date = LocalDate.of(2028, 1, 31)
            )
        )

        // On 2026-12-15 10:00, a monthly 15th at 09:00 has passed -> next is 2027-01-15
        val dec15Late = ZonedDateTime.of(2026, 12, 15, 10, 0, 0, 0, zone)
        assertEquals(
            LocalDate.of(2027, 1, 15),
            ScheduledBillPlanner.computeInitialNextTriggerDate(
                frequency = ScheduleFrequency.MONTHLY,
                dayOfMonth = 15,
                hour = 9,
                minute = 0,
                now = dec15Late
            )
        )
    }

    @Test
    fun earliestNextAlarmMillis_picksEarliestAcrossMixedFrequenciesAndIgnoresDisabled() {
        val now = ZonedDateTime.of(2026, 12, 12, 7, 0, 0, 0, zone)
        val monthlyTask = sampleTask(id = 1, frequency = ScheduleFrequency.MONTHLY, dayOfMonth = 15, hour = 9, minute = 0, nextTriggerDate = "2026-12-15")
        val dailyTask = sampleTask(id = 2, frequency = ScheduleFrequency.DAILY, hour = 8, minute = 0, nextTriggerDate = "2026-12-12")
        val disabledTask = sampleTask(id = 3, frequency = ScheduleFrequency.DAILY, hour = 7, minute = 15, nextTriggerDate = "2026-12-12", enabled = false)
        val weeklyTask = sampleTask(id = 4, frequency = ScheduleFrequency.WEEKLY, weekdaysMask = ScheduledBillPlanner.WEEKDAYS_WEEKEND_MASK, hour = 8, minute = 0, nextTriggerDate = "2026-12-12")

        val expected = ScheduledBillPlanner.triggerDateTime(LocalDate.of(2026, 12, 12), 8, 0, zone)
            .toInstant().toEpochMilli()
        assertEquals(
            expected,
            ScheduledBillPlanner.earliestNextAlarmMillis(listOf(monthlyTask, dailyTask, disabledTask, weeklyTask), now)
        )
        assertNull(ScheduledBillPlanner.earliestNextAlarmMillis(listOf(disabledTask), now))
    }

    @Test
    fun failedOverdueTaskBacksOffWithoutDelayingHealthyTasks() {
        val now = ZonedDateTime.of(2026, 12, 12, 8, 1, 0, 0, zone)
        val overdue = sampleTask(id = 1, hour = 8, nextTriggerDate = "2026-12-12")
        val healthy = sampleTask(id = 2, hour = 8, minute = 3, nextTriggerDate = "2026-12-12")
        val failed = setOf(overdue.id)
        assertEquals(now.plusMinutes(10).toInstant().toEpochMilli(),
            ScheduledBillPlanner.earliestNextAlarmMillis(listOf(overdue), now, failed))
        assertEquals(now.plusMinutes(2).toInstant().toEpochMilli(),
            ScheduledBillPlanner.earliestNextAlarmMillis(listOf(overdue, healthy), now, failed))
        assertEquals(now.plusSeconds(5).toInstant().toEpochMilli(),
            ScheduledBillPlanner.earliestNextAlarmMillis(listOf(overdue), now))
        assertNull(ScheduledBillPlanner.earliestNextAlarmMillis(listOf(overdue.copy(enabled = false)), now, failed))
    }

    @Test
    fun labelsAndFingerprints_formatCleanlyAcrossCyclesAndYearBoundary() {
        val d1 = LocalDate.of(2026, 12, 12)
        val d2 = LocalDate.of(2026, 12, 13)
        assertEquals("scheduled_1_2026-12-12", ScheduledBillPlanner.fingerprint(1L, d1))
        assertNotEquals(ScheduledBillPlanner.fingerprint(1L, d1), ScheduledBillPlanner.fingerprint(2L, d1))
        assertNotEquals(ScheduledBillPlanner.fingerprint(1L, d1), ScheduledBillPlanner.fingerprint(1L, d2))

        assertEquals("每天", ScheduledBillPlanner.formatCycleBadge(ScheduleFrequency.DAILY, 1, 1))
        assertEquals("工作日", ScheduledBillPlanner.formatCycleBadge(ScheduleFrequency.WEEKLY, ScheduledBillPlanner.WEEKDAYS_WORKDAYS_MASK, 1))
        assertEquals(
            "周一、三、五",
            ScheduledBillPlanner.formatCycleBadge(
                ScheduleFrequency.WEEKLY,
                ScheduledBillPlanner.weekdayBit(1) or ScheduledBillPlanner.weekdayBit(3) or ScheduledBillPlanner.weekdayBit(5),
                1
            )
        )
        assertEquals("每月15日", ScheduledBillPlanner.formatCycleBadge(ScheduleFrequency.MONTHLY, 1, 15))
        assertEquals("每月15日 09:00", ScheduledBillPlanner.formatScheduleLabel(ScheduleFrequency.MONTHLY, 1, 15, 9, 0))

        val now = ZonedDateTime.of(2026, 12, 20, 9, 0, 0, 0, zone)
        assertEquals(
            "2027年1月1日 09:00",
            ScheduledBillPlanner.describeNextRun(
                sampleTask(frequency = ScheduleFrequency.MONTHLY, dayOfMonth = 1, hour = 9, minute = 0, nextTriggerDate = "2027-01-01"),
                now
            )
        )
        assertEquals("已暂停", ScheduledBillPlanner.describeNextRun(sampleTask(enabled = false), now))
    }

    @Test
    fun interval_preservesFixedRhythmAcrossCatchUpPauseAndLabels() {
        // Anchor on 2026-12-01, every 3 days: 12-01, 12-04, 12-07, 12-10, 12-13
        val task = sampleTask(
            frequency = ScheduleFrequency.INTERVAL,
            intervalDays = 3,
            anchorDate = "2026-12-01",
            hour = 9,
            minute = 0,
            nextTriggerDate = "2026-12-04",
            lastExecutedDate = "2026-12-01"
        )
        val dec12Noon = ZonedDateTime.of(2026, 12, 12, 12, 0, 0, 0, zone)
        assertEquals(
            listOf(
                LocalDate.of(2026, 12, 4),
                LocalDate.of(2026, 12, 7),
                LocalDate.of(2026, 12, 10)
            ),
            ScheduledBillPlanner.collectDueDates(task, dec12Noon)
        )

        // Next occurrence strictly after 2026-12-10 is 2026-12-13
        assertEquals(
            LocalDate.of(2026, 12, 13),
            ScheduledBillPlanner.nextMatchingDateAfter(task, LocalDate.of(2026, 12, 10))
        )

        // Re-enabling on 2026-12-11 keeps anchor rhythm -> next is 2026-12-13 (not 12-11)
        val dec11Noon = ZonedDateTime.of(2026, 12, 11, 12, 0, 0, 0, zone)
        assertEquals(
            LocalDate.of(2026, 12, 13),
            ScheduledBillPlanner.computeInitialNextTriggerDate(
                rule = ScheduledBillPlanner.ruleOf(task),
                hour = 9,
                minute = 0,
                now = dec11Noon
            )
        )

        // Badges, labels and "后天" description
        assertEquals("每3天", ScheduledBillPlanner.formatCycleBadge(task))
        assertEquals("每隔3天 09:00", ScheduledBillPlanner.formatScheduleLabel(task))
        val upcomingTask = task.copy(nextTriggerDate = "2026-12-13", lastExecutedDate = "2026-12-10")
        assertEquals("后天 09:00", ScheduledBillPlanner.describeNextRun(upcomingTask, dec11Noon))

        // Regression: editing time of an INTERVAL(3) task that already ran today must jump +3 days, not +1 day
        val dec13Noon = ZonedDateTime.of(2026, 12, 13, 12, 0, 0, 0, zone)
        assertEquals(
            LocalDate.of(2026, 12, 16),
            ScheduledBillPlanner.computeInitialNextTriggerDate(
                frequency = ScheduleFrequency.INTERVAL,
                hour = 10,
                minute = 0,
                now = dec13Noon,
                lastExecutedDate = "2026-12-13",
                intervalDays = 3,
                anchorDate = null
            )
        )
    }

    @Test
    fun astraRegressions_catchUpWindowBeforeTriggerTimeAndCapOne() {
        // P1-04: Daily 20:00 task checked on Feb 1 10:00 (before 20:00) must return all 31 past due days (Jan 1..Jan 31)
        val task = sampleTask(
            frequency = ScheduleFrequency.DAILY,
            hour = 20,
            minute = 0,
            nextTriggerDate = "2026-01-01",
            lastExecutedDate = ""
        )
        val feb1Morning = ZonedDateTime.of(2026, 2, 1, 10, 0, 0, 0, zone)
        val due31 = ScheduledBillPlanner.collectDueDates(task, feb1Morning, maxCatchUpOccurrences = 31)
        assertEquals(31, due31.size)
        assertEquals(LocalDate.of(2026, 1, 1), due31.first())
        assertEquals(LocalDate.of(2026, 1, 31), due31.last())

        // maxCatchUp = 1 before today's trigger must still return yesterday (not empty!)
        val yesterdayDue = sampleTask(hour = 20, minute = 0, nextTriggerDate = "2026-01-31")
        assertEquals(
            listOf(LocalDate.of(2026, 1, 31)),
            ScheduledBillPlanner.collectDueDates(yesterdayDue, feb1Morning, maxCatchUpOccurrences = 1)
        )
    }

    @Test
    fun astraRegressions_unknownFrequencyClockRollbackInvalidCursorAndAnchorlessNext() {
        val now = ZonedDateTime.of(2026, 3, 20, 9, 0, 0, 0, zone)

        // P1-06: Unknown corrupted frequency string must NEVER silently degrade to DAILY
        val corruptedFreq = sampleTask(nextTriggerDate = "2026-03-15", hour = 8, minute = 0)
            .copy(frequency = "YEARLY_UNKNOWN")
        assertTrue(ScheduledBillPlanner.collectDueDates(corruptedFreq, now).isEmpty())
        assertNull(ScheduledBillPlanner.nextTriggerMillis(corruptedFreq, now))
        // Case-insensitive valid "monthly" is normalized cleanly to MONTHLY (1 day, NOT 6 daily entries!)
        val lowercaseMonthly = sampleTask(dayOfMonth = 15, nextTriggerDate = "2026-03-15", hour = 8, minute = 0)
            .copy(frequency = "monthly")
        assertEquals(listOf(LocalDate.of(2026, 3, 15)), ScheduledBillPlanner.collectDueDates(lowercaseMonthly, now))

        // P1-03: Clock rollback leaving a future lastExecutedDate must NOT block today's execution
        val clockRollback = sampleTask(
            frequency = ScheduleFrequency.DAILY,
            hour = 8,
            minute = 0,
            nextTriggerDate = "2026-03-20",
            lastExecutedDate = "2026-04-01"
        )
        assertEquals(listOf(LocalDate.of(2026, 3, 20)), ScheduledBillPlanner.collectDueDates(clockRollback, now))

        // P1-05: Blank/invalid nextTriggerDate with valid lastExecutedDate recovers without drifting forever
        val blankNext = sampleTask(
            frequency = ScheduleFrequency.DAILY,
            hour = 8,
            minute = 0,
            nextTriggerDate = "",
            lastExecutedDate = "2026-03-18"
        )
        assertEquals(
            listOf(LocalDate.of(2026, 3, 19), LocalDate.of(2026, 3, 20)),
            ScheduledBillPlanner.collectDueDates(blankNext, now)
        )

        // P2-05: Public nextMatchingDateAfter for anchorless INTERVAL advances by +intervalDays
        assertEquals(
            LocalDate.of(2026, 3, 8),
            ScheduledBillPlanner.nextMatchingDateAfter(
                frequency = ScheduleFrequency.INTERVAL,
                weekdaysMask = 1,
                dayOfMonth = 1,
                date = LocalDate.of(2026, 3, 1),
                intervalDays = 7,
                anchorDate = null
            )
        )
    }

    @Test
    fun astraRegressions_isScheduleChangedAndStrictUiInputParsers() {
        // R-07 & P2-01: Irrelevant fields must NOT trigger scheduleChanged; active fields MUST
        val intervalTask = sampleTask(
            frequency = ScheduleFrequency.INTERVAL,
            intervalDays = 3,
            weekdaysMask = 1,
            dayOfMonth = 1,
            hour = 9,
            minute = 0
        )
        assertFalse(
            ScheduledBillPlanner.isScheduleChanged(
                old = intervalTask,
                frequency = ScheduleFrequency.INTERVAL,
                weekdaysMask = 64,
                dayOfMonth = 28,
                intervalDays = 3,
                hour = 9,
                minute = 0
            )
        )
        assertTrue(
            ScheduledBillPlanner.isScheduleChanged(
                old = intervalTask,
                frequency = ScheduleFrequency.INTERVAL,
                weekdaysMask = 1,
                dayOfMonth = 1,
                intervalDays = 5,
                hour = 9,
                minute = 0
            )
        )

        val weeklyTask = sampleTask(frequency = ScheduleFrequency.WEEKLY, weekdaysMask = 1, hour = 8, minute = 0)
        assertTrue(
            ScheduledBillPlanner.isScheduleChanged(
                old = weeklyTask,
                frequency = ScheduleFrequency.WEEKLY,
                weekdaysMask = ScheduledBillPlanner.weekdayBit(5),
                dayOfMonth = 1,
                intervalDays = 2,
                hour = 8,
                minute = 0
            )
        )

        // UI P1-01: Strict amount parser rejects commas/operators/signs instead of concatenating digits
        assertNull(parseStrictScheduledAmountCents("12,50"))
        assertNull(parseStrictScheduledAmountCents("10+20"))
        assertNull(parseStrictScheduledAmountCents("-100"))
        assertNull(parseStrictScheduledAmountCents("12元5角"))
        assertNull(parseStrictScheduledAmountCents("1e3"))
        assertNull(parseStrictScheduledAmountCents("0"))
        assertEquals(1250L, parseStrictScheduledAmountCents("12.50"))
        assertEquals(200000L, parseStrictScheduledAmountCents("2000"))

        // UI P1-02 & P1-03: Strict interval parser enforces 2..365 with zero silent truncation
        assertNull(parseStrictIntervalDays("1"))
        assertNull(parseStrictIntervalDays("0"))
        assertNull(parseStrictIntervalDays("366"))
        assertNull(parseStrictIntervalDays("3650"))
        assertNull(parseStrictIntervalDays("3.5"))
        assertNull(parseStrictIntervalDays("-30"))
        assertEquals(2, parseStrictIntervalDays("2"))
        assertEquals(365, parseStrictIntervalDays("365"))
    }
}
