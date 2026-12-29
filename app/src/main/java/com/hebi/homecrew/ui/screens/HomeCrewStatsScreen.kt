package com.hebi.homecrew.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.hebi.homecrew.ui.components.HomeCrewFilterChip
import com.hebi.homecrew.ui.model.ChoreStatus
import com.hebi.homecrew.ui.theme.HomeCrewDimensions
import com.hebi.homecrew.ui.theme.HomeCrewTheme
import com.hebi.homecrew.ui.theme.LocalHomeCrewColors
import java.time.LocalDate

internal data class MemberWorkload(val assigned: Int, val doneAssigned: Int, val actual: Int)

internal fun memberWorkload(chores: List<DemoChore>, name: String): MemberWorkload {
    val assigned = chores.filter { it.definition.owner == name }
    val summary = summaryFor(assigned)
    val actual = chores.filter { it.completed && it.completedBy == name }.sumOf { it.definition.points }
    return MemberWorkload(summary.assignedPoints, summary.completedPoints, actual)
}

internal fun overdueCount(chores: List<DemoChore>, today: LocalDate) =
    chores.count { demoChoreStatus(it, today) == ChoreStatus.OVERDUE }

internal fun statsMember(selected: String?, members: List<String>) = selected?.takeIf { it in members }

enum class StatisticsPeriod(val label: String) {
    WEEK("이번 주"),
    MONTH("이번 달")
}

