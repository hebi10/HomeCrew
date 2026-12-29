package com.hebi.homecrew.ui.screens

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.min

enum class ChoreRepeatMode(val label: String) {
    NONE("반복 안 함"),
    DAILY("매일"),
    WEEKLY("매주"),
    BIWEEKLY("격주"),
    MONTHLY("매월"),
    CUSTOM("사용자 지정")
}

enum class ChoreAssignmentMode(val label: String) {
    FIXED("고정 담당"),
    ROUND_ROBIN("순번제"),
    BALANCED("업무량 균형")
}

data class ChoreRepeat(
    val mode: ChoreRepeatMode = ChoreRepeatMode.NONE,
    val weekdays: Set<DayOfWeek> = emptySet(),
    val intervalDays: Int = 2
)

data class ChoreAssignment(
    val mode: ChoreAssignmentMode = ChoreAssignmentMode.FIXED,
    val members: List<String> = listOf("나")
)

data class ChoreEditorDraft(
    val editingId: String? = null,
    val name: String = "",
    val category: String = "청소",
    val description: String = "",
    val points: Int = 2,
    val time: String = "20:00",
    val startDate: LocalDate,
    val repeat: ChoreRepeat = ChoreRepeat(),
    val assignment: ChoreAssignment,
    val repeatEnded: Boolean = false,
    val rotationReference: DemoChore? = null
)

val choreCategories = listOf("주방", "청소", "세탁", "쓰레기", "생활", "반려동물")
val choreWeekdays = listOf(
    DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY,
    DayOfWeek.THURSDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY, DayOfWeek.SUNDAY
)

fun choreDayName(day: DayOfWeek): String =
    listOf("월", "화", "수", "목", "금", "토", "일")[day.value - 1]

fun repeatDescription(rule: ChoreRepeat): String = when (rule.mode) {
    ChoreRepeatMode.NONE -> "반복 안 함"
    ChoreRepeatMode.DAILY -> "매일"
    ChoreRepeatMode.WEEKLY, ChoreRepeatMode.BIWEEKLY -> {
        val days = choreWeekdays.filter { it in rule.weekdays }.joinToString("·") { choreDayName(it) }
        "${rule.mode.label} · ${days.ifBlank { "요일 미선택" }}"
    }
    ChoreRepeatMode.MONTHLY -> "매월 · 시작일 기준 (월말 보정)"
    ChoreRepeatMode.CUSTOM -> "${rule.intervalDays}일마다"
}

fun validationError(draft: ChoreEditorDraft, members: List<String>): String? = when {
    draft.name.trim().isEmpty() -> "집안일 이름을 입력해 주세요."
    draft.name.trim().length > 40 -> "집안일 이름은 40자 이내로 입력해 주세요."
    draft.category !in choreCategories -> "카테고리를 선택해 주세요."
    draft.description.length > 300 -> "설명은 300자 이내로 입력해 주세요."
    draft.points !in 1..5 -> "업무량은 1~5점 사이에서 선택해 주세요."
    !draft.time.matches(Regex("([01][0-9]|2[0-3]):[0-5][0-9]")) -> "예정 시간을 확인해 주세요."
    draft.repeat.mode in setOf(ChoreRepeatMode.WEEKLY, ChoreRepeatMode.BIWEEKLY) &&
        draft.repeat.weekdays.isEmpty() -> "반복할 요일을 하나 이상 선택해 주세요."
    draft.repeat.mode == ChoreRepeatMode.CUSTOM && draft.repeat.intervalDays !in 1..30 ->
        "반복 간격은 1~30일입니다."
    draft.assignment.members.isEmpty() -> "담당 구성원을 선택해 주세요."
    draft.assignment.members.distinct().size != draft.assignment.members.size ->
        "담당 구성원이 중복되었습니다."
    !draft.assignment.members.all { it in members } -> "등록된 구성원만 담당자로 선택할 수 있습니다."
    draft.assignment.mode == ChoreAssignmentMode.FIXED && draft.assignment.members.size != 1 ->
        "고정 담당자는 한 명만 선택해 주세요."
    else -> null
}

internal fun saveValidationError(
    draft: ChoreEditorDraft,
    members: List<String>,
    today: LocalDate,
    originalOneTimeDate: LocalDate?
): String? {
    validationError(draft, members)?.let { return it }
    // Editing a historical one-time rule must not require moving it into the future.
    if (!draft.repeatEnded && draft.repeat.mode == ChoreRepeatMode.NONE && draft.startDate < today &&
        (draft.editingId == null || draft.startDate != originalOneTimeDate)
    ) return "한 번만 하는 집안일은 오늘이나 그 이후의 날짜를 선택해 주세요."
    return null
}

