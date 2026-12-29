package com.hebi.homecrew.ui.screens

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeCrewScheduleScreenTest {
    private val today = LocalDate.of(2026, 11, 11)

    @Test
    fun calendarKeepsSevenTouchTargetsAtLargeFont() {
        assertEquals(336f, calendarMinDayWidth(1.6f) * 7, 0.001f)
        assertEquals(48f, calendarMinDayWidth(1f), 0.001f)
        assertTrue(calendarMinDayWidth(2f) >= 56f)
    }

    @Test
    fun weekKeepsSelectedWeekendAndHouseholdScopeSeparate() {
        val saturday = LocalDate.of(2026, 12, 12)
        val a = DemoChore("a", ChoreDefinition("a", "설거지", "주방", "나", "매일", 2, "20:00"), saturday)
        val b = a.copy(id = "b", definition = a.definition.copy(id = "b", owner = "민지"))
        val days = scheduleWeek(saturday)
        assertEquals(saturday.minusDays(5), days.first())
        assertEquals(saturday.plusDays(1), days.last())
        assertEquals(days, scheduleWeek(saturday.plusDays(1)))
        assertEquals(7, days.distinct().size)
        val household = listOf(a, b, b.copy(id = "c", completed = true))
        assertEquals(ScheduleDaySummary(3, 1), scheduleDaySummaries(household)[saturday])
        assertEquals("1개 남음", remainingLabel(household.filter { it.definition.owner == "나" }))
        assertEquals("남은 할 일 없음", remainingLabel(listOf(a.copy(skippedAtEpochMillis = 1L))))
        assertEquals("모두 완료", remainingLabel(listOf(a.copy(completed = true))))
        assertEquals("오늘 배정 없음", remainingLabel(emptyList()))
    }

    @Test
    fun panesRespectNarrowWindowsAndLargeType() {
        assertFalse(useSchedulePanes(412f, 1f, CalendarMode.WEEK))
        assertTrue(useSchedulePanes(740f, 1f, CalendarMode.WEEK))
        assertFalse(useSchedulePanes(740f, 1.6f, CalendarMode.WEEK))
        assertTrue(useSchedulePanes(1100f, 1.6f, CalendarMode.MONTH))
        assertFalse(useSchedulePanes(1100f, 1f, CalendarMode.DAY))
    }

    @Test
    fun memberNamedAllDoesNotIncludeOtherPeople() {
        val all = DemoChore("one", ChoreDefinition("one", "청소", "청소", "전체", "매일", 2, "09:00"), today)
        val other = all.copy(id = "two", definition = all.definition.copy(id = "two", owner = "친구"))
        val entries = listOf(all, other)
        assertEquals(listOf(all), scheduleChoresForMember(entries, "전체"))
        assertEquals(2, scheduleChoresForMember(entries, ALL_SCHEDULE_MEMBERS).size)
        assertEquals(listOf("one"), filterChoreList(entries.map { it.definition }, entries, today,
            ChoreListSelection(member = "전체")).map { it.definition.id })
    }

    @Test
    fun monthNavigationHandlesLeapDayAndYearBoundary() {
        assertEquals(
            LocalDate.of(2028, 2, 29),
            movedScheduleDate(LocalDate.of(2028, 3, 31), CalendarMode.MONTH, -1)
        )
        assertEquals(
            LocalDate.of(2027, 1, 6),
            movedScheduleDate(LocalDate.of(2026, 12, 30), CalendarMode.WEEK, 1)
        )
        assertEquals(
            LocalDate.of(2027, 1, 1),
            movedScheduleDate(LocalDate.of(2026, 12, 31), CalendarMode.DAY, 1)
        )
    }

    @Test
    fun memberFilterChangesCalendarCountsAndCompletionTogether() {
        val chores = listOf(
            DemoChore("a", ChoreDefinition("a", "청소", "청소", "나", "매일", 2, "10:00"), today),
            DemoChore("b", ChoreDefinition("b", "설거지", "주방", "지민", "매일", 1, "11:00"), today, completed = true),
            DemoChore("c", ChoreDefinition("c", "분리수거", "쓰레기", "나", "매일", 1, "12:00"), today, completed = true),
            DemoChore("d", ChoreDefinition("d", "빨래", "세탁", "지민", "매일", 1, "13:00"), today.plusDays(1))
        )
        assertEquals(
            ScheduleDaySummary(3, 2),
            scheduleDaySummaries(scheduleChoresForMember(chores, ALL_SCHEDULE_MEMBERS))[today]
        )
        assertEquals(
            ScheduleDaySummary(2, 1),
            scheduleDaySummaries(scheduleChoresForMember(chores, "나"))[today]
        )
        assertEquals(
            ScheduleDaySummary(1, 1),
            scheduleDaySummaries(scheduleChoresForMember(chores, "지민"))[today]
        )
        assertEquals(2, scheduleChoresForMember(chores, "지민").size)
        assertEquals("1/2", ScheduleDaySummary(2, 1).statusLabel)
        assertEquals("완료", ScheduleDaySummary(1, 1).statusLabel)
        assertEquals("2건", ScheduleDaySummary(2, 0).statusLabel)
        assertEquals("–", ScheduleDaySummary(0, 0).statusLabel)
    }

    @Test
    fun newChoreDateIsLimitedToPersistedOccurrenceWindow() {
        assertFalse(canCreateScheduleChore(today.minusDays(1), today))
        assertTrue(canCreateScheduleChore(today, today))
        assertTrue(canCreateScheduleChore(today.plusDays(62), today))
        assertFalse(canCreateScheduleChore(today.plusDays(63), today))
    }

    @Test
    fun selectedScheduleDatePrefillsNewDraftWithoutChangingEditorBehavior() {
        val members = listOf("나", "지민")
        val model = DemoChoreViewModel()
        val selectedDate = model.today.plusDays(3)
        model.openEditor(null, members, selectedDate)
        assertEquals(selectedDate, model.editor.value?.startDate)
        assertEquals(listOf("나"), model.editor.value?.assignment?.members)

        model.openEditor(null, members)
        assertEquals(model.today, model.editor.value?.startDate)

        val definition = ChoreDefinition(
            id = "existing",
            name = "기존 집안일",
            category = "주방",
            owner = "지민",
            repeat = "매일",
            points = 2,
            time = "20:00",
            startDate = model.today.minusDays(2)
        )
        model.openEditor(definition, members, selectedDate)
        assertEquals(definition.startDate, model.editor.value?.startDate)
    }
}
