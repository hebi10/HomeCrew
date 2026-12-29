package com.hebi.homecrew.ui.screens

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.hebi.homecrew.data.auth.homeCrewGoogleSignIn
import com.hebi.homecrew.data.local.localMemberNameError
import com.hebi.homecrew.reminder.DAILY_SUMMARY_CHANNEL
import com.hebi.homecrew.reminder.canNotifyDailySummary
import com.hebi.homecrew.reminder.HomeCrewReminderPreferences
import com.hebi.homecrew.reminder.HomeCrewReminderScheduler
import com.hebi.homecrew.reminder.HomeCrewReminderTime
import com.hebi.homecrew.ui.components.HomeCrewFilterChip
import com.hebi.homecrew.ui.components.HomeCrewPrimaryButton
import com.hebi.homecrew.ui.setup.HouseholdSetup
import com.hebi.homecrew.ui.setup.houseNameError
import com.hebi.homecrew.ui.theme.HomeCrewDimensions
import com.hebi.homecrew.ui.theme.homeCrewFormWidth
import com.hebi.homecrew.ui.theme.LocalHomeCrewColors
import com.hebi.homecrew.ui.theme.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class SettingsSection(val title: String) {
    ROOT("설정"), HOUSE("집 설정"), MEMBERS("구성원 관리"), MEMBER_EDIT("구성원 이름 수정"),
    ACCOUNT("계정 관리"), THEME("화면 테마"), REMINDER("알림 설정"), PRIVACY("개인정보")
}

@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    val palette = LocalHomeCrewColors.current
    Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)) {
        SectionHeading(title)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = palette.surface,
            contentColor = palette.ink,
            shape = MaterialTheme.shapes.medium
        ) {
            Column(content = content)
        }
    }
}

@Composable
private fun SettingsForm(content: @Composable ColumnScope.() -> Unit) {
    BorderedSection {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space12),
            content = content
        )
    }
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = HomeCrewDimensions.space16),
        color = LocalHomeCrewColors.current.border
    )
}

@Composable
private fun SettingsMenuRow(
    title: String, subtitle: String, icon: ImageVector, tag: String,
    onClick: () -> Unit
) {
    val palette = LocalHomeCrewColors.current
    Row(
        modifier = Modifier.fillMaxWidth()
            .heightIn(min = HomeCrewDimensions.taskRowMinHeight)
            .testTag(tag)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "설정 메뉴: $title" }
            .padding(horizontal = HomeCrewDimensions.space16, vertical = HomeCrewDimensions.space12),
        horizontalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space12),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp), tint = palette.ink)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space4)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = palette.muted)
        }
        Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = palette.muted)
    }
}

