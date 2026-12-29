package com.hebi.homecrew.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.hebi.homecrew.ui.setup.HouseholdSetup
import kotlinx.coroutines.flow.Flow

data class HomeCrewRows(
    val definitions: List<ChoreDefinitionEntity>,
    val members: List<ChoreAssignmentMemberEntity>,
    val occurrences: List<ChoreOccurrenceEntity>
)

private const val SEED_KEY = "homecrew.initial_household.v1"

internal data class PendingReminder(val id: String, val name: String, val scheduledTime: String)

private const val PENDING_TODAY =
    "SELECT d.id, d.name, d.scheduledTime FROM chore_definitions d " +
        "JOIN chore_occurrences o ON d.id = o.definitionId " +
        "WHERE o.scheduledEpochDay = :day AND o.completed = 0 AND o.skippedAtEpochMillis IS NULL"

@Dao
abstract class HomeCrewDao {
    @Query(PENDING_TODAY)
    internal abstract suspend fun pendingReminders(day: Long): List<PendingReminder>

    @Query(PENDING_TODAY + " AND d.id = :id")
    internal abstract suspend fun pendingReminder(id: String, day: Long): PendingReminder?

    @Query("SELECT * FROM chore_definitions ORDER BY name COLLATE NOCASE, id")
    abstract fun observeDefinitions(): Flow<List<ChoreDefinitionEntity>>

    @Query("SELECT * FROM chore_assignment_members ORDER BY definitionId, position")
    abstract fun observeAssignmentMembers(): Flow<List<ChoreAssignmentMemberEntity>>

    @Query("SELECT * FROM chore_occurrences ORDER BY scheduledEpochDay, id")
    abstract fun observeOccurrences(): Flow<List<ChoreOccurrenceEntity>>

    @Query("SELECT * FROM chore_definitions")
    abstract suspend fun listDefinitions(): List<ChoreDefinitionEntity>

    @Query("SELECT * FROM chore_assignment_members ORDER BY definitionId, position")
    abstract suspend fun listAssignmentMembers(): List<ChoreAssignmentMemberEntity>

    @Query("SELECT * FROM chore_occurrences ORDER BY scheduledEpochDay, id")
    abstract suspend fun listOccurrences(): List<ChoreOccurrenceEntity>

    @Query("SELECT * FROM chore_occurrences WHERE id = :id LIMIT 1")
    abstract suspend fun findOccurrence(id: String): ChoreOccurrenceEntity?

    @Query("SELECT * FROM chore_definitions WHERE id = :id LIMIT 1")
    abstract suspend fun findDefinition(id: String): ChoreDefinitionEntity?

    @Query("SELECT value FROM app_state WHERE key = :key LIMIT 1")
    abstract suspend fun readState(key: String): String?

    @Upsert
    abstract suspend fun upsertState(value: AppStateEntity)

    @Upsert
    abstract suspend fun upsertDefinition(value: ChoreDefinitionEntity)

    @Upsert
    abstract suspend fun upsertDefinitions(values: List<ChoreDefinitionEntity>)

    @Upsert
    abstract suspend fun upsertAssignmentMembers(values: List<ChoreAssignmentMemberEntity>)

