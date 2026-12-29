package com.hebi.homecrew.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.hebi.homecrew.ui.components.HomeCrewFilterChip
import com.hebi.homecrew.ui.theme.HomeCrewDimensions
import com.hebi.homecrew.ui.theme.HomeCrewTheme
import com.hebi.homecrew.ui.theme.LocalHomeCrewColors
import java.time.LocalDate

enum class CalendarMode(val title: String) {
    MONTH("월"),
    WEEK("주"),
    DAY("일")
}

// Empty member names are invalid. A real member may be named "전체".
internal const val ALL_SCHEDULE_MEMBERS = ""

internal fun useSchedulePanes(widthDp: Float, fontScale: Float, mode: CalendarMode): Boolean =
    mode != CalendarMode.DAY && widthDp >= 720f * fontScale.coerceIn(1f, 1.35f)
private const val SCHEDULE_DAYS_AHEAD = 62L

internal data class ScheduleDaySummary(val total: Int, val completed: Int) {
    val statusLabel: String
        get() = when {
            total == 0 -> "–"
            completed == total -> "완료"
            completed == 0 -> "${total}건"
            else -> "${completed}/${total}"
        }
}

internal fun scheduleChoresForMember(
    chores: List<DemoChore>,
    member: String
): List<DemoChore> =
    if (member == ALL_SCHEDULE_MEMBERS) chores
    else chores.filter { it.definition.owner == member }

internal fun scheduleDaySummaries(chores: List<DemoChore>): Map<LocalDate, ScheduleDaySummary> =
    chores.groupBy { it.date }.mapValues { (_, tasks) ->
        ScheduleDaySummary(tasks.size, tasks.count { it.completed })
    }

internal fun scheduleWeek(selected: LocalDate): List<LocalDate> {
    val start = weekStart(selected)
    return List(7) { start.plusDays(it.toLong()) }
}

internal fun movedScheduleDate(
    date: LocalDate,
    mode: CalendarMode,
    offset: Long
): LocalDate = when (mode) {
    CalendarMode.MONTH -> date.plusMonths(offset)
    CalendarMode.WEEK -> date.plusWeeks(offset)
    CalendarMode.DAY -> date.plusDays(offset)
}

