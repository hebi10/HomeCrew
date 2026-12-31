package com.hebi.homecrew.ui.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hebi.homecrew.data.cloud.HomeCrewCloudInvite
import com.hebi.homecrew.data.cloud.HomeCrewSharedHouseholdGateway
import com.hebi.homecrew.data.cloud.SharedHouseholdSummary
import com.hebi.homecrew.data.cloud.SharedInviteAction
import com.hebi.homecrew.data.cloud.SharedInvitePreview
import com.hebi.homecrew.data.cloud.SharedInviteStatus
import com.hebi.homecrew.data.cloud.SharedInviteTicket
import com.hebi.homecrew.data.cloud.normalizeSharedMemberName
import com.hebi.homecrew.data.cloud.normalizeCloudHouseholdName
import com.hebi.homecrew.data.cloud.friendInviteCode
import com.hebi.homecrew.data.cloud.friendInviteText
import com.hebi.homecrew.data.cloud.sharedHouseholdCreateRequest
import com.hebi.homecrew.ui.theme.HomeCrewDimensions
import com.hebi.homecrew.ui.theme.LocalHomeCrewColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class SharedSpacePage { LIST, DETAIL, CREATE, INVITE }

@Composable
internal fun HomeCrewSharedHouseholdsDialog(
    gateway: HomeCrewSharedHouseholdGateway,
    accountUid: String,
    onSelectHousehold: ((SharedHouseholdSummary) -> Unit)? = null,
    initialPage: String = "list",
    onClose: () -> Unit
) {
    key(gateway, accountUid, initialPage) {
        SharedHouseholdsContent(gateway, accountUid, onSelectHousehold, initialPage, onClose)
    }
}

