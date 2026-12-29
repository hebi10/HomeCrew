package com.hebi.homecrew.data.local

import com.hebi.homecrew.ui.screens.ChoreAssignment
import com.hebi.homecrew.ui.screens.ChoreAssignmentMode
import com.hebi.homecrew.ui.screens.ChoreDefinition
import com.hebi.homecrew.ui.screens.ChoreEditorDraft
import com.hebi.homecrew.ui.screens.ChoreRepeat
import com.hebi.homecrew.ui.screens.ChoreRepeatMode
import com.hebi.homecrew.ui.screens.DemoChore
import com.hebi.homecrew.ui.screens.legacyRepeat
import com.hebi.homecrew.ui.screens.orderedParticipants
import com.hebi.homecrew.ui.screens.previewDraftInstances
import com.hebi.homecrew.ui.screens.repeatDescription
import com.hebi.homecrew.ui.screens.recurrenceOrdinal
import com.hebi.homecrew.ui.screens.rotationReference
import com.hebi.homecrew.ui.screens.saveValidationError
import com.hebi.homecrew.ui.screens.workloadBaseline
import com.hebi.homecrew.ui.setup.HouseholdSetup
import com.hebi.homecrew.ui.setup.previewChoresForSetup
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

data class HomeCrewSnapshot(
    val definitions: List<ChoreDefinition>,
    val chores: List<DemoChore>
)