internal fun canCreateScheduleChore(date: LocalDate, today: LocalDate): Boolean =
    !date.isBefore(today) && !date.isAfter(today.plusDays(SCHEDULE_DAYS_AHEAD))

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun HomeCrewScheduleScreen(
    today: LocalDate,
    chores: List<DemoChore>,
    members: List<String>,
    onToggle: (String) -> Unit,
    onDetails: (DemoChore) -> Unit,
    onAddForDate: (LocalDate, String?) -> Unit,
    initialDate: LocalDate = today,
    onDateViewed: (LocalDate) -> Unit = {}
) {
    val palette = LocalHomeCrewColors.current
    var selectedEpoch by rememberSaveable { mutableLongStateOf(initialDate.toEpochDay()) }
    var mode by rememberSaveable { mutableStateOf(CalendarMode.WEEK) }
    var requestedMember by rememberSaveable { mutableStateOf(ALL_SCHEDULE_MEMBERS) }
    val selectedMember = requestedMember.takeIf { it in members } ?: ALL_SCHEDULE_MEMBERS
    val selected = LocalDate.ofEpochDay(selectedEpoch)
    androidx.compose.runtime.LaunchedEffect(selected) { onDateViewed(selected) }
    val visibleChores = scheduleChoresForMember(chores, selectedMember)
    val summaries = scheduleDaySummaries(visibleChores)
    val selectedChores = tasksForDay(visibleChores, selected)
    val currentSummary = summaries[selected] ?: ScheduleDaySummary(0, 0)
    val canAdd = canCreateScheduleChore(selected, today)
    val dateRange = when (mode) {
        CalendarMode.MONTH -> koreanMonthLabel(selected)
        CalendarMode.WEEK -> {
            val start = weekStart(selected)
            "${start.monthValue}/${start.dayOfMonth} – ${start.plusDays(6).monthValue}/${start.plusDays(6).dayOfMonth}"
        }
        CalendarMode.DAY -> koreanDateLabel(selected)
    }

    val calendar: LazyListScope.() -> Unit = {
        item {
            ScreenHeader(title = "일정") {
                TextButton(onClick = { selectedEpoch = today.toEpochDay() },
                    modifier = Modifier.heightIn(min = HomeCrewDimensions.touchTarget)) { Text("오늘") }
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .background(palette.subtle, MaterialTheme.shapes.small)
                    .selectableGroup()
                    .padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                CalendarMode.entries.forEach { option ->
                    val active = mode == option
                    Box(
                        modifier = Modifier.weight(1f)
                            .heightIn(min = HomeCrewDimensions.touchTarget)
                            .background(
                                if (active) palette.ink else palette.subtle,
                                MaterialTheme.shapes.extraSmall
                            )
                            .selectable(selected = active, onClick = { mode = option }, role = Role.Tab)
                            .semantics {
                                contentDescription = "${option.title} 보기"
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            option.title,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (active) palette.surface else palette.ink
                        )
                    }
                }
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(
                    onClick = {
                        selectedEpoch = movedScheduleDate(selected, mode, -1).toEpochDay()
                    }
                ) {
                    Icon(Icons.Outlined.ChevronLeft, contentDescription = "이전 기간")
                }
                Text(
                    dateRange,
                    modifier = Modifier.weight(1f).testTag("homecrew_schedule_period"),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.titleMedium
                )
                IconButton(
                    onClick = {
                        selectedEpoch = movedScheduleDate(selected, mode, 1).toEpochDay()
                    }
                ) {
                    Icon(Icons.Outlined.ChevronRight, contentDescription = "다음 기간")
                }
            }
        }
        if (mode != CalendarMode.DAY) {
            item {
                CalendarDays(selected, mode) {
                    val selectDay: (LocalDate) -> Unit = { selectedEpoch = it.toEpochDay() }
                    if (mode == CalendarMode.MONTH) {
                        CalendarMonthGrid(selected, today, summaries, selectDay)
                    } else {
                        CalendarWeekStrip(selected, today, summaries, selectDay)
                    }
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space4)) {
                Text(
                    "구성원별 일정",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.muted
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space4),
                    horizontalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)
                ) {
                    (listOf(ALL_SCHEDULE_MEMBERS) + members.distinct()).forEach { name ->
                        HomeCrewFilterChip(
                            label = name.ifEmpty { "전체 구성원" },
                            selected = selectedMember == name,
                            onClick = { requestedMember = name }
                        )
                    }
                }
            }
        }
    }
    val details: LazyListScope.() -> Unit = {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(koreanDateLabel(selected), modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(
                    onClick = { onAddForDate(selected, selectedMember.takeUnless { it == ALL_SCHEDULE_MEMBERS }) },
                    enabled = canAdd,
                    modifier = Modifier.heightIn(min = HomeCrewDimensions.touchTarget).semantics {
                        contentDescription = "선택 날짜에 집안일 추가"
                    }
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null)
                    Text("추가")
                }
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "집안일 ${currentSummary.total}개 · 완료 ${currentSummary.completed}개",
                    color = palette.muted,
                    style = MaterialTheme.typography.bodySmall
                )
                if (selected == today) Text("오늘 일정", color = palette.muted, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (!canAdd) {
            item {
                Text(
                    if (selected.isBefore(today)) "지난 날짜에는 새 집안일을 추가할 수 없습니다."
                    else "집안일 추가는 오늘부터 62일 이내 날짜를 선택해 주세요.",
                    color = palette.muted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        if (selectedChores.isEmpty()) {
            item {
                EmptyResult(
                    "선택한 날짜의 집안일이 없습니다",
                    if (canAdd) "위의 추가 버튼으로 이 날짜에 집안일을 등록할 수 있습니다."
                    else "다른 날짜를 선택해 주세요."
                )
            }
        } else {
            items(selectedChores, key = { it.id }) { task ->
                DemoChoreRow(
                    task = task,
                    today = today,
                    onToggle = { onToggle(task.id) },
                    onDetails = { onDetails(task) }
                )
            }
        }
    }
    val space = Arrangement.spacedBy(HomeCrewDimensions.space8)
    BoxWithConstraints(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
        val split = useSchedulePanes(maxWidth.value, LocalDensity.current.fontScale, mode)
        val paneWidth = if (split) maxWidth / 2 else maxWidth
        val padding = PaddingValues(
            horizontal = if (paneWidth < 376.dp) HomeCrewDimensions.space12 else HomeCrewDimensions.screenPadding,
            vertical = HomeCrewDimensions.space16
        )
        Row(Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxHeight(), contentPadding = padding, verticalArrangement = space
            ) {
                calendar()
                if (!split) details()
            }
            if (split) {
                androidx.compose.runtime.key(selectedEpoch, selectedMember) {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        contentPadding = padding,
                        verticalArrangement = space,
                        content = details
                    )
                }
            }
        }
    }
}

// Match the scaled date circle. A 360dp phone has room for 7 × 48dp
// after the two 12dp side insets, including at 1.6× text.
internal fun calendarMinDayWidth(fontScale: Float): Float =
    maxOf(HomeCrewDimensions.touchTarget.value, 28f * fontScale)

