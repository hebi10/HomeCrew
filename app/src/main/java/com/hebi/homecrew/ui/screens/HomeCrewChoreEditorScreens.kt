package com.hebi.homecrew.ui.screens

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hebi.homecrew.ui.components.HomeCrewFilterChip
import com.hebi.homecrew.ui.components.HomeCrewPrimaryButton
import com.hebi.homecrew.ui.components.HomeCrewSecondaryButton
import com.hebi.homecrew.ui.components.HomeCrewTextField
import com.hebi.homecrew.ui.theme.HomeCrewDimensions
import com.hebi.homecrew.ui.theme.homeCrewFormWidth
import com.hebi.homecrew.ui.theme.HomeCrewTheme
import com.hebi.homecrew.ui.theme.LocalHomeCrewColors
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.Locale

@Composable
internal fun ChoreSubpageLayout(
    title: String,
    subtitle: String,
    primaryLabel: String,
    onBack: () -> Unit,
    onPrimary: () -> Unit,
    error: String? = null,
    primaryEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalHomeCrewColors.current
    val scrollState = rememberScrollState()
    val footer: @Composable () -> Unit = {
        HomeCrewActionBar {
            if (error != null) {
                Text(
                    error, color = palette.error, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
            HomeCrewPrimaryButton(
                text = primaryLabel, onClick = onPrimary,
                enabled = primaryEnabled, modifier = Modifier.fillMaxWidth()
            )
        }
    }
    BoxWithConstraints(
        Modifier.fillMaxSize().background(palette.background)
            .windowInsetsPadding(WindowInsets.safeDrawing).imePadding().homeCrewFormWidth()
    ) {
        // Keep the form's composition and scroll position when the keyboard changes the viewport.
        val sticky = maxHeight >= 280.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.4f)
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scrollState)) {
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = HomeCrewDimensions.screenPadding, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space16)
                ) {
                    ScreenHeader(title = title, subtitle = subtitle, onBack = onBack)
                    content()
                }
                if (!sticky) footer()
            }
            if (sticky) footer()
        }
    }
}

@Composable
private fun EditorSettingRow(
    title: String,
    value: String? = null,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean
) {
    val palette = LocalHomeCrewColors.current
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = HomeCrewDimensions.taskRowMinHeight)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = description
                stateDescription = value ?: title
            }
            .padding(horizontal = HomeCrewDimensions.space16, vertical = HomeCrewDimensions.space12),
        horizontalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                title,
                style = if (value == null) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.titleMedium
            )
            if (value != null) {
                Text(value, style = MaterialTheme.typography.bodyMedium, color = palette.muted)
            }
        }
        Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = palette.muted)
    }
}

private fun retainedLabel(record: DemoChore?): String = when {
    record == null -> ""
    record.completed -> " · 완료 (기존 배정)"
    else -> " · 건너뜀 (기존 배정)"
}

@Composable
private fun EditorChoice(label: String, selected: Boolean, modifier: Modifier) {
    val palette = LocalHomeCrewColors.current
    Box(
        modifier = modifier.background(if (selected) palette.ink else palette.surface)
            .sizeIn(minWidth = HomeCrewDimensions.touchTarget, minHeight = HomeCrewDimensions.touchTarget)
            .padding(vertical = HomeCrewDimensions.space8),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (selected) palette.surface else palette.ink,
            style = MaterialTheme.typography.bodyLarge
        )
    }
}