fun nextChoreDates(
    startDate: LocalDate,
    rule: ChoreRepeat,
    from: LocalDate,
    to: LocalDate
): List<LocalDate> {
    if (from.isAfter(to)) return emptyList()
    val actualStart = if (startDate.isAfter(from)) startDate else from
    val weeklyStart = weekStart(startDate)
    return generateSequence(actualStart) { it.plusDays(1) }
        .takeWhile { !it.isAfter(to) }
        .filter { date ->
            val days = ChronoUnit.DAYS.between(startDate, date)
            when (rule.mode) {
                ChoreRepeatMode.NONE -> date == startDate
                ChoreRepeatMode.DAILY -> true
                ChoreRepeatMode.WEEKLY -> date.dayOfWeek in rule.weekdays
                ChoreRepeatMode.BIWEEKLY -> date.dayOfWeek in rule.weekdays &&
                    ChronoUnit.WEEKS.between(weeklyStart, weekStart(date)) % 2 == 0L
                ChoreRepeatMode.MONTHLY -> {
                    val months = ChronoUnit.MONTHS.between(
                        YearMonth.from(startDate), YearMonth.from(date)
                    )
                    months >= 0 && date.dayOfMonth == min(startDate.dayOfMonth, date.lengthOfMonth())
                }
                ChoreRepeatMode.CUSTOM -> days % rule.intervalDays.coerceIn(1, 30) == 0L
            }
        }.toList()
}


/**
 * Zero-based occurrence index without walking the history from startDate.
 * Used to continue round-robin assignments after a long time or restored backup.
 */
fun recurrenceOrdinal(startDate: LocalDate, rule: ChoreRepeat, date: LocalDate): Long {
    require(!date.isBefore(startDate))
    val days = ChronoUnit.DAYS.between(startDate, date)
    return when (rule.mode) {
        ChoreRepeatMode.NONE -> 0L
        ChoreRepeatMode.DAILY -> days
        ChoreRepeatMode.CUSTOM -> days / rule.intervalDays.coerceIn(1, 30)
        ChoreRepeatMode.MONTHLY ->
            ChronoUnit.MONTHS.between(YearMonth.from(startDate), YearMonth.from(date))
        ChoreRepeatMode.WEEKLY -> {
            val fullWeeks = days / 7
            val remaining = (days % 7).toInt()
            fullWeeks * rule.weekdays.size + (0 until remaining).count { index ->
                startDate.plusDays(index.toLong()).dayOfWeek in rule.weekdays
            }
        }
        ChoreRepeatMode.BIWEEKLY -> {
            val anchor = weekStart(startDate)
            fun before(bound: LocalDate): Long {
                val offset = ChronoUnit.DAYS.between(anchor, bound)
                val fullCycles = offset / 14
                val remaining = (offset % 14).toInt()
                return fullCycles * rule.weekdays.size +
                    (0 until remaining).count { index ->
                        index < 7 && anchor.plusDays(index.toLong()).dayOfWeek in rule.weekdays
                    }
            }
            before(date) - before(startDate)
        }
    }
}

fun orderedParticipants(selected: List<String>, displayedMembers: List<String>): List<String> =
    displayedMembers.distinct().filter { it in selected }

fun assignedOwners(
    rule: ChoreAssignment,
    count: Int,
    points: Int,
    baseline: Map<String, Int> = emptyMap(),
    firstTurn: Long = 0L
): List<String> {
    val members = rule.members.distinct()
    if (members.isEmpty()) return emptyList()
    val loads = members.associateWith { baseline[it] ?: 0 }.toMutableMap()
    return (0 until count).map { index ->
        val member = when (rule.mode) {
            ChoreAssignmentMode.FIXED -> members.first()
            ChoreAssignmentMode.ROUND_ROBIN -> members[((firstTurn + index) % members.size).toInt()]
            ChoreAssignmentMode.BALANCED -> members.minBy { loads.getValue(it) }
        }
        loads[member] = loads.getValue(member) + points
        member
    }
}

fun workloadBaseline(
    chores: List<DemoChore>,
    draft: ChoreEditorDraft,
    today: LocalDate
): Map<String, Int> =
    chores.filter { task ->
        task.definition.id != draft.editingId &&
            !task.date.isBefore(today) && task.date.isBefore(today.plusDays(7))
    }.groupBy { it.definition.owner }.mapValues { (_, tasks) ->
        tasks.sumOf { it.definition.points }
    }

