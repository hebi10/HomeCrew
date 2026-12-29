package com.hebi.homecrew.ui.screens

import com.hebi.homecrew.ui.setup.HouseholdSetup
import java.time.DayOfWeek
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChoreEditingTest {
    private val today = LocalDate.of(2026, 11, 10)
    private val members = listOf("나", "지민", "민수")

    private fun draft() = ChoreEditorDraft(
        name = "설거지",
        category = "주방",
        startDate = today,
        assignment = ChoreAssignment(members = listOf("나"))
    )

    @Test
    fun monthlyRecurrenceAdjustsEndOfMonthAndLeapYear() {
        val start = LocalDate.of(2028, 1, 31)
        val dates = nextChoreDates(
            start, ChoreRepeat(ChoreRepeatMode.MONTHLY),
            start, LocalDate.of(2028, 4, 30)
        )
        assertEquals(
            listOf(
                LocalDate.of(2028, 1, 31),
                LocalDate.of(2028, 2, 29),
                LocalDate.of(2028, 3, 31),
                LocalDate.of(2028, 4, 30)
            ), dates
        )
    }

    @Test
    fun weeklyAndBiweeklyHonorWeekdayAndAnchor() {
        val weekly = ChoreRepeat(ChoreRepeatMode.WEEKLY, setOf(DayOfWeek.TUESDAY))
        val biweekly = weekly.copy(mode = ChoreRepeatMode.BIWEEKLY)
        assertEquals(
            listOf(today, today.plusDays(7), today.plusDays(14)),
            nextChoreDates(today, weekly, today, today.plusDays(14))
        )
        assertEquals(
            listOf(today, today.plusDays(14)),
            nextChoreDates(today, biweekly, today, today.plusDays(14))
        )
    }

    @Test
    fun nonRepeatingAndCustomIntervalsAreDeterministic() {
        assertEquals(
            listOf(today),
            nextChoreDates(today, ChoreRepeat(), today, today.plusDays(30))
        )
        assertEquals(
            listOf(today, today.plusDays(3), today.plusDays(6)),
            nextChoreDates(
                today, ChoreRepeat(ChoreRepeatMode.CUSTOM, intervalDays = 3),
                today, today.plusDays(8)
            )
        )
    }


    @Test
    fun recurrenceOrdinalsMatchGeneratedDatesAndAvoidHistoryMaterialization() {
        val start = LocalDate.of(2028, 1, 31)
        val rules = listOf(
            ChoreRepeat(ChoreRepeatMode.NONE),
            ChoreRepeat(ChoreRepeatMode.DAILY),
            ChoreRepeat(ChoreRepeatMode.CUSTOM, intervalDays = 3),
            ChoreRepeat(ChoreRepeatMode.WEEKLY, setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY)),
            ChoreRepeat(ChoreRepeatMode.BIWEEKLY, setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY)),
            ChoreRepeat(ChoreRepeatMode.MONTHLY)
        )
        rules.forEach { rule ->
            val dates = nextChoreDates(start, rule, start, start.plusDays(180))
            dates.forEachIndexed { index, date ->
                assertEquals(index.toLong(), recurrenceOrdinal(start, rule, date))
            }
        }
        val ancientStart = LocalDate.ofEpochDay(-365_000_000)
        assertEquals(
            java.time.temporal.ChronoUnit.DAYS.between(ancientStart, today),
            recurrenceOrdinal(ancientStart, ChoreRepeat(ChoreRepeatMode.DAILY), today)
        )
    }

    @Test
    fun weeklyEditRespectsPassedTurnsAndExistingRotationOffset() {
        val rule = draft().copy(
            editingId = "weekly",
            startDate = today.minusDays(1),
            repeat = ChoreRepeat(ChoreRepeatMode.WEEKLY, setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY)),
            assignment = ChoreAssignment(ChoreAssignmentMode.ROUND_ROBIN, members)
        )
        val expected = previewDraftInstances(rule, today)
        assertEquals(listOf("지민", "민수", "나"), expected.take(3).map { it.definition.owner })
        // Older schedules may have restarted mid-cycle. Do not move an existing turn.
        val shifted = expected.first().let { it.copy(definition = it.definition.copy(owner = "민수")) }
        val edit = draftFromDefinition(shifted.definition, today, members, listOf(shifted))
            .copy(description = "설명만 수정")
        assertEquals(listOf("민수", "나", "지민"), upcomingEditorOccurrences(edit, today).map { it.owner })
        assertEquals("나", upcomingEditorOccurrences(edit.copy(startDate = today), today).first().owner)
    }

    @Test
    fun ownerRotationAndWeightedBalanceBehaveDeterministically() {
        val roundRobin = ChoreAssignment(ChoreAssignmentMode.ROUND_ROBIN, members)
        assertEquals(
            listOf("나", "지민", "민수", "나"),
            assignedOwners(roundRobin, 4, 3)
        )
        val balanced = ChoreAssignment(ChoreAssignmentMode.BALANCED, listOf("나", "지민"))
        assertEquals(
            listOf("지민", "지민", "나"),
            assignedOwners(balanced, 3, 2, mapOf("나" to 4, "지민" to 0))
        )
    }

    @Test
    fun oneTimeDateGuardOnlyAllowsUnchangedHistory() {
        val past = draft().copy(startDate = today.minusDays(1))
        assertNotNull(saveValidationError(past, members, today, null))
        val edited = past.copy(editingId = "dish")
        assertNotNull(saveValidationError(edited, members, today, today))
        assertNotNull(saveValidationError(edited, members, today, null))
        assertNull(saveValidationError(edited, members, today, past.startDate))
        assertNull(saveValidationError(draft(), members, today, null))
        assertNull(saveValidationError(past.copy(repeat = ChoreRepeat(ChoreRepeatMode.DAILY)), members, today, null))

        val model = DemoChoreViewModel()
        model.configureHousehold(HouseholdSetup("우리 집", members, "나", emptyList()))
        model.openEditor(null, members, model.today.minusDays(1))
        model.editDraft { it.copy(name = "어제") }
        assertNull(model.saveEditor(members))
        assertTrue(model.definitions.value.isEmpty())
    }

    @Test
    fun validatesRequiredFieldsRepeatAndKnownMembers() {
        assertNull(validationError(draft(), members))
        assertNotNull(validationError(draft().copy(name = "  "), members))
        assertNotNull(validationError(draft().copy(points = 7), members))
        assertNotNull(validationError(draft().copy(time = "31:90"), members))
        assertNotNull(validationError(draft().copy(description = "a".repeat(301)), members))
        assertNotNull(validationError(draft().copy(
            repeat = ChoreRepeat(ChoreRepeatMode.WEEKLY)
        ), members))
        assertNotNull(validationError(draft().copy(
            assignment = ChoreAssignment(members = listOf("없는 사람"))
        ), members))
        assertNotNull(validationError(draft().copy(
            assignment = ChoreAssignment(members = emptyList())
        ), members))
    }

    @Test
    fun editorAcceptsLimitsAndRejectsValuesJustOutsideThem() {
        val value = draft().copy(name = "  " + "일".repeat(40) + " ", description = "일".repeat(300))
        assertEquals(6, choreCategories.size)
        choreCategories.forEach { category ->
            assertNull(validationError(value.copy(category = category), members))
        }
        assertNotNull(validationError(value.copy(name = "일".repeat(41)), members))
        assertNotNull(validationError(value.copy(description = "일".repeat(301)), members))
        for (points in 0..6) {
            assertEquals(points in 1..5, validationError(value.copy(points = points), members) == null)
        }
        for (days in listOf(0, 1, 30, 31)) {
            val custom = ChoreRepeat(ChoreRepeatMode.CUSTOM, intervalDays = days)
            assertEquals(days in 1..30, validationError(value.copy(repeat = custom), members) == null)
        }
    }

    @Test
    fun weekendAndBalancedPreviewsMatchTheFirstThreeSavedOccurrences() {
        val saturday = LocalDate.of(2026, 12, 12)
        val weekend = ChoreRepeat(ChoreRepeatMode.WEEKLY, setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY))
        assertEquals(
            listOf(saturday, saturday.plusDays(1), saturday.plusDays(7)),
            repeatPreviewDates(saturday, saturday, weekend)
        )

        val model = DemoChoreViewModel()
        model.configureHousehold(HouseholdSetup("우리 집", members, "나", emptyList()))
        // One 2-point chore for the first member and two 4-point chores for the second.
        listOf("나" to 2, "지민" to 4, "지민" to 4).forEachIndexed { index, (owner, points) ->
            model.openEditor(null, members)
            model.editDraft {
                it.copy(name = "기존 집안일 $index", points = points, assignment = ChoreAssignment(members = listOf(owner)))
            }
            assertNotNull(model.saveEditor(members))
        }
        model.openEditor(null, members)
        model.editDraft {
            it.copy(
                name = "주말 설거지", points = 4, repeat = weekend,
                assignment = ChoreAssignment(ChoreAssignmentMode.BALANCED, members.take(2))
            )
        }
        val value = requireNotNull(model.editor.value)
        val baseline = workloadBaseline(model.chores.value, value, model.today)
        val preview = upcomingEditorOccurrences(value, model.today, baseline)
        assertEquals(listOf("나", "나", "지민"), preview.map { it.owner })
        val id = requireNotNull(model.saveEditor(members))
        val saved = model.chores.value.filter { it.definition.id == id }.take(3)
        assertEquals(preview, saved.map { EditorOccurrencePreview(it.date, it.definition.time, it.definition.owner) })
    }

    @Test
    fun roundRobinUsesDisplayedMemberOrderNotCheckboxClickOrder() {
        val selectedByClick = listOf("민수", "지민")
        val ordered = orderedParticipants(selectedByClick, members)
        assertEquals(listOf("지민", "민수"), ordered)
        assertEquals(
            listOf("지민", "민수", "지민"),
            assignedOwners(ChoreAssignment(ChoreAssignmentMode.ROUND_ROBIN, ordered), 3, 2)
        )

        val model = DemoChoreViewModel()
        model.configureHousehold(HouseholdSetup("우리 집", members, "나", emptyList()))
        model.openEditor(null, members)
        model.editDraft {
            it.copy(
                name = "순번 배정",
                repeat = ChoreRepeat(ChoreRepeatMode.DAILY),
                assignment = ChoreAssignment(ChoreAssignmentMode.ROUND_ROBIN, selectedByClick)
            )
        }
        assertNotNull(model.saveEditor(members))
        assertEquals(
            listOf("지민", "민수", "지민"),
            (0L..2L).map { days ->
                tasksForDay(model.chores.value, model.today.plusDays(days))
                    .single().definition.owner
            }
        )
    }

    @Test
    fun viewModelCreatesEditsAndDeletesSessionChore() {
        val model = DemoChoreViewModel()
        model.configureHousehold(HouseholdSetup("우리 집", members, "나", emptyList()))
        assertTrue(model.definitions.value.isEmpty())

        model.openEditor(null, members)
        model.editDraft {
            it.copy(name = "테스트 집안일", category = "청소",
                repeat = ChoreRepeat(ChoreRepeatMode.DAILY),
                assignment = ChoreAssignment(
                    ChoreAssignmentMode.ROUND_ROBIN, listOf("나", "지민")
                ))
        }
        val id = model.saveEditor(members)
        assertNotNull(id)
        val actualId = requireNotNull(id)
        assertEquals(listOf("테스트 집안일"), model.definitions.value.map { it.name })
        assertEquals("나", tasksForDay(model.chores.value, model.today).single().definition.owner)
        assertEquals(
            "지민", tasksForDay(model.chores.value, model.today.plusDays(1)).single().definition.owner
        )

        val completedId = tasksForDay(model.chores.value, model.today).single().id
        model.toggleCompleted(completedId)
        model.openEditor(model.definitions.value.single(), members)
        model.editDraft { it.copy(name = "이름 수정") }
        assertEquals(actualId, model.saveEditor(members))
        assertEquals(1, model.chores.value.count { it.id == completedId })
        assertTrue(model.chores.value.single { it.id == completedId }.completed)
        assertEquals(
            "이름 수정",
            tasksForDay(model.chores.value, model.today.plusDays(1)).single().definition.name
        )

        model.deleteDefinition(actualId)
        assertTrue(model.definitions.value.isEmpty())
        assertFalse(model.chores.value.any { it.definition.id == actualId })
    }
}