@Composable
fun HomeCrewStatsScreen(
    today: LocalDate,
    chores: List<DemoChore>,
    members: List<String> = listOf("나", "지민")
) {
    val palette = LocalHomeCrewColors.current
    var period by rememberSaveable { mutableStateOf(StatisticsPeriod.WEEK) }
    val periodChores = when (period) {
        StatisticsPeriod.WEEK -> tasksForWeek(chores, today)
        StatisticsPeriod.MONTH -> tasksForMonth(chores, today)
    }
    var selectedMember by rememberSaveable { mutableStateOf<String?>(null) }
    val activeMember = statsMember(selectedMember, members)
    val visibleChores = if (activeMember == null) periodChores else {
        periodChores.filter { it.definition.owner == activeMember }
    }
    val summary = summaryFor(visibleChores)
    val toDate = summaryFor(visibleChores.filterNot { it.date.isAfter(today) })
    val memberPoints = members.associateWith { memberWorkload(periodChores, it) }
    val maxPoints = memberPoints.values.maxOfOrNull { maxOf(it.assigned, it.actual) }?.coerceAtLeast(1) ?: 1
    val overdue = overdueCount(visibleChores, today)
    val unattributed = periodChores.count { it.completed && (it.completedBy == null || it.completedBy !in members) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            horizontal = HomeCrewDimensions.screenPadding,
            vertical = HomeCrewDimensions.space16
        ),
        verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space12)
    ) {
        item {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val periods: @Composable () -> Unit = {
                    StatisticsPeriod.entries.forEach { choice ->
                        HomeCrewFilterChip(
                            label = choice.label,
                            selected = choice == period,
                            onClick = { period = choice }
                        )
                    }
                }
                val gap = Arrangement.spacedBy(HomeCrewDimensions.space8)
                if (maxWidth >= (280 * LocalDensity.current.fontScale.coerceAtLeast(1f)).dp) {
                    ScreenHeader("통계") {
                        Row(horizontalArrangement = gap) { periods() }
                    }
                } else {
                    Column(verticalArrangement = gap) {
                        ScreenHeader("통계")
                        FlowRow(horizontalArrangement = gap) { periods() }
                    }
                }
            }
        }
        item {
            androidx.compose.foundation.lazy.LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(members.size + 1) { index ->
                    val name = members.getOrNull(index - 1)
                    HomeCrewFilterChip(
                        label = name ?: "전체 구성원",
                        selected = activeMember == name,
                        onClick = { selectedMember = name }
                    )
                }
            }
        }
        item {
            CompletionOverview(
                period = period,
                summary = summary,
                selectedMember = activeMember,
                toDate = toDate,
                overdue = overdue,
                personalPoints = activeMember?.let { memberPoints[it]?.actual }
            )
        }
        if (visibleChores.isNotEmpty()) {
            item {
                BorderedSection {
                    Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space12)) {
                        SectionHeading(
                            if (period == StatisticsPeriod.WEEK) "요일별 완료 현황" else "주차별 완료 현황",
                            "단위 · 건"
                        )
                        PeriodBarChart(
                            today = today,
                            period = period,
                            chores = visibleChores,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
        item {
            BorderedSection {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    SectionHeading("구성원별 분담", "전체")
                    Text("배정은 맡은 일, 직접 완료는 다른 사람을 도와준 일까지 합한 점수입니다.",
                        style = MaterialTheme.typography.bodySmall, color = palette.muted)
                    if (unattributed > 0) {
                        Text("완료자를 확인할 수 없는 ${unattributed}건은 개인 점수에서 제외했습니다.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    memberPoints.forEach { (name, points) ->
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(name, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "배정 ${points.assigned}점",
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                            LinearProgressIndicator(
                                progress = { points.assigned.toFloat() / maxPoints },
                                modifier = Modifier.fillMaxWidth().height(7.dp).clearAndSetSemantics {},
                                color = palette.ink,
                                trackColor = palette.subtle,
                                gapSize = 0.dp,
                                drawStopIndicator = {}
                            )
                            Text("맡은 일 중 완료 ${points.doneAssigned}점 · 직접 완료 ${points.actual}점",
                                style = MaterialTheme.typography.bodySmall, color = palette.muted)
                            LinearProgressIndicator(
                                progress = { points.actual.toFloat() / maxPoints },
                                modifier = Modifier.fillMaxWidth().height(5.dp).clearAndSetSemantics {},
                                color = palette.ink,
                                trackColor = palette.subtle,
                                gapSize = 0.dp,
                                drawStopIndicator = {}
                            )
                        }
                    }
                }
            }
        }
        item {
            BorderedSection {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionHeading("집계 기준")
                    Text(
                        "완료 ${summary.completed} / 대상 ${summary.total}건 · 지난 미완료 ${overdue}건",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        "완료율은 담당자 기준입니다. 미래 일정과 건너뛴 일도 전체 건수에 포함합니다. 건너뛴 일은 지난 미완료에서 제외합니다.",
                        color = palette.muted,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
        item {
            Text(
                "업무량은 집안일마다 정한 1~5점을 더한 값입니다.",
                color = palette.muted,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun CompletionOverview(
    period: StatisticsPeriod,
    summary: ChoreSummary,
    selectedMember: String?,
    toDate: ChoreSummary,
    overdue: Int,
    personalPoints: Int?
) {
    val palette = LocalHomeCrewColors.current
    BorderedSection {
        Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "완료율", modifier = Modifier.padding(end = HomeCrewDimensions.space8),
                    style = MaterialTheme.typography.labelLarge, color = palette.muted
                )
                val range = if (period == StatisticsPeriod.WEEK) "이번 주 월요일~일요일" else "이번 달 1일~말일"
                Text(
                    "$range · ${selectedMember ?: "전체 구성원"}",
                    style = MaterialTheme.typography.bodySmall, color = palette.muted
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    if (summary.total == 0) "–" else "${summary.percent}%",
                    style = MaterialTheme.typography.headlineMedium
                )
                if (summary.total > 0) {
                    Text(
                        "${summary.completed} / ${summary.total}건",
                        modifier = Modifier.align(Alignment.CenterVertically),
                        color = palette.muted,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            if (summary.total == 0) {
                Text("배정된 집안일이 없습니다", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "다른 구성원이나 기간을 선택해 보세요.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.muted
                )
            } else {
                LinearProgressIndicator(
                    progress = { summary.percent.coerceIn(0, 100) / 100f },
                    modifier = Modifier.fillMaxWidth().height(7.dp),
                    color = palette.ink,
                    trackColor = palette.subtle,
                    gapSize = 0.dp,
                    drawStopIndicator = {}
                )
                Text(
                    "${period.label} 전체 ${summary.completed}/${summary.total}건 · 오늘까지 ${toDate.completed}/${toDate.total}건",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    "지난 미완료 ${overdue}건 · 건너뜀 ${summary.skipped}건",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.muted
                )
            }
            // A member may have helped others even when nothing was assigned to them.
            val assigned = "${summary.assignedPoints}점"
            val label = if (personalPoints == null) "완료 업무량" else "직접 완료"
            val finished = "${personalPoints ?: summary.completedPoints}점"
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                if (maxWidth >= (252 * scale).dp) {
                    Row(horizontalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)) {
                        SummaryStatCard("배정 업무량", assigned, Modifier.weight(1f))
                        SummaryStatCard(label, finished, Modifier.weight(1f))
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)) {
                        SummaryStatCard("배정 업무량", assigned, Modifier.fillMaxWidth())
                        SummaryStatCard(label, finished, Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryStatCard(
    label: String,
    value: String,
    modifier: Modifier
) {
    val palette = LocalHomeCrewColors.current
    Column(
        modifier = modifier
            .background(palette.subtle, MaterialTheme.shapes.small)
            .padding(horizontal = HomeCrewDimensions.space12, vertical = HomeCrewDimensions.space8)
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space4)
    ) {
        Text(label, color = palette.muted, style = MaterialTheme.typography.bodySmall)
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    }
}

internal fun periodCompletionCounts(
    today: LocalDate,
    period: StatisticsPeriod,
    chores: List<DemoChore>
): List<Int> {
    val weekly = period == StatisticsPeriod.WEEK
    val first = if (weekly) weekStart(today) else today.withDayOfMonth(1)
    val last = if (weekly) first.plusDays(6) else today.withDayOfMonth(today.lengthOfMonth())
    val monday = weekStart(first).toEpochDay()
    val buckets = if (weekly) 7 else (last.toEpochDay() - monday).toInt() / 7 + 1
    val counts = IntArray(buckets)
    for (chore in chores) {
        if (!chore.completed || chore.date.isBefore(first) || chore.date.isAfter(last)) continue
        val offset = (chore.date.toEpochDay() - monday).toInt()
        counts[if (weekly) offset else offset / 7]++
    }
    return counts.asList()
}

@Composable
private fun PeriodBarChart(
    today: LocalDate,
    period: StatisticsPeriod,
    chores: List<DemoChore>,
    modifier: Modifier = Modifier
) {
    val palette = LocalHomeCrewColors.current
    val counts = periodCompletionCounts(today, period, chores)
    val maxCount = counts.maxOrNull()?.coerceAtLeast(1) ?: 1
    val weekly = period == StatisticsPeriod.WEEK
    val start = weekStart(today)
    BoxWithConstraints(modifier) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val cellWidth = maxOf(if (weekly) 26 else 36, maxCount.toString().length * 10 + 8)
        val stacked = maxWidth < (cellWidth * counts.size * scale).dp
        val spacing = Arrangement.spacedBy(HomeCrewDimensions.space8)
        if (stacked) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = spacing) {
                counts.forEachIndexed { index, count ->
                    val label = if (weekly) weekdayLabel(start.plusDays(index.toLong())) else "${index + 1}주"
                    Row(
                        modifier = Modifier.fillMaxWidth().barDescription(label, count, weekly),
                        horizontalArrangement = spacing,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(label, style = MaterialTheme.typography.bodySmall)
                        LinearProgressIndicator(
                            progress = { count.toFloat() / maxCount },
                            modifier = Modifier.weight(1f).height(6.dp),
                            color = palette.ink,
                            trackColor = palette.subtle,
                            gapSize = 0.dp,
                            drawStopIndicator = {}
                        )
                        Text("${count}건", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        } else {
            val barHeight = 64.dp
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                counts.forEachIndexed { index, count ->
                    val label = if (weekly) weekdayLabel(start.plusDays(index.toLong())) else "${index + 1}주"
                    Column(
                        modifier = Modifier.weight(1f).barDescription(label, count, weekly),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            count.toString(),
                            modifier = Modifier.padding(bottom = HomeCrewDimensions.space4),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.muted
                        )
                        Box(
                            modifier = Modifier.fillMaxWidth().height(barHeight),
                            contentAlignment = Alignment.BottomCenter
                        ) {
                            if (count > 0) {
                                Box(
                                    Modifier.fillMaxWidth(0.52f)
                                        .height((barHeight * (count.toFloat() / maxCount)).coerceAtLeast(1.dp))
                                        .background(palette.ink, RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp))
                                )
                            }
                        }
                        HorizontalDivider(color = palette.border)
                        Text(
                            label,
                            modifier = Modifier.padding(top = HomeCrewDimensions.space4),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.muted
                        )
                    }
                }
            }
        }
    }
}

private fun Modifier.barDescription(label: String, count: Int, weekly: Boolean) = clearAndSetSemantics {
    val bucket = if (weekly) "${label}요일" else "${label}차"
    contentDescription = "$bucket 완료 ${count}건"
}

@Preview(showBackground = true, widthDp = 393, heightDp = 852)
@Composable
private fun PreviewStatsLight() {
    val today = LocalDate.of(2026, 11, 10)
    HomeCrewTheme(darkTheme = false) {
        HomeCrewStatsScreen(today, sampleChores(today))
    }
}

@Preview(showBackground = true, widthDp = 393, heightDp = 852)
@Composable
private fun PreviewStatsDark() {
    val today = LocalDate.of(2026, 11, 10)
    HomeCrewTheme(darkTheme = true) {
        HomeCrewStatsScreen(today, sampleChores(today))
    }
}
