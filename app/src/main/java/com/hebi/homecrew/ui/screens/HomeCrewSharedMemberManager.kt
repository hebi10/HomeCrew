package com.hebi.homecrew.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.hebi.homecrew.data.cloud.HomeCrewSharedHouseholdGateway
import com.hebi.homecrew.data.cloud.RemoteHouseholdMember
import com.hebi.homecrew.data.cloud.SharedHouseholdRoster
import com.hebi.homecrew.data.cloud.SharedMembershipAction
import com.hebi.homecrew.data.cloud.SharedTransferAction
import com.hebi.homecrew.data.cloud.normalizeSharedMemberName
import com.hebi.homecrew.data.cloud.sharedMemberLabel
import com.hebi.homecrew.ui.theme.HomeCrewDimensions
import com.hebi.homecrew.ui.theme.LocalHomeCrewColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

private data class MemberConfirmation(val action: SharedMembershipAction, val member: RemoteHouseholdMember,
    val label: String, val digest: String)
private data class NameEdit(val member: RemoteHouseholdMember, val digest: String)

@Composable
internal fun HomeCrewSharedMemberManager(
    gateway: HomeCrewSharedHouseholdGateway,
    householdId: String,
    householdName: String,
    accountUid: String,
    onClose: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val palette = LocalHomeCrewColors.current
    var roster by remember(gateway, householdId, accountUid) { mutableStateOf<SharedHouseholdRoster?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var edit by remember { mutableStateOf<NameEdit?>(null) }
    var name by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf<MemberConfirmation?>(null) }
    var transferAction by remember { mutableStateOf<SharedTransferAction?>(null) }

    suspend fun refresh() {
        roster = null
        roster = withTimeout(35_000) { gateway.roster(householdId) }
    }

    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try { action() }
            catch (_: TimeoutCancellationException) {
                roster = null
                message = "서버 응답을 확인하지 못했습니다. 다시 확인해 주세요."
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) {
                roster = null
                message = "구성원 상태가 달라졌거나 요청이 거부되었습니다. 다시 확인해 주세요."
            } finally { busy = false }
        }
    }
    LaunchedEffect(gateway, householdId, accountUid) { run { refresh() } }

    HomeCrewManagementPage(
        onDismissRequest = { if (!busy) onClose() },
        title = "구성원 관리",
        backEnabled = !busy,
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)) {
                Text(householdName, style = MaterialTheme.typography.titleMedium)
                TextButton(enabled = !busy, onClick = { run { refresh() } }) { Text("구성원 다시 확인") }
                roster?.let { current ->
                    val self = current.members.firstOrNull { it.uid == accountUid }
                    val owner = self?.isOwner == true
                    Text("구성원 ${current.members.size}/8명")
                    if (current.transferBlocked && owner) {
                        Text("데이터 이전 세션 정리 전에는 소유권을 이전할 수 없습니다.", color = palette.warning,
                            style = MaterialTheme.typography.bodySmall)
                    }
                    current.transfer?.let { proposal ->
                        val target = current.members.indexOfFirst { it.uid == proposal.memberUid }
                        val label = sharedMemberLabel(current.members[target], target, accountUid)
                        BorderedSection {
                            val expires = java.time.Instant.ofEpochMilli(proposal.expiresAtMs)
                                .atZone(java.time.ZoneId.systemDefault())
                                .format(java.time.format.DateTimeFormatter.ofPattern("M월 d일 HH:mm"))
                            Text(if (owner) "${label}님의 수락 대기 중" else "소유권 이전 요청을 받았습니다.",
                                style = MaterialTheme.typography.titleMedium)
                            Text("만료 $expires · 구성원이나 별명이 바뀌면 다시 요청해야 해요.",
                                style = MaterialTheme.typography.bodySmall, color = palette.muted)
                            if (owner) {
                                TextButton(enabled = !busy, onClick = {
                                    transferAction = SharedTransferAction.CANCEL_TRANSFER
                                }) { Text("이전 요청 취소") }
                            } else if (proposal.memberUid == accountUid) {
                                Button(enabled = !busy, onClick = {
                                    transferAction = SharedTransferAction.ACCEPT_TRANSFER
                                }) { Text("소유권 받기") }
                                TextButton(enabled = !busy, onClick = {
                                    transferAction = SharedTransferAction.DECLINE_TRANSFER
                                }) { Text("이전 거절") }
                            }
                        }
                        transferAction?.let { reply ->
                            val prompt = when (reply) {
                                SharedTransferAction.ACCEPT_TRANSFER ->
                                    "이 집의 소유자가 되어 초대와 구성원을 관리합니다. 기존 소유자는 일반 구성원이 되며 이전 초대 코드는 무효화됩니다."
                                SharedTransferAction.DECLINE_TRANSFER -> "소유권을 받지 않고 일반 구성원으로 남습니다."
                                SharedTransferAction.CANCEL_TRANSFER -> "이전 요청을 취소하고 소유권을 유지합니다."
                            }
                            AlertDialog(onDismissRequest = { transferAction = null },
                                title = { Text("소유권 이전 확인") }, text = { Text(prompt) },
                                confirmButton = {
                                    TextButton(enabled = !busy, onClick = {
                                        transferAction = null
                                        run {
                                            withTimeout(35_000) {
                                                gateway.respondToTransfer(householdId, proposal, reply, current.digest)
                                            }
                                            refresh()
                                        }
                                    }) { Text("확인") }
                                },
                                dismissButton = { TextButton(onClick = { transferAction = null }) { Text("돌아가기") } }
                            )
                        }
                    }
                    current.members.forEachIndexed { index, person ->
                        val label = sharedMemberLabel(person, index, accountUid)
                        Text(label, style = MaterialTheme.typography.titleMedium)
                        Text(if (person.isOwner) "소유자" else "일반 구성원", style = MaterialTheme.typography.bodySmall)
                        if (owner || person.uid == accountUid) {
                            TextButton(enabled = !busy, onClick = {
                                edit = NameEdit(person, current.digest)
                                name = person.displayName.orEmpty()
                            }) { Text("이름 수정") }
                        }
                        if (owner && !person.isOwner) {
                            TextButton(enabled = !busy && !current.transferBlocked && current.transfer == null, onClick = {
                                confirmation = MemberConfirmation(SharedMembershipAction.TRANSFER, person, label, current.digest)
                            }) { Text("소유권 이전") }
                            TextButton(enabled = !busy, onClick = {
                                confirmation = MemberConfirmation(SharedMembershipAction.REMOVE, person, label, current.digest)
                            }) { Text("구성원 제거") }
                        }
                    }
                    if (self != null && !owner) {
                        Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                            confirmation = MemberConfirmation(SharedMembershipAction.LEAVE, self, "내 계정", current.digest)
                        }) { Text("공동 공간 탈퇴") }
                    }
                    Text("탈퇴·제거 후 과거 배정과 완료 기록은 유지합니다. 남은 반복 일정의 담당자는 다시 설정해야 합니다.",
                        style = MaterialTheme.typography.bodySmall, color = palette.muted)
                }
                if (busy) Text("서버 요청 중…")
                message?.let { Text(it, color = palette.warning, style = MaterialTheme.typography.bodySmall) }
            }
        }
    )
    edit?.let { target ->
        val normalized = runCatching { normalizeSharedMemberName(name) }.getOrNull()
        AlertDialog(
            onDismissRequest = { edit = null },
            title = { Text("구성원 이름 수정") },
            text = { OutlinedTextField(value = name, onValueChange = { if (it.length <= 12) name = it },
                singleLine = true, label = { Text("표시 이름 (12자 이내)") }, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {
                TextButton(enabled = normalized != null && !busy, onClick = {
                    val value = normalized ?: return@TextButton
                    edit = null
                    run {
                        withTimeout(35_000) { gateway.renameMember(householdId, target.member.uid, value, target.digest) }
                        refresh()
                        message = "최신 구성원 이름을 확인했습니다."
                    }
                }) { Text("저장") }
            },
            dismissButton = { TextButton(onClick = { edit = null }) { Text("취소") } }
        )
    }
    confirmation?.let { request ->
        val title = when (request.action) {
            SharedMembershipAction.TRANSFER -> "소유권 이전"
            SharedMembershipAction.LEAVE -> "공동 공간 탈퇴"
            SharedMembershipAction.REMOVE -> "구성원 제거"
        }
        val description = when (request.action) {
            SharedMembershipAction.TRANSFER -> "${request.label}님이 24시간 안에 수락하면 소유권이 이전됩니다. 나는 일반 구성원으로 남고 이전에 발급한 초대 코드는 무효화됩니다."
            SharedMembershipAction.LEAVE -> "공동 공간의 조회·수정 권한이 없어집니다. 과거 기록과 기기 원본은 유지됩니다."
            SharedMembershipAction.REMOVE -> "${request.label}의 조회·수정 권한을 제거합니다. 과거 기록은 보존하며 담당자를 다시 선택해야 합니다."
        }
        AlertDialog(onDismissRequest = { confirmation = null }, title = { Text(title) },
            text = { Text(description) },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    confirmation = null
                    run {
                        withTimeout(35_000) { gateway.changeMembership(householdId, request.member.uid, request.action, request.digest) }
                        if (request.action == SharedMembershipAction.LEAVE) onClose()
                        else {
                            refresh()
                            message = if (request.action == SharedMembershipAction.TRANSFER)
                                "소유권 이전을 요청했습니다. 상대방이 수락해야 이전됩니다." else "최신 구성원 상태를 확인했습니다."
                        }
                    }
                }) { Text("확인") }
            },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text("취소") } }
        )
    }
}
