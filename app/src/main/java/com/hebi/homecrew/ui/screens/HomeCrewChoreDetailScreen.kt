package com.hebi.homecrew.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.hebi.homecrew.ui.components.HomeCrewPrimaryButton
import com.hebi.homecrew.ui.components.HomeCrewSecondaryButton
import com.hebi.homecrew.ui.components.HomeCrewStatusChip
import com.hebi.homecrew.ui.theme.HomeCrewDimensions
import com.hebi.homecrew.ui.theme.homeCrewFormWidth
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
    var showingDelete by rememberSaveable(definition.id) { mutableStateOf(false) }
    var skipTargetId by rememberSaveable(definition.id, selected?.id, selected?.completed, selected?.skipped) {
        mutableStateOf<String?>(null)
    }
    var skipReason by rememberSaveable(selected?.id) { mutableStateOf("") }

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

    val history: @Composable () -> Unit = {
        OccurrenceSection(
            "최근 완료 기록", finished, today, selected?.id, ::selectOccurrence,
            emptyMessage = "완료 기록이 없습니다.",
            hint = "완료 기록을 선택하면 해당 회차로 이동하여 완료를 취소할 수 있습니다."
        )
    }

    val actions: @Composable () -> Unit = {
        if (selected != null) {
            OccurrenceActions(selected, onToggle) {
                if (selected.skipped) {
                    onSkip(selected.id, null)
                } else {
                    skipReason = ""
                    skipTargetId = selected.id
                }
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = palette.background,
        contentColor = palette.ink
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).homeCrewFormWidth()) {
            // Keep the actions in the scrollable content on short displays and in split screen.
            val pinActions = maxHeight >= (400 * LocalDensity.current.fontScale.coerceAtLeast(1f)).dp
            Column(Modifier.fillMaxSize()) {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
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
                            subtitle = detailSubtitle(definition, selected),
                            onBack = onBack
                        )
                    }
                    item {
                        BorderedSection {
                            Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)
                                ) {
                                    Text(
                                        "선택한 회차",
                                        style = MaterialTheme.typography.titleMedium,
                                        modifier = Modifier.weight(1f)
                                    )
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
                                        style = MaterialTheme.typography.bodyLarge
                                    )
                                    if (selected.completed) {
                                        Text(
                                            "실제 완료자: ${selected.completedBy?.takeIf { it.isNotBlank() } ?: "기록 없음"}",
                                            style = MaterialTheme.typography.bodyLarge
                                        )
                                        recordedCompletionTime(
                                            selected.completedAtEpochMillis, ZoneId.systemDefault()
                                        )?.let { dateTime ->
                                            Text(
                                                "완료 시각: $dateTime",
                                                color = palette.muted,
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                        if (members.any { it != selected.completedBy }) {
                                            TextButton(onClick = { editingPerformer = true }) { Text("완료자 변경") }
                                        }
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
                    if (selected != null && !pinActions) {
                        item { BorderedSection { actions() } }
                    }
                    if (definition.description.isNotBlank()) {
                        item {
                            BorderedSection {
                                Text(definition.description, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    if (selected?.completed == true) item { history() }
                    item {
                        OccurrenceSection(
                            "가까운 예정 회차", upcoming, today, selected?.id, ::selectOccurrence,
                            emptyMessage = "앞으로 미완료 예정 회차가 없습니다."
                        )
                    }
                    if (missed.isNotEmpty()) {
                        item {
                            OccurrenceSection("지난 미완료 회차", missed, today, selected?.id, ::selectOccurrence)
                        }
                    }
                    if (selected?.completed != true) item { history() }
                    item {
                        BorderedSection {
                            Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)) {
                                SectionHeading("집안일 규칙")
                                Text("현재 규칙 업무량: ${definition.points}점", style = MaterialTheme.typography.bodyMedium)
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
                if (selected != null && pinActions) {
                    HomeCrewActionBar { actions() }
                }
            }
        }
    }

    if (selected != null && skipTargetId == selected.id && !selected.completed && !selected.skipped) {
        AlertDialog(
            onDismissRequest = { skipTargetId = null },
            title = { Text("이 회차를 건너뛸까요?") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)
                ) {
                    Text("${selected.date} · ${selected.definition.time}", style = MaterialTheme.typography.titleMedium)
                    Text("건너뛴 회차는 완료 건수에 포함되지 않습니다. 기록은 이 기기에 남습니다.")
                    OutlinedTextField(
                        value = skipReason,
                        onValueChange = { if (it.length <= 120) skipReason = it },
                        label = { Text("사유 (선택)") },
                        supportingText = { Text("${skipReason.length}/120자") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    skipTargetId = null
                    onSkip(selected.id, skipReason)
                }) { Text("건너뛰기") }
            },
            dismissButton = {
                TextButton(onClick = { skipTargetId = null }) { Text("취소") }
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
private fun OccurrenceActions(
    selected: DemoChore,
    onToggle: (String) -> Unit,
    onSkip: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)
    ) {
        Text(
            "${selected.date} · ${selected.definition.time}",
            style = MaterialTheme.typography.labelLarge,
            color = LocalHomeCrewColors.current.muted,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )
        if (selected.completed) {
            HomeCrewSecondaryButton(
                text = "이 회차 완료 취소",
                onClick = { onToggle(selected.id) },
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            HomeCrewPrimaryButton(
                text = "이 회차 완료 처리",
                onClick = { onToggle(selected.id) },
                modifier = Modifier.fillMaxWidth(),
                completionAction = true
            )
            HomeCrewSecondaryButton(
                text = if (selected.skipped) "건너뛰기 취소" else "이 회차 건너뛰기",
                onClick = onSkip,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun OccurrenceSection(
    title: String,
    rows: List<DemoChore>,
    today: LocalDate,
    selectedId: String?,
    onSelect: (String) -> Unit,
    emptyMessage: String? = null,
    hint: String? = null
) {
    val palette = LocalHomeCrewColors.current
    BorderedSection {
        SectionHeading(title, "${rows.size}건")
        if (rows.isEmpty() && emptyMessage != null) {
            Text(
                emptyMessage,
                modifier = Modifier.padding(top = HomeCrewDimensions.space8),
                color = palette.muted,
                style = MaterialTheme.typography.bodyMedium
            )
        }
        rows.forEachIndexed { index, chore ->
            if (index > 0) HorizontalDivider(color = palette.border)
            ChoreOccurrenceSelectRow(
                chore = chore,
                today = today,
                selected = chore.id == selectedId,
                onClick = { onSelect(chore.id) }
            )
        }
        if (rows.isNotEmpty() && hint != null) {
            Text(hint, color = palette.muted, style = MaterialTheme.typography.bodySmall)
        }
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
            horizontalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "${chore.date} · ${chore.definition.time}",
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            )
            Text(
                if (selected) "선택됨" else status.label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) palette.ink else palette.muted,
                modifier = if (selected) {
                    Modifier.background(palette.subtle, MaterialTheme.shapes.small)
                        .padding(horizontal = HomeCrewDimensions.space8, vertical = HomeCrewDimensions.space4)
                } else Modifier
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
