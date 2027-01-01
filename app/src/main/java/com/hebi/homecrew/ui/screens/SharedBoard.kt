package com.hebi.homecrew.ui.screens

import com.hebi.homecrew.data.cloud.*
import com.hebi.homecrew.ui.components.HomeTab
import java.time.LocalDate
import java.time.DayOfWeek

internal fun sharedBoardWindow(today: LocalDate, tab: HomeTab, selected: LocalDate): RemoteOccurrenceWindow {
    if (tab == HomeTab.SCHEDULE && selected < today.minusDays(31)) {
        val first = selected.withDayOfMonth(1).minusDays(7).toEpochDay()
        return RemoteOccurrenceWindow(first..(first + 48))
    }
    return RemoteOccurrenceWindow(
        today.minusDays(62).toEpochDay()..today.plusDays(62).toEpochDay(),
        includeOlderUnresolved = true
    )
}

internal fun RemoteSnapshot.forBoard(window: RemoteOccurrenceWindow, tab: HomeTab): RemoteSnapshot =
    if (tab == HomeTab.HOME || tab == HomeTab.CHORES || !window.includeOlderUnresolved) this
    else copy(occurrences = occurrences.filter { it.scheduledEpochDay in window.days })

/** Only a server-confirmed roster can produce a board. Display labels are never sent as identities. */
internal class SharedBoard(
    val snapshot: RemoteSnapshot,
    private val uid: String,
    private val labels: Map<String, String>
) {
    val self = labels.getValue(uid)
    val owner = snapshot.members.single { it.uid == uid }.isOwner
    val members = labels.values.toList()
    private val identities = labels.entries.associate { it.value to it.key }
    private fun label(id: String?) = labels[id] ?: FORMER

    fun canComplete(row: RemoteOccurrence) = !row.skipped && !row.scheduleCancelled &&
        (!row.completed || row.completedByUid == uid || owner)
    fun canSkip(row: RemoteOccurrence) = !row.completed && !row.scheduleCancelled &&
        (row.assignedUid == uid || owner)
    fun canEdit(chore: RemoteChore) = !chore.ended && (owner || chore.creatorUid == uid)

    fun draft(chore: RemoteChore): ChoreEditorDraft {
        val rule = chore.schedule
        return ChoreEditorDraft(
            editingId = chore.id, name = chore.name, category = chore.category,
            description = chore.description, points = chore.points, time = chore.scheduledTime.ifBlank { "20:00" },
            startDate = rule?.let { LocalDate.ofEpochDay(it.startEpochDay) } ?: sharedChoreToday(),
            repeat = rule?.let { ChoreRepeat(ChoreRepeatMode.valueOf(it.repeatMode),
                it.weekdays.map { day -> DayOfWeek.of(day) }.toSet(), it.intervalDays) } ?: ChoreRepeat(),
            assignment = rule?.let { ChoreAssignment(ChoreAssignmentMode.valueOf(it.assignmentMode),
                it.memberUids.map(::label)) } ?: ChoreAssignment(members = listOf(label(chore.assigneeUid))),
            repeatEnded = chore.ended
        )
    }

    fun remoteSchedule(draft: ChoreEditorDraft): RemoteSchedule {
        require(validationError(draft, members) == null)
        val repeat = draft.repeat
        return RemoteSchedule(
            draft.startDate.toEpochDay(), repeat.mode.name,
            if (repeat.mode == ChoreRepeatMode.WEEKLY || repeat.mode == ChoreRepeatMode.BIWEEKLY)
                repeat.weekdays.map { it.value }.sorted() else emptyList(),
            if (repeat.mode == ChoreRepeatMode.CUSTOM) repeat.intervalDays else 2,
            draft.assignment.mode.name, draft.assignment.members.map(identities::getValue)
        )
    }

    val definitions = snapshot.chores.map { chore ->
        val d = draft(chore)
        ChoreDefinition(chore.id, chore.name, chore.category, label(chore.assigneeUid),
            if (chore.ended) "반복 종료" else repeatDescription(d.repeat), chore.points,
            chore.scheduledTime, chore.description, d.repeat, d.assignment, d.startDate, chore.ended)
    }
    private val byId = definitions.associateBy { it.id }
    val rows = snapshot.occurrences.filterNot { it.scheduleCancelled }.map { row ->
        val definition = byId.getValue(row.definitionId)
        DemoChore(
            id = row.id,
            definition = definition.copy(owner = label(row.assignedUid),
                points = row.workloadPoints ?: definition.points),
            date = LocalDate.ofEpochDay(row.scheduledEpochDay),
            completed = row.completed, completedAtEpochMillis = row.completedAtEpochMillis,
            completedBy = if (row.completed) label(row.completedByUid) else null,
            // The legacy UI derives the skip flag from a non-null timestamp. Do not invent a clock time.
            skippedAtEpochMillis = if (row.skipped) 0L else null,
            skipReason = row.skipReason
        )
    }.sortedWith(compareBy({ it.date }, { it.definition.time }, { it.id }))
}

private const val FORMER = "탈퇴한 구성원"

internal fun sharedBoard(snapshot: RemoteSnapshot, uid: String): SharedBoard? {
    if (snapshot.mayBeStale || snapshot.members.count { it.uid == uid } != 1 ||
        snapshot.members.count { it.isOwner } != 1 || snapshot.members.distinctBy { it.uid }.size != snapshot.members.size
    ) return null
    val ids = snapshot.chores.map { it.id }.toSet()
    if (snapshot.occurrences.any { !it.scheduleCancelled && it.definitionId !in ids }) return null
    val labels = linkedMapOf<String, String>()
    val taken = mutableSetOf(FORMER, "전체", "전체 구성원", "나")
    snapshot.members.forEachIndexed { i, member ->
        val base = sharedMemberLabel(member, i + 1, uid)
        var value = base
        var number = 2
        while (!taken.add(value)) value = "$base · " + number++
        labels[member.uid] = value
    }
    return SharedBoard(snapshot, uid, labels)
}