class HomeCrewRoomRepository(
    private val dao: HomeCrewDao,
    private val clock: () -> Long = System::currentTimeMillis
) {
    fun observe(): Flow<HomeCrewSnapshot> = combine(
        dao.observeDefinitions(),
        dao.observeAssignmentMembers(),
        dao.observeOccurrences()
    ) { definitions, members, occurrences ->
        assembleSnapshot(HomeCrewRows(definitions, members, occurrences))
    }

    suspend fun snapshot(): HomeCrewSnapshot = assembleSnapshot(dao.readRows())

    suspend fun exportBackup(household: HouseholdSetup): String = guardedLocalWrite(dao) {
        val rows = dao.readRows()
        withContext(Dispatchers.Default) { HomeCrewLocalBackup.encode(household, rows) }
    }

    suspend fun restoreBackup(json: String, household: HouseholdSetup, today: LocalDate) = guardedLocalWrite(dao) {
        val rows = withContext(Dispatchers.Default) { HomeCrewLocalBackup.decode(json, household) }
        val restored = prepareRestoredRows(rows, today)
        dao.replaceFromBackup(restored)
    }

    internal suspend fun prepareRestoredRows(rows: HomeCrewRows, today: LocalDate): HomeCrewRows =
        withContext(Dispatchers.Default) {
            rows.copy(occurrences = rows.occurrences + missingUpcoming(rows, today))
        }

    suspend fun initializeIfNeeded(household: HouseholdSetup, today: LocalDate) = guardedLocalWrite(dao) {
        val initial = previewChoresForSetup(household, today)
        val timestamp = clock()
        val definitions = mutableListOf<ChoreDefinitionEntity>()
        val people = mutableListOf<ChoreAssignmentMemberEntity>()
        val instances = mutableListOf<ChoreOccurrenceEntity>()

        initial.forEach { original ->
            val task = original.definition
            val repeat = legacyRepeat(task.repeat, today)
            val assignment = ChoreAssignment(
                mode = ChoreAssignmentMode.FIXED,
                members = listOf(task.owner)
            )
            val definition = task.copy(
                recurrence = repeat,
                assignment = assignment,
                startDate = today
            )
            definitions += definition.asEntity(timestamp, timestamp)
            people += assignment.members.mapIndexed { position, member ->
                ChoreAssignmentMemberEntity(definition.id, position, member)
            }
            val draft = ChoreEditorDraft(
                editingId = definition.id,
                name = definition.name,
                category = definition.category,
                description = definition.description,
                points = definition.points,
                time = definition.time,
                startDate = today,
                repeat = repeat,
                assignment = assignment
            )
            instances += previewDraftInstances(draft, today).map { it.asEntity() }
        }
        dao.seedOnce(definitions, people, instances)
        extendUpcomingLocked(today)
    }

    suspend fun extendUpcoming(today: LocalDate) = guardedLocalWrite(dao) {
        extendUpcomingLocked(today)
    }

    private suspend fun extendUpcomingLocked(today: LocalDate) {
        val missing = missingUpcoming(dao.readRows(), today)
        if (missing.isNotEmpty()) dao.insertMissingOccurrences(missing)
    }

    private fun missingUpcoming(
        rows: HomeCrewRows,
        today: LocalDate
    ): List<ChoreOccurrenceEntity> {
        val definitions = assembleSnapshot(rows).definitions
        val ended = rows.definitions.filter { it.repeatMode == ENDED_REPEAT_MODE }.mapTo(hashSetOf()) { it.id }
        val storedByDefinition = rows.occurrences.groupBy { it.definitionId }
        val pointsByDefinition = rows.definitions.associate { it.id to it.points }
        val firstDay = today.toEpochDay()
        val loads = mutableMapOf<String, Int>()
        rows.occurrences.filter { row ->
            row.scheduledEpochDay >= firstDay &&
                row.scheduledEpochDay < today.plusDays(7).toEpochDay()
        }.forEach { row ->
            loads[row.assignedMember] = (loads[row.assignedMember] ?: 0) +
                (pointsByDefinition[row.definitionId] ?: 0)
        }

        val missing = mutableListOf<ChoreOccurrenceEntity>()
        val lastDay = today.plusDays(62)
        definitions.forEach { definition ->
            if (definition.id in ended) return@forEach
            val rule = definition.recurrence ?: return@forEach
            val start = definition.startDate ?: today
            val dates = com.hebi.homecrew.ui.screens.nextChoreDates(
                start, rule, today, lastDay
            )
            if (dates.isEmpty()) return@forEach
            val participants = definition.assignment?.members.orEmpty()
                .ifEmpty { listOf(definition.owner) }
            val mode = definition.assignment?.mode ?: ChoreAssignmentMode.FIXED
            val stored = storedByDefinition[definition.id].orEmpty()
            val savedDays = stored.map { it.scheduledEpochDay }.toHashSet()
            val lastStored = stored.maxByOrNull { it.scheduledEpochDay }
            val lastDate = lastStored?.let { LocalDate.ofEpochDay(it.scheduledEpochDay) }
            val lastOrdinal = lastDate?.takeIf { !it.isBefore(start) &&
                com.hebi.homecrew.ui.screens.nextChoreDates(start, rule, it, it).isNotEmpty()
            }?.let { recurrenceOrdinal(start, rule, it) }
            val lastMember = lastStored?.let { participants.indexOf(it.assignedMember) } ?: -1
            val rotationOffset = if (lastOrdinal != null && lastMember >= 0) {
                (lastMember - (lastOrdinal % participants.size).toInt() + participants.size) %
                    participants.size
            } else 0

            dates.forEach dateLoop@ { date ->
                val epoch = date.toEpochDay()
                if (epoch < firstDay || epoch in savedDays) return@dateLoop
                val owner = when (mode) {
                    ChoreAssignmentMode.FIXED -> participants.first()
                    ChoreAssignmentMode.ROUND_ROBIN ->
                        participants[
                            ((recurrenceOrdinal(start, rule, date) % participants.size).toInt() +
                                rotationOffset) % participants.size
                        ]
                    ChoreAssignmentMode.BALANCED ->
                        participants.minBy { loads[it] ?: 0 }
                }
                missing += ChoreOccurrenceEntity(
                    id = "${definition.id}-$epoch",
                    definitionId = definition.id,
                    scheduledEpochDay = epoch,
                    assignedMember = owner,
                    workloadPoints = definition.points
                )
                loads[owner] = (loads[owner] ?: 0) + definition.points
            }
        }
        return missing
    }

    suspend fun save(
        draft: ChoreEditorDraft,
        validMembers: List<String>,
        existingChores: List<DemoChore>,
        today: LocalDate
    ): String = guardedLocalWrite(dao) {
        val original = draft.editingId?.let { dao.findDefinition(it) }
        val originalDate = original?.takeIf { it.repeatMode == ChoreRepeatMode.NONE.name }
            ?.startEpochDay?.let(LocalDate::ofEpochDay)
        require(saveValidationError(draft, validMembers, today, originalDate) == null) {
            "유효하지 않은 집안일입니다."
        }
        if (draft.repeatEnded) {
            val id = checkNotNull(draft.editingId)
            check(dao.updateEndedDetails(
                id, draft.name.trim(), draft.category, draft.description.trim(), clock()
            ) == 1)
            return@guardedLocalWrite id
        }
        val ordered = orderedParticipants(draft.assignment.members, validMembers)
        val normalized = draft.copy(
            assignment = draft.assignment.copy(members = ordered),
            rotationReference = existingChores.rotationReference(draft.editingId, today)
        )
        val id = normalized.editingId ?: "custom-${UUID.randomUUID()}"
        val instances = previewDraftInstances(
            normalized.copy(editingId = id),
            today,
            workloadBaseline(existingChores, normalized, today)
        )
        val definition = instances.firstOrNull()?.definition ?: ChoreDefinition(
            id = id,
            name = normalized.name.trim(),
            category = normalized.category,
            owner = ordered.first(),
            repeat = repeatDescription(normalized.repeat),
            points = normalized.points,
            time = normalized.time,
            description = normalized.description.trim(),
            recurrence = normalized.repeat,
            assignment = normalized.assignment,
            startDate = normalized.startDate
        )
        val timestamp = clock()
        val createdAt = original?.createdAtEpochMillis ?: timestamp
        dao.saveSchedule(
            definition = definition.asEntity(createdAt, timestamp),
            members = ordered.mapIndexed { position, member ->
                ChoreAssignmentMemberEntity(id, position, member)
            },
            occurrences = instances.map { it.asEntity() },
            todayEpochDay = today.toEpochDay()
        )
        id
    }

    suspend fun endRepeat(id: String, today: LocalDate) = guardedLocalWrite(dao) {
        dao.endRepeatAfterToday(id, today.toEpochDay(), clock())
    }

    suspend fun delete(id: String) = guardedLocalWrite(dao) {
        check(dao.deleteDefinition(id) == 1) { "삭제할 집안일을 찾을 수 없습니다." }
    }

    suspend fun toggleCompleted(id: String, actingMember: String) {
        toggleCompletedWithUndo(id, actingMember)
    }

    internal data class CompletionChange(
        val previous: ChoreOccurrenceEntity,
        val saved: ChoreOccurrenceEntity
    )

    internal suspend fun toggleCompletedWithUndo(
        id: String,
        actingMember: String
    ): CompletionChange = guardedLocalWrite(dao) {
        val previous = dao.findOccurrence(id) ?: error("완료할 회차를 찾을 수 없습니다.")
        val nextCompleted = !previous.completed
        val saved = previous.copy(
            completed = nextCompleted,
            completedAtEpochMillis = if (nextCompleted) clock() else null,
            completedBy = if (nextCompleted) actingMember else null,
            skippedAtEpochMillis = null,
            skipReason = null
        )
        check(
            dao.setCompleted(
                occurrenceId = id,
                completed = saved.completed,
                completedAtEpochMillis = saved.completedAtEpochMillis,
                completedBy = saved.completedBy
            ) == 1
        ) { "완료 상태를 저장하지 못했습니다." }
        CompletionChange(previous, saved)
    }

    internal suspend fun correctPerformer(
        expected: DemoChore, replacement: String, members: List<String>
    ) = guardedLocalWrite(dao) {
        require(expected.completed && replacement in members)
        val row = checkNotNull(dao.findOccurrence(expected.id))
        check(row.completed && row.completedBy == expected.completedBy &&
            row.completedAtEpochMillis == expected.completedAtEpochMillis &&
            row.scheduledEpochDay == expected.date.toEpochDay() && row.definitionId == expected.definition.id)
        dao.upsertOccurrences(listOf(row.copy(completedBy = replacement)))
    }

    internal suspend fun undoCompletion(change: CompletionChange): Boolean = guardedLocalWrite(dao) {
        if (dao.findOccurrence(change.saved.id) != change.saved) return@guardedLocalWrite false
        dao.upsertOccurrences(listOf(change.previous))
        true
    }

    suspend fun toggleSkipped(id: String, reason: String?) = guardedLocalWrite(dao) {
        val current = dao.findOccurrence(id) ?: error("건너뛸 회차를 찾을 수 없습니다.")
        val isUnskipping = current.skippedAtEpochMillis != null
        require(isUnskipping || !current.completed) { "완료된 회차는 건너뛸 수 없습니다." }
        check(
            dao.setSkipped(
                occurrenceId = id,
                skippedAt = if (isUnskipping) null else clock(),
                reason = if (isUnskipping) null else reason?.trim()?.takeIf { it.isNotEmpty() }
                    ?.also { require(it.length <= 120) }
            ) == 1
        ) { "건너뛰기 기록을 저장하지 못했습니다." }
    }

    private fun assembleSnapshot(rows: HomeCrewRows): HomeCrewSnapshot {
        val participants = rows.members.groupBy { it.definitionId }
        val definitions = rows.definitions.map { entity ->
            val members = participants[entity.id].orEmpty()
                .sortedBy { it.position }.map { it.memberName }
                .ifEmpty { listOf(entity.defaultOwner) }
            val repeat = ChoreRepeat(
                mode = ChoreRepeatMode.entries.firstOrNull { it.name == entity.repeatMode }
                    ?: ChoreRepeatMode.NONE,
                weekdays = DayOfWeek.entries.filter { day ->
                    entity.weekdayMask and (1 shl (day.value - 1)) != 0
                }.toSet(),
                intervalDays = entity.repeatIntervalDays
            )
            ChoreDefinition(
                id = entity.id,
                name = entity.name,
                category = entity.category,
                owner = entity.defaultOwner,
                repeat = entity.repeatLabel,
                points = entity.points,
                time = entity.scheduledTime,
                description = entity.description,
                recurrence = repeat,
                assignment = ChoreAssignment(
                    mode = ChoreAssignmentMode.entries.firstOrNull {
                        it.name == entity.assignmentMode
                    } ?: ChoreAssignmentMode.FIXED,
                    members = members
                ),
                startDate = entity.startEpochDay?.let(LocalDate::ofEpochDay),
                repeatEnded = entity.repeatMode == ENDED_REPEAT_MODE
            )
        }
        val byId = definitions.associateBy { it.id }
        val chores = rows.occurrences.mapNotNull { row ->
            val definition = byId[row.definitionId] ?: return@mapNotNull null
            DemoChore(
                id = row.id,
                definition = definition.copy(
                    owner = row.assignedMember,
                    points = row.workloadPoints.takeIf { it > 0 } ?: definition.points
                ),
                date = LocalDate.ofEpochDay(row.scheduledEpochDay),
                completed = row.completed,
                completedAtEpochMillis = row.completedAtEpochMillis,
                completedBy = row.completedBy,
                skippedAtEpochMillis = row.skippedAtEpochMillis,
                skipReason = row.skipReason
            )
        }
        return HomeCrewSnapshot(definitions, chores)
    }

    private fun ChoreDefinition.asEntity(
        createdAt: Long,
        updatedAt: Long
    ): ChoreDefinitionEntity {
        val repeatRule = recurrence ?: legacyRepeat(repeat, startDate ?: LocalDate.now())
        val assignmentRule = assignment ?: ChoreAssignment(members = listOf(owner))
        return ChoreDefinitionEntity(
            id = id,
            name = name,
            category = category,
            defaultOwner = owner,
            repeatLabel = repeatDescription(repeatRule),
            points = points,
            scheduledTime = time,
            description = description,
            startEpochDay = startDate?.toEpochDay(),
            repeatMode = repeatRule.mode.name,
            weekdayMask = repeatRule.weekdays.fold(0) { mask, day ->
                mask or (1 shl (day.value - 1))
            },
            repeatIntervalDays = repeatRule.intervalDays,
            assignmentMode = assignmentRule.mode.name,
            createdAtEpochMillis = createdAt,
            updatedAtEpochMillis = updatedAt
        )
    }

    private fun DemoChore.asEntity(): ChoreOccurrenceEntity = ChoreOccurrenceEntity(
        id = id,
        definitionId = definition.id,
        scheduledEpochDay = date.toEpochDay(),
        assignedMember = definition.owner,
        workloadPoints = definition.points,
        completed = completed,
        skippedAtEpochMillis = skippedAtEpochMillis,
        skipReason = skipReason
    )
}
