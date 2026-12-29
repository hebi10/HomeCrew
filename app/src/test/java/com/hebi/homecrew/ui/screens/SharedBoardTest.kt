package com.hebi.homecrew.ui.screens

import com.hebi.homecrew.data.cloud.*
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class SharedBoardTest {
    private val rule = RemoteSchedule(20000, "WEEKLY", listOf(1, 6), 2, "ROUND_ROBIN", listOf("b", "a"))
    private val chore = RemoteChore("c", "설거지", "주방", 5, "b", 3, rule, scheduledTime = "21:05", description = "컵도")
    private val task = RemoteOccurrence("t", "c", 20001, "b", true, "a", 3, workloadPoints = 2)
    private val snapshot = RemoteSnapshot(listOf(chore), listOf(task), false,
        listOf(RemoteHouseholdMember("b", true, "나"), RemoteHouseholdMember("a", false, "동생")))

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
