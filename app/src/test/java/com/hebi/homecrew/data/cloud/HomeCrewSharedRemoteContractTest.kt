package com.hebi.homecrew.data.cloud

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeCrewSharedRemoteContractTest {
    private val rule = RemoteSchedule(
        startEpochDay = 21_000, repeatMode = "DAILY", assignmentMode = "FIXED",
        memberUids = listOf("worker")
    )
    private val chore = RemoteChore("c", "설거지", "주방", 3, "worker", 2, rule,
        scheduledTime = "08:45", description = "식기 정리", creatorUid = "writer")
    private val snapshot = RemoteSnapshot(
        listOf(chore), (20_999L..21_002L).map { day ->
            RemoteOccurrence("r$day", "c", day, "worker", false, null, 1)
        }, false, listOf(RemoteHouseholdMember("worker", false))
    )

    @Test fun rangedSubscriptionsAreInclusiveAndDoNotTruncateMigrationReads() = runBlocking {
        val gateway = object : RemoteHouseholdReadGateway {
            override fun observe(householdId: String) = flowOf(snapshot)
        }
        val result = gateway.observeRange("home", 21_000, 21_001).first()
        assertEquals(listOf(21_000L, 21_001L), result.occurrences.map { it.scheduledEpochDay })
        assertEquals(snapshot, gateway.observe("home").first())
        assertThrows(IllegalArgumentException::class.java) { gateway.observeRange("home", 3, 2) }
        Unit
    }

    @Test fun unconfirmedRangeCannotLeakPriorAccountData() = runBlocking {
        val gateway = object : RemoteHouseholdReadGateway {
            override fun observe(householdId: String) = flowOf(snapshot.copy(mayBeStale = true))
        }
        val result = gateway.observeRange("home", 20_999, 21_002).first()
        assertTrue(result.mayBeStale)
        assertTrue(result.occurrences.isEmpty() && result.chores.isEmpty() && result.members.isEmpty())
    }

    @Test fun activeWindowKeepsOnlyUnresolvedHistoryAndBothInclusiveEdges() = runBlocking {
        val today = 21_000L
        val window = RemoteOccurrenceWindow((today - 62)..(today + 62), includeOlderUnresolved = true)
        val old = snapshot.occurrences.first().copy(id = "old", scheduledEpochDay = today - 63)
        val rows = listOf(
            old, old.copy(id = "legacy", scheduledEpochDay = today - 730),
            old.copy(id = "done", completed = true, completedByUid = "worker"),
            old.copy(id = "skipped", skipped = true), old.copy(id = "cancelled", scheduleCancelled = true),
            old.copy(id = "lower", scheduledEpochDay = today - 62, completed = true),
            old.copy(id = "recent", scheduledEpochDay = today - 61, skipped = true),
            old.copy(id = "upper", scheduledEpochDay = today + 62),
            old.copy(id = "future", scheduledEpochDay = today + 63)
        )
        val source = snapshot.copy(occurrences = rows)
        val gateway = object : RemoteHouseholdReadGateway {
            override fun observe(householdId: String) = flowOf(source)
        }
        val active = gateway.observeWindow("home", window).first()
        assertEquals(listOf("old", "legacy", "lower", "recent", "upper"), active.occurrences.map { it.id })
        val strict = gateway.observeRange("home", window.days.first, window.days.last).first()
        assertEquals(listOf("lower", "recent", "upper"), strict.occurrences.map { it.id })
        assertEquals(source, gateway.observe("home").first())
    }

    @Test fun anOldRowCanLeaveAndReenterWithoutLeakingStaleData() = runBlocking {
        val old = snapshot.occurrences.first().copy(scheduledEpochDay = 20_000)
        fun state(row: RemoteOccurrence) = snapshot.copy(occurrences = listOf(row), householdName = "집")
        val gateway = object : RemoteHouseholdReadGateway {
            override fun observe(householdId: String) = flowOf(
                state(old), state(old.copy(completed = true, revision = 2)),
                state(old.copy(revision = 3)), state(old.copy(skipped = true, revision = 4)),
                state(old).copy(mayBeStale = true), state(old.copy(revision = 5))
            )
        }
        val result = gateway.observeWindow("home", RemoteOccurrenceWindow(20_938L..21_062L, true)).toList()
        assertEquals(listOf(1L, null, 3L, null, null, 5L),
            result.map { it.occurrences.singleOrNull()?.revision })
        assertEquals(RemoteSnapshot(emptyList(), emptyList(), true), result[4])
    }

    @Test fun serverReceivesOnlyWritableDefinitionFieldsAndAValidatedTime() {
        val payload = chore.writableFields()
        assertEquals("worker", payload["assigneeUid"])
        assertEquals("08:45", payload["scheduledTime"])
        assertEquals("식기 정리", payload["description"])
        assertTrue(payload.keys.none { it in setOf("creatorUid", "revision", "ended") })
        assertThrows(IllegalArgumentException::class.java) { chore.copy(scheduledTime = "24:00").writableFields() }
        assertTrue("scheduledTime" !in chore.copy(scheduledTime = "").writableFields())
    }
}
