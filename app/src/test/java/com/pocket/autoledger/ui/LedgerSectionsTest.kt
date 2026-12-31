package com.pocket.autoledger.ui

import com.pocket.autoledger.data.db.TransactionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

class LedgerSectionsTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val beforeMidnight = Instant.parse("2026-04-01T15:59:59Z").toEpochMilli()
    private val expense = TransactionEntity(
        id = 1, amountCents = 1200L, type = "EXPENSE", categoryId = 1,
        categoryName = "餐饮", merchant = "早餐店", paymentChannel = "WECHAT",
        timestamp = beforeMidnight, captureSource = "MANUAL"
    )
    private val pinned = expense.copy(id = 2, isPinned = true, amountCents = 50L)
    private val income = expense.copy(id = 3, type = "INCOME", amountCents = 500L)
    private val nextDay = expense.copy(id = 4, timestamp = beforeMidnight + 1000L)
    private val month = MonthSnapshot(
        YearMonth.of(2026, 4), listOf(pinned, nextDay, income, expense), MonthlySummary()
    )

    @Test fun pinnedRowsCountOnceAndDoNotReorderDays() {
        val sections = groupLedgerEntries(month, null, BillTypeFilter.EXPENSE, zone)
        assertEquals(listOf(pinned), sections.pinned)
        assertEquals(listOf(listOf(nextDay), listOf(expense)), sections.days.map { it.entries })
        assertTrue(sections.days.first().label.startsWith("2026年04月02日"))
        assertEquals("支 ¥12.50 · 收 ¥5.00", sections.days.last().subtotal)
    }

    @Test fun searchTotalsOnlyIncludeVisibleMatches() {
        val sections = groupLedgerEntries(month, listOf(income, expense), BillTypeFilter.EXPENSE, zone)
        assertEquals("支 ¥12.00", sections.days.single().subtotal)
        assertTrue(sections.pinned.isEmpty())
        assertTrue(groupLedgerEntries(month, emptyList(), BillTypeFilter.ALL, zone).days.isEmpty())
    }

    @Test fun pinnedOnlySearchDoesNotRenderEmptyDayHeaders() {
        val results = groupLedgerEntries(month, listOf(pinned), BillTypeFilter.ALL, zone)
        assertEquals(listOf(pinned), results.pinned)
        assertTrue(results.days.isEmpty())
    }

    @Test fun switchingBooksWithoutSearchKeepsRowsAndTotalsTogetherInEitherOrder() {
        val oldBook = month.copy(bookId = "book-a", transactions = listOf(expense),
            summary = MonthlySummary(expenseCents = expense.amountCents))
        val newBook = month.copy(bookId = "book-b", transactions = listOf(income),
            summary = MonthlySummary(incomeCents = income.amountCents))
        for ((snapshot, searchBook) in listOf(oldBook to newBook, newBook to oldBook)) {
            val matches = resolveLedgerMatches(snapshot.bookId, searchBook.bookId, null)
            val sections = groupLedgerEntries(snapshot, matches, BillTypeFilter.ALL, zone)
            assertEquals(snapshot.transactions, sections.days.single().entries)
            assertEquals(snapshot.summary, sections.snapshot.summary)
        }
    }

    @Test fun searchResultsOnlyApplyToTheirOwnBook() {
        assertEquals(emptyList<TransactionEntity>(), resolveLedgerMatches("book-b", "book-a", listOf(expense)))
        assertEquals(listOf(expense), resolveLedgerMatches("book-b", "book-b", listOf(expense)))
        assertEquals(emptyList<TransactionEntity>(), resolveLedgerMatches("book-b", "book-b", emptyList()))
    }

    @Test fun largeLedgerKeepsEveryRowInOrder() {
        val bills = List(10_000) { expense.copy(id = it.toLong(), amountCents = 1L) }
        val result = groupLedgerEntries(month.copy(transactions = bills), null, BillTypeFilter.ALL, zone)
        assertEquals(bills, result.days.single().entries)
        assertEquals("支 ¥100.00", result.days.single().subtotal)
    }
}