@Composable
private fun SharedHouseholdsContent(
    gateway: HomeCrewSharedHouseholdGateway,
    accountUid: String,
    onSelectHousehold: ((SharedHouseholdSummary) -> Unit)?,
    initialPage: String,
    onClose: () -> Unit
) {
    val activity = LocalActivity.current
    val palette = LocalHomeCrewColors.current
    val scope = rememberCoroutineScope()
    var households by remember { mutableStateOf<List<SharedHouseholdSummary>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var refreshRequested by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var requestId by rememberSaveable { mutableStateOf(UUID.randomUUID().toString()) }
    var joinCode by remember { mutableStateOf("") }
    var nickname by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<SharedInvitePreview?>(null) }
    var outgoing by remember { mutableStateOf<List<SharedInviteTicket>>(emptyList()) }
    var incoming by remember { mutableStateOf<List<SharedInviteTicket>>(emptyList()) }
    var review by remember { mutableStateOf<ReviewInvite?>(null) }
    var invitation by remember { mutableStateOf<HomeCrewCloudInvite?>(null) }
    var selectedHome by remember(gateway, accountUid) { mutableStateOf<SharedHouseholdSummary?>(null) }
    var selectedMigrationHome by remember(gateway, accountUid) { mutableStateOf<SharedHouseholdSummary?>(null) }
    var selectedMemberHome by remember(gateway, accountUid) { mutableStateOf<SharedHouseholdSummary?>(null) }
    var page by remember {
        mutableStateOf(when (initialPage) {
            "create" -> SharedSpacePage.CREATE
            "join" -> SharedSpacePage.INVITE
            else -> SharedSpacePage.LIST
        })
    }
    var detailId by remember(gateway, accountUid) { mutableStateOf<String?>(null) }
    val detail = households.firstOrNull { it.id == detailId }
    fun openPage(next: SharedSpacePage) {
        if (busy) return
        invitation = null
        message = null
        preview = null
        nickname = ""
        incoming = emptyList()
        joinCode = ""
        page = next
        if (next == SharedSpacePage.LIST && outgoing.any { it.status == SharedInviteStatus.PENDING }) {
            refreshRequested = true
        }
    }
    fun goBack() {
        if (busy) return
        when (page) {
            SharedSpacePage.LIST -> onClose()
            SharedSpacePage.DETAIL, SharedSpacePage.CREATE -> {
                detailId = null
                openPage(SharedSpacePage.LIST)
            }
            SharedSpacePage.INVITE -> {
                val next = if (detailId != null) SharedSpacePage.DETAIL else SharedSpacePage.LIST
                openPage(next)
            }
        }
    }

    suspend fun refresh() {
        val previousRequests = outgoing
        loaded = false
        households = emptyList()
        invitation = null
        outgoing = emptyList()
        incoming = emptyList()
        households = gateway.list()
        loaded = true
        outgoing = gateway.invitations()
        // Expired requests disappear on the server. A missing ticket or matching name
        // never proves membership. Only gateway.list() supplies openable spaces.
        if (previousRequests.any { old ->
                old.status == SharedInviteStatus.PENDING && old.expiresAtMs <= System.currentTimeMillis() &&
                    outgoing.none { it.requestId == old.requestId }
            }) {
            message = "기한이 지난 요청이 목록에서 사라졌습니다. 참여할 공동 공간이 보이지 않으면 새 초대 코드를 요청해 주세요."
        }
        if (page == SharedSpacePage.INVITE) {
            val ownerId = households.firstOrNull { it.id == detailId && it.isOwner }?.id
            if (ownerId != null) incoming = gateway.invitations(ownerId)
        }
        if (detailId != null && households.none { it.id == detailId }) {
            detailId = null
            page = SharedSpacePage.LIST
        }
    }

    fun runAction(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                message = when {
                    page == SharedSpacePage.INVITE && detailId == null ->
                        "참여 요청을 확인하지 못했어요. 코드 만료와 승인 대기 여부를 확인한 뒤 다시 시도해 주세요."
                    page == SharedSpacePage.INVITE ->
                        "초대 상태나 정원, 별명 중복을 확인해 주세요. 새로고침하면 최신 요청을 볼 수 있어요."
                    else -> "요청 결과를 확인하지 못했습니다. 연결 상태를 확인하고 새로고침해 주세요."
                }
            } finally {
                busy = false
            }
        }
    }

    fun openHousehold(home: SharedHouseholdSummary) {
        if (!loaded || busy || refreshRequested || selectedHome != null || home !in households) return
        if (onSelectHousehold == null) selectedHome = home else {
            busy = true
            onSelectHousehold(home)
        }
    }

    LaunchedEffect(gateway) { runAction { refresh() } }

    val memberHome = selectedMemberHome
    if (memberHome != null) {
        HomeCrewSharedMemberManager(
            gateway = gateway, householdId = memberHome.id, householdName = memberHome.name,
            accountUid = accountUid,
            onClose = { selectedMemberHome = null; runAction { refresh() } }
        )
        return
    }

    val migrationHome = selectedMigrationHome
    if (migrationHome != null) {
        val choreGateway = remember(gateway, accountUid) { gateway.choreGateway() }
        val journal = remember(gateway, accountUid, migrationHome.id) { gateway.migrationJournal(migrationHome.id) }
        HomeCrewStagedMigrationManager(
            gateway = choreGateway, journal = journal, householdId = migrationHome.id,
            householdName = migrationHome.name,
            onClose = { selectedMigrationHome = null; runAction { refresh() } }
        )
        return
    }

    val currentHome = selectedHome
    if (currentHome != null) {
        val choreGateway = remember(gateway, accountUid) { gateway.choreGateway() }
        val journal = remember(gateway, accountUid, currentHome.id) {
            gateway.completionJournal(currentHome.id)
        }
        val migrationJournal = remember(gateway, accountUid, currentHome.id) {
            gateway.migrationJournal(currentHome.id)
        }
        HomeCrewSharedChorePreviewDialog(
            gateway = choreGateway,
            journal = journal,
            migrationJournal = migrationJournal,
            householdId = currentHome.id,
            householdName = currentHome.name,
            accountUid = accountUid,
            onClose = {
                selectedHome = null
                runAction { refresh() }
            }
        )
        return
    }

    // The observer receives an initial RESUME too. Only a real return needs a second read.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        var paused = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> paused = true
                Lifecycle.Event.ON_RESUME -> if (paused) {
                    paused = false
                    refreshRequested = true
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(refreshRequested, busy, review) {
        if (refreshRequested && !busy && review == null) {
            refreshRequested = false
            if (page == SharedSpacePage.LIST ||
                (page == SharedSpacePage.INVITE && detailId == null && preview == null)) {
                runAction { refresh() }
            }
        }
    }

    val validName = runCatching { normalizeCloudHouseholdName(name) }.getOrNull()
    val validCode = friendInviteCode(joinCode)
    val validNickname = runCatching { normalizeSharedMemberName(nickname) }.getOrNull()
    review?.let { current ->
        InviteConfirmation(current, onDismiss = { review = null }) {
            review = null
            runAction {
                gateway.resolveInvite(current.ticket, current.action)
                refresh()
                message = when (current.action) {
                    SharedInviteAction.APPROVE -> "참여를 승인했습니다."
                    SharedInviteAction.REJECT -> "참여 요청을 거절했습니다."
                    SharedInviteAction.REVOKE -> "초대를 철회했습니다."
                    SharedInviteAction.CANCEL -> "참여 요청을 취소했습니다."
                }
            }
        }
    }
    val title = when (page) {
        SharedSpacePage.LIST -> "공동 공간 관리"
        SharedSpacePage.DETAIL -> "공동 공간 설정"
        SharedSpacePage.CREATE -> "새 공동 공간"
        SharedSpacePage.INVITE -> "공동 공간 초대·참여"
    }
    HomeCrewManagementPage(
        onDismissRequest = ::goBack,
        title = title,
        closeAction = page == SharedSpacePage.LIST,
        backEnabled = !busy,
        text = {
            key(page, detailId) {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space12)
                ) {
                    if (busy) Text("서버 요청 중…", style = MaterialTheme.typography.bodySmall)
                    message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    when (page) {
                        SharedSpacePage.LIST -> {
                            Text("가족이나 룸메이트와 같은 공간에 참여하면 서로의 집안일과 완료 기록을 볼 수 있습니다. 이 휴대폰의 기존 기록은 자동으로 공유하지 않습니다.",
                                style = MaterialTheme.typography.bodySmall, color = palette.muted)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically) {
                                Text("내 공동 공간", style = MaterialTheme.typography.titleMedium)
                                TextButton(onClick = { runAction { refresh() } }, enabled = !busy) {
                                    Text(if (outgoing.any { it.status == SharedInviteStatus.PENDING }) "승인 결과 다시 확인" else "새로고침")
                                }
                            }
                            if (loaded && households.isEmpty()) Text("참여 중인 공동 공간이 없습니다.")
                            if (!loaded && !busy) Text("공동 공간을 확인하려면 새로고침해 주세요.")
                            InviteReviews(outgoing, owner = false, canApprove = false,
                                busy = busy, onReview = { review = it })
                            households.forEach { home ->
                                BorderedSection {
                                    TextButton(
                                        enabled = loaded && !busy,
                                        modifier = Modifier.fillMaxWidth().heightIn(min = HomeCrewDimensions.touchTarget)
                                            .semantics { contentDescription = "공동 공간: ${home.name}" },
                                        onClick = { detailId = home.id; openPage(SharedSpacePage.DETAIL) }
                                    ) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically) {
                                            Column(Modifier.weight(1f)) {
                                                Text(home.name, style = MaterialTheme.typography.titleMedium)
                                                Text("${if (home.isOwner) "소유자" else "구성원"} · ${home.memberCount}/8명",
                                                    style = MaterialTheme.typography.bodySmall, color = palette.muted)
                                            }
                                            Text("›")
                                        }
                                    }
                                    if (!home.isOwner) {
                                        TextButton(
                                            enabled = loaded && !busy,
                                            onClick = { openHousehold(home) },
                                            modifier = Modifier.fillMaxWidth()
                                                .heightIn(min = HomeCrewDimensions.touchTarget)
                                                .semantics { contentDescription = "${home.name} 공동 공간 열기" }
                                        ) { Text("공동 공간 열기") }
                                    }
                                }
                            }
                            Button(enabled = loaded && !busy, onClick = { openPage(SharedSpacePage.CREATE) },
                                modifier = Modifier.fillMaxWidth().heightIn(min = HomeCrewDimensions.touchTarget)) {
                                Text("공동 공간 만들기")
                            }
                            TextButton(enabled = loaded && !busy, onClick = { detailId = null; openPage(SharedSpacePage.INVITE) },
                                modifier = Modifier.fillMaxWidth().heightIn(min = HomeCrewDimensions.touchTarget)) {
                                Text("초대 코드로 참여하기")
                            }
                        }
                        SharedSpacePage.DETAIL -> {
                            if (detail == null || !loaded) {
                                Text("공동 공간 정보를 확인해 주세요.")
                                TextButton(enabled = !busy, onClick = { runAction { refresh() } }) { Text("새로고침") }
                            } else {
                                Text(detail.name, style = MaterialTheme.typography.titleLarge)
                                Text("${if (detail.isOwner) "소유자" else "구성원"} · ${detail.memberCount}/8명",
                                    style = MaterialTheme.typography.bodySmall, color = palette.muted)
                                BorderedSection {
                                    TextButton(enabled = !busy, onClick = {
                                        openHousehold(detail)
                                    },
                                        modifier = Modifier.fillMaxWidth().heightIn(min = HomeCrewDimensions.touchTarget)) {
                                        Text("공동 집안일 보기")
                                    }
                                    TextButton(enabled = !busy, onClick = { selectedMemberHome = detail },
                                        modifier = Modifier.fillMaxWidth().heightIn(min = HomeCrewDimensions.touchTarget)) {
                                        Text("구성원 관리")
                                    }
                                    if (detail.isOwner) {
                                        var renaming by remember(detail.id, detail.name) { mutableStateOf(false) }
                                        TextButton(enabled = !busy, onClick = { renaming = !renaming }) {
                                            Text(if (renaming) "이름 수정 취소" else "집 이름 수정")
                                        }
                                        if (renaming) {
                                            var newName by remember(detail.id, detail.name) { mutableStateOf(detail.name) }
                                            OutlinedTextField(value = newName, enabled = !busy, singleLine = true,
                                                onValueChange = { if (it.length <= 80) newName = it },
                                                label = { Text("공동 공간 이름") }, modifier = Modifier.fillMaxWidth())
                                            TextButton(enabled = !busy && newName.isNotBlank() && newName.trim() != detail.name,
                                                onClick = {
                                                    runAction {
                                                        gateway.renameHousehold(detail.id, detail.name, newName.trim())
                                                        refresh()
                                                        message = "집 이름을 바꿨어요."
                                                    }
                                                }) { Text("집 이름 저장") }
                                        }
                                        if (onSelectHousehold == null) TextButton(enabled = !busy, onClick = { selectedMigrationHome = detail },
                                            modifier = Modifier.fillMaxWidth().heightIn(min = HomeCrewDimensions.touchTarget)) {
                                            Text("대용량 이전 관리")
                                        }
                                        TextButton(enabled = !busy,
                                            onClick = {
                                                openPage(SharedSpacePage.INVITE)
                                                runAction { incoming = gateway.invitations(detail.id) }
                                            },
                                            modifier = Modifier.fillMaxWidth().heightIn(min = HomeCrewDimensions.touchTarget)) {
                                            Text("친구·가족 초대")
                                        }
                                        if (detail.memberCount >= 8) Text("공동 공간은 최대 8명까지 참여할 수 있습니다.",
                                            style = MaterialTheme.typography.bodySmall, color = palette.muted)
                                    }
                                }
                            }
                        }
                        SharedSpacePage.CREATE -> {
                            Text("기기 내 자료는 자동으로 이전하지 않습니다.", style = MaterialTheme.typography.bodySmall, color = palette.muted)
                            OutlinedTextField(value = name, onValueChange = { value ->
                                if (value.length <= 80) {
                                    if (value.trim() != name.trim()) requestId = UUID.randomUUID().toString()
                                    name = value
                                }
                            }, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                                label = { Text("공동 공간 이름") }, singleLine = true)
                            InviteNickname(nickname, !busy) { value ->
                                if (nickname.trim() != value.trim()) requestId = UUID.randomUUID().toString()
                                nickname = value
                            }
                            Button(enabled = !busy && loaded && validName != null && validNickname != null, onClick = {
                                val request = sharedHouseholdCreateRequest(name, requestId, nickname)
                                runAction {
                                    val createdId = gateway.create(request)
                                    name = ""
                                    nickname = ""
                                    requestId = UUID.randomUUID().toString()
                                    refresh()
                                    detailId = createdId.takeIf { id -> households.any { it.id == id } }
                                    page = if (detailId == null) SharedSpacePage.LIST else SharedSpacePage.DETAIL
                                    message = "공동 공간을 만들었습니다. 친구를 초대해 보세요."
                                }
                            }, modifier = Modifier.fillMaxWidth().heightIn(min = HomeCrewDimensions.touchTarget)) {
                                Text("공동 공간 만들기")
                            }
                            if (!loaded && !busy) TextButton(onClick = { runAction { refresh() } }) { Text("새로고침") }
                        }
                        SharedSpacePage.INVITE -> {
                            if (loaded && detail?.isOwner == true && detail.memberCount < 8) {
                                Text(detail.name, style = MaterialTheme.typography.titleMedium)
                                Text("한 사람에게만 코드를 보내세요. 24시간 안에 별명을 확인하고 승인해야 참여할 수 있어요.",
                                    style = MaterialTheme.typography.bodySmall, color = palette.muted)
                                Button(enabled = !busy, onClick = {
                                    invitation = null
                                    runAction {
                                        invitation = gateway.invite(detail.id)
                                        incoming = gateway.invitations(detail.id)
                                    }
                                }, modifier = Modifier.fillMaxWidth().heightIn(min = HomeCrewDimensions.touchTarget)) {
                                    Text("초대 코드 발급")
                                }
                                invitation?.takeIf { it.householdId == detail.id }?.let { invite ->
                                    BorderedSection {
                                        SelectionContainer { Text(invite.inviteCode, style = MaterialTheme.typography.titleLarge) }
                                    }
                                    val expires = Instant.ofEpochMilli(invite.expiresAtMs)
                                        .atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy.MM.dd HH:mm"))
                                    Text("1회 사용 · 만료 $expires", style = MaterialTheme.typography.bodySmall)
                                    if (activity != null) {
                                        TextButton(
                                            enabled = !busy,
                                            onClick = {
                                                if (System.currentTimeMillis() >= invite.expiresAtMs) {
                                                    invitation = null
                                                    message = "초대 코드가 만료되었습니다. 새 코드를 발급해 주세요."
                                                    return@TextButton
                                                }
                                                val sendIntent = Intent(Intent.ACTION_SEND)
                                                    .setType("text/plain")
                                                    .putExtra(Intent.EXTRA_TEXT, friendInviteText(invite.inviteCode))
                                                try {
                                                    activity.startActivity(Intent.createChooser(sendIntent, null))
                                                } catch (_: ActivityNotFoundException) {
                                                    message = "공유할 앱을 열지 못했습니다. 초대 코드를 복사해 전달해 주세요."
                                                }
                                            },
                                            modifier = Modifier.fillMaxWidth().heightIn(min = HomeCrewDimensions.touchTarget)
                                        ) { Text("초대 코드 공유") }
                                    }
                                }
                            }
                            if (loaded && detail?.isOwner == true) {
                                if (detail.memberCount >= 8) Text("정원이 가득 차 새 구성원을 승인할 수 없습니다.")
                                TextButton(enabled = !busy, onClick = { runAction { refresh() } }) { Text("요청 새로고침") }
                                InviteReviews(incoming, owner = true, canApprove = detail.memberCount < 8,
                                    busy = busy, onReview = { review = it })
                            }
                            if (detailId == null) {
                                val target = preview
                                if (target == null) {
                                    Text("가족이나 룸메이트가 보낸 초대 메시지 또는 코드를 붙여넣으세요.")
                                    OutlinedTextField(
                                        value = joinCode,
                                        onValueChange = { joinCode = it.take(257) },
                                        enabled = !busy,
                                        label = { Text("초대 코드") },
                                        isError = joinCode.isNotBlank() && validCode == null,
                                        modifier = Modifier.fillMaxWidth(), maxLines = 4
                                    )
                                    if (joinCode.isNotBlank() && validCode == null) {
                                        Text("숫자와 A~F로 된 16자리 코드를 확인해 주세요.", color = palette.error)
                                    }
                                    Button(enabled = !busy && loaded && validCode != null, onClick = {
                                        val code = validCode ?: return@Button
                                        runAction { preview = gateway.previewInvite(code) }
                                    }, modifier = Modifier.fillMaxWidth().heightIn(min = HomeCrewDimensions.touchTarget)) {
                                        Text("공동 공간 확인")
                                    }
                                } else {
                                    Text(target.name, style = MaterialTheme.typography.titleLarge)
                                    Text("만료 ${inviteTime(target.expiresAtMs)}", style = MaterialTheme.typography.bodySmall)
                                    Text("공동 공간 소유자에게 내 별명을 보냅니다. 승인 후에만 서로의 집안일과 완료 기록을 볼 수 있어요.",
                                        style = MaterialTheme.typography.bodySmall, color = palette.muted)
                                    InviteNickname(nickname, !busy) { nickname = it }
                                    Button(enabled = !busy && loaded && validCode != null && validNickname != null, onClick = {
                                        val code = validCode ?: return@Button
                                        val displayName = validNickname ?: return@Button
                                        runAction {
                                            gateway.requestJoin(code, displayName, target.name)
                                            joinCode = ""
                                            nickname = ""
                                            preview = null
                                            page = SharedSpacePage.LIST
                                            refresh()
                                            message = "참여 요청을 보냈습니다. 앱으로 돌아오면 승인 결과를 다시 확인합니다."
                                        }
                                    }, modifier = Modifier.fillMaxWidth().heightIn(min = HomeCrewDimensions.touchTarget)) {
                                        Text("참여 요청 보내기")
                                    }
                                    TextButton(enabled = !busy, onClick = { preview = null; nickname = ""; message = null }) {
                                        Text("다른 코드 입력")
                                    }
                                }
                            }
                            if (!loaded && !busy) TextButton(onClick = { runAction { refresh() } }) { Text("새로고침") }
                        }
                    }
                }
            }
        }
    )
}

