package com.hebi.homecrew.ui.screens

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeCrewMemberCreditTest {
    private val today = LocalDate.of(2026, 12, 2)
    private val definition = ChoreDefinition("dishes", "설거지", "주방", "A", "매일", 2, "12:00")
    private val done = DemoChore("one", definition, today, completed = true, completedBy = "B")

    @Test
    fun substituteEarnsActualCreditOnceWhileAssignmentStaysWithOwner() {
        val chores = listOf(done)
        assertEquals(MemberWorkload(2, 2, 0), memberWorkload(chores, "A"))
        assertEquals(MemberWorkload(0, 0, 2), memberWorkload(chores, "B"))
        assertEquals(1, summaryFor(chores).completed)
        assertEquals(2, summaryFor(chores).completedPoints)
        assertEquals(0, memberWorkload(listOf(done.copy(completed = false)), "B").actual)
        assertEquals(0, memberWorkload(listOf(done.copy(completedBy = null)), "A").actual)
    }

    @Test
    fun weekendSummarySeparatesFullWeekFromTodayAndRestoresTheChartOnUndo() {
        val saturday = LocalDate.of(2026, 12, 12)
        val dishes = done.copy(date = saturday)
        val tomorrow = DemoChore("two", definition, saturday.plusDays(1))
        val week = tasksForWeek(listOf(dishes, tomorrow), saturday)
        val all = summaryFor(week)
        val soFar = summaryFor(week.filterNot { it.date.isAfter(saturday) })

        assertEquals(2, all.total)
        assertEquals(50, all.percent)
        assertEquals(1, soFar.total)
        assertEquals(100, soFar.percent)
        assertEquals(listOf(0, 0, 0, 0, 0, 1, 0), periodCompletionCounts(saturday, StatisticsPeriod.WEEK, week))
        val undone = listOf(dishes.copy(completed = false, completedBy = null), tomorrow)
        assertEquals(List(7) { 0 }, periodCompletionCounts(saturday, StatisticsPeriod.WEEK, undone))
        assertEquals(0, memberWorkload(undone, "B").actual)
    }

    @Test
    fun sixWeekMonthIncludesItsLastDayButDoesNotCountSkippedOrAdjacentDates() {
        val first = LocalDate.of(2026, 11, 1)
        val chores = listOf(
            done.copy(date = first),
            DemoChore("skipped", definition, first.plusDays(1), skippedAtEpochMillis = 1L),
            done.copy(id = "last", date = first.plusDays(29)),
            done.copy(id = "outside", date = first.plusDays(30))
        )
        val month = tasksForMonth(chores, first)
        assertEquals(listOf(1, 0, 0, 0, 0, 1), periodCompletionCounts(first, StatisticsPeriod.MONTH, chores))
        assertEquals(3, summaryFor(month).total)
        assertEquals(0, overdueCount(month, first.plusDays(29)))
    }

    @Test
    fun skipAndFutureDoNotAddOverdueAndAllCanBeAMemberName() {
        val yesterday = DemoChore("two", definition, today.minusDays(1))
        val tasks = listOf(done, yesterday, yesterday.copy(id = "skip", skippedAtEpochMillis = 1L),
            yesterday.copy(id = "future", date = today.plusDays(1)))
        assertEquals(1, overdueCount(tasks, today))
        assertEquals(1, summaryFor(tasks).skipped)
        assertEquals(3, summaryFor(tasks.filter { !it.date.isAfter(today) }).total)
        assertNull(statsMember(null, listOf("전체")))
        assertEquals("전체", statsMember("전체", listOf("전체")))
        assertNull(statsMember("탈퇴", listOf("A")))
    }
}
