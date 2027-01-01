package com.hebi.homecrew.ui.screens

import com.hebi.homecrew.data.cloud.*
import com.hebi.homecrew.ui.components.HomeTab
import com.hebi.homecrew.ui.model.ChoreStatus
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SharedBoardTest {
    private val rule = RemoteSchedule(20000, "WEEKLY", listOf(1, 6), 2, "ROUND_ROBIN", listOf("b", "a"))
    private val chore = RemoteChore("c", "설거지", "주방", 5, "b", 3, rule, scheduledTime = "21:05", description = "컵도")
    private val task = RemoteOccurrence("t", "c", 20001, "b", true, "a", 3, workloadPoints = 2)
    private val snapshot = RemoteSnapshot(listOf(chore), listOf(task), false,
        listOf(RemoteHouseholdMember("b", true, "나"), RemoteHouseholdMember("a", false, "동생")))

    @Test fun oldWorkSurvivesMidnightAndOpensFromTheOverdueFilter() = runBlocking {
        val old = task.copy(completed = false, completedByUid = null, workloadPoints = null)
        val done = task.copy(id = "done", scheduledEpochDay = task.scheduledEpochDay - 1)
        val source = snapshot.copy(occurrences = listOf(old, done))
        val gateway = object : RemoteHouseholdReadGateway {
            override fun observe(householdId: String) = flowOf(source)
        }
        val date = LocalDate.ofEpochDay(old.scheduledEpochDay)
        for (age in listOf(62L, 63L, 365L)) {
            val today = date.plusDays(age)
            val window = sharedBoardWindow(today, HomeTab.HOME, date)
            assertEquals(window, sharedBoardWindow(today, HomeTab.CHORES, date))
            val active = gateway.observeWindow("home", window).first()
            val home = sharedBoard(active.forBoard(window, HomeTab.HOME), "b")!!
            assertEquals(1, overdueCount(home.rows, today))
            val chores = sharedBoard(active.forBoard(window, HomeTab.CHORES), "b")!!
            val selection = ChoreListSelection(status = ChoreStatus.OVERDUE.label)
            val entry = filterChoreList(chores.definitions, chores.rows, today, selection).single()
            assertEquals(1, entry.overdueCount)
            assertEquals(old.id, entry.occurrenceForDetails(selection.status))
            assertEquals(chore.points, entry.overdueOccurrence!!.definition.points)
        }
    }

    @Test fun statsAndCalendarStayBoundedAndPastMonthsStillShowCompletedRecords() {
        val date = LocalDate.ofEpochDay(task.scheduledEpochDay)
        val today = date.plusDays(180)
        val active = sharedBoardWindow(today, HomeTab.HOME, today)
        val old = snapshot.copy(occurrences = listOf(task.copy(completed = false, completedByUid = null)))
        for (tab in listOf(HomeTab.STATS, HomeTab.SCHEDULE)) {
            assertEquals(active, sharedBoardWindow(today, tab, today))
            assertTrue(old.forBoard(active, tab).occurrences.isEmpty())
        }
        val history = sharedBoardWindow(today, HomeTab.SCHEDULE, date)
        assertFalse(history.includeOlderUnresolved)
        assertEquals(date.withDayOfMonth(1).minusDays(7).toEpochDay(), history.days.first)
        assertEquals(48L, history.days.last - history.days.first)
        assertTrue(history.includes(task))
        assertFalse(history.includes(task.copy(scheduledEpochDay = history.days.first - 1, completed = false)))
    }

    @Test fun staleRevokedAndIncompleteBoardsNeverExposeData() {
        assertNull(sharedBoard(snapshot.copy(mayBeStale = true), "a"))
        assertNull(sharedBoard(snapshot, "guest"))
        assertNull(sharedBoard(snapshot.copy(chores = emptyList()), "a"))
        assertTrue(sharedBoard(snapshot.copy(occurrences = emptyList(), chores = emptyList()), "a")!!.rows.isEmpty())
    }

    @Test fun sameNamesCannotChangeTheActorOrLoseAssignmentOrder() {
        val board = sharedBoard(snapshot, "a")!!
        val row = board.rows.single()
        assertNotEquals(row.definition.owner, board.self)
        assertEquals(board.self, row.completedBy)
        assertEquals(2, row.definition.points)
        assertEquals(5, board.definitions.single().points)
        assertEquals("컵도", row.definition.description)
        assertEquals("21:05", row.definition.time)
        val draft = board.draft(chore)
        assertEquals(rule, board.remoteSchedule(draft))
        assertFalse(board.owner)
        assertTrue(board.canComplete(task))
        assertFalse(board.canSkip(task))
        assertFalse(board.canComplete(task.copy(completedByUid = "b")))
        assertTrue(sharedBoard(snapshot, "b")!!.canComplete(task))
    }

    @Test fun formerMembersAreAnonymousAndCannotBeAssignedByMatchingName() {
        val board = sharedBoard(snapshot.copy(members = snapshot.members.take(1)), "b")!!
        assertEquals("탈퇴한 구성원", board.rows.single().completedBy)
        assertNotNull(validationError(board.draft(chore), board.members))
    }

    @Test fun skipIsNotCompletionAndCancelledDatesAreNotCounted() {
        val skipped = task.copy(completed = false, completedByUid = null, skipped = true)
        val removed = task.copy(id = "x", scheduleCancelled = true)
        val board = sharedBoard(snapshot.copy(occurrences = listOf(skipped, removed)), "b")!!
        assertTrue(board.rows.single().skipped)
        assertEquals(0, summaryFor(board.rows).completedPoints)
        assertFalse(board.canComplete(skipped))
        assertTrue(board.canSkip(skipped))
    }
}