@Composable
fun HomeCrewChoreFormScreen(
    draft: ChoreEditorDraft,
    today: LocalDate,
    members: List<String>,
    onChange: (ChoreEditorDraft) -> Unit,
    onRepeat: () -> Unit,
    onAssignment: () -> Unit,
    onSave: () -> Unit,
    onBack: () -> Unit,
    error: String?,
    baseline: Map<String, Int> = emptyMap(),
    saving: Boolean = false,
    retained: Map<LocalDate, DemoChore> = emptyMap()
) {
    val context = LocalContext.current
    val palette = LocalHomeCrewColors.current
    val assignment = draft.assignment.copy(members = orderedParticipants(draft.assignment.members, members))
    val preview = upcomingEditorOccurrences(draft, today, baseline, assignment, retained)
    val nameTarget = remember { BringIntoViewRequester() }
    val descriptionTarget = remember { BringIntoViewRequester() }
    val nameError = error?.takeIf { draft.name.trim().length !in 1..40 }
    val descriptionError = error?.takeIf { nameError == null && draft.description.length > 300 }
    var attempts by remember { mutableIntStateOf(0) }
    LaunchedEffect(error, attempts) {
        when {
            nameError != null -> nameTarget.bringIntoView()
            descriptionError != null -> descriptionTarget.bringIntoView()
            else -> Unit
        }
    }
    ChoreSubpageLayout(
        title = if (draft.editingId == null) "집안일 추가" else "집안일 수정",
        subtitle = if (draft.repeatEnded) "반복 종료 · 기존 일정과 기록은 유지됩니다."
        else "내용을 입력하고 반복·담당 방식을 설정하세요.",
        primaryLabel = if (saving) "저장 중…" else "집안일 저장",
        primaryEnabled = !saving,
        onBack = onBack,
        onPrimary = {
            attempts++
            onSave()
        },
        error = error?.takeIf { nameError == null && descriptionError == null }
    ) {
        Column(
            modifier = Modifier.bringIntoViewRequester(nameTarget),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            HomeCrewTextField(
                label = "집안일 이름 *",
                value = draft.name,
                onValueChange = { if (!saving) onChange(draft.copy(name = it)) },
                placeholder = "예: 설거지",
                readOnly = saving,
                isError = nameError != null
            )
            if (nameError != null) {
                Text(
                    nameError, color = palette.error, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("카테고리 · 좌우로 밀어 선택", style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                choreCategories.forEach { category ->
                    HomeCrewFilterChip(
                        label = category,
                        selected = category == draft.category,
                        enabled = !saving,
                        onClick = { if (!saving) onChange(draft.copy(category = category)) }
                    )
                }
            }
        }
        OutlinedTextField(
            value = draft.description,
            onValueChange = { onChange(draft.copy(description = it)) },
            label = { Text("설명 (선택)") },
            minLines = 3,
            maxLines = 5,
            modifier = Modifier.fillMaxWidth().bringIntoViewRequester(descriptionTarget),
            readOnly = saving,
            shape = MaterialTheme.shapes.small,
            supportingText = {
                Text(descriptionError ?: "${draft.description.length}/300자")
            },
            isError = draft.description.length > 300
        )
        if (draft.repeatEnded) {
            Text(
                "이름, 카테고리, 설명만 바꿀 수 있습니다. 다시 반복하려면 새 집안일을 추가하세요.",
                style = MaterialTheme.typography.bodyMedium
            )
            return@ChoreSubpageLayout
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("예상 업무량", style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)
            ) {
                (1..5).forEach { point ->
                    val active = draft.points == point
                    EditorChoice(
                        label = point.toString(),
                        selected = active,
                        modifier = Modifier.clip(MaterialTheme.shapes.small)
                            .selectable(
                                selected = active, enabled = !saving, role = Role.RadioButton,
                                onClick = { onChange(draft.copy(points = point)) }
                            )
                    )
                }
            }
            Text(
                "시간과 관계없이 일의 크기를 1~5점으로 정해요.",
                style = MaterialTheme.typography.bodySmall, color = palette.muted
            )
        }
        Surface(shape = MaterialTheme.shapes.medium, color = palette.surface) {
            Column {
                val participants = when {
                    assignment.members.isEmpty() -> "선택 필요"
                    assignment.mode == ChoreAssignmentMode.FIXED -> assignment.members.first()
                    else -> "${assignment.members.size}명"
                }
                EditorSettingRow(
                    "담당 방식", "${assignment.mode.label} · $participants", "담당 방식 설정 열기",
                    onClick = onAssignment, enabled = !saving
                )
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = palette.border)
                EditorSettingRow(
                    "반복", repeatDescription(draft.repeat), "반복 설정 열기",
                    onClick = onRepeat, enabled = !saving
                )
            }
        }
        Surface(shape = MaterialTheme.shapes.medium, color = palette.surface) {
            Column {
                EditorSettingRow(
                    title = "시작일: ${draft.startDate}",
                    description = "시작일 변경",
                    enabled = !saving,
                    onClick = {
                        val start = draft.startDate
                        DatePickerDialog(
                            context,
                            { _, year, month, day ->
                                onChange(draft.copy(startDate = LocalDate.of(year, month + 1, day)))
                            },
                            start.year, start.monthValue - 1, start.dayOfMonth
                        ).apply {
                            if (draft.repeat.mode == ChoreRepeatMode.NONE && start >= today) {
                                datePicker.minDate = today.atStartOfDay(java.time.ZoneId.systemDefault())
                                    .toInstant().toEpochMilli()
                            }
                        }.show()
                    }
                )
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = palette.border)
                EditorSettingRow(
                    title = "예정 시간: ${draft.time}",
                    description = "예정 시간 변경",
                    enabled = !saving,
                    onClick = {
                        val components = draft.time.split(":")
                        val hour = components.getOrNull(0)?.toIntOrNull() ?: 20
                        val minute = components.getOrNull(1)?.toIntOrNull() ?: 0
                        TimePickerDialog(
                            context,
                            { _, h, m ->
                                onChange(draft.copy(time = String.format(Locale.US, "%02d:%02d", h, m)))
                            },
                            hour, minute, true
                        ).show()
                    }
                )
            }
        }
        BorderedSection {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (retained.isEmpty()) editorPreviewHeading(draft.repeat) else "저장 후 일정 · 최대 3회",
                    style = MaterialTheme.typography.titleMedium
                )
                if (preview.isEmpty()) {
                    Text(
                        "오늘부터 62일 이내에 예정된 회차가 없습니다.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.muted
                    )
                } else {
                    preview.forEach { occurrence ->
                        Text(
                            "${occurrence.date} (${choreDayName(occurrence.date.dayOfWeek)}) · ${occurrence.time} · ${occurrence.owner}" +
                                retainedLabel(retained[occurrence.date]),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                Text(
                    if (LocalInSharedHome.current) "다음 62일의 예상 일정입니다. 실제 배정은 저장할 때 다시 확인해요." else "미리보기는 현재 기기의 향후 62일 회차 생성 범위를 기준으로 합니다.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.muted
                )
            }
        }
    }
}