@Composable
private fun CalendarDays(
    selected: LocalDate,
    mode: CalendarMode,
    content: @Composable () -> Unit
) {
    // Scroll the calendar as a whole, so weekday headers always line up with dates.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val minCell = calendarMinDayWidth(density.fontScale).dp
        val gridWidth = maxOf(maxWidth, minCell * 7)
        val scroll = rememberScrollState()
        val viewport = maxWidth
        LaunchedEffect(selected, mode, gridWidth, viewport, scroll.maxValue) {
            if (scroll.maxValue == Int.MAX_VALUE) return@LaunchedEffect
            val center = gridWidth * ((selected.dayOfWeek.value - 0.5f) / 7f)
            val offset = with(density) { (center - viewport / 2).roundToPx() }
            scroll.scrollTo(offset.coerceIn(0, scroll.maxValue))
        }
        Column {
            if (gridWidth > viewport) {
                Text("좌우로 밀어 다른 요일 보기", style = MaterialTheme.typography.bodySmall,
                    color = LocalHomeCrewColors.current.muted)
            }
            Box(Modifier.horizontalScroll(scroll)) {
                Box(Modifier.width(gridWidth)) { content() }
            }
        }
    }
}

@Composable
private fun CalendarWeekStrip(
    selected: LocalDate,
    today: LocalDate,
    summaries: Map<LocalDate, ScheduleDaySummary>,
    onSelect: (LocalDate) -> Unit
) {
    val palette = LocalHomeCrewColors.current
    val dateSize = maxOf(36.dp, (28 * LocalDensity.current.fontScale).dp)
    Row(Modifier.fillMaxWidth().selectableGroup()) {
        scheduleWeek(selected).forEach { day ->
            val active = day == selected
            val summary = summaries[day] ?: ScheduleDaySummary(0, 0)
            Column(
                modifier = Modifier.weight(1f)
                    .selectable(active, role = Role.RadioButton, onClick = { onSelect(day) })
                    .semantics {
                        contentDescription = "${koreanDateLabel(day)}${if (day == today) ", 오늘" else ""}, " +
                            "집안일 ${summary.total}개, 완료 ${summary.completed}개"
                    }
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    if (day == today) "오늘" else weekdayLabel(day),
                    color = if (day == today) palette.ink else palette.muted,
                    style = MaterialTheme.typography.bodyMedium
                )
                Box(
                    modifier = Modifier.size(dateSize).clip(CircleShape)
                        .then(if (active) Modifier.background(palette.ink) else Modifier),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        day.dayOfMonth.toString(),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        color = if (active) palette.surface else palette.ink
                    )
                }
                Box(
                    Modifier.size(5.dp).then(
                        if (summary.total > 0) Modifier.background(palette.ink, CircleShape) else Modifier
                    )
                )
            }
        }
    }
}

@Composable
private fun CalendarMonthGrid(
    selected: LocalDate,
    today: LocalDate,
    summaries: Map<LocalDate, ScheduleDaySummary>,
    onSelect: (LocalDate) -> Unit
) {
    val palette = LocalHomeCrewColors.current
    val first = selected.withDayOfMonth(1)
    val leading = first.dayOfWeek.value - 1
    val days = selected.lengthOfMonth()
    val cells = ((leading + days + 6) / 7) * 7

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(modifier = Modifier.fillMaxWidth()) {
            listOf("월", "화", "수", "목", "금", "토", "일").forEach { name ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(
                        name,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.muted
                    )
                }
            }
        }
        repeat(cells / 7) { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start
            ) {
                repeat(7) { column ->
                    val dayNumber = row * 7 + column - leading + 1
                    if (dayNumber !in 1..days) {
                        Box(Modifier.weight(1f).heightIn(min = 56.dp))
                    } else {
                        val day = first.withDayOfMonth(dayNumber)
                        val summary = summaries[day] ?: ScheduleDaySummary(0, 0)
                        val highlighted = day == selected
                        val foreground = if (highlighted) palette.surface else palette.ink
                        Column(
                            modifier = Modifier.weight(1f)
                                .heightIn(min = 56.dp)
                                .background(
                                    if (highlighted) palette.ink else if (day == today) palette.subtle else palette.surface,
                                    RoundedCornerShape(6.dp)
                                )
                                .clickable { onSelect(day) }
                                .semantics {
                                    contentDescription =
                                        "${koreanDateLabel(day)}, 집안일 ${summary.total}개, 완료 ${summary.completed}개${if (day == today) ", 오늘" else ""}"
                                    this.selected = highlighted
                                }
                                .padding(vertical = 5.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                if (day == today) "${day.dayOfMonth}일" else day.dayOfMonth.toString(),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (day == today) FontWeight.Bold else FontWeight.Normal,
                                color = foreground
                            )
                            Text(
                                summary.statusLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (highlighted) foreground else palette.muted
                            )
                        }
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 393, heightDp = 852)
@Composable
private fun PreviewScheduleLight() {
    val today = LocalDate.of(2026, 11, 10)
    HomeCrewTheme(darkTheme = false) {
        HomeCrewScheduleScreen(today, sampleChores(today), listOf("나", "지민"), {}, {}, { _, _ -> })
    }
}

@Preview(showBackground = true, widthDp = 393, heightDp = 852)
@Composable
private fun PreviewScheduleDark() {
    val today = LocalDate.of(2026, 11, 10)
    HomeCrewTheme(darkTheme = true) {
        HomeCrewScheduleScreen(today, sampleChores(today), listOf("나", "지민"), {}, {}, { _, _ -> })
    }
}
