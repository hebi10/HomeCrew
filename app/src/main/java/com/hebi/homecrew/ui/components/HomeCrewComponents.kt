package com.hebi.homecrew.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.hebi.homecrew.ui.model.ChoreStatus
import com.hebi.homecrew.ui.model.PreviewChore
import com.hebi.homecrew.ui.model.completionPercent
import com.hebi.homecrew.ui.theme.HomeCrewDimensions
import com.hebi.homecrew.ui.theme.LocalHomeCrewColors

@Composable
fun HomeCrewPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    completionAction: Boolean = false
) {
    val palette = LocalHomeCrewColors.current
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = HomeCrewDimensions.buttonHeight),
        enabled = enabled,
        shape = MaterialTheme.shapes.small,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (completionAction) palette.success else palette.ink,
            contentColor = palette.surface
        )
    ) {
        Text(text)
    }
}

@Composable
fun HomeCrewSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val palette = LocalHomeCrewColors.current
    OutlinedButton(
        enabled = enabled,
        onClick = onClick,
        modifier = modifier.heightIn(min = HomeCrewDimensions.buttonHeight),
        shape = MaterialTheme.shapes.small,
        border = null,
        colors = ButtonDefaults.outlinedButtonColors(containerColor = palette.subtle, contentColor = palette.ink)
    ) {
        Text(text)
    }
}

@Composable
fun HomeCrewStatusChip(status: ChoreStatus) {
    val palette = LocalHomeCrewColors.current
    val (foreground, backgroundColor) = when (status) {
        ChoreStatus.PLANNED -> palette.muted to palette.subtle
        ChoreStatus.COMPLETED -> palette.ink to palette.subtle
        ChoreStatus.SKIPPED -> palette.muted to palette.subtle
        ChoreStatus.OVERDUE -> palette.warning to palette.subtle
    }
    val statusIcon = when (status) {
        ChoreStatus.PLANNED -> Icons.Outlined.Schedule
        ChoreStatus.COMPLETED -> Icons.Outlined.CheckCircle
        ChoreStatus.SKIPPED -> Icons.Outlined.SkipNext
        ChoreStatus.OVERDUE -> Icons.Outlined.WarningAmber
    }
    Surface(
        color = backgroundColor,
        shape = MaterialTheme.shapes.extraSmall
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = statusIcon,
                contentDescription = null,
                tint = foreground,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = status.label,
                color = foreground,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

@Composable
fun HomeCrewFilterChip(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val palette = LocalHomeCrewColors.current
    FilterChip(
        selected = selected,
        enabled = enabled,
        onClick = onClick,
        label = { Text(label) },
        modifier = Modifier.heightIn(min = HomeCrewDimensions.touchTarget),
        shape = MaterialTheme.shapes.small,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = palette.surface,
            labelColor = palette.ink,
            selectedContainerColor = palette.ink,
            selectedLabelColor = palette.surface
        )
    )
}

@Composable
fun HomeCrewTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    readOnly: Boolean = false
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        singleLine = true,
        readOnly = readOnly,
        isError = isError,
        shape = MaterialTheme.shapes.small,
        modifier = modifier.fillMaxWidth()
    )
}

fun homeProgressLabel(completed: Int, total: Int): String = when {
    total <= 0 -> "오늘 예정된 집안일 없음"
    completed >= total -> "모두 완료"
    else -> "${completionPercent(completed, total)}% 완료"
}

@Composable
fun HomeCrewProgressCard(completed: Int, total: Int) {
    val palette = LocalHomeCrewColors.current
    val percent = completionPercent(completed, total)
    Column(
        modifier = Modifier.fillMaxWidth().background(palette.surface, MaterialTheme.shapes.medium)
            .padding(HomeCrewDimensions.space16),
        verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)
    ) {
        Text("우리 집 오늘의 진행률", style = MaterialTheme.typography.labelLarge, color = palette.muted)
        if (total <= 0) {
            Text(homeProgressLabel(completed, total), style = MaterialTheme.typography.bodyLarge)
            return@Column
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)) {
            Text(
                text = "${completed.coerceIn(0, total)} / $total",
                modifier = Modifier.align(Alignment.CenterVertically),
                style = MaterialTheme.typography.headlineMedium
            )
            Text(
                text = homeProgressLabel(completed, total),
                style = MaterialTheme.typography.labelLarge,
                color = palette.muted,
                modifier = Modifier.align(Alignment.CenterVertically)
            )
        }
        Box(
            modifier = Modifier.fillMaxWidth().height(6.dp)
                .clip(RoundedCornerShape(3.dp)).background(palette.subtle)
                .semantics { progressBarRangeInfo = ProgressBarRangeInfo(percent.toFloat(), 0f..100f) }
        ) {
            if (percent > 0) {
                Box(Modifier.fillMaxWidth(percent / 100f).height(6.dp).background(palette.ink))
            }
        }
    }
}