@Composable
fun HomeCrewRepeatScreen(
    initial: ChoreRepeat,
    startDate: LocalDate,
    today: LocalDate,
    onApply: (ChoreRepeat) -> Unit,
    onBack: () -> Unit,
    retained: Map<LocalDate, DemoChore> = emptyMap()
) {
    val palette = LocalHomeCrewColors.current
    var mode by rememberSaveable { mutableStateOf(initial.mode.name) }
    var days by rememberSaveable { mutableStateOf(initial.weekdays.map { it.name }) }
    var interval by rememberSaveable { mutableIntStateOf(initial.intervalDays) }
    val frequency = ChoreRepeatMode.valueOf(mode)
    val usesWeekdays = frequency == ChoreRepeatMode.WEEKLY || frequency == ChoreRepeatMode.BIWEEKLY
    val missingDays = usesWeekdays && days.isEmpty()
    val rule = ChoreRepeat(frequency, days.map(DayOfWeek::valueOf).toSet(), interval)
    val preview = if (missingDays) emptyList() else repeatPreviewDates(startDate, today, rule, retained.keys)

    fun selectRepeatMode(option: ChoreRepeatMode) {
        mode = option.name
        if (days.isEmpty() && (option == ChoreRepeatMode.WEEKLY || option == ChoreRepeatMode.BIWEEKLY)) {
            days = listOf(startDate.dayOfWeek.name)
        }
    }

    ChoreSubpageLayout(
        title = "반복 설정",
        subtitle = "빈도와 요일을 선택하고 다음 일정을 확인하세요.",
        primaryLabel = "반복 설정 적용",
        onBack = onBack,
        onPrimary = { if (!missingDays) onApply(rule) },
        primaryEnabled = !missingDays,
        error = if (missingDays) "반복할 요일을 하나 이상 선택해 주세요." else null
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val gap = HomeCrewDimensions.space8
            val labelWidth = with(LocalDensity.current) { 88.sp.toDp() }
            val columns = if (maxWidth >= (labelWidth + 48.dp) * 2 + gap) 2 else 1
            Column(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(gap)
            ) {
                ChoreRepeatMode.entries.chunked(columns).forEach { options ->
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        options.forEach { option ->
                            val active = frequency == option
                            // Recreate the changed radio nodes so Android 16 cannot keep the
                            // previous accessibility label while the weekday picker is visible.
                            key(option, active) {
                                Row(
                                    modifier = Modifier.weight(1f)
                                        .heightIn(min = HomeCrewDimensions.buttonHeight)
                                        .clip(MaterialTheme.shapes.small)
                                        .background(if (active) palette.ink else palette.surface)
                                        .selectable(
                                            selected = active,
                                            onClick = { selectRepeatMode(option) },
                                            role = Role.RadioButton
                                        )
                                        .clearAndSetSemantics {
                                            selected = active
                                            contentDescription = if (active) "선택됨: 반복 방식 ${option.label}"
                                            else "반복 방식: ${option.label}"
                                        }
                                        .padding(HomeCrewDimensions.space8),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)
                                ) {
                                    RadioButton(
                                        selected = active,
                                        onClick = null,
                                        colors = RadioButtonDefaults.colors(
                                            selectedColor = palette.surface,
                                            unselectedColor = palette.muted
                                        )
                                    )
                                    Text(
                                        option.label, style = MaterialTheme.typography.bodyLarge,
                                        color = if (active) palette.surface else palette.ink
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (usesWeekdays) {
            Text("반복 요일", style = MaterialTheme.typography.titleMedium)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val gap = HomeCrewDimensions.space8
                val columns = if (maxWidth >= HomeCrewDimensions.touchTarget * 7 + gap * 6) 7 else 4
                Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                    choreWeekdays.chunked(columns).forEach { group ->
                        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                            group.forEach { day ->
                                val active = day.name in days
                                EditorChoice(
                                    label = choreDayName(day),
                                    selected = active,
                                    modifier = Modifier.weight(1f).clip(MaterialTheme.shapes.small)
                                        .toggleable(
                                            value = active, role = Role.Checkbox,
                                            onValueChange = { checked ->
                                                days = if (checked) days + day.name else days - day.name
                                            }
                                        )
                                        .semantics { contentDescription = "${choreDayName(day)}요일" }
                                )
                            }
                        }
                    }
                }
            }
        }
        if (frequency == ChoreRepeatMode.CUSTOM) {
            Text("반복 간격: ${interval}일", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                HomeCrewSecondaryButton(
                    text = "간격 -",
                    modifier = Modifier.weight(1f),
                    onClick = { interval = (interval - 1).coerceAtLeast(1) }
                )
                HomeCrewSecondaryButton(
                    text = "간격 +",
                    modifier = Modifier.weight(1f),
                    onClick = { interval = (interval + 1).coerceAtMost(30) }
                )
            }
        }
        if (frequency == ChoreRepeatMode.MONTHLY) {
            Text(
                "29·30·31일에 시작하면 해당 날짜가 없는 달에는 그 달 마지막 날로 조정합니다.",
                color = palette.muted,
                style = MaterialTheme.typography.bodyMedium
            )
        }
        BorderedSection {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (retained.isEmpty()) editorPreviewHeading(rule) else "저장 후 일정 · 최대 3회",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics {
                        contentDescription = "반복 일정 미리보기: ${rule.mode.label}, 예정 ${preview.size}건"
                    }
                )
                if (preview.isEmpty()) {
                    Text(
                        if (missingDays) "요일을 선택하면 다음 일정이 표시됩니다."
                        else "오늘부터 62일 이내에 예정된 회차가 없습니다.",
                        color = palette.muted,
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else {
                    preview.forEach { date ->
                        Text(
                            "$date (${choreDayName(date.dayOfWeek)})" + retainedLabel(retained[date]),
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                }
                Text(
                    if (retained.isEmpty()) "선택한 시작일을 기준으로 계산한 오늘 이후의 예정 날짜입니다."
                    else "완료하거나 건너뛴 회차의 날짜와 담당자는 그대로 유지됩니다.",
                    color = palette.muted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
fun HomeCrewAssignmentScreen(
    draft: ChoreEditorDraft,
    today: LocalDate,
    members: List<String>,
    baseline: Map<String, Int>,
    onApply: (ChoreAssignment) -> Unit,
    onBack: () -> Unit,
    retained: Map<LocalDate, DemoChore> = emptyMap()
) {
    val palette = LocalHomeCrewColors.current
    var mode by rememberSaveable { mutableStateOf(draft.assignment.mode.name) }
    var selected by rememberSaveable { mutableStateOf(draft.assignment.members) }
    val choice = ChoreAssignmentMode.valueOf(mode)
    val orderedSelection = orderedParticipants(selected, members)
    val rule = ChoreAssignment(choice, orderedSelection)
    val upcoming = upcomingEditorOccurrences(draft, today, baseline, rule, retained)
    val fixed = choice == ChoreAssignmentMode.FIXED
    val error = when {
        orderedSelection.isEmpty() -> "참여자를 한 명 이상 선택해 주세요."
        fixed && orderedSelection.size != 1 -> "고정 담당자는 한 명만 선택해 주세요."
        else -> null
    }

    fun selectAssignmentMode(option: ChoreAssignmentMode) {
        mode = option.name
        if (option == ChoreAssignmentMode.FIXED) {
            val first = orderedParticipants(selected, members).firstOrNull() ?: members.firstOrNull()
            selected = listOfNotNull(first)
        }
    }

    ChoreSubpageLayout(
        title = "담당 방식",
        subtitle = "고정 담당자 또는 구성원 사이의 분담 규칙을 정합니다.",
        primaryLabel = "담당 방식 적용",
        onBack = onBack,
        onPrimary = { if (error == null) onApply(rule) },
        primaryEnabled = error == null,
        error = error
    ) {
        Surface(color = palette.surface, shape = MaterialTheme.shapes.medium) {
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                ChoreAssignmentMode.entries.forEachIndexed { index, option ->
                    val active = choice == option
                    if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = palette.border)
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = HomeCrewDimensions.buttonHeight)
                            .selectable(
                                selected = active, onClick = { selectAssignmentMode(option) }, role = Role.RadioButton
                            )
                            .clearAndSetSemantics {
                                contentDescription = if (active) "선택됨: 담당 방식 ${option.label}"
                                else "담당 방식: ${option.label}"
                            }
                            .padding(horizontal = HomeCrewDimensions.space16, vertical = HomeCrewDimensions.space8),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space12)
                    ) {
                        RadioButton(selected = active, onClick = null)
                        Text(option.label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
        val explanation = when (choice) {
            ChoreAssignmentMode.FIXED -> "선택한 한 명에게 모든 예정 회차를 배정합니다."
            ChoreAssignmentMode.ROUND_ROBIN -> "선택한 구성원의 표시 순서대로 회차마다 돌아가며 배정합니다."
            ChoreAssignmentMode.BALANCED ->
                "오늘부터 7일간 다른 집안일에 배정된 점수가 낮은 사람부터 맡습니다."
        }
        Text(explanation, style = MaterialTheme.typography.bodyMedium, color = palette.muted)
        Text("참여 구성원", style = MaterialTheme.typography.titleMedium)
        if (choice == ChoreAssignmentMode.ROUND_ROBIN && orderedSelection.isNotEmpty()) {
            Text(
                "배정 순서: ${orderedSelection.joinToString(" → ")}",
                color = palette.muted,
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (members.isNotEmpty()) {
            Surface(color = palette.surface, shape = MaterialTheme.shapes.medium) {
                val group = if (fixed) Modifier.selectableGroup() else Modifier
                Column(group.fillMaxWidth()) {
                    members.forEachIndexed { index, member ->
                        val checked = member in orderedSelection
                        if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = palette.border)
                        val selector = if (fixed) {
                            Modifier.selectable(
                                selected = checked,
                                role = Role.RadioButton,
                                onClick = { selected = listOf(member) }
                            )
                        } else {
                            Modifier.toggleable(
                                value = checked, role = Role.Checkbox,
                                onValueChange = { add ->
                                    selected = if (add) selected + member else selected - member
                                }
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = HomeCrewDimensions.buttonHeight)
                                .then(selector)
                                .padding(horizontal = HomeCrewDimensions.space16, vertical = HomeCrewDimensions.space8),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space12)
                        ) {
                            if (fixed) RadioButton(selected = checked, onClick = null)
                            else Checkbox(checked = checked, onCheckedChange = null)
                            Column(Modifier.weight(1f)) {
                                Text(member, style = MaterialTheme.typography.bodyLarge)
                                if (choice == ChoreAssignmentMode.BALANCED) {
                                    Text(
                                        "기준 업무량: ${baseline[member] ?: 0}점",
                                        color = palette.muted,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (!fixed && orderedSelection.size == 1) {
            Text(
                "참여자가 한 명이라 모든 회차를 혼자 맡습니다.",
                color = palette.muted,
                style = MaterialTheme.typography.bodyMedium
            )
        }
        BorderedSection {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (retained.isNotEmpty()) "저장 후 담당자 · 최대 3회"
                    else if (draft.repeat.mode == ChoreRepeatMode.NONE) "예정 담당자"
                    else "예정 담당자 · 최대 3회",
                    style = MaterialTheme.typography.titleMedium
                )
                if (upcoming.isEmpty()) {
                    Text(
                        if (orderedSelection.isEmpty()) "참여자를 선택해 주세요."
                        else "오늘부터 62일 이내에 예정된 회차가 없습니다.",
                        color = palette.muted,
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else {
                    upcoming.forEachIndexed { index, occurrence ->
                        if (index > 0) HorizontalDivider(color = palette.border)
                        Text(
                            "${index + 1}회차 · ${occurrence.date} · ${occurrence.owner}" + retainedLabel(retained[occurrence.date]),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        }
        if (choice == ChoreAssignmentMode.BALANCED) {
            Text(
                if (LocalInSharedHome.current) "공동 집에 배정된 주간 점수로 계산해요. 순번과 균형은 저장할 때 확정돼요." else "업무량은 이 기기에 저장된 집안일의 예상 점수로 계산합니다.",
                color = palette.muted, style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 393, heightDp = 852)
@Composable
private fun PreviewChoreFormLight() {
    HomeCrewTheme(darkTheme = false) {
        HomeCrewChoreFormScreen(
            ChoreEditorDraft(startDate = LocalDate.of(2026, 11, 10),
                assignment = ChoreAssignment(members = listOf("나"))),
            LocalDate.of(2026, 11, 10),
            listOf("나", "지민"), {}, {}, {}, {}, {}, null
        )
    }
}

@Preview(showBackground = true, widthDp = 393, heightDp = 852)
@Composable
private fun PreviewRepeatDark() {
    HomeCrewTheme(darkTheme = true) {
        HomeCrewRepeatScreen(
            ChoreRepeat(ChoreRepeatMode.WEEKLY, setOf(DayOfWeek.MONDAY)),
            LocalDate.of(2026, 11, 10),
            LocalDate.of(2026, 11, 10), {}, {}
        )
    }
}
