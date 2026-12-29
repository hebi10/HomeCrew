package com.hebi.homecrew.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.platform.LocalFocusManager
import com.hebi.homecrew.ui.components.HomeCrewPrimaryButton
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.hebi.homecrew.ui.components.HomeCrewEmptyState
import com.hebi.homecrew.ui.components.HomeCrewFilterChip
import com.hebi.homecrew.ui.components.HomeCrewSecondaryButton
import com.hebi.homecrew.ui.components.HomeCrewStatusChip
import com.hebi.homecrew.ui.components.HomeCrewTextField
import com.hebi.homecrew.ui.model.ChoreStatus
import com.hebi.homecrew.ui.theme.HomeCrewDimensions
import com.hebi.homecrew.ui.theme.homeCrewFormWidth
import com.hebi.homecrew.ui.theme.HomeCrewTheme
import com.hebi.homecrew.ui.theme.LocalHomeCrewColors
import java.time.LocalDate

private val listSelectionSaver = listSaver<ChoreListSelection, String>(
    save = { listOf(it.query, it.category, it.status, it.member, it.repeat.name, it.sort.name) },
    restore = {
        ChoreListSelection(
            query = it[0], category = it[1], status = it[2], member = it[3],
            repeat = ChoreListRepeatFilter.valueOf(it[4]), sort = ChoreListSort.valueOf(it[5])
        )
    }
)

