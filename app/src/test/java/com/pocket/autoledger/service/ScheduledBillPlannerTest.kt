package com.pocket.autoledger.service

import com.pocket.autoledger.data.db.ScheduledBillEntity
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.ScheduleFrequency
import com.pocket.autoledger.data.model.TransactionType
import org.junit.Assert.assertEquals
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
}
