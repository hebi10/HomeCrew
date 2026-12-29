package com.hebi.homecrew.data.cloud

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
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
