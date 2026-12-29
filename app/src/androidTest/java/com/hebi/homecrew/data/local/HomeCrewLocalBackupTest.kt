package com.hebi.homecrew.data.local

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hebi.homecrew.ui.screens.ChoreAssignment
import com.hebi.homecrew.ui.screens.ChoreAssignmentMode
import com.hebi.homecrew.ui.screens.ChoreEditorDraft
import com.hebi.homecrew.ui.screens.ChoreRepeat
import com.hebi.homecrew.ui.screens.ChoreRepeatMode
import com.hebi.homecrew.ui.setup.HouseholdSetup
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeCrewLocalBackupTest {
    private lateinit var database: HomeCrewDatabase
    private lateinit var repository: HomeCrewRoomRepository
    private val today = LocalDate.of(2026, 11, 10)
    private val household = HouseholdSetup(
        homeName = "테스트 집",
        members = listOf("나", "지민"),
        defaultMember = "나",
        selectedTemplateIds = emptyList()
    )

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, HomeCrewDatabase::class.java).build()
        repository = HomeCrewRoomRepository(database.chores()) { 1234567L }
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun createTask(): String {
        repository.initializeIfNeeded(household, today)
        return repository.save(
            ChoreEditorDraft(
                name = "백업 대상",
                category = "청소",
                startDate = today,
                repeat = ChoreRepeat(ChoreRepeatMode.DAILY),
                assignment = ChoreAssignment(
                    ChoreAssignmentMode.ROUND_ROBIN,
                    listOf("나", "지민")
                )
            ),
            household.members,
            emptyList(),
            today
        )
    }

    @Test
    fun backupRestoreKeepsCompletedSkippedAndMemberRotation() = runBlocking {
        val id = createTask()
        val initial = repository.snapshot().chores.filter { it.definition.id == id }
        repository.toggleCompleted(initial[0].id, "나")
        repository.toggleSkipped(initial[1].id, "일정 변경")
        val expected = repository.snapshot()
        val backup = repository.exportBackup(household)
        assertTrue(backup.contains("homecrew-local"))
        assertTrue(backup.contains("일정 변경"))

        repository.delete(id)
        assertTrue(repository.snapshot().chores.isEmpty())
        assertTrue(repository.snapshot().definitions.isEmpty())

        repository.restoreBackup(backup, household, today)
        assertEquals(expected, repository.snapshot())
        val restored = repository.snapshot().chores.filter { it.definition.id == id }
        assertTrue(restored[0].completed)
        assertTrue(restored[1].skipped)
        assertEquals("일정 변경", restored[1].skipReason)
        assertEquals("지민", restored[1].definition.owner)

        repository.delete(id)
        assertTrue(database.chores().listOccurrences().isEmpty())
        assertTrue(database.chores().listAssignmentMembers().isEmpty())
        repository.initializeIfNeeded(household, today)
        assertTrue(repository.snapshot().definitions.isEmpty())
    }

    @Test
    fun onboardingSetupRecoversAfterHouseholdWriteFails() = runBlocking {
        var saved: HouseholdSetup? = null
        val dao = database.chores()
        val interrupted = HomeCrewLocalMemberCoordinator(dao, { saved }, { false })
        val initialSetup = runCatching { interrupted.createInitialSetup(household) }
        assertTrue(initialSetup.exceptionOrNull() is LocalInitialSetupRecoveryRequired)
        assertNull(saved)

        val restarted = HomeCrewLocalMemberCoordinator(dao, { saved }, { restored ->
            saved = restored
            true
        })
        assertEquals(household, restarted.recoverAndLoad())
        repository.initializeIfNeeded(household, today)
        assertTrue(repository.snapshot().definitions.isEmpty())
    }

    @Test
    fun onboardingRestoreRecoversAfterHouseholdWriteFails() = runBlocking {
        val id = createTask()
        val occurrence = repository.snapshot().chores.first { it.definition.id == id }
        repository.toggleCompleted(occurrence.id, "지민")
        val expected = repository.snapshot()
        val setup = household.copy(defaultMember = "지민")
        val backup = HomeCrewLocalBackup.prepareForSetup(repository.exportBackup(setup))
        assertEquals(setup, backup.household)

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val clean = Room.inMemoryDatabaseBuilder(context, HomeCrewDatabase::class.java).build()
        try {
            var saved: HouseholdSetup? = null
            val interrupted = HomeCrewLocalMemberCoordinator(clean.chores(), { saved }, { false })
            val interruptedRestore = runCatching { interrupted.restoreInitialBackup(backup, today) }
            assertTrue(interruptedRestore.exceptionOrNull() is LocalInitialSetupRecoveryRequired)
            assertNull(saved)

            val restarted = HomeCrewLocalMemberCoordinator(clean.chores(), { saved }, { restored ->
                saved = restored
                true
            })
            assertEquals(setup, restarted.recoverAndLoad())
            val restored = HomeCrewRoomRepository(clean.chores())
            restored.initializeIfNeeded(setup, today)
            assertEquals(expected, restored.snapshot())
            val secondRestore = runCatching { restarted.restoreInitialBackup(backup, today) }
            assertTrue(secondRestore.exceptionOrNull() is LocalSetupAlreadyExists)
            val secondSetup = runCatching { restarted.createInitialSetup(household) }
            assertTrue(secondSetup.exceptionOrNull() is LocalSetupAlreadyExists)
            assertEquals(expected, restored.snapshot())
        } finally {
            clean.close()
        }
    }

    @Test
    fun onboardingBackupReadsOlderFilesWithoutDefaultMember() = runBlocking {
        val contents = JSONObject(repository.exportBackup(household))
        contents.remove("defaultMember")
        assertEquals(household, HomeCrewLocalBackup.prepareForSetup(contents.toString()).household)
        contents.put("householdMembers", org.json.JSONArray(listOf("나", "나")))
        assertTrue(runCatching { HomeCrewLocalBackup.prepareForSetup(contents.toString()) }.isFailure)
    }

    @Test
    fun invalidBackupDoesNotChangeExistingRows() = runBlocking {
        createTask()
        val expected = repository.snapshot()
        val valid = repository.exportBackup(household)
        val wrongHousehold = JSONObject(valid).put("homeName", "다른 집").toString()
        assertTrue(runCatching {
            repository.restoreBackup(wrongHousehold, household, today)
        }.isFailure)
        assertEquals(expected, repository.snapshot())

        val duplicate = JSONObject(valid)
        val occurrences = duplicate.getJSONArray("occurrences")
        occurrences.put(occurrences.getJSONObject(0))
        assertTrue(runCatching {
            repository.restoreBackup(duplicate.toString(), household, today)
        }.isFailure)
        assertEquals(expected, repository.snapshot())

        val impossibleDate = JSONObject(valid)
        impossibleDate.getJSONArray("occurrences").getJSONObject(0)
            .put("scheduledEpochDay", Long.MAX_VALUE)
        assertTrue(runCatching {
            repository.restoreBackup(impossibleDate.toString(), household, today)
        }.isFailure)
        assertEquals(expected, repository.snapshot())

        assertTrue(runCatching {
            repository.restoreBackup("malformed", household, today)
        }.isFailure)
        assertEquals(expected, repository.snapshot())
    }

    @Test
    fun malformedRulesCannotReplaceLocalData() = runBlocking {
        createTask()
        val original = repository.exportBackup(household)
        val expected = repository.snapshot()
        val invalidRules = listOf<JSONObject.() -> Unit>(
            { put("scheduledTime", "25:61") },
            { put("scheduledTime", "09:60") },
            { put("scheduledTime", "8:00") },
            { put("repeatMode", "WEEKLY").put("weekdayMask", 0) },
            { put("repeatMode", "BIWEEKLY").put("weekdayMask", 0) },
            { put("weekdayMask", -1) },
            { put("weekdayMask", 128) },
            { put("weekdayMask", 1.5) },
            { put("repeatMode", "CUSTOM").put("repeatIntervalDays", 1.5) }
        )
        for (change in invalidRules) {
            val edited = JSONObject(original)
            edited.getJSONArray("definitions").getJSONObject(0).put("name", "다른 이름").apply(change)
            val json = edited.toString()
            assertTrue(runCatching { HomeCrewLocalBackup.prepareForSetup(json) }.isFailure)
            assertTrue(runCatching {
                repository.restoreBackup(json, household, today)
            }.exceptionOrNull() is IllegalArgumentException)
            assertEquals(expected, repository.snapshot())
            assertNull(database.chores().readState(RESTORE_REMINDER_RESET_KEY))
        }

        val valid = JSONObject(original)
        valid.getJSONArray("definitions").getJSONObject(0)
            .put("repeatMode", "WEEKLY").put("weekdayMask", 127).put("scheduledTime", "23:59")
        assertEquals(127, HomeCrewLocalBackup.decode(valid.toString(), household).definitions.single().weekdayMask)
    }

    @Test
    fun interruptedReminderCleanupRecoversAfterRestore() = runBlocking {
        val id = createTask()
        val backup = repository.exportBackup(household)
        val expected = repository.snapshot()
        repository.delete(id)
        val dao = database.chores()
        repository.restoreBackup(backup, household, today)
        assertEquals(expected, repository.snapshot())
        var attempts = 0
        assertTrue(runCatching {
            finishRestoreReminderReset(dao) {
                attempts++
                error("알림 설정 저장 실패")
            }
        }.isFailure)
        assertTrue(dao.readState(RESTORE_REMINDER_RESET_KEY) != null)
        assertEquals(expected, repository.snapshot())

        // A new entry point resumes only the unfinished side effect, never the DB replacement.
        val task = expected.chores.first()
        repository.toggleCompleted(task.id, "나")
        finishRestoreReminderReset(database.chores()) { attempts++ }
        finishRestoreReminderReset(database.chores()) { attempts++ }
        assertEquals(2, attempts)
        assertNull(dao.readState(RESTORE_REMINDER_RESET_KEY))
        assertTrue(repository.snapshot().chores.single { it.id == task.id }.completed)
    }

    @Test
    fun oldBackupReplenishesCurrentWindowOnRestore() = runBlocking {
        createTask()
        val previous = repository.exportBackup(household)
        val later = today.plusDays(100)
        repository.restoreBackup(previous, household, later)
        assertTrue(repository.snapshot().chores.any {
            it.date == later.plusDays(62)
        })
    }


    @Test
    fun ancientStartDateRestoreOnlyGeneratesCurrentHorizon() = runBlocking {
        createTask()
        val backup = JSONObject(repository.exportBackup(household))
        backup.getJSONArray("definitions").getJSONObject(0)
            .put("startEpochDay", -365_000_000L)
        repository.restoreBackup(backup.toString(), household, today)
        val dates = repository.snapshot().chores.map { it.date }
        assertTrue(dates.contains(today))
        assertTrue(dates.contains(today.plusDays(62)))
    }

    @Test
    fun restoredSkipCanBeCancelledAndNeverCountsAsCompletion() = runBlocking {
        val id = createTask()
        val task = repository.snapshot().chores.first { it.definition.id == id }
        repository.toggleSkipped(task.id, "휴식")
        val backup = repository.exportBackup(household)
        repository.restoreBackup(backup, household, today)

        val skipped = repository.snapshot().chores.single { it.id == task.id }
        assertTrue(skipped.skipped)
        assertFalse(skipped.completed)
        assertEquals(1234567L, skipped.skippedAtEpochMillis)
        repository.toggleSkipped(task.id, null)
        val cleared = repository.snapshot().chores.single { it.id == task.id }
        assertFalse(cleared.skipped)
        assertNull(cleared.skipReason)
    }
}
