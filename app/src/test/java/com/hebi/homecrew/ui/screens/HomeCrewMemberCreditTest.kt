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