@Composable
fun HomeCrewTaskRow(
    chore: PreviewChore,
    onToggleComplete: () -> Unit,
    onOpenDetails: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalHomeCrewColors.current
    val completed = chore.status == ChoreStatus.COMPLETED
    BoxWithConstraints(modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(palette.surface)) {
        val stackStatus = maxWidth < 300.dp || LocalDensity.current.fontScale > 1.25f
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(HomeCrewDimensions.touchTarget)
                    .toggleable(value = completed, role = Role.Checkbox, onValueChange = { onToggleComplete() })
                    .semantics {
                        contentDescription = "${chore.title} · ${if (completed) "완료 취소" else "완료 처리"}"
                    },
                contentAlignment = Alignment.Center
            ) {
                Checkbox(
                    checked = completed,
                    onCheckedChange = null,
                    colors = CheckboxDefaults.colors(
                        checkedColor = palette.ink,
                        checkmarkColor = palette.surface,
                        uncheckedColor = palette.inputBorder
                    )
                )
            }
            Row(
                modifier = Modifier.weight(1f).heightIn(min = HomeCrewDimensions.taskRowMinHeight)
                    .clickable(onClickLabel = "상세 열기", onClick = onOpenDetails)
                    .padding(top = 10.dp, bottom = 10.dp, end = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = chore.title,
                        color = if (completed) palette.muted else palette.ink,
                        textDecoration = if (completed) TextDecoration.LineThrough else TextDecoration.None,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium
                    )
                    Text(chore.detail, color = palette.muted, style = MaterialTheme.typography.bodySmall)
                    if (stackStatus) HomeCrewStatusChip(chore.status)
                }
                if (!stackStatus) HomeCrewStatusChip(chore.status)
                Icon(Icons.Outlined.ChevronRight, null, tint = palette.muted, modifier = Modifier.size(18.dp))
            }
        }
    }
}

enum class HomeTab(val label: String) {
    HOME("홈"),
    SCHEDULE("일정"),
    CHORES("집안일"),
    STATS("통계")
}

@Composable
fun HomeCrewBottomBar(
    selectedTab: HomeTab,
    onTabSelected: (HomeTab) -> Unit
) {
    val palette = LocalHomeCrewColors.current
    NavigationBar(containerColor = palette.surface, tonalElevation = 0.dp) {
        HomeTab.entries.forEach { tab ->
            val imageVector = when (tab) {
                HomeTab.HOME -> Icons.Outlined.Home
                HomeTab.SCHEDULE -> Icons.Outlined.CalendarMonth
                HomeTab.CHORES -> Icons.Outlined.Checklist
                HomeTab.STATS -> Icons.Outlined.BarChart
            }
            NavigationBarItem(
                modifier = Modifier.semantics { contentDescription = "${tab.label} 탭" },
                selected = selectedTab == tab,
                onClick = { onTabSelected(tab) },
                icon = { Icon(imageVector = imageVector, contentDescription = null) },
                label = {
                    Text(tab.label, fontWeight = if (selectedTab == tab) FontWeight.Bold else FontWeight.Medium)
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = palette.ink,
                    selectedTextColor = palette.ink,
                    unselectedIconColor = palette.muted,
                    unselectedTextColor = palette.muted,
                    indicatorColor = palette.subtle
                )
            )
        }
    }
}

@Composable
fun HomeCrewEmptyState(
    title: String,
    description: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    val palette = LocalHomeCrewColors.current
    Column(
        modifier = Modifier.fillMaxWidth().padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = Icons.Outlined.Inbox,
            contentDescription = null,
            modifier = Modifier.size(36.dp),
            tint = palette.muted
        )
        Text(
            title,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleMedium
        )
        Text(
            description,
            textAlign = TextAlign.Center,
            color = palette.muted,
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(Modifier.height(4.dp))
        HomeCrewPrimaryButton(text = actionLabel, onClick = onAction)
    }
}