private data class ReviewInvite(val ticket: SharedInviteTicket, val action: SharedInviteAction)

private fun inviteTime(epochMs: Long): String = Instant.ofEpochMilli(epochMs)
    .atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("M월 d일 HH:mm:ss"))

@Composable
private fun InviteReviews(
    invites: List<SharedInviteTicket>,
    owner: Boolean,
    canApprove: Boolean,
    busy: Boolean,
    onReview: (ReviewInvite) -> Unit
) {
    val palette = LocalHomeCrewColors.current
    invites.forEach { ticket ->
        key(ticket.requestId) {
            BorderedSection {
                Text(if (owner) ticket.displayName ?: "발급한 초대 코드" else ticket.name,
                    style = MaterialTheme.typography.titleMedium)
                val label = when (ticket.status) {
                    SharedInviteStatus.ACTIVE -> "참여 요청 전"
                    SharedInviteStatus.PENDING -> if (owner) "참여 요청" else "승인 대기 중"
                    SharedInviteStatus.REJECTED -> "공동 공간 소유자가 요청을 거절했어요. 다시 참여하려면 새 초대 코드를 요청해 주세요."
                    SharedInviteStatus.REVOKED -> "공동 공간 소유자가 초대를 취소했어요. 새 초대 코드를 요청해 주세요."
                }
                Text(label)
                if (ticket.status == SharedInviteStatus.PENDING || ticket.status == SharedInviteStatus.ACTIVE) {
                    Text("만료 ${inviteTime(ticket.expiresAtMs)}", style = MaterialTheme.typography.bodySmall, color = palette.muted)
                }
                when {
                    owner && ticket.status == SharedInviteStatus.PENDING -> {
                        Text("아는 사람의 별명인지 직접 확인한 뒤 승인해 주세요.",
                            style = MaterialTheme.typography.bodySmall, color = palette.muted)
                        Button(enabled = canApprove && !busy, modifier = Modifier.fillMaxWidth(),
                            onClick = { onReview(ReviewInvite(ticket, SharedInviteAction.APPROVE)) }) {
                            Text("참여 승인")
                        }
                        TextButton(enabled = !busy, onClick = { onReview(ReviewInvite(ticket, SharedInviteAction.REJECT)) }) {
                            Text("요청 거절")
                        }
                    }
                    owner -> TextButton(enabled = !busy,
                        onClick = { onReview(ReviewInvite(ticket, SharedInviteAction.REVOKE)) }) { Text("초대 철회") }
                    ticket.status == SharedInviteStatus.PENDING -> TextButton(enabled = !busy,
                        onClick = { onReview(ReviewInvite(ticket, SharedInviteAction.CANCEL)) }) { Text("요청 취소") }
                    else -> Unit
                }
            }
        }
    }
}