// Count occurrences rather than elapsed days. Preserve the existing phase of
// older schedules even if an earlier edit restarted their rotation mid-cycle.
private fun firstRotationTurn(draft: ChoreEditorDraft, first: LocalDate): Long {
    if (draft.assignment.mode != ChoreAssignmentMode.ROUND_ROBIN) return 0
    val ordinal = recurrenceOrdinal(draft.startDate, draft.repeat, first)
    val reference = draft.rotationReference ?: return ordinal
    val definition = reference.definition
    if (definition.id != draft.editingId || definition.startDate != draft.startDate ||
        definition.recurrence != draft.repeat || definition.assignment != draft.assignment ||
        nextChoreDates(draft.startDate, draft.repeat, reference.date, reference.date).isEmpty()
    ) return ordinal
    val index = draft.assignment.members.indexOf(definition.owner)
    if (index < 0) return ordinal
    val previous = recurrenceOrdinal(draft.startDate, draft.repeat, reference.date)
    val size = draft.assignment.members.size
    return ordinal + (index - previous % size + size) % size
}

fun previewDraftInstances(
    draft: ChoreEditorDraft,
    today: LocalDate,
    baseline: Map<String, Int> = emptyMap(),
    daysAhead: Long = 62
): List<DemoChore> {
    if (draft.repeatEnded) return emptyList()
    val dates = nextChoreDates(draft.startDate, draft.repeat, today, today.plusDays(daysAhead))
    val first = dates.firstOrNull() ?: return emptyList()
    val people = assignedOwners(
        draft.assignment, dates.size, draft.points, baseline, firstRotationTurn(draft, first)
    )
    val id = draft.editingId ?: "preview"
    return dates.mapIndexed { index, date ->
        val definition = ChoreDefinition(
            id = id,
            name = draft.name.trim(),
            category = draft.category,
            owner = people[index],
            repeat = repeatDescription(draft.repeat),
            points = draft.points,
            time = draft.time,
            description = draft.description.trim(),
            recurrence = draft.repeat,
            assignment = draft.assignment,
            startDate = draft.startDate
        )
        DemoChore("${id}-${date.toEpochDay()}", definition, date)
    }
}

fun legacyRepeat(label: String, anchor: LocalDate): ChoreRepeat {
    val days = choreWeekdays.filter { choreDayName(it) in label }
    return when {
        label == "매일" -> ChoreRepeat(ChoreRepeatMode.DAILY)
        label.contains("화·금") -> ChoreRepeat(ChoreRepeatMode.WEEKLY, setOf(DayOfWeek.TUESDAY, DayOfWeek.FRIDAY))
        label.startsWith("주 2회") -> ChoreRepeat(ChoreRepeatMode.WEEKLY, setOf(anchor.dayOfWeek, anchor.plusDays(3).dayOfWeek))
        label.startsWith("주 1회") -> ChoreRepeat(ChoreRepeatMode.WEEKLY, setOf(anchor.dayOfWeek))
        label.contains("매월") -> ChoreRepeat(ChoreRepeatMode.MONTHLY)
        days.isNotEmpty() -> ChoreRepeat(ChoreRepeatMode.WEEKLY, days.toSet())
        else -> ChoreRepeat(ChoreRepeatMode.NONE)
    }
}

internal fun List<DemoChore>.rotationReference(id: String?, today: LocalDate): DemoChore? =
    if (id == null) null else asSequence()
        .filter { it.definition.id == id && !it.date.isBefore(today) && !it.completed && !it.skipped }
        .minByOrNull { it.date }

fun draftFromDefinition(
    definition: ChoreDefinition,
    today: LocalDate,
    members: List<String>,
    existing: List<DemoChore> = emptyList()
): ChoreEditorDraft {
    val owner = definition.owner.takeIf { it in members } ?: members.firstOrNull() ?: "나"
    return ChoreEditorDraft(
        editingId = definition.id,
        name = definition.name,
        category = definition.category,
        description = definition.description,
        points = definition.points,
        time = definition.time,
        startDate = definition.startDate ?: today,
        repeat = definition.recurrence ?: legacyRepeat(definition.repeat, today),
        assignment = definition.assignment ?: ChoreAssignment(members = listOf(owner)),
        repeatEnded = definition.repeatEnded,
        rotationReference = existing.rotationReference(definition.id, today)
    )
}
