package com.hebi.homecrew.ui.setup

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.hebi.homecrew.data.local.HomeCrewLocalBackup
import com.hebi.homecrew.data.local.PreparedLocalBackup
import com.hebi.homecrew.ui.components.HomeCrewPrimaryButton
import com.hebi.homecrew.ui.components.HomeCrewSecondaryButton
import com.hebi.homecrew.ui.components.HomeCrewTextField
import com.hebi.homecrew.ui.screens.BorderedSection
import com.hebi.homecrew.ui.screens.HomeCrewActionBar
import com.hebi.homecrew.ui.screens.ScreenHeader
import com.hebi.homecrew.ui.theme.HomeCrewDimensions
import com.hebi.homecrew.ui.theme.HomeCrewTheme
import com.hebi.homecrew.ui.theme.LocalHomeCrewColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val soloHousehold = HouseholdSetup("우리 집", listOf("나"), "나", emptyList())

@Composable
internal fun HomeCrewSetupFlow(
    onFinished: suspend (HouseholdSetup) -> Unit,
    initialStep: Int = 0,
    onRestoreBackup: (suspend (PreparedLocalBackup) -> Unit)? = null
) {
    val palette = LocalHomeCrewColors.current
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var step by rememberSaveable { mutableStateOf(initialStep) }
    var homeName by rememberSaveable { mutableStateOf(soloHousehold.homeName) }
    var members by rememberSaveable { mutableStateOf(soloHousehold.members) }
    var defaultMember by rememberSaveable { mutableStateOf(soloHousehold.defaultMember) }
    var memberInput by rememberSaveable { mutableStateOf("") }
    var editingIndex by rememberSaveable { mutableStateOf(-1) }
    var selectedIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingBackup by remember { mutableStateOf<PreparedLocalBackup?>(null) }
    var workingMessage by remember { mutableStateOf<String?>(null) }

    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            workingMessage = "백업을 확인하는 중…"
            error = null
            try {
                pendingBackup = withContext(Dispatchers.IO) {
                    val stream = checkNotNull(context.contentResolver.openInputStream(uri))
                    stream.use { HomeCrewLocalBackup.prepareForSetup(HomeCrewLocalBackup.read(it)) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (invalid: IllegalArgumentException) {
                error = invalid.message ?: "고루살림 또는 기존 HomeCrew 백업 파일을 선택해 주세요."
            } catch (_: Exception) {
                error = "백업 파일을 열지 못했습니다. 다시 선택해 주세요."
            } finally {
                workingMessage = null
            }
        }
    }

    val goBack: () -> Unit = {
        if (step > 0) {
            focus.clearFocus()
            step--
            error = null
        }
    }
    BackHandler(enabled = step > 0 || workingMessage != null) {
        if (workingMessage == null) goBack()
    }

    fun submitSetup(setup: HouseholdSetup) {
        if (workingMessage != null) return
        workingMessage = "집 설정을 저장하는 중…"
        error = null
        scope.launch {
            try {
                onFinished(setup)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "설정을 저장하지 못했습니다. 다시 시도해 주세요."
            } finally {
                workingMessage = null
            }
        }
    }

    fun finishSetup(templateIds: List<String>) = submitSetup(
        HouseholdSetup(homeName.trim(), members, defaultMember, templateIds)
    )

    fun next() {
        if (workingMessage != null) return
        focus.clearFocus()
        error = null
        when (step) {
            0 -> step = 1
            1 -> {
                error = houseNameError(homeName)
                if (error == null) step = 2
            }
            2 -> {
                error = when {
                    memberInput.isNotBlank() || editingIndex >= 0 -> "입력한 이름을 먼저 추가하거나 수정해 주세요."
                    members.isEmpty() -> "구성원을 한 명 이상 등록해 주세요."
                    defaultMember !in members -> "기본 구성원을 선택해 주세요."
                    else -> null
                }
                if (error == null) step = 3
            }
            3 -> finishSetup(selectedIds)
        }
    }

    val actions: @Composable () -> Unit = {
        HomeCrewActionBar {
            if (step == 3 && selectedIds.isNotEmpty()) {
                TextButton(
                    onClick = { finishSetup(emptyList()) },
                    enabled = workingMessage == null,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("템플릿 없이 건너뛰기")
                }
            }
            val primaryButtonLabel = when (step) {
                0 -> "혼자 바로 시작"
                1, 2 -> "다음"
                else -> if (selectedIds.isEmpty()) "건너뛰고 홈 보기"
                else "선택한 집안일로 시작"
            }
            HomeCrewPrimaryButton(
                text = primaryButtonLabel,
                enabled = workingMessage == null,
                onClick = { if (step == 0) submitSetup(soloHousehold) else next() },
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = primaryButtonLabel }
            )
            if (step == 0) {
                TextButton(onClick = ::next, enabled = workingMessage == null,
                    modifier = Modifier.fillMaxWidth()) { Text("집·구성원 설정") }
                if (onRestoreBackup != null) {
                    TextButton(
                        onClick = { openBackup.launch(arrayOf("application/json", "text/plain")) },
                        enabled = workingMessage == null,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("백업에서 시작") }
                }
            }
            workingMessage?.let { SetupFeedback(it) }
            if (step == 0 || step == 3) error?.let { SetupFeedback(it, isError = true) }
        }
    }

    val fields: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxWidth().padding(HomeCrewDimensions.screenPadding),
            verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space16)
        ) {
            if (step > 0) {
                val title = when (step) {
                    1 -> "우리 집 만들기"
                    2 -> "함께할 사람 등록"
                    else -> "집안일을 선택하세요"
                }
                ScreenHeader(
                    title = title,
                    onBack = goBack,
                    backEnabled = workingMessage == null
                ) {
                    Text("$step / 3", style = MaterialTheme.typography.labelLarge, color = palette.muted)
                }
                LinearProgressIndicator(
                    progress = { step.toFloat() / 3f },
                    modifier = Modifier.fillMaxWidth(),
                    color = palette.ink,
                    trackColor = palette.subtle
                )
            }
            when (step) {
                0 -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space12)
                    ) {
                        Icon(Icons.Outlined.Home, contentDescription = null, modifier = Modifier.size(36.dp))
                        Text(androidx.compose.ui.res.stringResource(com.hebi.homecrew.R.string.app_name), style = MaterialTheme.typography.headlineMedium)
                    }
                    val shared = com.hebi.homecrew.ui.screens.LocalSharedSpaceLauncher.current
                    shared?.let { open ->
                        SetupTitle(
                            title = "각자 휴대폰으로 함께하기",
                            subtitle = "Google 계정으로 참여해요. 이 기기의 기록은 자동으로 공유되지 않아요."
                        )
                        HomeCrewSecondaryButton(
                            text = "함께 쓰는 집 만들기", onClick = { open("create") },
                            enabled = workingMessage == null, modifier = Modifier.fillMaxWidth()
                        )
                        HomeCrewSecondaryButton(
                            text = "초대 코드로 참여", onClick = { open("join") },
                            enabled = workingMessage == null, modifier = Modifier.fillMaxWidth()
                        )
                        TextButton(onClick = { open("list") }, enabled = workingMessage == null) {
                            Text("이미 참여한 집 열기")
                        }
                    }
                    SetupTitle(
                        title = if (shared == null) "함께 관리하는 우리 집" else "이 기기에서만 사용하기",
                        subtitle = "한 기기에서 오늘 할 일과 구성원별 분담을 관리합니다."
                    )
                    BorderedSection {
                        Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space12)) {
                            listOf(
                                "오늘의 할 일" to "남은 일을 확인하고 한 번 눌러 완료하세요.",
                                "우리 집 구성원" to "한 사람을 지정하거나 돌아가며 맡을 수 있어요.",
                                "완료 현황" to "한 주나 한 달 동안 끝낸 일을 확인하세요."
                            ).forEachIndexed { index, (title, desc) ->
                                if (index > 0) HorizontalDivider(color = palette.border)
                                Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space4)) {
                                    Text(title, style = MaterialTheme.typography.titleMedium)
                                    Text(desc, style = MaterialTheme.typography.bodyMedium, color = palette.muted)
                                }
                            }
                        }
                    }
                    Text(
                        "로그인이나 초대 없이 시작합니다. 집과 구성원, 집안일과 완료 기록은 이 기기에만 저장됩니다. 다른 기기와 동기화되지 않습니다.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.muted
                    )
                }
                1 -> {
                    Text("집 이름을 정해 주세요. 이 기기에만 저장됩니다.", color = palette.muted)
                    Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)) {
                        HomeCrewTextField(
                            label = "집 이름",
                            value = homeName,
                            onValueChange = {
                                homeName = it
                                error = null
                            },
                            placeholder = "우리 집",
                            isError = houseNameError(homeName) != null
                        )
                        Text(
                            "${homeName.trim().length} / 20자",
                            color = palette.muted,
                            style = MaterialTheme.typography.bodySmall
                        )
                        error?.let { SetupFeedback(it, isError = true) }
                    }
                }
                2 -> {
                    Text("이 기기에서 집안일을 함께 관리할 사람을 등록하세요. 혼자 시작해도 됩니다.", color = palette.muted)
                    Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space12)) {
                        HomeCrewTextField(
                            label = if (editingIndex >= 0) "구성원 이름 수정" else "새 구성원 이름",
                            value = memberInput,
                            onValueChange = {
                                memberInput = it
                                error = null
                            },
                            placeholder = "이름 또는 별명 (최대 12자)",
                            isError = error != null
                        )
                        error?.let { SetupFeedback(it, isError = true) }
                        HomeCrewSecondaryButton(
                            text = if (editingIndex >= 0) "이름 수정 완료" else "+ 구성원 추가",
                            onClick = {
                                error = memberNameError(
                                    memberInput,
                                    members,
                                    editingIndex.takeIf { it >= 0 }
                                )
                                if (error == null) {
                                    val name = memberInput.trim()
                                    if (editingIndex >= 0) {
                                        val old = members[editingIndex]
                                        members = members.toMutableList().also { it[editingIndex] = name }
                                        if (defaultMember == old) defaultMember = name
                                    } else {
                                        members = members + name
                                    }
                                    focus.clearFocus()
                                    memberInput = ""
                                    editingIndex = -1
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    BorderedSection {
                        Text("등록된 구성원 · ${members.size}명", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "기본 구성원은 홈에서 처음 표시할 사람입니다.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.muted,
                            modifier = Modifier.padding(vertical = HomeCrewDimensions.space8)
                        )
                        Column(Modifier.selectableGroup()) {
                            members.forEachIndexed { index, member ->
                                if (index > 0) HorizontalDivider(color = palette.border)
                                Row(
                                    modifier = Modifier.fillMaxWidth()
                                        .heightIn(min = HomeCrewDimensions.touchTarget)
                                        .selectable(
                                            selected = defaultMember == member,
                                            role = Role.RadioButton,
                                            onClick = { defaultMember = member }
                                        ),
                                    horizontalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(selected = defaultMember == member, onClick = null)
                                    Text(member, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                    if (defaultMember == member) {
                                        Text("기본 구성원", color = palette.muted, style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    TextButton(onClick = {
                                        memberInput = member
                                        editingIndex = index
                                        error = null
                                    }) { Text("수정") }
                                    TextButton(
                                        enabled = members.size > 1,
                                        onClick = {
                                            members = members.filterIndexed { i, _ -> i != index }
                                            if (defaultMember == member) defaultMember = members.first()
                                            if (editingIndex == index) {
                                                memberInput = ""
                                                editingIndex = -1
                                            } else if (editingIndex > index) editingIndex--
                                        }
                                    ) { Text("삭제") }
                                }
                            }
                        }
                    }
                }
                else -> {
                    Text("필요한 집안일만 선택하세요. 건너뛰고 나중에 추가해도 됩니다.", color = palette.muted)
                    Text(
                        "${selectedIds.size}개 선택 · 담당자는 구성원 순서대로 지정되며 나중에 변경할 수 있습니다.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.muted
                    )
                    homeCrewTemplates.groupBy { it.category }.forEach { (category, templates) ->
                        BorderedSection {
                            Text(category, style = MaterialTheme.typography.titleMedium)
                            templates.forEachIndexed { index, template ->
                                if (index > 0) HorizontalDivider(color = palette.border)
                                val checked = template.id in selectedIds
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = HomeCrewDimensions.taskRowMinHeight)
                                        .toggleable(
                                            value = checked,
                                            role = Role.Checkbox,
                                            enabled = workingMessage == null,
                                            onValueChange = { selected ->
                                                selectedIds = if (selected) selectedIds + template.id
                                                else selectedIds - template.id
                                            }
                                        )
                                        .padding(vertical = HomeCrewDimensions.space12),
                                    horizontalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space12),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(checked = checked, onCheckedChange = null,
                                        colors = CheckboxDefaults.colors(checkedColor = palette.ink,
                                            checkmarkColor = palette.surface))
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(template.name, style = MaterialTheme.typography.bodyLarge)
                                        Text(
                                            template.repeat + " · 예정 " + template.time,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.muted
                                        )
                                    }
                                    Text(
                                        "${template.points}점",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = palette.muted
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        "선택한 집안일과 반복 일정·완료 기록은 이 기기에 저장되며 앱을 다시 열어도 유지됩니다.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.muted
                    )
                }
            }
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = palette.background, contentColor = palette.ink) {
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
            val pinActions = maxHeight >= (if (step == 0) 440.dp else 320.dp)
            val scroll = key(step) { rememberScrollState() }
            Column(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll)) {
                    fields()
                    if (!pinActions) actions()
                }
                if (pinActions) actions()
            }
        }
    }

    val backup = pendingBackup
    if (backup != null && onRestoreBackup != null) {
        AlertDialog(
            onDismissRequest = { pendingBackup = null },
            title = { Text("이 백업으로 시작할까요?") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space12)
                ) {
                    Text(backup.household.homeName, style = MaterialTheme.typography.titleMedium)
                    Text("구성원 ${backup.household.members.size}명 · ${backup.household.members.joinToString()}")
                    Text("집안일 ${backup.rows.definitions.size}개 · 회차 기록 ${backup.rows.occurrences.size}개")
                    Text("집안일별 알림은 복원한 뒤 각 집안일 상세에서 다시 설정하세요.", color = palette.muted)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingBackup = null
                    workingMessage = "백업을 복원하는 중…"
                    scope.launch {
                        try {
                            onRestoreBackup(backup)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            error = "백업을 복원하지 못했습니다. 다시 선택해 주세요."
                        } finally {
                            workingMessage = null
                        }
                    }
                }) { Text("백업 복원") }
            },
            dismissButton = { TextButton(onClick = { pendingBackup = null }) { Text("취소") } }
        )
    }
}

@Composable
private fun SetupFeedback(text: String, isError: Boolean = false) {
    val palette = LocalHomeCrewColors.current
    Text(
        text,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyMedium,
        color = if (isError) palette.error else palette.muted
    )
}

@Composable
private fun SetupTitle(title: String, subtitle: String) {
    val palette = LocalHomeCrewColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold
        )
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = palette.muted)
    }
}

@Preview(showBackground = true, widthDp = 393, heightDp = 852)
@Composable
private fun PreviewSetupIntro() {
    HomeCrewTheme(darkTheme = false) {
        HomeCrewSetupFlow(onFinished = {}, onRestoreBackup = {})
    }
}

@Preview(showBackground = true, widthDp = 393, heightDp = 852)
@Composable
private fun PreviewSetupMembersDark() {
    HomeCrewTheme(darkTheme = true) {
        HomeCrewSetupFlow(onFinished = {}, initialStep = 2)
    }
}