    @Upsert
    abstract suspend fun upsertOccurrences(values: List<ChoreOccurrenceEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertMissingOccurrences(values: List<ChoreOccurrenceEntity>)

    @Query("DELETE FROM chore_assignment_members WHERE definitionId = :id")
    abstract suspend fun deleteAssignmentMembers(id: String)

    @Query(
        "DELETE FROM chore_occurrences WHERE definitionId = :id " +
            "AND scheduledEpochDay >= :todayEpochDay AND completed = 0 AND skippedAtEpochMillis IS NULL"
    )
    abstract suspend fun deleteFutureIncompleteOccurrences(id: String, todayEpochDay: Long)

    @Query(
        "SELECT scheduledEpochDay FROM chore_occurrences WHERE definitionId = :id " +
            "AND (scheduledEpochDay < :todayEpochDay OR completed = 1 OR skippedAtEpochMillis IS NOT NULL)"
    )
    abstract suspend fun preservedDays(id: String, todayEpochDay: Long): List<Long>

    @Query(
        "UPDATE chore_definitions SET name = :name, category = :category, description = :description, " +
            "updatedAtEpochMillis = MAX(updatedAtEpochMillis, :updatedAt) " +
            "WHERE id = :id AND repeatMode = 'ENDED'"
    )
    abstract suspend fun updateEndedDetails(
        id: String, name: String, category: String, description: String, updatedAt: Long
    ): Int

    @Transaction
    open suspend fun endRepeatAfterToday(id: String, today: Long, updatedAt: Long) {
        val current = checkNotNull(findDefinition(id))
        check(current.repeatMode !in setOf("NONE", ENDED_REPEAT_MODE))
        check(preservedDays(id, today + 1).isNotEmpty())
        upsertDefinition(current.copy(
            repeatMode = ENDED_REPEAT_MODE, repeatLabel = "반복 종료",
            updatedAtEpochMillis = maxOf(updatedAt, current.updatedAtEpochMillis)
        ))
        deleteFutureIncompleteOccurrences(id, today + 1)
    }

    @Query("DELETE FROM chore_definitions WHERE id = :id")
    abstract suspend fun deleteDefinition(id: String): Int

    @Query(
        "UPDATE chore_occurrences SET completed = :completed, " +
            "completedAtEpochMillis = :completedAtEpochMillis, completedBy = :completedBy, " +
            "skippedAtEpochMillis = NULL, skipReason = NULL " +
            "WHERE id = :occurrenceId"
    )
    abstract suspend fun setCompleted(
        occurrenceId: String,
        completed: Boolean,
        completedAtEpochMillis: Long?,
        completedBy: String?
    ): Int

    @Query(
        "UPDATE chore_occurrences SET completed = 0, completedAtEpochMillis = NULL, " +
            "completedBy = NULL, skippedAtEpochMillis = :skippedAt, skipReason = :reason " +
            "WHERE id = :occurrenceId AND completed = 0"
    )
    abstract suspend fun setSkipped(
        occurrenceId: String,
        skippedAt: Long?,
        reason: String?
    ): Int

    @Query("DELETE FROM chore_definitions")
    abstract suspend fun deleteAllDefinitions()

    @Query("UPDATE chore_definitions SET defaultOwner = :replacement WHERE defaultOwner = :member")
    abstract suspend fun renameDefinitionOwner(member: String, replacement: String)

    @Query("UPDATE chore_assignment_members SET memberName = :replacement WHERE memberName = :member")
    abstract suspend fun renameAssignmentMember(member: String, replacement: String)

    @Query("UPDATE chore_occurrences SET assignedMember = :replacement WHERE assignedMember = :member")
    abstract suspend fun renameOccurrenceAssignee(member: String, replacement: String)

    @Query("UPDATE chore_occurrences SET completedBy = :replacement WHERE completedBy = :member")
    abstract suspend fun renameCompletionActor(member: String, replacement: String)

    @Query("DELETE FROM app_state WHERE key = :key AND value = :encoded")
    abstract suspend fun clearSetupJournal(key: String, encoded: String): Int

    @Transaction
    internal open suspend fun applyLocalMemberChange(
        setup: HouseholdSetup, member: String, replacement: String?
    ): LocalMemberChangePlan {
        check(readState(LOCAL_MEMBER_CHANGE_KEY) == null)
        val plan = planLocalMemberChange(setup, readRows(), member, replacement)
        if (plan.replacement != null && plan.replacement != member) {
            renameDefinitionOwner(member, plan.replacement)
            renameAssignmentMember(member, plan.replacement)
            renameOccurrenceAssignee(member, plan.replacement)
            renameCompletionActor(member, plan.replacement)
        }
        upsertState(AppStateEntity(LOCAL_MEMBER_CHANGE_KEY, LocalMemberChangeJournalCodec.encode(plan)))
        return plan
    }

    @Transaction
    open suspend fun replaceFromBackup(rows: HomeCrewRows) {
        val ids = rows.definitions.map { it.id }.toSet()
        require(rows.members.all { it.definitionId in ids })
        require(rows.occurrences.all { it.definitionId in ids })
        deleteAllDefinitions()
        upsertDefinitions(rows.definitions)
        upsertAssignmentMembers(rows.members)
        upsertOccurrences(rows.occurrences)
        upsertState(AppStateEntity(SEED_KEY, "1"))
        upsertState(AppStateEntity(RESTORE_REMINDER_RESET_KEY, "1"))
    }

    @Transaction
    internal open suspend fun stageInitialSetup(encodedHousehold: String, backupRows: HomeCrewRows?) {
        check(readState(SEED_KEY) == null && listDefinitions().isEmpty()) {
            "Initial setup requires an unused local database"
        }
        if (backupRows != null) {
            upsertDefinitions(backupRows.definitions)
            upsertAssignmentMembers(backupRows.members)
            upsertOccurrences(backupRows.occurrences)
            upsertState(AppStateEntity(SEED_KEY, "1"))
        }
        upsertState(AppStateEntity(LOCAL_INITIAL_SETUP_KEY, encodedHousehold))
    }

    @Transaction
    open suspend fun readRows(): HomeCrewRows = HomeCrewRows(
        definitions = listDefinitions(),
        members = listAssignmentMembers(),
        occurrences = listOccurrences()
    )

    @Transaction
    open suspend fun seedOnce(
        definitions: List<ChoreDefinitionEntity>,
        members: List<ChoreAssignmentMemberEntity>,
        occurrences: List<ChoreOccurrenceEntity>
    ) {
        if (readState(SEED_KEY) != null) return
        if (listDefinitions().isEmpty()) {
            upsertDefinitions(definitions)
            upsertAssignmentMembers(members)
            upsertOccurrences(occurrences)
        }
        upsertState(AppStateEntity(SEED_KEY, "1"))
    }

    @Transaction
    open suspend fun saveSchedule(
        definition: ChoreDefinitionEntity,
        members: List<ChoreAssignmentMemberEntity>,
        occurrences: List<ChoreOccurrenceEntity>,
        todayEpochDay: Long
    ) {
        require(members.isNotEmpty())
        require(members.all { it.definitionId == definition.id })
        require(occurrences.all { it.definitionId == definition.id })

        check(findDefinition(definition.id)?.repeatMode != ENDED_REPEAT_MODE) {
            "반복 종료 전의 수정 화면입니다. 다시 열어 주세요."
        }
        upsertDefinition(definition)
        deleteAssignmentMembers(definition.id)
        upsertAssignmentMembers(members)
        val retainedDays = preservedDays(definition.id, todayEpochDay).toHashSet()
        deleteFutureIncompleteOccurrences(definition.id, todayEpochDay)
        upsertOccurrences(occurrences.filterNot { it.scheduledEpochDay in retainedDays })
    }
}