@Composable
private fun SettingsFeedback(text: String, isError: Boolean = false) {
    val palette = LocalHomeCrewColors.current
    Text(
        text = text,
        color = if (isError) palette.error else palette.muted,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LocalMemberRow(
    member: String,
    isDefault: Boolean,
    deleteReason: String?,
    busy: Boolean,
    onSetDefault: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val palette = LocalHomeCrewColors.current
    val controls = Modifier
        .widthIn(min = HomeCrewDimensions.touchTarget)
        .heightIn(min = HomeCrewDimensions.touchTarget)
    val buttonPadding = PaddingValues(horizontal = HomeCrewDimensions.space4)
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)
    ) {
        Row(
            modifier = controls,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)
        ) {
            Icon(
                Icons.Outlined.Person,
                contentDescription = null,
                tint = palette.muted,
                modifier = Modifier.size(36.dp).background(palette.subtle, CircleShape).padding(8.dp)
            )
            Text(member, style = MaterialTheme.typography.bodyLarge)
        }
        if (isDefault) {
            Box(controls.testTag("homecrew-default-member-$member"), contentAlignment = Alignment.Center) {
                Text(
                    "기본 구성원",
                    modifier = Modifier.background(palette.subtle, MaterialTheme.shapes.small)
                        .padding(horizontal = HomeCrewDimensions.space8, vertical = HomeCrewDimensions.space4),
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.muted
                )
            }
        } else {
            TextButton(
                enabled = !busy,
                onClick = onSetDefault,
                contentPadding = buttonPadding,
                modifier = controls.testTag("homecrew-default-member-$member")
                    .semantics { contentDescription = "$member 기본으로 설정" }
            ) { Text("기본으로 설정") }
        }
        // Keep the two record actions together when a long name wraps the controls.
        Row(horizontalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)) {
            TextButton(
                enabled = !busy,
                onClick = onRename,
                contentPadding = buttonPadding,
                modifier = controls.testTag("homecrew-rename-member-$member")
                    .semantics { contentDescription = "$member 이름 수정" }
            ) { Text("이름 수정") }
            TextButton(
                enabled = !busy && deleteReason == null,
                onClick = onDelete,
                contentPadding = buttonPadding,
                modifier = controls.testTag("homecrew-delete-member-$member")
                    .semantics { contentDescription = "$member 삭제" }
            ) { Text("삭제") }
        }
    }
    if (deleteReason != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)) {
            Icon(Icons.Outlined.Info, contentDescription = null, tint = palette.muted, modifier = Modifier.size(18.dp))
            Text(deleteReason, style = MaterialTheme.typography.bodyMedium, color = palette.muted)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeCrewSettingsScreen(
    household: HouseholdSetup,
    assignedMembers: Set<String>,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    onSave: (HouseholdSetup) -> Boolean,
    onBack: () -> Unit,
    onMemberChange: suspend (String, String?) -> String? = { _, _ -> "구성원 변경을 지원하지 않는 화면입니다." },
    onOpenDataManagement: (() -> Unit)? = null
) {
    val palette = LocalHomeCrewColors.current
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    var privacyLinkError by remember { mutableStateOf(false) }
    val reminderPrefs = remember(context) { HomeCrewReminderPreferences(context) }
    var reminderSettings by remember { mutableStateOf(reminderPrefs.read()) }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val reminderBlocked = remember(context, reminderSettings.enabled, windowFocused) {
        reminderSettings.enabled && !canNotifyDailySummary(context)
    }
    var reminderTimeText by rememberSaveable { mutableStateOf(reminderSettings.time.toString()) }
    var reminderTimeError by rememberSaveable { mutableStateOf<String?>(null) }
    var reminderNotice by remember { mutableStateOf<String?>(null) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            reminderSettings = reminderPrefs.updateEnabled(true)
            HomeCrewReminderScheduler.apply(context, reschedule = true)
            reminderNotice = "오늘 할 일 알림을 설정했습니다."
        } else {
            reminderNotice = "알림 권한이 허용되지 않아 알림을 켜지 않았습니다."
        }
    }
    var homeName by rememberSaveable(household.homeName) { mutableStateOf(household.homeName) }
    var newMember by rememberSaveable { mutableStateOf("") }
    var memberInputError by rememberSaveable { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    var section by rememberSaveable { mutableStateOf(SettingsSection.ROOT) }
    var editMember by rememberSaveable { mutableStateOf<String?>(null) }
    var replacement by rememberSaveable { mutableStateOf("") }
    var deleteMember by remember { mutableStateOf<String?>(null) }
    var memberBusy by remember { mutableStateOf(false) }
    var accountBusy by remember { mutableStateOf(false) }

    fun navigate(next: SettingsSection) {
        if (memberBusy || accountBusy) return
        error = null
        notice = null
        memberInputError = null
        focus.clearFocus()
        section = next
    }

    fun navigateBack() {
        if (memberBusy || accountBusy) return
        when (section) {
            SettingsSection.ROOT -> onBack()
            SettingsSection.MEMBER_EDIT -> { editMember = null; navigate(SettingsSection.MEMBERS) }
            else -> navigate(SettingsSection.ROOT)
        }
    }
    BackHandler(enabled = memberBusy || accountBusy || section != SettingsSection.ROOT) { navigateBack() }

    fun changeMember(member: String, newName: String?) {
        if (memberBusy) return
        memberBusy = true
        error = null
        notice = null
        scope.launch {
            try {
                val failure = onMemberChange(member, newName)
                if (failure != null) error = failure
                else {
                    notice = if (newName == null) "구성원을 삭제했습니다." else "구성원 이름과 연결된 기록을 수정했습니다."
                    if (newName != null && section == SettingsSection.MEMBER_EDIT) {
                        editMember = null
                        section = SettingsSection.MEMBERS
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                error = "구성원 변경 상태를 확인하지 못했습니다. 다시 확인해 주세요."
            } finally { memberBusy = false }
        }
    }

    fun persist(updated: HouseholdSetup): Boolean {
        if (memberBusy) return false
        val saved = onSave(updated)
        if (saved) {
            error = null
            notice = "기기에 저장했습니다."
        } else {
            error = "설정을 저장하지 못했습니다. 다시 시도해 주세요."
            notice = null
        }
        return saved
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = palette.background,
        contentColor = palette.ink
    ) {
        key(section) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding().homeCrewFormWidth()
                    .testTag("homecrew-settings-list"),
                contentPadding = PaddingValues(
                    horizontal = HomeCrewDimensions.screenPadding,
                    vertical = HomeCrewDimensions.space16
                ),
                verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space16)
            ) {
                item {
                    ScreenHeader(
                        title = section.title,
                        subtitle = if (section == SettingsSection.ROOT) "이 기기의 집안일과 구성원을 관리합니다." else null,
                        onBack = ::navigateBack,
                        backModifier = Modifier.testTag("homecrew-settings-back"),
                        backEnabled = !memberBusy && !accountBusy
                    )
                }
                if (section == SettingsSection.ROOT) {
                    item {
                        SettingsGroup("우리 집") {
                            SettingsMenuRow("집 설정", household.homeName, Icons.Outlined.Home, "homecrew-settings-household") {
                                navigate(SettingsSection.HOUSE)
                            }
                            SettingsDivider()
                            SettingsMenuRow(
                                "구성원 관리", "기기 내 ${household.members.size}명 · 기본 ${household.defaultMember}",
                                Icons.Outlined.People, "homecrew-settings-members"
                            ) { navigate(SettingsSection.MEMBERS) }
                        }
                    }
                    item {
                        SettingsGroup("앱 설정") {
                            SettingsMenuRow(
                                "계정", if (homeCrewGoogleSignIn == null) "로그인 없이 사용" else "Google 로그인 및 계정 관리",
                                Icons.Outlined.AccountCircle, "homecrew-settings-account"
                            ) { navigate(SettingsSection.ACCOUNT) }
                            SettingsDivider()
                            SettingsMenuRow("화면 테마", themeMode.label, Icons.Outlined.DarkMode, "homecrew-settings-theme") {
                                navigate(SettingsSection.THEME)
                            }
                            SettingsDivider()
                            SettingsMenuRow(
                                "알림 설정", when {
                                    reminderBlocked -> "기기에서 차단됨"
                                    reminderSettings.enabled -> reminderSettings.time.toString()
                                    else -> "사용 안 함"
                                },
                                Icons.Outlined.Notifications, "homecrew-settings-reminder"
                            ) { navigate(SettingsSection.REMINDER) }
                            if (onOpenDataManagement != null) {
                                SettingsDivider()
                                SettingsMenuRow(
                                    "데이터 관리", "로컬 백업 및 복원", Icons.Outlined.Folder,
                                    "homecrew-settings-data", onOpenDataManagement
                                )
                            }
                        }
                    }
                    item {
                        SettingsGroup("정보") {
                            SettingsMenuRow(
                                "개인정보처리방침", "데이터 보관 및 개인정보 안내", Icons.Outlined.Info, "homecrew-settings-privacy"
                            ) { navigate(SettingsSection.PRIVACY) }
                        }
                    }
                }
                if (section == SettingsSection.HOUSE) item {
                    SettingsForm {
                        Text("이 기기의 공간 이름", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(
                            value = homeName,
                            onValueChange = { homeName = it; error = null; notice = null },
                            enabled = !memberBusy,
                            label = { Text("집 이름") },
                            singleLine = true,
                            isError = error != null,
                            supportingText = { Text("${homeName.trim().length} / 20자") },
                            modifier = Modifier.fillMaxWidth().testTag("homecrew-home-name")
                        )
                        HomeCrewPrimaryButton(
                            text = "집 이름 저장",
                            onClick = {
                                val validation = houseNameError(homeName)
                                if (validation != null) error = validation
                                else if (persist(household.copy(homeName = homeName.trim()))) focus.clearFocus()
                            },
                            enabled = !memberBusy,
                            modifier = Modifier.fillMaxWidth().testTag("homecrew-save-home")
                        )
                    }
                }
                if (section == SettingsSection.MEMBERS) {
                    item {
                        SettingsForm {
                            SectionHeading("등록된 구성원", "${household.members.size}명")
                            Text(
                                "이 기기에서 사용하는 구성원입니다.",
                                style = MaterialTheme.typography.bodyMedium, color = palette.muted
                            )
                            household.members.forEachIndexed { index, member ->
                                if (index > 0) HorizontalDivider(color = palette.border)
                                val reason = when {
                                    member in assignedMembers -> "연결된 기록이 있어 삭제할 수 없습니다."
                                    household.members.size == 1 -> "마지막 구성원은 삭제할 수 없습니다."
                                    else -> null
                                }
                                LocalMemberRow(
                                    member = member,
                                    isDefault = member == household.defaultMember,
                                    deleteReason = reason,
                                    busy = memberBusy,
                                    onSetDefault = { persist(household.copy(defaultMember = member)) },
                                    onRename = {
                                        editMember = member
                                        replacement = member
                                        navigate(SettingsSection.MEMBER_EDIT)
                                    },
                                    onDelete = { deleteMember = member }
                                )
                            }
                        }
                    }
                    item {
                        SettingsForm {
                            Text("새 구성원 추가", style = MaterialTheme.typography.titleMedium)
                            OutlinedTextField(
                                value = newMember,
                                onValueChange = {
                                    newMember = it
                                    memberInputError = null
                                    error = null
                                    notice = null
                                },
                                enabled = !memberBusy,
                                label = { Text("새 구성원 이름") },
                                singleLine = true,
                                isError = memberInputError != null,
                                modifier = Modifier.fillMaxWidth()
                                    .testTag("homecrew-member-input")
                                    .semantics { contentDescription = "새 구성원 이름 입력" }
                            )
                            memberInputError?.let { SettingsFeedback(it, isError = true) }
                            HomeCrewPrimaryButton(
                                text = "구성원 추가",
                                onClick = {
                                    memberInputError = localMemberNameError(newMember, household, assignedMembers)
                                    if (memberInputError == null &&
                                        persist(household.copy(members = household.members + newMember.trim()))
                                    ) {
                                        newMember = ""
                                        focus.clearFocus()
                                    }
                                },
                                enabled = !memberBusy,
                                modifier = Modifier.fillMaxWidth()
                                    .testTag("homecrew-member-add")
                                    .semantics { contentDescription = "구성원 추가 버튼" }
                            )
                            Text(
                                "이름은 12자까지 입력할 수 있습니다. 이름을 수정하면 배정과 완료 기록에도 반영됩니다.",
                                style = MaterialTheme.typography.bodyMedium, color = palette.muted
                            )
                        }
                    }
                }
                if (section == SettingsSection.MEMBER_EDIT) item {
                    val member = editMember
                    if (member == null || member !in household.members) {
                        SettingsFeedback("구성원 정보가 변경되었습니다. 목록에서 다시 선택해 주세요.", isError = true)
                    } else {
                        val validation = localMemberNameError(replacement, household, assignedMembers, member)
                        SettingsForm {
                            Text("현재 이름: $member", style = MaterialTheme.typography.bodyLarge)
                            Text("기존 배정 및 완료 기록의 이름도 함께 수정합니다.", color = palette.muted)
                            OutlinedTextField(
                                value = replacement,
                                onValueChange = {
                                    if (it.length <= 12) replacement = it
                                    error = null
                                },
                                label = { Text("새 이름") },
                                singleLine = true,
                                isError = validation != null,
                                supportingText = { Text("${replacement.trim().length} / 12자") },
                                enabled = !memberBusy,
                                modifier = Modifier.fillMaxWidth().testTag("homecrew-member-rename-input")
                            )
                            validation?.let { SettingsFeedback(it, isError = true) }
                            HomeCrewPrimaryButton(
                                text = "저장", onClick = { changeMember(member, replacement.trim()) },
                                enabled = !memberBusy && validation == null && replacement.trim() != member,
                                modifier = Modifier.fillMaxWidth().testTag("homecrew-member-rename-confirm")
                            )
                        }
                    }
                }
                if (section == SettingsSection.THEME) item {
                    SettingsForm {
                        SectionHeading("테마 선택", "현재 ${themeMode.label}")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)) {
                            ThemeMode.entries.forEach { mode ->
                                HomeCrewFilterChip(
                                    label = mode.label,
                                    selected = themeMode == mode,
                                    onClick = { onThemeModeChange(mode) }
                                )
                            }
                        }
                    }
                }
                if (section == SettingsSection.REMINDER) item {
                    SettingsForm {
                        Text("오늘 할 일 알림", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "매일 한 번 남은 집안일 수를 알려드립니다. 집안일별 알림은 각 집안일 상세에서 설정하세요. " +
                                "배터리 절약 설정에 따라 알림이 늦을 수 있습니다.",
                            style = MaterialTheme.typography.bodyMedium, color = palette.muted
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("알림 사용", modifier = Modifier.weight(1f))
                            Switch(
                                checked = reminderSettings.enabled,
                                onCheckedChange = { enabled ->
                                    if (!enabled) {
                                        reminderSettings = reminderPrefs.updateEnabled(false)
                                        HomeCrewReminderScheduler.apply(context, reschedule = true)
                                        reminderNotice = "알림을 해제했습니다."
                                    } else if (
                                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                                            != PackageManager.PERMISSION_GRANTED
                                    ) {
                                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        reminderSettings = reminderPrefs.updateEnabled(true)
                                        HomeCrewReminderScheduler.apply(context, reschedule = true)
                                        reminderNotice = "오늘 할 일 알림을 설정했습니다."
                                    }
                                },
                                modifier = Modifier.semantics { contentDescription = "오늘 할 일 알림 사용" }
                            )
                        }
                        if (reminderBlocked) {
                            SettingsFeedback(
                                "기기에서 알림이 차단됐습니다. 앱 알림과 ‘오늘의 집안일’을 허용해 주세요.",
                                isError = true
                            )
                            TextButton(onClick = {
                                val manager = context.getSystemService(NotificationManager::class.java)
                                val channel = manager.areNotificationsEnabled() &&
                                    manager.getNotificationChannel(DAILY_SUMMARY_CHANNEL) != null
                                val intent = if (channel) {
                                    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                                        .putExtra(Settings.EXTRA_CHANNEL_ID, DAILY_SUMMARY_CHANNEL)
                                } else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                runCatching {
                                    context.startActivity(intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                                }.onFailure {
                                    android.widget.Toast.makeText(
                                        context, "기기 설정에서 앱 알림을 허용해 주세요.", android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }) { Text("기기 알림 설정 열기") }
                        }
                        OutlinedTextField(
                            value = reminderTimeText,
                            onValueChange = { reminderTimeText = it; reminderTimeError = null; reminderNotice = null },
                            label = { Text("알림 시간 (24시간제 HH:mm)") },
                            singleLine = true,
                            isError = reminderTimeError != null,
                            modifier = Modifier.fillMaxWidth()
                        )
                        reminderTimeError?.let { SettingsFeedback(it, isError = true) }
                        HomeCrewPrimaryButton(
                            text = "알림 시간 저장",
                            onClick = {
                                val valid = HomeCrewReminderTime.parse(reminderTimeText)
                                if (valid == null) {
                                    reminderNotice = null
                                    reminderTimeError = "알림 시간을 00:00부터 23:59까지 입력해 주세요."
                                } else {
                                    reminderTimeError = null
                                    reminderSettings = reminderPrefs.updateTime(valid)
                                    reminderTimeText = valid.toString()
                                    HomeCrewReminderScheduler.apply(context, reschedule = true)
                                    reminderNotice = "알림 시간을 기기에 저장했습니다."
                                    focus.clearFocus()
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (!reminderBlocked) reminderNotice?.let { SettingsFeedback(it) }
                    }
                }
                if (section == SettingsSection.ACCOUNT) {
                    val signIn = homeCrewGoogleSignIn
                    item {
                        if (signIn != null) {
                            HomeCrewGoogleAccountSetting(signIn, onBusyChanged = { accountBusy = it })
                        } else {
                            SettingsForm {
                                Text("로그인 없이 사용 중", style = MaterialTheme.typography.titleMedium)
                                Text("현재 빌드에서는 이 기기의 자료를 관리할 수 있습니다.", color = palette.muted)
                            }
                        }
                    }
                }
                if (section == SettingsSection.PRIVACY) item {
                    SettingsForm {
                        Text("데이터 보관", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "HomeCrew의 새 이름은 고루살림입니다. 이 기기에 기록한 집과 집안일은 그대로 유지됩니다. 공동 집을 선택해도 기기 기록은 자동으로 공유되지 않으며 앱 데이터 삭제 시 사라질 수 있습니다.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.muted
                        )
                        TextButton(onClick = {
                            privacyLinkError = !openHomeCrewWebPage(context, HOMECREW_PRIVACY_POLICY_URL)
                        }) { Text("개인정보처리방침") }
                        if (privacyLinkError) {
                            Text(
                                "브라우저에서 개인정보처리방침을 열 수 없습니다.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.error
                            )
                        }
                    }
                }
                error?.let { failure -> item { SettingsFeedback(failure, isError = true) } }
                notice?.let { message -> item { SettingsFeedback(message) } }
            }
        }
    }
    deleteMember?.let { member ->
        AlertDialog(
            onDismissRequest = { deleteMember = null },
            title = { Text("구성원을 삭제할까요?") },
            text = { Text("이 기기에서 ‘$member’ 구성원만 삭제합니다. 다른 구성원의 집안일과 기록은 유지됩니다.") },
            confirmButton = {
                TextButton(
                    enabled = !memberBusy && member in household.members &&
                        household.members.size > 1 && member !in assignedMembers,
                    onClick = {
                        deleteMember = null
                        changeMember(member, null)
                    },
                    modifier = Modifier.testTag("homecrew-member-delete-confirm")
                ) { Text("삭제", color = palette.error) }
            },
            dismissButton = { TextButton(onClick = { deleteMember = null }) { Text("취소") } }
        )
    }
}
