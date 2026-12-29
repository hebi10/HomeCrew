package com.hebi.homecrew.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hebi.homecrew.ui.theme.HomeCrewDimensions
import com.hebi.homecrew.ui.components.HomeCrewTaskRow
import com.hebi.homecrew.ui.model.PreviewChore
import com.hebi.homecrew.ui.theme.LocalHomeCrewColors
import java.time.LocalDate

@Composable
fun ScreenHeader(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    backModifier: Modifier = Modifier,
    backEnabled: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val palette = LocalHomeCrewColors.current
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = HomeCrewDimensions.touchTarget),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack, modifier = backModifier, enabled = backEnabled) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "뒤로")
                }
            }
            Text(
                title,
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.weight(1f).semantics {
                    heading()
                    contentDescription = "화면 제목: $title"
                }
            )
            actions()
        }
        if (!subtitle.isNullOrBlank()) {
            Text(subtitle, color = palette.muted, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
internal fun HomeCrewActionBar(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier.fillMaxWidth().background(LocalHomeCrewColors.current.surface)
            .padding(horizontal = HomeCrewDimensions.screenPadding, vertical = HomeCrewDimensions.space12),
        verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8),
        content = content
    )
}

@Composable
fun SectionHeading(
    title: String,
    trailing: String? = null
) {
    val palette = LocalHomeCrewColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
        if (trailing != null) {
            Text(
                trailing,
                color = palette.muted,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
fun BorderedSection(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val palette = LocalHomeCrewColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(palette.surface, MaterialTheme.shapes.medium)
            .padding(HomeCrewDimensions.space16)
    ) {
        content()
    }
}

@Composable
fun DemoChoreRow(
    task: DemoChore,
    today: LocalDate,
    onToggle: () -> Unit,
    onDetails: () -> Unit,
) {
    HomeCrewTaskRow(
        chore = PreviewChore(
            id = task.id.hashCode(),
            title = task.definition.name,
            detail = "${task.definition.time} · ${task.definition.owner} · ${task.definition.category}",
            status = demoChoreStatus(task, today)
        ),
        onToggleComplete = onToggle,
        onOpenDetails = onDetails,
    )
}

@Composable
fun DemoChoreDetails(
    task: DemoChore?,
    onDismiss: () -> Unit
) {
    if (task == null) return
    val palette = LocalHomeCrewColors.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(task.definition.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("담당: ${task.definition.owner}")
                Text("카테고리: ${task.definition.category}")
                Text("예정일: ${task.date} · ${task.definition.time}")
                Text("반복: ${task.definition.repeat} · 난이도 ${task.definition.points}점")
                Text(
                    "저장한 집안일과 완료 기록은 현재 기기에서 유지됩니다.",
                    color = palette.muted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("닫기") }
        }
    )
}

@Composable
fun EmptyResult(title: String, description: String) {
    val palette = LocalHomeCrewColors.current
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium
        )
        Text(description, style = MaterialTheme.typography.bodyMedium, color = palette.muted)
    }
}


/** Full-page presentation for existing management flows; confirmations remain AlertDialogs. */
@Composable
internal fun HomeCrewManagementPage(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit
) {
    val palette = LocalHomeCrewColors.current
    Dialog(onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = palette.background,
            contentColor = palette.ink) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding()
                .padding(horizontal = HomeCrewDimensions.screenPadding),
                verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space12)) {
                Box(Modifier.fillMaxWidth().heightIn(min = 56.dp), contentAlignment = Alignment.CenterStart) {
                    ProvideTextStyle(MaterialTheme.typography.headlineSmall) { title() }
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    ProvideTextStyle(MaterialTheme.typography.bodyMedium) { text() }
                }
                Row(Modifier.fillMaxWidth().heightIn(min = HomeCrewDimensions.buttonHeight),
                    horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    confirmButton()
                }
            }
        }
    }
}

@Composable
internal fun HomeCrewDesignProgress(label: String, current: Int, total: Int, completed: Boolean = false) {
    val palette = LocalHomeCrewColors.current
    val value = current.coerceIn(0, total.coerceAtLeast(0))
    val fraction = if (total > 0) value.toFloat() / total else 0f
    Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)) {
        SectionHeading(label, "$value / ${total.coerceAtLeast(0)}")
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth(),
            color = if (completed && total > 0 && value == total) palette.success else palette.ink,
            trackColor = palette.border)
    }
}
