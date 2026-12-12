package com.hebi.homecrew.ui.screens

import com.hebi.homecrew.update.PlayUpdateDialog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.SettingsBrightness
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.hebi.homecrew.ui.components.HomeCrewEmptyState
import com.hebi.homecrew.ui.components.HomeCrewProgressCard
import com.hebi.homecrew.ui.model.ChoreStatus
import com.hebi.homecrew.ui.theme.HomeCrewDimensions
import com.hebi.homecrew.ui.theme.HomeCrewTheme
import com.hebi.homecrew.ui.theme.LocalHomeCrewColors
import com.hebi.homecrew.ui.theme.ThemeMode
import java.time.LocalDate

@Composable
fun HomeCrewHomeScreen(
    today: LocalDate,
    chores: List<DemoChore>,
    currentMember: String,
    themeMode: ThemeMode,
    onMemberSelected: (String) -> Unit,
    onToggle: (String) -> Unit,
    onDetails: (DemoChore) -> Unit,
    onAdd: () -> Unit,
    onCycleTheme: () -> Unit,
    onOpenSettings: () -> Unit = {},
    householdName: String = "우리 집",
    members: List<String> = listOf("나", "지민"),
    hasRegisteredChores: Boolean = chores.isNotEmpty(),
    onOpenOverdue: () -> Unit = {},
    canShowPlayUpdate: () -> Boolean = { false },
) {
    val palette = LocalHomeCrewColors.current
    val todayChores = tasksForDay(chores, today)
    val summary = summaryFor(todayChores)
    val myChores = todayChores.filter { it.definition.owner == currentMember }
        .sortedBy { it.completed || it.skipped }
    val others = todayChores.filter { it.definition.owner != currentMember }
        .sortedBy { it.completed || it.skipped }
    val remaining = myChores.count { !it.completed && !it.skipped }
    val myStatus = when {
        myChores.isEmpty() -> "오늘 배정 없음"
        remaining == 0 -> if (myChores.any { it.skipped }) "남은 할 일 없음" else "모두 완료"
        else -> "${remaining}개 남음"
    }
    val otherRemaining = others.count { !it.completed && !it.skipped }
    val otherStatus = when {
        others.isEmpty() -> "오늘 배정 없음"
        otherRemaining == 0 -> if (others.any { it.skipped }) "남은 할 일 없음" else "모두 완료"
        else -> "${otherRemaining}개 남음"
    }
    val overdueCount = chores.count { demoChoreStatus(it, today) == ChoreStatus.OVERDUE }
    val openSharedSpace = rememberSharedSpaceAction()
    var memberMenuOpen by remember { mutableStateOf(false) }
    PlayUpdateDialog { !memberMenuOpen && canShowPlayUpdate() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            horizontal = HomeCrewDimensions.screenPadding,
            vertical = HomeCrewDimensions.space16
        ),
        verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space12)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f)) {
                    Box {
                        TextButton(
                            onClick = { memberMenuOpen = true },
                            contentPadding = PaddingValues(0.dp),
                            modifier = Modifier.heightIn(min = HomeCrewDimensions.touchTarget).semantics {
                                contentDescription = "화면 제목: $householdName"
                                stateDescription = "보는 구성원 · $currentMember"
                            },
                        ) {
                            Text(householdName, color = palette.ink, style = MaterialTheme.typography.headlineSmall)
                            Icon(Icons.Outlined.KeyboardArrowDown, null, modifier = Modifier.size(20.dp))
                        }
                        DropdownMenu(expanded = memberMenuOpen, onDismissRequest = { memberMenuOpen = false }) {
                            members.forEach { name ->
                                DropdownMenuItem(
                                    text = { Text(if (name == currentMember) "$name · 현재" else name) },
                                    onClick = {
                                        onMemberSelected(name)
                                        memberMenuOpen = false
                                    },
                                )
                            }
                        }
                    }
                    Text(
                        "${koreanDateLabel(today)} · 오늘",
                        color = palette.muted,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Outlined.Settings, contentDescription = "집 및 앱 설정")
                }
                IconButton(onClick = onCycleTheme) {
                    val themeIcon = when (themeMode) {
                        ThemeMode.SYSTEM -> Icons.Outlined.SettingsBrightness
                        ThemeMode.LIGHT -> Icons.Outlined.LightMode
                        ThemeMode.DARK -> Icons.Outlined.DarkMode
                    }
                    Icon(
                        themeIcon,
                        contentDescription = "테마 전환 · 현재 ${themeMode.label}"
                    )
                }
            }
        }
        if (openSharedSpace != null) {
            item {
                TextButton(onClick = openSharedSpace,
                    modifier = Modifier.fillMaxWidth().heightIn(min = HomeCrewDimensions.touchTarget)) {
                    Text("친구·가족과 함께하기")
                }
            }
        }
        if (!hasRegisteredChores) {
            item {
                HomeCrewEmptyState(
                    title = "아직 등록된 집안일이 없습니다",
                    description = "첫 집안일을 추가하고 담당자와 반복 일정을 정해 보세요.",
                    actionLabel = "첫 집안일 추가",
                    onAction = onAdd
                )
            }
            return@LazyColumn
        }
        item {
            HomeCrewProgressCard(summary.completed, summary.total, showHouse = true)
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space4)) {
                    Text(
                        if (currentMember == "나") "내 할 일" else "${currentMember}의 할 일",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        myStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.muted
                    )
                }
                TextButton(
                    onClick = onAdd,
                    modifier = Modifier.heightIn(min = HomeCrewDimensions.touchTarget)
                ) {
                    Icon(
                        Icons.Outlined.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Text("집안일 추가")
                }
            }
        }
        if (myChores.isEmpty()) {
            item {
                Text(
                    if (todayChores.isEmpty()) "오늘 예정된 집안일이 없습니다."
                    else "오늘 선택한 구성원에게 배정된 집안일이 없습니다.",
                    modifier = Modifier.padding(vertical = HomeCrewDimensions.space12),
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.muted
                )
            }
        } else {
            items(myChores, key = { it.id }) { task ->
                DemoChoreRow(
                    task = task,
                    today = today,
                    onToggle = { onToggle(task.id) },
                    onDetails = { onDetails(task) },
                    useHomeCard = true,
                )
            }
        }
        if (members.size > 1) {
            item {
                SectionHeading(
                    "다른 구성원의 집안일",
                    otherStatus
                )
            }
            if (others.isEmpty()) {
                item {
                    Text(
                        "오늘은 다른 구성원의 집안일이 없습니다.",
                        modifier = Modifier.padding(vertical = HomeCrewDimensions.space12),
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.muted
                    )
                }
            } else {
                items(others, key = { it.id }) { task ->
                    DemoChoreRow(
                        task = task,
                        today = today,
                        onToggle = { onToggle(task.id) },
                        onDetails = { onDetails(task) },
                        useHomeCard = true,
                    )
                }
            }
        }
        if (overdueCount > 0) {
            item {
                TextButton(
                    onClick = onOpenOverdue,
                    modifier = Modifier.heightIn(min = HomeCrewDimensions.touchTarget)
                ) {
                    Text("지난 미완료 ${overdueCount}건")
                }
            }
        }
        if (members.size > 1) {
            item {
                BorderedSection {
                    Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)) {
                        SectionHeading("전체 현황")
                        members.forEach { member ->
                            val assigned = todayChores.filter { it.definition.owner == member }
                            val memberSummary = summaryFor(assigned)
                            val memberRemaining = assigned.count { !it.completed && !it.skipped }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)) {
                                Column(Modifier.weight(1f)) {
                                    Text(member, style = MaterialTheme.typography.bodyLarge)
                                    Text("남은 할 일 ${memberRemaining}개", style = MaterialTheme.typography.bodySmall,
                                        color = palette.muted)
                                }
                                Text("배정분 완료 ${memberSummary.completed}/${memberSummary.total}",
                                    color = if (memberSummary.total > 0 && memberSummary.completed == memberSummary.total)
                                        palette.success else palette.ink,
                                    style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 393, heightDp = 852)
@Composable
private fun PreviewHomeLight() {
    val today = LocalDate.of(2026, 11, 10)
    HomeCrewTheme(darkTheme = false) {
        HomeCrewHomeScreen(
            today, sampleChores(today), "나", ThemeMode.LIGHT,
            {}, {}, {}, {}, {}
        )
    }
}

@Preview(showBackground = true, widthDp = 393, heightDp = 852)
@Composable
private fun PreviewHomeDark() {
    val today = LocalDate.of(2026, 11, 10)
    HomeCrewTheme(darkTheme = true) {
        HomeCrewHomeScreen(
            today, sampleChores(today), "나", ThemeMode.DARK,
            {}, {}, {}, {}, {}
        )
    }
}
