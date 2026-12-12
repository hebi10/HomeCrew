package com.hebi.homecrew.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.hebi.homecrew.ui.components.HomeCrewPrimaryButton
import com.hebi.homecrew.ui.components.HomeCrewSecondaryButton
import com.hebi.homecrew.ui.components.HomeCrewStatusChip
import com.hebi.homecrew.ui.theme.HomeCrewDimensions
import com.hebi.homecrew.ui.theme.HomeCrewTheme
import com.hebi.homecrew.ui.theme.LocalHomeCrewColors
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.launch

@Composable
fun HomeCrewChoreDetailScreen(
    definition: ChoreDefinition,
    chores: List<DemoChore>,
    today: LocalDate,
    selectedOccurrenceId: String?,
    actingMember: String,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onToggle: (String) -> Unit,
    onSelectOccurrence: (String) -> Unit,
    onDelete: () -> Unit,
    onSkip: (String, String?) -> Unit = { _, _ -> },
    members: List<String> = emptyList(),
    onCorrectPerformer: (DemoChore, String) -> Unit = { _, _ -> },
    onEndRepeat: (() -> Unit)? = null
) {
    BackHandler(onBack = onBack)
    val palette = LocalHomeCrewColors.current
    val occurrences = chores.filter { it.definition.id == definition.id }
    val selected = selectedChoreOccurrence(occurrences, selectedOccurrenceId, today)
    val upcoming = upcomingChoreOccurrences(occurrences, today)
    val missed = missedChoreOccurrences(occurrences, today)
    val finished = recentCompletedChoreOccurrences(occurrences)
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var editingPerformer by rememberSaveable(selected?.id, selected?.completedBy, selected?.completedAtEpochMillis) {
        mutableStateOf(false)
    }
    var showingEnd by rememberSaveable(definition.id) { mutableStateOf(false) }
    var showingDelete by rememberSaveable { mutableStateOf(false) }
    var showingSkip by rememberSaveable { mutableStateOf(false) }
    var skipReason by rememberSaveable { mutableStateOf("") }

    if (editingPerformer && selected != null && selected.completed) {
        AlertDialog(
            onDismissRequest = { editingPerformer = false },
            title = { Text("직접 완료한 사람") },
            text = {
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(members.size) { index ->
                        val member = members[index]
                        TextButton(
                            onClick = {
                                editingPerformer = false
                                onCorrectPerformer(selected, member)
                            },
                            enabled = member != selected.completedBy,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(member) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { editingPerformer = false }) { Text("취소") } }
        )
    }

    fun selectOccurrence(id: String) {
        onSelectOccurrence(id)
        scope.launch { listState.scrollToItem(0) }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = palette.background,
        contentColor = palette.ink
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
            state = listState,
            contentPadding = PaddingValues(
                horizontal = HomeCrewDimensions.screenPadding,
                vertical = HomeCrewDimensions.space16
            ),
            verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space12)
        ) {
            item {
                ScreenHeader(
                    title = definition.name,
                    subtitle = "${definition.category} · 업무량 ${definition.points}점"
                ) { TextButton(onClick = onBack) { Text("뒤로") } }
            }
            item {
                BorderedSection {
                    Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space12)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("선택한 회차", style = MaterialTheme.typography.titleMedium)
                            selected?.let { HomeCrewStatusChip(demoChoreStatus(it, today)) }
                        }
                        if (selected == null) {
                            Text(
                                "조회 가능한 회차가 없습니다. 시작일과 반복 규칙을 확인해 주세요.",
                                color = palette.muted,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        } else {
                            Text(
                                "${selected.date} · ${selected.definition.time}",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "예정 담당자: ${selected.definition.owner}",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            if (selected.completed) {
                                Text(
                                    "실제 완료자: ${selected.completedBy?.takeIf { it.isNotBlank() } ?: "기록 없음"}",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                if (members.any { it != selected.completedBy }) {
                                    TextButton(onClick = { editingPerformer = true }) { Text("완료자 변경") }
                                }
                                recordedCompletionTime(
                                    selected.completedAtEpochMillis, ZoneId.systemDefault()
                                )?.let { dateTime ->
                                    Text(
                                        "완료 시각: $dateTime",
                                        color = palette.muted,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                HomeCrewSecondaryButton(
                                    text = "이 회차 완료 취소",
                                    onClick = { onToggle(selected.id) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    "완료를 취소하면 이 회차의 완료자·완료 시각 기록이 해제됩니다.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.muted
                                )
                            } else {
                                Text(
                                    "완료자 기록: $actingMember (현재 선택된 구성원)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.muted
                                )
                                HomeCrewPrimaryButton(
                                    text = "이 회차 완료 처리",
                                    onClick = { onToggle(selected.id) },
                                    modifier = Modifier.fillMaxWidth(),
                                    completionAction = true
                                )
                                Text(
                                    "선택한 날짜의 회차만 완료 처리됩니다.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.muted
                                )
                            }
                            if (!selected.completed) {
                                HomeCrewSecondaryButton(
                                    text = if (selected.skipped) "건너뛰기 취소" else "이 회차 건너뛰기",
                                    onClick = {
                                        if (selected.skipped) onSkip(selected.id, null)
                                        else {
                                            skipReason = ""
                                            showingSkip = true
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                if (selected.skipped && !selected.skipReason.isNullOrBlank()) {
                                    Text(
                                        "건너뛰기 사유: ${selected.skipReason}",
                                        color = palette.muted,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (definition.description.isNotBlank()) {
                item {
                    BorderedSection {
                        Text(definition.description, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            item {
                BorderedSection {
                    Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)) {
                        SectionHeading("가까운 예정 회차", "${upcoming.size}건")
                        if (upcoming.isEmpty()) {
                            Text(
                                "앞으로 미완료 예정 회차가 없습니다.",
                                color = palette.muted,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        upcoming.forEach { chore ->
                            ChoreOccurrenceSelectRow(
                                chore = chore,
                                today = today,
                                selected = chore.id == selected?.id,
                                onClick = { selectOccurrence(chore.id) }
                            )
                        }
                    }
                }
            }
            if (missed.isNotEmpty()) {
                item {
                    BorderedSection {
                        Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)) {
                            SectionHeading("지난 미완료 회차", "${missed.size}건 표시")
                            missed.forEach { chore ->
                                ChoreOccurrenceSelectRow(
                                    chore = chore,
                                    today = today,
                                    selected = chore.id == selected?.id,
                                    onClick = { selectOccurrence(chore.id) }
                                )
                            }
                        }
                    }
                }
            }
            item {
                BorderedSection {
                    Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)) {
                        SectionHeading("최근 완료 기록", "${finished.size}건")
                        if (finished.isEmpty()) {
                            Text(
                                "완료 기록이 없습니다.",
                                color = palette.muted,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        finished.forEach { chore ->
                            ChoreOccurrenceSelectRow(
                                chore = chore,
                                today = today,
                                selected = chore.id == selected?.id,
                                onClick = { selectOccurrence(chore.id) }
                            )
                        }
                        if (finished.isNotEmpty()) {
                            Text(
                                "완료 기록을 선택하면 해당 회차로 이동하여 완료를 취소할 수 있습니다.",
                                color = palette.muted,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
            item {
                BorderedSection {
                    Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)) {
                        SectionHeading("집안일 규칙")
                        Text("반복: ${definition.repeat}", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "담당 방식: ${definition.assignment?.mode?.label ?: "고정 담당"}",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            "참여자: ${definition.assignment?.members?.joinToString(" · ") ?: definition.owner}",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            "시작일: ${definition.startDate?.toString() ?: "시작일 정보 없음"}",
                            color = palette.muted,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
            item(key = "reminder-" + definition.id) {
                ChoreReminderControl(definition)
            }
            item {
                HomeCrewSecondaryButton(
                    text = "집안일 수정",
                    onClick = onEdit,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (onEndRepeat != null && isRecurringChore(definition, today) &&
                occurrences.any { !it.date.isAfter(today) || it.completed || it.skipped }
            ) {
                item {
                    HomeCrewSecondaryButton(text = "오늘까지만 반복", onClick = { showingEnd = true },
                        modifier = Modifier.fillMaxWidth())
                }
            }
            item {
                TextButton(onClick = { showingDelete = true }) {
                    Text("집안일 삭제", color = palette.error)
                }
            }
            item {
                Text(
                    "수정 시 기존 완료·과거 회차를 보존하며, 삭제 시 해당 집안일의 관련 기록이 모두 제거됩니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.muted
                )
            }
        }
    }

    if (showingSkip && selected != null) {
        AlertDialog(
            onDismissRequest = { showingSkip = false },
            title = { Text("이 회차를 건너뛸까요?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)) {
                    Text("완료 실적에 포함되지 않으며 기록은 이 기기에 남습니다.")
                    OutlinedTextField(
                        value = skipReason,
                        onValueChange = { if (it.length <= 120) skipReason = it },
                        label = { Text("사유 (선택)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showingSkip = false
                    onSkip(selected.id, skipReason)
                }) { Text("건너뛰기") }
            },
            dismissButton = {
                TextButton(onClick = { showingSkip = false }) { Text("취소") }
            }
        )
    }

    if (showingEnd && onEndRepeat != null) {
        AlertDialog(
            onDismissRequest = { showingEnd = false },
            title = { Text("오늘까지만 반복할까요?") },
            text = { Text("내일부터 예정된 미완료 일정만 없앱니다. 오늘과 지난 일정, 완료·건너뜀 기록은 유지됩니다.") },
            confirmButton = {
                TextButton(onClick = {
                    showingEnd = false
                    onEndRepeat()
                }) { Text("반복 종료") }
            },
            dismissButton = { TextButton(onClick = { showingEnd = false }) { Text("취소") } }
        )
    }

    if (showingDelete) {
        AlertDialog(
            onDismissRequest = { showingDelete = false },
            title = { Text("집안일을 삭제할까요?") },
            text = {
                Text(
                    "${definition.name}의 예정 회차와 완료 기록을 이 기기에서 모두 삭제합니다. 되돌릴 수 없습니다."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showingDelete = false
                    onDelete()
                }) {
                    Text("삭제", color = palette.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showingDelete = false }) { Text("취소") }
            }
        )
    }
}

@Composable
private fun ChoreOccurrenceSelectRow(
    chore: DemoChore,
    today: LocalDate,
    selected: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalHomeCrewColors.current
    val status = demoChoreStatus(chore, today)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = HomeCrewDimensions.taskRowMinHeight)
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = "회차 선택: ${status.label} · ${chore.date}"
            }
            .padding(vertical = HomeCrewDimensions.space8),
        verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space4)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "${chore.date} · ${chore.definition.time}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
            )
            Text(
                if (selected) "선택됨" else status.label,
                style = MaterialTheme.typography.labelMedium,
                color = palette.muted
            )
        }
        Text(
            if (chore.completed) {
                val performer = chore.completedBy?.takeIf { it.isNotBlank() }
                val doneAt = recordedCompletionTime(
                    chore.completedAtEpochMillis, ZoneId.systemDefault()
                )
                listOfNotNull(
                    "실제 완료자: ${performer ?: "기록 없음"}",
                    doneAt?.let { "완료 시각: $it" }
                ).joinToString(" · ")
            } else {
                "예정 담당자: ${chore.definition.owner}"
            },
            style = MaterialTheme.typography.bodySmall,
            color = palette.muted
        )
    }
}

@Preview(showBackground = true, widthDp = 393, heightDp = 852)
@Composable
private fun PreviewChoreDetailLight() {
    val today = LocalDate.of(2026, 11, 10)
    val task = sampleChores(today).first { it.date == today }
    HomeCrewTheme(darkTheme = false) {
        HomeCrewChoreDetailScreen(
            task.definition,
            sampleChores(today), today, task.id, "나",
            {}, {}, {}, {}, {}
        )
    }
}

@Preview(showBackground = true, widthDp = 393, heightDp = 852)
@Composable
private fun PreviewChoreDetailDark() {
    val today = LocalDate.of(2026, 11, 10)
    val task = sampleChores(today).first { it.date == today }
    HomeCrewTheme(darkTheme = true) {
        HomeCrewChoreDetailScreen(
            task.definition,
            sampleChores(today), today, task.id, "나",
            {}, {}, {}, {}, {}
        )
    }
}