@Composable
fun HomeCrewChoresScreen(
    today: LocalDate,
    chores: List<DemoChore>,
    onDetails: (ChoreDefinition, String?) -> Unit,
    onAdd: () -> Unit,
    definitions: List<ChoreDefinition> = chores.map { it.definition }.distinctBy { it.id },
    members: List<String> = listOf("나", "지민"),
    onDataManagement: () -> Unit = {},
    openOverdueRequest: Int = 0,
    managementLabel: String = "데이터 백업·복원"
) {
    val palette = LocalHomeCrewColors.current
    val focus = LocalFocusManager.current
    var applied by rememberSaveable(stateSaver = listSelectionSaver) { mutableStateOf(ChoreListSelection()) }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    var appliedOverdueRequest by rememberSaveable { mutableIntStateOf(0) }
    val listState = rememberLazyListState()
    val categories = definitions.map { it.category }.distinct().sorted()
    val selection = applied.copy(
        category = applied.category.takeIf { it in categories } ?: CHORE_LIST_ALL,
        member = applied.member.takeIf { it in members } ?: ALL_SCHEDULE_MEMBERS
    )
    val visible = filterChoreList(definitions, chores, today, selection)

    fun clearFilters() {
        applied = ChoreListSelection()
    }

    LaunchedEffect(openOverdueRequest) {
        if (openOverdueRequest != appliedOverdueRequest) {
            applied = ChoreListSelection(status = ChoreStatus.OVERDUE.label)
            showFilters = false
            appliedOverdueRequest = openOverdueRequest
            listState.scrollToItem(0)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("homecrew-chores-list").homeCrewFormWidth(),
        state = listState,
        contentPadding = PaddingValues(
            horizontal = HomeCrewDimensions.screenPadding,
            vertical = HomeCrewDimensions.space16
        ),
        verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)
    ) {
        item {
            ScreenHeader(
                title = "집안일",
                subtitle = null
            ) {
                IconButton(onClick = onAdd) {
                    Icon(Icons.Outlined.Add, contentDescription = "집안일 추가")
                }
            }
        }
        if (definitions.isEmpty()) {
            item {
                HomeCrewEmptyState(
                    title = "아직 등록된 집안일이 없습니다",
                    description = "집안일을 추가해 담당자와 반복 일정을 관리해 보세요.",
                    actionLabel = "집안일 추가",
                    onAction = onAdd
                )
            }
        } else {
            item {
                HomeCrewTextField(
                    label = "집안일 검색",
                    value = selection.query,
                    onValueChange = { applied = selection.copy(query = it) },
                    placeholder = "이름으로 검색"
                )
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)
                ) {
                    listOf(
                        CHORE_LIST_ALL,
                        ChoreStatus.PLANNED.label,
                        ChoreStatus.COMPLETED.label,
                        ChoreStatus.SKIPPED.label,
                        ChoreStatus.OVERDUE.label
                    ).forEach { option ->
                        HomeCrewFilterChip(
                            label = option,
                            selected = selection.status == option,
                            onClick = { applied = selection.copy(status = option) }
                        )
                    }
                }
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("등록된 집안일", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (selection.hasFilters) "전체 ${definitions.size}개 중 ${visible.size}개"
                            else "전체 ${definitions.size}개",
                            style = MaterialTheme.typography.bodySmall, color = palette.muted
                        )
                    }
                    TextButton(onClick = {
                        focus.clearFocus()
                        showFilters = true
                    }) {
                        Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text("필터 및 정렬", modifier = Modifier.padding(start = 4.dp))
                    }
                }
                if (selection.status != CHORE_LIST_ALL) {
                    Text(
                        if (selection.status == ChoreStatus.OVERDUE.label) "지난 미완료 회차가 있는 집안일입니다."
                        else "오늘 회차의 상태를 기준으로 표시합니다.",
                        style = MaterialTheme.typography.bodySmall, color = palette.muted
                    )
                }
            }
            if (selection.hasFilters) {
                item {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (selection.category != CHORE_LIST_ALL) {
                            AppliedFilter("카테고리", selection.category) {
                                applied = selection.copy(category = CHORE_LIST_ALL)
                            }
                        }
                        if (selection.member != ALL_SCHEDULE_MEMBERS) {
                            AppliedFilter("구성원", selection.member) {
                                applied = selection.copy(member = ALL_SCHEDULE_MEMBERS)
                            }
                        }
                        if (selection.repeat != ChoreListRepeatFilter.ALL) {
                            AppliedFilter("반복 여부", selection.repeat.label) {
                                applied = selection.copy(repeat = ChoreListRepeatFilter.ALL)
                            }
                        }
                        if (selection.sort != ChoreListSort.NAME) {
                            AppliedFilter("정렬", selection.sort.label) {
                                applied = selection.copy(sort = ChoreListSort.NAME)
                            }
                        }
                        TextButton(onClick = ::clearFilters) { Text("모두 지우기") }
                    }
                }
            }
            if (visible.isEmpty()) {
                item {
                    EmptyResult("조건에 맞는 집안일이 없습니다", "검색어나 필터를 바꿔 보세요.")
                }
            } else {
                items(visible, key = { it.definition.id }) { entry ->
                    ChoreDefinitionListRow(
                        entry = entry,
                        selectedStatus = selection.status,
                        onDetails = {
                            onDetails(entry.definition, entry.occurrenceForDetails(selection.status))
                        }
                    )
                }
            }
        }
        item {
            HomeCrewSecondaryButton(
                text = managementLabel,
                onClick = onDataManagement,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    if (showFilters) {
        ChoreFilterSheet(
            selection = selection,
            categories = categories,
            members = members,
            resultCount = { filterChoreList(definitions, chores, today, it).size },
            onDismiss = { showFilters = false },
            onApply = {
                applied = it
                showFilters = false
            }
        )
    }
}

@Composable
private fun AppliedFilter(group: String, value: String, remove: () -> Unit) {
    TextButton(
        onClick = remove,
        shape = MaterialTheme.shapes.small,
        colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
            containerColor = LocalHomeCrewColors.current.surface
        ),
        modifier = Modifier.semantics { contentDescription = "$group $value 해제" }
    ) {
        Text(value)
        Icon(Icons.Outlined.Close, null, modifier = Modifier.padding(start = 6.dp).size(16.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChoreFilterSheet(
    selection: ChoreListSelection,
    categories: List<String>,
    members: List<String>,
    resultCount: (ChoreListSelection) -> Int,
    onDismiss: () -> Unit,
    onApply: (ChoreListSelection) -> Unit
) {
    // Separate saved state lets rotation preserve a draft without applying it to the list.
    var draft by rememberSaveable(stateSaver = listSelectionSaver) { mutableStateOf(selection) }
    val count = resultCount(draft)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = LocalHomeCrewColors.current.surface
    ) {
        LazyColumn(
            modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = HomeCrewDimensions.screenPadding),
            verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space16)
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("필터 및 정렬", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "필터 닫기") }
                }
                TextButton(onClick = { draft = draft.withoutDetails() }) { Text("상세 조건 초기화") }
            }
            item {
                ChoreListChoiceGroup("카테고리", listOf(CHORE_LIST_ALL) + categories, draft.category) {
                    draft = draft.copy(category = it)
                }
            }
            item {
                ChoreListChoiceGroup("구성원", listOf(ALL_SCHEDULE_MEMBERS) + members.distinct(), draft.member) {
                    draft = draft.copy(member = it)
                }
            }
            item {
                ChoreListChoiceGroup("반복 여부", ChoreListRepeatFilter.entries.map { it.label }, draft.repeat.label) { label ->
                    draft = draft.copy(repeat = ChoreListRepeatFilter.entries.first { it.label == label })
                }
            }
            item {
                ChoreListChoiceGroup("정렬", ChoreListSort.entries.map { it.label }, draft.sort.label) { label ->
                    draft = draft.copy(sort = ChoreListSort.entries.first { it.label == label })
                }
            }
        }
        HomeCrewActionBar {
            HomeCrewPrimaryButton(
                text = "결과 ${count}건 보기",
                onClick = { onApply(draft) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun ChoreListChoiceGroup(
    title: String,
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit
) {
    val palette = LocalHomeCrewColors.current
    Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space4)) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = palette.muted
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space4),
            horizontalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)
        ) {
            options.forEach { option ->
                HomeCrewFilterChip(
                    label = option.ifEmpty { "전체 구성원" },
                    selected = selected == option,
                    onClick = { onSelect(option) }
                )
            }
        }
    }
}

