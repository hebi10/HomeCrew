package com.hebi.homecrew.ui.screens

import java.time.LocalDate

internal data class EditorOccurrencePreview(
    val date: LocalDate,
    val time: String,
    val owner: String
)

internal const val EDITOR_PREVIEW_DAYS_AHEAD = 62L

// Room preserves completed and skipped dates when a rule is edited. Only their
// assignment is historical: scheduled time still comes from the edited definition.
internal fun retainedEditorDays(
    draft: ChoreEditorDraft,
    today: LocalDate,
    chores: List<DemoChore>
): Map<LocalDate, DemoChore> {
    val id = draft.editingId ?: return emptyMap()
    val lastDay = today.plusDays(EDITOR_PREVIEW_DAYS_AHEAD)
    return chores.asSequence()
        .filter { it.definition.id == id && (it.completed || it.skipped) && it.date in today..lastDay }
        .associateBy { it.date }
}

private fun previewDays(generated: Collection<LocalDate>, retained: Set<LocalDate>): List<LocalDate> =
    (generated + retained).distinct().sorted().take(3)

internal fun upcomingEditorOccurrences(
    draft: ChoreEditorDraft,
    today: LocalDate,
    baseline: Map<String, Int> = emptyMap(),
    assignment: ChoreAssignment = draft.assignment,
    retained: Map<LocalDate, DemoChore> = emptyMap()
): List<EditorOccurrencePreview> {
    if (assignment.members.isEmpty()) return emptyList()
    // Assign the entire sequence first. Skipping retained days before assignment
    // would shift subsequent rotation and workload calculations.
    val generated = previewDraftInstances(
        draft = draft.copy(assignment = assignment),
        today = today,
        baseline = baseline,
        daysAhead = EDITOR_PREVIEW_DAYS_AHEAD
    ).associateBy { it.date }
    return previewDays(generated.keys, retained.keys).map { date ->
        val occurrence = retained[date] ?: generated.getValue(date)
        EditorOccurrencePreview(date, draft.time, occurrence.definition.owner)
    }
}

internal fun repeatPreviewDates(
    startDate: LocalDate,
    today: LocalDate,
    rule: ChoreRepeat,
    retained: Set<LocalDate> = emptySet()
): List<LocalDate> = previewDays(
    nextChoreDates(startDate, rule, today, today.plusDays(EDITOR_PREVIEW_DAYS_AHEAD)),
    retained
)

internal fun editorPreviewHeading(rule: ChoreRepeat): String =
    if (rule.mode == ChoreRepeatMode.NONE) "예정 일정"
    else "다가오는 일정 · 최대 3회"
