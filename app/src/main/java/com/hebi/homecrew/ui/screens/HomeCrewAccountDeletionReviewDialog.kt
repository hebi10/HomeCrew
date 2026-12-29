package com.hebi.homecrew.ui.screens

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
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
import com.hebi.homecrew.data.auth.GoogleSignIn
import com.hebi.homecrew.data.auth.HomeCrewAccountActionResult
import com.hebi.homecrew.data.auth.SharedDeletionState
import com.hebi.homecrew.data.cloud.AccountDeletionPreflight
import com.hebi.homecrew.data.cloud.HomeCrewSharedHouseholdGateway
import com.hebi.homecrew.ui.theme.HomeCrewDimensions
import com.hebi.homecrew.ui.theme.LocalHomeCrewColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

@Composable
internal fun HomeCrewAccountDeletionReviewDialog(
    gateway: HomeCrewSharedHouseholdGateway?,
    signIn: GoogleSignIn,
    accountUid: String,
    onClose: () -> Unit
) {
    val activity = LocalActivity.current ?: return
    val scope = rememberCoroutineScope()
    val palette = LocalHomeCrewColors.current
    var plan by remember(accountUid) { mutableStateOf<AccountDeletionPreflight?>(null) }
    var status by remember(accountUid) { mutableStateOf(SharedDeletionState.UNAVAILABLE) }
    var loading by remember(accountUid) { mutableStateOf(true) }
    var submitting by remember(accountUid) { mutableStateOf(false) }
    var confirming by remember(accountUid) { mutableStateOf(false) }
    var feedback by remember(accountUid) { mutableStateOf<String?>(null) }
    var attempt by remember(accountUid) { mutableStateOf(0) }

    LaunchedEffect(gateway, accountUid, attempt) {
        loading = true
        plan = null
        status = SharedDeletionState.UNAVAILABLE
        try {
            if (gateway != null) {
                status = withTimeout(35_000) { signIn.sharedDeletionStatus(activity, accountUid) }
                if (status == SharedDeletionState.READY || status == SharedDeletionState.UNAVAILABLE) {
                    plan = withTimeout(35_000) { gateway.deletionPreflight() }
                }
            }
        } catch (_: TimeoutCancellationException) {
            status = SharedDeletionState.UNAVAILABLE
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            status = SharedDeletionState.UNAVAILABLE
        } finally {
            loading = false
        }
    }
    val canRequest = !loading && !submitting && gateway != null && (
        status == SharedDeletionState.AUTH_PENDING ||
            (status == SharedDeletionState.READY && plan?.let {
                it.ownerCount == 0 && it.indexIssues == 0 && it.lockedSpaces == 0
            } == true)
        )
    HomeCrewManagementPage(
        onDismissRequest = { if (!submitting) onClose() },
        backEnabled = !submitting,
        title = "계정 삭제 사전 확인",
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)
            ) {
                if (loading) Text("서버에서 계정 자료를 확인하고 있어요.")
                else when (status) {
                    SharedDeletionState.UNAVAILABLE ->
                        Text("서버 정리 상태를 확인할 수 없어 앱에서 삭제할 수 없습니다. 웹에서 삭제를 요청할 수 있어요.", color = palette.warning)
                    SharedDeletionState.AUTH_PENDING ->
                        Text("공동 자료 정리와 접근 차단을 마쳤습니다. 로그인 계정 삭제 상태를 다시 확인하거나 처리를 이어 가세요.")
                    SharedDeletionState.COMPLETE ->
                        Text("로그인 계정 삭제가 완료됐습니다. 현재 기기에서 로그아웃해 주세요.")
                    SharedDeletionState.READY ->
                        Text("삭제하려면 아래 내용을 확인하고 같은 Google 계정으로 다시 인증해 주세요.")
                }
                plan?.let { result ->
                    Text("공동 공간", style = MaterialTheme.typography.titleMedium)
                    Text("소유 ${result.ownerCount}개 · 참여 ${result.memberCount}개")
                    result.spaces.forEach { space ->
                        Text(space.name + if (space.role == "OWNER") " · 소유자" else " · 구성원")
                    }
                    if (result.ownerCount > 0) Text("다른 구성원에게 집 소유권을 넘기고 승인이 끝난 뒤 다시 시도하세요.", color = palette.warning)
                    if (result.indexIssues > 0 || result.lockedSpaces > 0) {
                        Text("구성원 정보가 맞지 않거나 자료를 옮기고 있습니다. 문제가 계속되면 웹 안내를 확인하세요.", color = palette.warning)
                    }
                    if (result.dataCategories.isNotEmpty()) {
                        Text("확인한 자료", style = MaterialTheme.typography.titleMedium)
                        result.dataCategories.forEach { Text(it) }
                    }
                }
                BorderedSection {
                    Column(verticalArrangement = Arrangement.spacedBy(HomeCrewDimensions.space8)) {
                        Text("삭제하면 어떻게 되나요?", style = MaterialTheme.typography.titleMedium)
                        Text("모든 공동 공간에서 나가고 별명과 초대 기록을 삭제합니다. 집안일과 완료 기록은 계정 연결을 끊고 이전 구성원으로 남깁니다.")
                        Text("반복 배정에서 빠지고, 오늘부터 남은 담당 회차와 혼자 맡던 집안일은 집 소유자가 맡습니다. 진행 중인 소유권 이전과 자료 이전은 먼저 마쳐야 해요.")
                        Text("Firebase 로그인 계정을 삭제합니다. Google 계정, 이 기기의 집안일과 외부 백업은 그대로 남습니다.")
                    }
                }
                feedback?.let { Text(it, color = palette.warning) }
                if (submitting) Text("인증과 계정 삭제 결과를 확인하고 있어요.")
                if (canRequest) {
                    TextButton(
                        onClick = { confirming = true },
                        modifier = Modifier.heightIn(min = HomeCrewDimensions.touchTarget)
                    ) {
                        Text(if (status == SharedDeletionState.AUTH_PENDING) "삭제 이어서 진행" else "계정 삭제 요청", color = palette.error)
                    }
                }
                if (gateway != null) TextButton(enabled = !loading && !submitting, onClick = {
                    feedback = null
                    attempt++
                }) { Text("서버 상태 다시 확인") }
                TextButton(enabled = !submitting, onClick = {
                    if (!openHomeCrewWebPage(activity, HOMECREW_DELETE_ACCOUNT_URL)) {
                        feedback = "브라우저에서 계정 삭제 안내를 열 수 없습니다."
                    }
                }) { Text("웹에서 계정 삭제 요청하기") }
            }
        }
    )
    if (confirming && canRequest) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("이 계정을 삭제할까요?") },
            text = { Text("Google 본인 확인을 마치면 삭제를 진행합니다. 서버에서 접수한 뒤에는 취소할 수 없어요.") },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("취소") } },
            confirmButton = {
                TextButton(onClick = {
                    if (!submitting && confirming) {
                        confirming = false
                        submitting = true
                        feedback = null
                        scope.launch {
                            try {
                                val result = signIn.requestSharedDeletion(activity, accountUid)
                                feedback = when (result) {
                                    HomeCrewAccountActionResult.CLOUD_CLEANUP_REQUIRED ->
                                        "소유권과 진행 중인 이전을 확인하세요. 삭제 결과는 서버 상태나 웹 안내에서 확인할 수 있어요."
                                    HomeCrewAccountActionResult.CANCELLED -> "Google 본인 확인을 취소했습니다."
                                    else -> accountActionMessage(result)
                                }
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Exception) {
                                feedback = "처리 결과를 확인할 수 없습니다. 서버 상태를 다시 확인해 주세요."
                            } finally {
                                submitting = false
                                attempt++
                            }
                        }
                    }
                }) { Text("본인 확인 후 삭제", color = palette.error) }
            }
        )
    }
}