@Composable
private fun InviteConfirmation(
    review: ReviewInvite,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val title = when (review.action) {
        SharedInviteAction.APPROVE -> "참여 승인"
        SharedInviteAction.REJECT -> "요청 거절"
        SharedInviteAction.REVOKE -> "초대 철회"
        SharedInviteAction.CANCEL -> "요청 취소"
    }
    val description = when (review.action) {
        SharedInviteAction.APPROVE -> "‘${review.ticket.displayName}’님이 ‘${review.ticket.name}’의 집안일과 완료 기록을 보고 함께 관리할 수 있어요."
        SharedInviteAction.REJECT -> "‘${review.ticket.displayName}’님의 참여 요청을 거절합니다. 다시 초대할 때는 새 코드가 필요해요."
        SharedInviteAction.REVOKE -> "${inviteTime(review.ticket.expiresAtMs)} 만료 예정인 코드를 더 이상 사용할 수 없어요."
        SharedInviteAction.CANCEL -> "‘${review.ticket.name}’ 참여 요청을 취소합니다. 다시 요청하려면 새 초대 코드가 필요해요."
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(description) },
        confirmButton = { TextButton(onClick = onConfirm) { Text("확인") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("돌아가기") } })
}

@Composable
private fun InviteNickname(value: String, enabled: Boolean, onChange: (String) -> Unit) {
    val valid = runCatching { normalizeSharedMemberName(value) }.isSuccess
    OutlinedTextField(value = value, onValueChange = { if (it.length <= 12) onChange(it) },
        enabled = enabled, isError = value.isNotEmpty() && !valid, singleLine = true, modifier = Modifier.fillMaxWidth(),
        label = { Text("내 별명") }, supportingText = { Text("이 집에서 사용할 별명을 12자 이내로 입력하세요.") })
}