@Composable
private fun ChoreDefinitionListRow(
    entry: ChoreListEntry,
    selectedStatus: String,
    onDetails: () -> Unit
) {
    val palette = LocalHomeCrewColors.current
    val definition = entry.definition
    val statusToShow = entry.statusForDisplay(selectedStatus)
    val assignment = if (entry.participants.size == 1) {
        "담당 ${entry.participants.first()}"
    } else {
        "참여 ${entry.participants.joinToString("·")}"
    }
    val todayAssigned = if (entry.participants.size > 1 && entry.todayOccurrence != null) {
        " · 오늘 ${entry.todayOccurrence.definition.owner}"
    } else ""
    val nextDate = if (entry.todayOccurrence == null && entry.nextOccurrence != null) {
        " · 다음 ${entry.nextOccurrence.date}"
    } else ""

    BorderedSection(
        modifier = Modifier
            .heightIn(min = HomeCrewDimensions.taskRowMinHeight)
            .clickable(onClick = onDetails)
            .semantics {
                contentDescription = "집안일 상세: ${definition.name}"
            }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space4)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    definition.name,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f)
                )
                if (statusToShow != null) {
                    HomeCrewStatusChip(statusToShow)
                } else {
                    Text(
                        "오늘 회차 없음",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.muted
                    )
                }
            }
            Text(
                "${definition.repeat} · ${assignment}${todayAssigned} · ${definition.category}",
                style = MaterialTheme.typography.bodySmall,
                color = palette.muted
            )
            Text(
                "예정 ${definition.time} · 업무량 ${definition.points}점${nextDate}" +
                    if (entry.overdueCount > 0) " · 지난 미완료 ${entry.overdueCount}건" else "",
                style = MaterialTheme.typography.bodySmall,
                color = if (entry.overdueCount > 0) palette.warning else palette.muted
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 393, heightDp = 852)
@Composable
private fun PreviewChoresLight() {
    val today = LocalDate.of(2026, 11, 10)
    HomeCrewTheme(darkTheme = false) {
        HomeCrewChoresScreen(today, sampleChores(today), { _, _ -> }, {})
    }
}

@Preview(showBackground = true, widthDp = 393, heightDp = 852)
@Composable
private fun PreviewChoresDark() {
    val today = LocalDate.of(2026, 11, 10)
    HomeCrewTheme(darkTheme = true) {
        HomeCrewChoresScreen(today, sampleChores(today), { _, _ -> }, {})
    }
}
